package com.onetouch.monitor;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Network performance monitor for tracking throughput, latency, and message rates.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var monitor = new NetworkMonitor();
 * 
 * // Register channels
 * var cmdChannel = monitor.register("commands");
 * var telemetryChannel = monitor.register("telemetry");
 * 
 * // In your message handler:
 * cmdChannel.recordSent(messageSize);
 * cmdChannel.recordReceived(messageSize);
 * cmdChannel.recordLatency(latencyMs);
 * 
 * // Get stats
 * monitor.onUpdate(stats -> {
 *     for (var ch : stats.channels().values()) {
 *         System.out.println(ch.name() + ": " + ch.messagesPerSecond() + " msg/s");
 *     }
 * });
 * monitor.start();
 * }</pre>
 */
public class NetworkMonitor {
    
    private final Map<String, Channel> channels = new ConcurrentHashMap<>();
    private final List<Consumer<NetworkStats>> listeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;
    private final int sampleRateMs;
    
    // History
    private final List<NetworkStats> history = new ArrayList<>();
    private int maxHistory = 300;
    
    // ==================== RECORDS ====================
    
    public record ChannelStats(
        String name,
        long messagesSent,
        long messagesReceived,
        long bytesSent,
        long bytesReceived,
        double messagesPerSecond,
        double bytesPerSecond,
        double avgLatencyMs,
        double minLatencyMs,
        double maxLatencyMs,
        double p50LatencyMs,
        double p95LatencyMs,
        double p99LatencyMs,
        long errorCount,
        long retryCount,
        long droppedCount,
        long lastActivityTime
    ) {
        public double throughputKBps() { return bytesPerSecond / 1024.0; }
        public double throughputMBps() { return bytesPerSecond / (1024.0 * 1024.0); }
        public boolean isActive() { return System.currentTimeMillis() - lastActivityTime < 5000; }
    }
    
    public record NetworkStats(
        long timestamp,
        Map<String, ChannelStats> channels,
        long totalMessagesSent,
        long totalMessagesReceived,
        long totalBytesSent,
        long totalBytesReceived,
        double totalMessagesPerSecond,
        double totalBytesPerSecond,
        int activeChannels,
        long totalErrors
    ) {
        public double totalThroughputKBps() { return totalBytesPerSecond / 1024.0; }
    }
    
    // ==================== CHANNEL ====================
    
    public class Channel {
        private final String name;
        
        // Counters
        private final AtomicLong messagesSent = new AtomicLong();
        private final AtomicLong messagesReceived = new AtomicLong();
        private final AtomicLong bytesSent = new AtomicLong();
        private final AtomicLong bytesReceived = new AtomicLong();
        private final AtomicLong errorCount = new AtomicLong();
        private final AtomicLong retryCount = new AtomicLong();
        private final AtomicLong droppedCount = new AtomicLong();
        private final AtomicLong lastActivity = new AtomicLong();
        
        // Latency tracking
        private final List<Double> latencies = new CopyOnWriteArrayList<>();
        private static final int MAX_LATENCY_SAMPLES = 1000;
        
        // Rate calculation
        private long prevMessagesSent = 0;
        private long prevMessagesReceived = 0;
        private long prevBytesSent = 0;
        private long prevBytesReceived = 0;
        private long prevTime = System.currentTimeMillis();
        
        private Channel(String name) {
            this.name = name;
        }
        
        // Recording methods
        public void recordSent(int bytes) {
            messagesSent.incrementAndGet();
            bytesSent.addAndGet(bytes);
            lastActivity.set(System.currentTimeMillis());
        }
        
        public void recordReceived(int bytes) {
            messagesReceived.incrementAndGet();
            bytesReceived.addAndGet(bytes);
            lastActivity.set(System.currentTimeMillis());
        }
        
        public void recordLatency(double ms) {
            if (latencies.size() >= MAX_LATENCY_SAMPLES) {
                latencies.remove(0);
            }
            latencies.add(ms);
        }
        
        public void recordError() {
            errorCount.incrementAndGet();
        }
        
        public void recordRetry() {
            retryCount.incrementAndGet();
        }
        
        public void recordDropped() {
            droppedCount.incrementAndGet();
        }
        
