package com.onetouch.api;

import java.util.List;
import java.util.Map;

/**
 * Built-in telemetry types for common robot data.
 * 
 * Use these for standard telemetry, or create custom types
 * by implementing the Telemetry interface.
 */
public final class Telemetries {
    
    private Telemetries() {} // Utility class
    
    // ==================== POSITION ====================
    
    /**
     * Basic position telemetry.
     */
    public record Position(
        float x, 
        float y, 
        float heading,
        long timestamp
    ) implements Telemetry {
        
        public Position(float x, float y, float heading) {
            this(x, y, heading, System.currentTimeMillis());
        }
    }
    
    /**
     * Full pose with velocity.
     */
    public record Pose(
        float x,
        float y,
        float heading,
        float velocityX,
        float velocityY,
        float angularVelocity,
        long timestamp
    ) implements Telemetry {
        
        public Pose(float x, float y, float heading, float vx, float vy, float omega) {
            this(x, y, heading, vx, vy, omega, System.currentTimeMillis());
        }
    }
    
    // ==================== MOTORS ====================
    
    /**
     * Motor state telemetry.
     */
    public record Motors(
        float leftPower,
        float rightPower,
        float leftVelocity,
        float rightVelocity,
        long timestamp
    ) implements Telemetry {
        
        public Motors(float leftPower, float rightPower) {
            this(leftPower, rightPower, 0, 0, System.currentTimeMillis());
        }
    }
    
    // ==================== SENSORS ====================
    
    /**
     * Battery status.
     */
    public record Battery(
        float voltage,
        float percentage,
        float current,
        boolean charging,
        long timestamp
    ) implements Telemetry {
        
        public Battery(float voltage, float percentage) {
            this(voltage, percentage, 0, false, System.currentTimeMillis());
        }
        
        public boolean isLow() {
            return percentage < 20;
        }
        
        public boolean isCritical() {
            return percentage < 10;
        }
    }
    
    /**
     * IMU (Inertial Measurement Unit) data.
     */
    public record IMU(
        float roll,
        float pitch, 
        float yaw,
        float accelX,
        float accelY,
        float accelZ,
        float gyroX,
        float gyroY,
        float gyroZ,
        long timestamp
    ) implements Telemetry {}
    
    /**
     * Distance sensor reading.
     */
    public record Distance(
        String sensorId,
        float distanceMeters,
        boolean objectDetected,
        long timestamp
    ) implements Telemetry {
        
        public Distance(String sensorId, float distance) {
            this(sensorId, distance, distance < 0.5f, System.currentTimeMillis());
        }
    }
    
    /**
     * Multiple distance sensors.
     */
    public record DistanceArray(
        Map<String, Float> sensors,
        long timestamp
    ) implements Telemetry {
        
        public float get(String sensorId) {
            return sensors.getOrDefault(sensorId, Float.MAX_VALUE);
        }
        
        public boolean anyObstacle(float threshold) {
            return sensors.values().stream().anyMatch(d -> d < threshold);
        }
    }
    
    // ==================== SYSTEM ====================
    
    /**
     * Robot system status.
     */
    public record SystemStatus(
        String state,
        String safetyState,
        boolean connected,
        int errorCount,
        long uptimeMs,
        long timestamp
    ) implements Telemetry {
        
        public boolean isOperational() {
            return "READY".equals(state) || "RUNNING".equals(state);
        }
        
        public boolean isSafe() {
            return "NORMAL".equals(safetyState);
        }
    }
    
    /**
     * Full robot state (combines common telemetry).
     */
    public record RobotState(
        // Position
        float x,
        float y,
        float heading,
        
        // Motors
        float leftPower,
        float rightPower,
        
        // Status
        String state,
        String safetyState,
        
        // Battery
        float batteryPercent,
        
        // Timestamp
        long timestamp
    ) implements Telemetry {
        
        public RobotState(float x, float y, float heading, 
                         float leftPower, float rightPower,
                         String state, String safetyState,
                         float batteryPercent) {
            this(x, y, heading, leftPower, rightPower, 
                 state, safetyState, batteryPercent, 
                 System.currentTimeMillis());
        }
        
        /** Create minimal robot state */
        public static RobotState of(float x, float y, float heading) {
            return new RobotState(x, y, heading, 0, 0, "READY", "NORMAL", 100);
        }
    }
    
    // ==================== VISION ====================
    
    /**
     * Object detection result.
     */
    public record Detection(
        String label,
        float confidence,
        float x,
        float y,
        float width,
        float height
    ) {}
    
    /**
     * Vision processing result.
     */
    public record VisionResult(
        List<Detection> detections,
        String modelName,
        float inferenceTimeMs,
        int frameNumber,
        long timestamp
    ) implements Telemetry {}
    
    // ==================== DIAGNOSTICS ====================
    
    /**
     * Diagnostic information.
     */
    public record Diagnostics(
        Map<String, String> values,
        List<String> warnings,
        List<String> errors,
        long timestamp
    ) implements Telemetry {
        
        public boolean hasErrors() {
            return errors != null && !errors.isEmpty();
        }
        
        public boolean hasWarnings() {
            return warnings != null && !warnings.isEmpty();
        }
    }
}

