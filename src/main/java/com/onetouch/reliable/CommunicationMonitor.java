package com.onetouch.reliable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Monitors health of all communication channels in the robot system.
 * Detects failures and triggers appropriate responses.
 * 
 * Key features:
 * - Heartbeat monitoring for each channel
 * - Message rate tracking
 * - Latency monitoring
 * - Automatic failure detection
 * - Callback system for state changes
 */
public class CommunicationMonitor implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(CommunicationMonitor.class);
    
    private final Map<String, ChannelHealth> channels = new ConcurrentHashMap<>();
    private final List<HealthListener> listeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler;
    private final long checkIntervalMs;
    
    private volatile boolean running = false;
    private ScheduledFuture<?> monitorTask;
    
    /**
     * Health state of a communication channel.
     */
    public enum HealthState {
        HEALTHY,        // All metrics within bounds
        DEGRADED,       // Some metrics outside bounds but functional
        UNHEALTHY,      // Channel not responding or severely degraded
        DISCONNECTED    // No communication for extended period
    }
    
    /**
     * Listener for health state changes.
     */
    public interface HealthListener {
        void onHealthChanged(String channelId, HealthState oldState, HealthState newState, ChannelHealth health);
    }
    
    /**
     * Configuration for a monitored channel.
     */
    public record ChannelConfig(
        String channelId,
        long heartbeatTimeoutMs,     // Max time between messages before UNHEALTHY
        long disconnectTimeoutMs,    // Max time before DISCONNECTED
        double minMessageRate,       // Minimum messages/sec (0 to disable)
        double maxLatencyMs,         // Maximum acceptable latency
        boolean critical             // If true, triggers emergency stop on DISCONNECTED
    ) {
        public static ChannelConfig forCommands(String id) {
            return new ChannelConfig(id, 100, 500, 10.0, 50.0, true);
        }
        
        public static ChannelConfig forTelemetry(String id) {
            return new ChannelConfig(id, 500, 2000, 1.0, 200.0, false);
        }
        
        public static ChannelConfig forCamera(String id) {
            return new ChannelConfig(id, 200, 1000, 5.0, 100.0, false);
        }
        
        public static ChannelConfig forAI(String id) {
            return new ChannelConfig(id, 1000, 5000, 0.5, 500.0, false);
        }
    }
    
    /**
     * Health metrics for a channel.
     */
    public static class ChannelHealth {
        private final String channelId;
        private final ChannelConfig config;
        
        private volatile HealthState state = HealthState.HEALTHY;
        private final AtomicLong lastMessageTime = new AtomicLong(System.currentTimeMillis());
        private final AtomicLong messageCount = new AtomicLong(0);
        private final AtomicLong errorCount = new AtomicLong(0);
        
        // Rolling window for rate calculation
        private final long[] messageTimestamps = new long[100];
        private final AtomicInteger timestampIndex = new AtomicInteger(0);
        
        // Latency tracking
        private final AtomicLong totalLatencyNanos = new AtomicLong(0);
        private final AtomicLong latencySampleCount = new AtomicLong(0);
        private volatile double currentLatencyMs = 0;
        
        // Consecutive failure tracking
        private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
        private final AtomicInteger consecutiveSuccesses = new AtomicInteger(0);
        
        ChannelHealth(String channelId, ChannelConfig config) {
            this.channelId = channelId;
            this.config = config;
            Arrays.fill(messageTimestamps, 0);
        }
        
        /**
         * Record a successful message.
         */
        public void recordMessage() {
            long now = System.currentTimeMillis();
            lastMessageTime.set(now);
            messageCount.incrementAndGet();
            consecutiveSuccesses.incrementAndGet();
            consecutiveFailures.set(0);
            
            // Update rolling window
            int idx = timestampIndex.getAndUpdate(i -> (i + 1) % messageTimestamps.length);
            messageTimestamps[idx] = now;
        }
        
        /**
         * Record a message with latency measurement.
         */
        public void recordMessageWithLatency(long latencyNanos) {
            recordMessage();
            totalLatencyNanos.addAndGet(latencyNanos);
            long samples = latencySampleCount.incrementAndGet();
            currentLatencyMs = (totalLatencyNanos.get() / samples) / 1_000_000.0;
        }
        
        /**
         * Record an error (timeout, parse failure, etc.)
         */
        public void recordError() {
            errorCount.incrementAndGet();
            consecutiveFailures.incrementAndGet();
            consecutiveSuccesses.set(0);
        }
        
        /**
         * Calculate current message rate (messages/second).
         */
        public double getMessageRate() {
            long now = System.currentTimeMillis();
            long windowStart = now - 1000; // 1 second window
            
            int count = 0;
            for (long ts : messageTimestamps) {
                if (ts > windowStart) count++;
            }
            return count;
        }
        
        /**
         * Get time since last message in milliseconds.
         */
        public long getTimeSinceLastMessage() {
            return System.currentTimeMillis() - lastMessageTime.get();
        }
        
        // Getters
        public String getChannelId() { return channelId; }
        public ChannelConfig getConfig() { return config; }
        public HealthState getState() { return state; }
        public long getMessageCount() { return messageCount.get(); }
        public long getErrorCount() { return errorCount.get(); }
        public double getCurrentLatencyMs() { return currentLatencyMs; }
        public int getConsecutiveFailures() { return consecutiveFailures.get(); }
        public int getConsecutiveSuccesses() { return consecutiveSuccesses.get(); }
        
        void setState(HealthState state) { this.state = state; }
    }
    
    public CommunicationMonitor() {
        this(50); // 50ms check interval by default
    }
    
    public CommunicationMonitor(long checkIntervalMs) {
        this.checkIntervalMs = checkIntervalMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "comm-monitor");
            t.setDaemon(true);
            return t;
        });
    }
    
    /**
     * Register a channel to monitor.
     */
    public ChannelHealth registerChannel(ChannelConfig config) {
        ChannelHealth health = new ChannelHealth(config.channelId(), config);
        channels.put(config.channelId(), health);
        log.info("Registered channel for monitoring: {} (critical: {})", 
            config.channelId(), config.critical());
        return health;
    }
    
    /**
     * Get health for a channel.
     */
    public ChannelHealth getHealth(String channelId) {
        return channels.get(channelId);
    }
    
    /**
     * Get all channel health states.
     */
    public Map<String, ChannelHealth> getAllHealth() {
        return Collections.unmodifiableMap(channels);
    }
    
    /**
     * Check if all critical channels are healthy.
     */
    public boolean allCriticalHealthy() {
        return channels.values().stream()
            .filter(h -> h.config.critical())
            .allMatch(h -> h.state == HealthState.HEALTHY || h.state == HealthState.DEGRADED);
    }
    
    /**
     * Check if any channel is disconnected.
     */
    public boolean anyDisconnected() {
        return channels.values().stream()
            .anyMatch(h -> h.state == HealthState.DISCONNECTED);
    }
    
    /**
     * Check if any critical channel is disconnected.
     */
    public boolean anyCriticalDisconnected() {
        return channels.values().stream()
            .filter(h -> h.config.critical())
            .anyMatch(h -> h.state == HealthState.DISCONNECTED);
    }
    
    /**
     * Get overall system health.
     */
    public HealthState getSystemHealth() {
        if (anyCriticalDisconnected()) return HealthState.DISCONNECTED;
        if (channels.values().stream().anyMatch(h -> h.state == HealthState.UNHEALTHY)) {
            return HealthState.UNHEALTHY;
        }
        if (channels.values().stream().anyMatch(h -> h.state == HealthState.DEGRADED)) {
            return HealthState.DEGRADED;
        }
        return HealthState.HEALTHY;
    }
    
    /**
     * Add a health state change listener.
     */
    public void addListener(HealthListener listener) {
        listeners.add(listener);
    }
    
    /**
     * Start the monitoring loop.
     */
    public void start() {
        if (running) return;
        running = true;
        
        monitorTask = scheduler.scheduleAtFixedRate(
            this::checkAllChannels,
            checkIntervalMs,
            checkIntervalMs,
            TimeUnit.MILLISECONDS
        );
        
        log.info("Communication monitor started (interval: {}ms)", checkIntervalMs);
    }
    
    /**
     * Stop the monitoring loop.
     */
    public void stop() {
        running = false;
        if (monitorTask != null) {
            monitorTask.cancel(false);
        }
        log.info("Communication monitor stopped");
    }
    
    private void checkAllChannels() {
        for (ChannelHealth health : channels.values()) {
            HealthState oldState = health.state;
            HealthState newState = evaluateHealth(health);
            
            if (newState != oldState) {
                health.setState(newState);
                notifyListeners(health.channelId, oldState, newState, health);
            }
        }
    }
    
    private HealthState evaluateHealth(ChannelHealth health) {
        ChannelConfig config = health.config;
        long timeSinceMessage = health.getTimeSinceLastMessage();
        double messageRate = health.getMessageRate();
        double latency = health.currentLatencyMs;
        
        // Check for disconnection (highest priority)
        if (timeSinceMessage > config.disconnectTimeoutMs()) {
            return HealthState.DISCONNECTED;
        }
        
        // Check for unhealthy state
        if (timeSinceMessage > config.heartbeatTimeoutMs()) {
            return HealthState.UNHEALTHY;
        }
        
        // Check for degraded state
        boolean rateDegraded = config.minMessageRate() > 0 && messageRate < config.minMessageRate();
        boolean latencyDegraded = config.maxLatencyMs() > 0 && latency > config.maxLatencyMs();
        boolean errorsDegraded = health.consecutiveFailures.get() > 3;
        
        if (rateDegraded || latencyDegraded || errorsDegraded) {
            return HealthState.DEGRADED;
        }
        
        return HealthState.HEALTHY;
    }
    
    private void notifyListeners(String channelId, HealthState oldState, HealthState newState, ChannelHealth health) {
        String severity = switch (newState) {
            case HEALTHY -> "INFO";
            case DEGRADED -> "WARN";
            case UNHEALTHY -> "ERROR";
            case DISCONNECTED -> "CRITICAL";
        };
        
        log.atLevel(newState == HealthState.HEALTHY ? org.slf4j.event.Level.INFO : 
                   newState == HealthState.DEGRADED ? org.slf4j.event.Level.WARN : org.slf4j.event.Level.ERROR)
            .log("Channel {} health: {} -> {} (rate: {:.1f}/s, latency: {:.1f}ms, since: {}ms)",
                channelId, oldState, newState, 
                health.getMessageRate(), health.currentLatencyMs, health.getTimeSinceLastMessage());
        
        for (HealthListener listener : listeners) {
            try {
                listener.onHealthChanged(channelId, oldState, newState, health);
            } catch (Exception e) {
                log.error("Error in health listener", e);
            }
        }
    }
    
    @Override
    public void close() {
        stop();
        scheduler.shutdown();
        try {
            scheduler.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * Get a summary string of all channel health.
     */
    public String getSummary() {
        StringBuilder sb = new StringBuilder();
        sb.append("=== Communication Health ===\n");
        sb.append(String.format("System: %s\n", getSystemHealth()));
        
        for (ChannelHealth h : channels.values()) {
            sb.append(String.format("  %s: %s (rate: %.1f/s, latency: %.1fms)%s\n",
                h.channelId, h.state, h.getMessageRate(), h.currentLatencyMs,
                h.config.critical() ? " [CRITICAL]" : ""));
        }
        
        return sb.toString();
    }
}

