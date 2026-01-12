package com.onetouch.monitor;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Profiler for analyzing message patterns, sizes, and timing.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var profiler = new MessageProfiler();
 * 
 * // Profile messages
 * profiler.profileMessage("DriveCommand", commandBytes.length);
 * profiler.profileMessage("Telemetry", telemetryBytes.length);
 * 
 * // Get type analysis
 * var analysis = profiler.getTypeAnalysis("DriveCommand");
 * System.out.println("Avg size: " + analysis.avgSize());
 * System.out.println("Rate: " + analysis.rate() + " msg/s");
 * }</pre>
 */
public class MessageProfiler {
    
    private final Map<String, TypeStats> typeStats = new ConcurrentHashMap<>();
    private final List<TimedMessage> recentMessages = new CopyOnWriteArrayList<>();
    private final int maxRecent;
    
    // Overall stats
    private final AtomicLong totalMessages = new AtomicLong();
    private final AtomicLong totalBytes = new AtomicLong();
    private final AtomicLong startTime = new AtomicLong(System.currentTimeMillis());
    
    // ==================== RECORDS ====================
    
    public record TimedMessage(long timestamp, String type, int size, Direction direction) {}
    
    public enum Direction { SENT, RECEIVED, INTERNAL }
    
    public record TypeAnalysis(
        String type,
        long count,
        long totalBytes,
        int minSize,
        int maxSize,
        double avgSize,
        double rate,           // messages per second
        double bandwidth,      // bytes per second
        long firstSeen,
        long lastSeen,
        List<Integer> sizeDistribution  // histogram buckets
    ) {
        public double avgSizeKB() { return avgSize / 1024.0; }
        public double bandwidthKBps() { return bandwidth / 1024.0; }
    }
    
    public record OverallAnalysis(
        long totalMessages,
        long totalBytes,
        double messagesPerSecond,
        double bytesPerSecond,
        int uniqueTypes,
        String mostFrequentType,
        String largestType,
        long uptime
    ) {}
    
    // ==================== INTERNAL ====================
    
    private static class TypeStats {
        final String type;
        final AtomicLong count = new AtomicLong();
        final AtomicLong totalBytes = new AtomicLong();
        final AtomicInteger minSize = new AtomicInteger(Integer.MAX_VALUE);
        final AtomicInteger maxSize = new AtomicInteger(0);
        final AtomicLong firstSeen = new AtomicLong();
        final AtomicLong lastSeen = new AtomicLong();
        final int[] sizeHistogram = new int[10];  // 0-100, 100-500, 500-1K, etc.
        
        TypeStats(String type) {
            this.type = type;
        }
        
        void record(int size) {
            long now = System.currentTimeMillis();
            count.incrementAndGet();
            totalBytes.addAndGet(size);
            firstSeen.compareAndSet(0, now);
            lastSeen.set(now);
            
            // Update min/max
            int currentMin = minSize.get();
            while (size < currentMin) {
                if (minSize.compareAndSet(currentMin, size)) break;
                currentMin = minSize.get();
            }
            int currentMax = maxSize.get();
            while (size > currentMax) {
                if (maxSize.compareAndSet(currentMax, size)) break;
                currentMax = maxSize.get();
            }
            
            // Histogram bucket
            int bucket = sizeToBucket(size);
            synchronized (sizeHistogram) {
                sizeHistogram[bucket]++;
            }
        }
        
        TypeAnalysis toAnalysis() {
            long c = count.get();
            long b = totalBytes.get();
            long first = firstSeen.get();
            long last = lastSeen.get();
            
            double elapsed = (last - first) / 1000.0;
            if (elapsed <= 0) elapsed = 1;
            
            List<Integer> histogram;
            synchronized (sizeHistogram) {
                histogram = new ArrayList<>();
                for (int bucket : sizeHistogram) {
                    histogram.add(bucket);
                }
            }
            
            return new TypeAnalysis(
                type, c, b,
                minSize.get() == Integer.MAX_VALUE ? 0 : minSize.get(),
                maxSize.get(),
                c > 0 ? (double) b / c : 0,
                c / elapsed,
                b / elapsed,
                first, last,
                histogram
            );
        }
        
