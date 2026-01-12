package com.onetouch.test;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Fault injection system for testing robustness of robot systems.
 * 
 * Simulates various real-world failure scenarios:
 * - Camera failures (blackout, noise, frame drops)
 * - Wheel failures (stuck, reduced power, encoder drift)
 * - Network issues (latency, packet loss, disconnection)
 * - Sensor failures (IMU drift, GPS loss)
 */
public class FaultInjector {
    
    private static final Logger log = LoggerFactory.getLogger(FaultInjector.class);
    
    private final Map<String, Fault> activeFaults = new ConcurrentHashMap<>();
    private final List<FaultListener> listeners = new CopyOnWriteArrayList<>();
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    private final Random random = new Random();
    
    // ==================== FAULT DEFINITIONS ====================
    
    public enum FaultType {
        // Camera faults
        CAMERA_BLACKOUT,        // No frames at all
        CAMERA_NOISE,           // Corrupted/noisy frames
        CAMERA_FRAME_DROP,      // Intermittent frame loss
        CAMERA_LATENCY,         // Delayed frames
        
        // Wheel/Motor faults
        WHEEL_STUCK,            // Motor doesn't respond
        WHEEL_REDUCED_POWER,    // Motor at partial capacity
        WHEEL_ENCODER_DRIFT,    // Encoder reads incorrect values
        WHEEL_REVERSED,         // Motor direction reversed
        
        // Network faults
        NETWORK_LATENCY,        // Added delay to all messages
        NETWORK_PACKET_LOSS,    // Random message drops
        NETWORK_DISCONNECT,     // Complete connection loss
        NETWORK_BANDWIDTH_LIMIT,// Reduced throughput
        
        // Sensor faults
        IMU_DRIFT,              // Gradual heading drift
        IMU_NOISE,              // Noisy readings
        GPS_LOSS,               // No GPS signal
        LIDAR_OBSTRUCTION,      // Partial LIDAR blockage
        
        // System faults
        CPU_OVERLOAD,           // Simulated high CPU usage
        MEMORY_PRESSURE,        // Simulated low memory
        POWER_BROWNOUT          // Voltage drop
    }
    
    public record Fault(
        FaultType type,
        String target,          // e.g., "wheel_fl", "camera_front"
        double severity,        // 0.0 to 1.0
        long startTimeMs,
        long durationMs,        // -1 for permanent
        Map<String, Object> params
    ) {
        public boolean isActive() {
            if (durationMs < 0) return true;
            return System.currentTimeMillis() < startTimeMs + durationMs;
        }
        
        public long remainingMs() {
            if (durationMs < 0) return Long.MAX_VALUE;
            return Math.max(0, (startTimeMs + durationMs) - System.currentTimeMillis());
        }
    }
    
    public interface FaultListener {
        void onFaultInjected(Fault fault);
        void onFaultCleared(Fault fault);
    }
    
    // ==================== FAULT INJECTION API ====================
    
    /**
     * Injects a fault into the system.
     */
    public Fault inject(FaultType type, String target, double severity, long durationMs) {
        return inject(type, target, severity, durationMs, Map.of());
    }
    
    public Fault inject(FaultType type, String target, double severity, long durationMs, Map<String, Object> params) {
        String key = type.name() + ":" + target;
        
        Fault fault = new Fault(type, target, severity, System.currentTimeMillis(), durationMs, params);
        activeFaults.put(key, fault);
        
        log.warn("🔥 FAULT INJECTED: {} on {} (severity: {:.0%}, duration: {}ms)", 
            type, target, severity, durationMs < 0 ? "permanent" : durationMs);
        
        listeners.forEach(l -> l.onFaultInjected(fault));
        
        // Schedule automatic clearing
        if (durationMs > 0) {
            scheduler.schedule(() -> clear(type, target), durationMs, TimeUnit.MILLISECONDS);
        }
        
        return fault;
    }
    
    /**
     * Clears a specific fault.
     */
    public void clear(FaultType type, String target) {
        String key = type.name() + ":" + target;
        Fault removed = activeFaults.remove(key);
        if (removed != null) {
            log.info("✓ FAULT CLEARED: {} on {}", type, target);
            listeners.forEach(l -> l.onFaultCleared(removed));
        }
    }
    
    /**
     * Clears all faults.
     */
    public void clearAll() {
        List<Fault> cleared = new ArrayList<>(activeFaults.values());
        activeFaults.clear();
        log.info("✓ ALL FAULTS CLEARED ({} faults)", cleared.size());
        cleared.forEach(f -> listeners.forEach(l -> l.onFaultCleared(f)));
    }
    
    /**
     * Checks if a specific fault is active.
     */
    public boolean hasFault(FaultType type, String target) {
        String key = type.name() + ":" + target;
        Fault fault = activeFaults.get(key);
        return fault != null && fault.isActive();
    }
    
    /**
     * Gets the severity of an active fault (0 if not active).
     */
    public double getFaultSeverity(FaultType type, String target) {
        String key = type.name() + ":" + target;
        Fault fault = activeFaults.get(key);
        return (fault != null && fault.isActive()) ? fault.severity() : 0.0;
    }
    
    /**
     * Gets all active faults.
     */
    public List<Fault> getActiveFaults() {
        return activeFaults.values().stream()
            .filter(Fault::isActive)
            .toList();
    }
    
