package com.onetouch.monitor;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * High-precision latency tracker with percentile calculation and jitter analysis.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var tracker = new LatencyTracker("command-response");
 * 
 * // Method 1: Manual timing
 * long start = System.nanoTime();
 * // ... do work ...
 * tracker.recordNanos(System.nanoTime() - start);
 * 
 * // Method 2: Auto timing
 * try (var timing = tracker.startTiming()) {
 *     // ... do work ...
 * }  // automatically recorded on close
 * 
 * // Get stats
 * var stats = tracker.getStats();
 * System.out.println("P99: " + stats.p99Ms() + " ms");
 * }</pre>
 */
public class LatencyTracker {
    
    private final String name;
    private final int maxSamples;
    private final List<Long> samples = new CopyOnWriteArrayList<>();  // nanos
    private final AtomicLong totalSamples = new AtomicLong();
    private final AtomicLong minNanos = new AtomicLong(Long.MAX_VALUE);
    private final AtomicLong maxNanos = new AtomicLong(0);
    private final AtomicLong sumNanos = new AtomicLong();
    
    // Timing history for trend analysis
    private final List<LatencySnapshot> snapshots = new ArrayList<>();
    private int maxSnapshots = 60;  // 1 minute at 1 second intervals
    
    // ==================== RECORDS ====================
    
    public record LatencyStats(
        String name,
        long sampleCount,
        double minMs,
        double maxMs,
        double avgMs,
        double stdDevMs,
        double p50Ms,
        double p75Ms,
        double p90Ms,
        double p95Ms,
        double p99Ms,
        double p999Ms,
        double jitterMs,       // std dev of consecutive differences
        double avgJitterMs     // mean of consecutive differences
    ) {
        public double minUs() { return minMs * 1000; }
        public double maxUs() { return maxMs * 1000; }
        public double avgUs() { return avgMs * 1000; }
        public double p99Us() { return p99Ms * 1000; }
    }
    
    public record LatencySnapshot(long timestamp, double avgMs, double p99Ms, long count) {}
    
    // ==================== TIMING CONTEXT ====================
    
    public class Timing implements AutoCloseable {
        private final long startNanos;
        
        private Timing() {
            this.startNanos = System.nanoTime();
        }
        
        @Override
        public void close() {
            recordNanos(System.nanoTime() - startNanos);
        }
    }
    
    // ==================== CONSTRUCTOR ====================
    
    public LatencyTracker(String name) {
        this(name, 10000);
    }
    
    public LatencyTracker(String name, int maxSamples) {
        this.name = name;
        this.maxSamples = maxSamples;
    }
    
    // ==================== RECORDING ====================
    
    public void recordNanos(long nanos) {
        totalSamples.incrementAndGet();
        sumNanos.addAndGet(nanos);
        
        // Update min/max atomically
        long currentMin = minNanos.get();
        while (nanos < currentMin) {
            if (minNanos.compareAndSet(currentMin, nanos)) break;
            currentMin = minNanos.get();
        }
        long currentMax = maxNanos.get();
        while (nanos > currentMax) {
            if (maxNanos.compareAndSet(currentMax, nanos)) break;
            currentMax = maxNanos.get();
        }
        
        // Add to samples (bounded)
        if (samples.size() >= maxSamples) {
            samples.remove(0);
        }
        samples.add(nanos);
    }
    
    public void recordMicros(long micros) {
        recordNanos(micros * 1000);
    }
    
    public void recordMs(double ms) {
        recordNanos((long) (ms * 1_000_000));
    }
    
    public Timing startTiming() {
        return new Timing();
    }
    
    // ==================== STATS ====================
    
    public LatencyStats getStats() {
        if (samples.isEmpty()) {
            return new LatencyStats(name, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0);
        }
        
        List<Long> sorted = new ArrayList<>(samples);
        Collections.sort(sorted);
        
        long count = totalSamples.get();
        double min = minNanos.get() / 1_000_000.0;
        double max = maxNanos.get() / 1_000_000.0;
        double avg = sumNanos.get() / (double) count / 1_000_000.0;
        
        // Percentiles
        double p50 = percentile(sorted, 50) / 1_000_000.0;
        double p75 = percentile(sorted, 75) / 1_000_000.0;
        double p90 = percentile(sorted, 90) / 1_000_000.0;
        double p95 = percentile(sorted, 95) / 1_000_000.0;
        double p99 = percentile(sorted, 99) / 1_000_000.0;
        double p999 = percentile(sorted, 99.9) / 1_000_000.0;
        
        // Standard deviation
        double variance = 0;
        for (long s : sorted) {
            double ms = s / 1_000_000.0;
            variance += (ms - avg) * (ms - avg);
        }
        double stdDev = Math.sqrt(variance / sorted.size());
        
        // Jitter (variation between consecutive samples)
        double jitter = 0;
        double avgJitter = 0;
        if (sorted.size() > 1) {
            double sumJitter = 0;
            double sumSqJitter = 0;
            for (int i = 1; i < sorted.size(); i++) {
                double diff = Math.abs(sorted.get(i) - sorted.get(i - 1)) / 1_000_000.0;
                sumJitter += diff;
                sumSqJitter += diff * diff;
            }
            int n = sorted.size() - 1;
            avgJitter = sumJitter / n;
            jitter = Math.sqrt(sumSqJitter / n - avgJitter * avgJitter);
        }
        
        return new LatencyStats(name, count, min, max, avg, stdDev, p50, p75, p90, p95, p99, p999, jitter, avgJitter);
    }
    
    private double percentile(List<Long> sorted, double percentile) {
        if (sorted.isEmpty()) return 0;
        int idx = (int) Math.ceil(percentile / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, idx));
    }
    
    // ==================== SNAPSHOTS ====================
    
    public void takeSnapshot() {
        LatencyStats stats = getStats();
        synchronized (snapshots) {
            snapshots.add(new LatencySnapshot(
                System.currentTimeMillis(),
                stats.avgMs(),
                stats.p99Ms(),
                stats.sampleCount()
            ));
            while (snapshots.size() > maxSnapshots) {
                snapshots.remove(0);
            }
        }
    }
    
    public List<LatencySnapshot> getSnapshots() {
        synchronized (snapshots) {
            return new ArrayList<>(snapshots);
        }
    }
    
    public LatencyTracker setMaxSnapshots(int max) {
        this.maxSnapshots = max;
        return this;
    }
    
    // ==================== UTILITIES ====================
    
    public void reset() {
        samples.clear();
        totalSamples.set(0);
        minNanos.set(Long.MAX_VALUE);
        maxNanos.set(0);
        sumNanos.set(0);
        synchronized (snapshots) {
            snapshots.clear();
        }
    }
    
    public String getName() {
        return name;
    }
    
    public long getSampleCount() {
        return totalSamples.get();
    }
    
    @Override
    public String toString() {
        LatencyStats s = getStats();
        return String.format("%s: avg=%.2fms p50=%.2fms p99=%.2fms (n=%d)",
            name, s.avgMs(), s.p50Ms(), s.p99Ms(), s.sampleCount());
    }
}