        private int sizeToBucket(int size) {
            if (size < 100) return 0;
            if (size < 500) return 1;
            if (size < 1024) return 2;
            if (size < 5 * 1024) return 3;
            if (size < 10 * 1024) return 4;
            if (size < 50 * 1024) return 5;
            if (size < 100 * 1024) return 6;
            if (size < 500 * 1024) return 7;
            if (size < 1024 * 1024) return 8;
            return 9;
        }
    }
    
    // ==================== CONSTRUCTOR ====================
    
    public MessageProfiler() {
        this(10000);
    }
    
    public MessageProfiler(int maxRecentMessages) {
        this.maxRecent = maxRecentMessages;
    }
    
    // ==================== PROFILING ====================
    
    public void profileMessage(String type, int size) {
        profileMessage(type, size, Direction.INTERNAL);
    }
    
    public void profileMessage(String type, int size, Direction direction) {
        totalMessages.incrementAndGet();
        totalBytes.addAndGet(size);
        
        typeStats.computeIfAbsent(type, TypeStats::new).record(size);
        
        // Recent messages
        if (recentMessages.size() >= maxRecent) {
            // Remove oldest
            while (recentMessages.size() >= maxRecent) {
                recentMessages.remove(0);
            }
        }
        recentMessages.add(new TimedMessage(System.currentTimeMillis(), type, size, direction));
    }
    
    public void profileSent(String type, int size) {
        profileMessage(type, size, Direction.SENT);
    }
    
    public void profileReceived(String type, int size) {
        profileMessage(type, size, Direction.RECEIVED);
    }
    
    // ==================== ANALYSIS ====================
    
    public TypeAnalysis getTypeAnalysis(String type) {
        TypeStats stats = typeStats.get(type);
        return stats != null ? stats.toAnalysis() : null;
    }
    
    public List<TypeAnalysis> getAllTypeAnalysis() {
        return typeStats.values().stream()
            .map(TypeStats::toAnalysis)
            .sorted((a, b) -> Long.compare(b.count(), a.count()))
            .toList();
    }
    
    public OverallAnalysis getOverallAnalysis() {
        long msgs = totalMessages.get();
        long bytes = totalBytes.get();
        long uptime = System.currentTimeMillis() - startTime.get();
        double elapsed = uptime / 1000.0;
        if (elapsed <= 0) elapsed = 1;
        
        // Find most frequent and largest
        String mostFrequent = null;
        String largest = null;
        long maxCount = 0;
        double maxAvg = 0;
        
        for (var analysis : getAllTypeAnalysis()) {
            if (analysis.count() > maxCount) {
                maxCount = analysis.count();
                mostFrequent = analysis.type();
            }
            if (analysis.avgSize() > maxAvg) {
                maxAvg = analysis.avgSize();
                largest = analysis.type();
            }
        }
        
        return new OverallAnalysis(
            msgs, bytes,
            msgs / elapsed,
            bytes / elapsed,
            typeStats.size(),
            mostFrequent, largest,
            uptime
        );
    }
    
    public List<TimedMessage> getRecentMessages() {
        return new ArrayList<>(recentMessages);
    }
    
    public List<TimedMessage> getRecentMessages(int count) {
        int start = Math.max(0, recentMessages.size() - count);
        return new ArrayList<>(recentMessages.subList(start, recentMessages.size()));
    }
    
    public List<TimedMessage> getRecentMessages(String type, int count) {
        return recentMessages.stream()
            .filter(m -> m.type().equals(type))
            .skip(Math.max(0, recentMessages.size() - count))
            .toList();
    }
    
    // ==================== UTILITIES ====================
    
    public void reset() {
        typeStats.clear();
        recentMessages.clear();
        totalMessages.set(0);
        totalBytes.set(0);
        startTime.set(System.currentTimeMillis());
    }
    
    public Set<String> getMessageTypes() {
        return new HashSet<>(typeStats.keySet());
    }
    
    public static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024 * 1024 * 1024) return String.format("%.1f MB", bytes / (1024.0 * 1024.0));
        return String.format("%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0));
    }
}