        // Compute stats
        ChannelStats computeStats() {
            long now = System.currentTimeMillis();
            double elapsed = (now - prevTime) / 1000.0;
            if (elapsed <= 0) elapsed = 1;
            
            long sent = messagesSent.get();
            long recv = messagesReceived.get();
            long bSent = bytesSent.get();
            long bRecv = bytesReceived.get();
            
            double msgRate = ((sent - prevMessagesSent) + (recv - prevMessagesReceived)) / elapsed;
            double byteRate = ((bSent - prevBytesSent) + (bRecv - prevBytesReceived)) / elapsed;
            
            prevMessagesSent = sent;
            prevMessagesReceived = recv;
            prevBytesSent = bSent;
            prevBytesReceived = bRecv;
            prevTime = now;
            
            // Latency percentiles
            double avg = 0, min = 0, max = 0, p50 = 0, p95 = 0, p99 = 0;
            if (!latencies.isEmpty()) {
                List<Double> sorted = new ArrayList<>(latencies);
                Collections.sort(sorted);
                
                avg = sorted.stream().mapToDouble(d -> d).average().orElse(0);
                min = sorted.get(0);
                max = sorted.get(sorted.size() - 1);
                p50 = percentile(sorted, 50);
                p95 = percentile(sorted, 95);
                p99 = percentile(sorted, 99);
            }
            
            return new ChannelStats(
                name, sent, recv, bSent, bRecv,
                msgRate, byteRate,
                avg, min, max, p50, p95, p99,
                errorCount.get(), retryCount.get(), droppedCount.get(),
                lastActivity.get()
            );
        }
        
        private double percentile(List<Double> sorted, int percentile) {
            int idx = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
            return sorted.get(Math.max(0, idx));
        }
        
        public void reset() {
            messagesSent.set(0);
            messagesReceived.set(0);
            bytesSent.set(0);
            bytesReceived.set(0);
            errorCount.set(0);
            retryCount.set(0);
            droppedCount.set(0);
            latencies.clear();
        }
    }
    
    // ==================== CONSTRUCTOR ====================
    
    public NetworkMonitor() {
        this(1000);
    }
    
    public NetworkMonitor(int sampleRateMs) {
        this.sampleRateMs = sampleRateMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "network-monitor");
            t.setDaemon(true);
            return t;
        });
    }
    
    // ==================== CONTROL ====================
    
    public Channel register(String name) {
        return channels.computeIfAbsent(name, Channel::new);
    }
    
    public NetworkMonitor start() {
        scheduler.scheduleAtFixedRate(this::sample, 0, sampleRateMs, TimeUnit.MILLISECONDS);
        return this;
    }
    
    public void stop() {
        scheduler.shutdown();
    }
    
    public NetworkMonitor onUpdate(Consumer<NetworkStats> listener) {
        listeners.add(listener);
        return this;
    }
    
    public NetworkMonitor setMaxHistory(int size) {
        this.maxHistory = size;
        return this;
    }
    
    // ==================== SAMPLING ====================
    
    private void sample() {
        try {
            NetworkStats stats = collectStats();
            
            synchronized (history) {
                history.add(stats);
                while (history.size() > maxHistory) {
                    history.remove(0);
                }
            }
            
            for (var listener : listeners) {
                listener.accept(stats);
            }
        } catch (Exception e) {
            // Ignore
        }
    }
    
    private NetworkStats collectStats() {
        Map<String, ChannelStats> channelStats = new HashMap<>();
        
        long totalSent = 0, totalRecv = 0, totalBSent = 0, totalBRecv = 0;
        double totalMsgRate = 0, totalByteRate = 0;
        int active = 0;
        long totalErrors = 0;
        
        for (var entry : channels.entrySet()) {
            ChannelStats cs = entry.getValue().computeStats();
            channelStats.put(entry.getKey(), cs);
            
            totalSent += cs.messagesSent();
            totalRecv += cs.messagesReceived();
            totalBSent += cs.bytesSent();
            totalBRecv += cs.bytesReceived();
            totalMsgRate += cs.messagesPerSecond();
            totalByteRate += cs.bytesPerSecond();
            totalErrors += cs.errorCount();
            
            if (cs.isActive()) active++;
        }
        
        return new NetworkStats(
            System.currentTimeMillis(),
            channelStats,
            totalSent, totalRecv, totalBSent, totalBRecv,
            totalMsgRate, totalByteRate,
            active, totalErrors
        );
    }
    
    // ==================== GETTERS ====================
    
    public NetworkStats getLatest() {
        synchronized (history) {
            return history.isEmpty() ? null : history.get(history.size() - 1);
        }
    }
    
    public List<NetworkStats> getHistory() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }
    
    public List<NetworkStats> getHistory(int lastN) {
        synchronized (history) {
            int start = Math.max(0, history.size() - lastN);
            return new ArrayList<>(history.subList(start, history.size()));
        }
    }
    
    public Channel getChannel(String name) {
        return channels.get(name);
    }
    
    public void reset() {
        for (var ch : channels.values()) {
            ch.reset();
        }
    }
}