    public void addListener(FaultListener listener) {
        listeners.add(listener);
    }
    
    public void removeListener(FaultListener listener) {
        listeners.remove(listener);
    }
    
    // ==================== FAULT APPLICATION HELPERS ====================
    
    /**
     * Apply latency fault - returns delay in milliseconds to add.
     */
    public long applyLatency(String target) {
        double severity = getFaultSeverity(FaultType.NETWORK_LATENCY, target);
        if (severity <= 0) return 0;
        
        // Severity 1.0 = up to 500ms delay
        return (long)(random.nextDouble() * severity * 500);
    }
    
    /**
     * Apply packet loss fault - returns true if message should be dropped.
     */
    public boolean shouldDropPacket(String target) {
        double severity = getFaultSeverity(FaultType.NETWORK_PACKET_LOSS, target);
        return random.nextDouble() < severity;
    }
    
    /**
     * Apply camera frame drop - returns true if frame should be skipped.
     */
    public boolean shouldDropFrame(String cameraId) {
        if (hasFault(FaultType.CAMERA_BLACKOUT, cameraId)) {
            return true;
        }
        double severity = getFaultSeverity(FaultType.CAMERA_FRAME_DROP, cameraId);
        return random.nextDouble() < severity;
    }
    
    /**
     * Apply wheel power reduction - returns multiplier (0.0 to 1.0).
     */
    public double getWheelPowerMultiplier(String wheelId) {
        if (hasFault(FaultType.WHEEL_STUCK, wheelId)) {
            return 0.0;
        }
        double severity = getFaultSeverity(FaultType.WHEEL_REDUCED_POWER, wheelId);
        return 1.0 - severity;
    }
    
    /**
     * Apply encoder drift - returns offset to add to encoder reading.
     */
    public double getEncoderDrift(String wheelId, double currentReading) {
        double severity = getFaultSeverity(FaultType.WHEEL_ENCODER_DRIFT, wheelId);
        if (severity <= 0) return 0;
        
        // Drift proportional to current reading and severity
        return currentReading * severity * 0.1 * (random.nextDouble() - 0.5);
    }
    
    /**
     * Apply IMU drift - returns heading offset in degrees.
     */
    public double getIMUDrift() {
        double severity = getFaultSeverity(FaultType.IMU_DRIFT, "imu");
        if (severity <= 0) return 0;
        
        // Accumulating drift over time
        Fault fault = activeFaults.get(FaultType.IMU_DRIFT.name() + ":imu");
        if (fault == null) return 0;
        
        long elapsed = System.currentTimeMillis() - fault.startTimeMs();
        // 1 degree per second at full severity
        return severity * (elapsed / 1000.0);
    }
    
    // ==================== PREDEFINED SCENARIOS ====================
    
    /**
     * Scenario: Camera goes black suddenly
     */
    public void scenarioCameraFailure(String cameraId, long durationMs) {
        inject(FaultType.CAMERA_BLACKOUT, cameraId, 1.0, durationMs);
    }
    
    /**
     * Scenario: Single wheel motor failure
     */
    public void scenarioWheelFailure(String wheelId, long durationMs) {
        inject(FaultType.WHEEL_STUCK, wheelId, 1.0, durationMs);
    }
    
    /**
     * Scenario: Network becomes unstable
     */
    public void scenarioNetworkUnstable(long durationMs) {
        inject(FaultType.NETWORK_LATENCY, "all", 0.5, durationMs);
        inject(FaultType.NETWORK_PACKET_LOSS, "all", 0.2, durationMs);
    }
    
    /**
     * Scenario: AI server becomes unresponsive
     */
    public void scenarioAIServerDown(long durationMs) {
        inject(FaultType.NETWORK_DISCONNECT, "ai_server", 1.0, durationMs);
    }
    
    /**
     * Scenario: Gradual sensor degradation
     */
    public void scenarioSensorDegradation(long durationMs) {
        inject(FaultType.IMU_DRIFT, "imu", 0.3, durationMs);
        inject(FaultType.WHEEL_ENCODER_DRIFT, "all", 0.2, durationMs);
        inject(FaultType.CAMERA_NOISE, "camera_front", 0.4, durationMs);
    }
    
    /**
     * Scenario: Random intermittent faults
     */
    public void scenarioChaosMonkey(long durationMs, double intensity) {
        FaultType[] types = FaultType.values();
        String[] targets = {"wheel_fl", "wheel_fr", "wheel_rl", "wheel_rr", "camera_front", "network", "imu"};
        
        int numFaults = (int)(intensity * 5) + 1;
        for (int i = 0; i < numFaults; i++) {
            FaultType type = types[random.nextInt(types.length)];
            String target = targets[random.nextInt(targets.length)];
            double severity = random.nextDouble() * intensity;
            long faultDuration = (long)(random.nextDouble() * durationMs * 0.3);
            long delay = (long)(random.nextDouble() * durationMs * 0.7);
            
            scheduler.schedule(() -> inject(type, target, severity, faultDuration), 
                delay, TimeUnit.MILLISECONDS);
        }
    }
    
    /**
     * Shutdown the fault injector.
     */
    public void shutdown() {
        clearAll();
        scheduler.shutdown();
    }
}

