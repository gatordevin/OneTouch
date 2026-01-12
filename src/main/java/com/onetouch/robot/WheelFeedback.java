package com.onetouch.robot;

import com.onetouch.api.Telemetry;

/**
 * Java convenience types for wheel feedback.
 * 
 * <p>For wire communication, use the Protobuf types:
 * <ul>
 *   <li>{@link com.onetouch.proto.WheelFeedback} - Individual wheel feedback</li>
 *   <li>{@link com.onetouch.proto.DriveTelemetry} - Full robot telemetry</li>
 * </ul>
 * 
 * <p>Per SPECIFICATION.md Section 4.2, all wire communication uses Protocol Buffers.
 * These Java records provide a convenient API for in-memory processing.
 * 
 * @see com.onetouch.proto.WheelFeedback
 * @see com.onetouch.proto.DriveTelemetry
 */
public final class WheelFeedback {
    
    private WheelFeedback() {}
    
    /**
     * Current state of a single wheel from ODrive.
     * 
     * <p>Corresponds to {@link com.onetouch.proto.WheelFeedback} on the wire.
     */
    public record WheelState(
        String wheelId,
        float actualRps,        // Actual rotations per second
        float commandedRps,     // Last commanded RPS
        float current,          // Motor current (amps)
        float temperature,      // Motor/controller temperature (celsius)
        int errorCode,          // ODrive error code (0 = OK)
        long timestamp
    ) implements Telemetry {
        
        /**
         * Create from protobuf message.
         */
        public static WheelState fromProto(com.onetouch.proto.WheelFeedback proto) {
            return new WheelState(
                proto.getWheelId(),
                proto.getActualRps(),
                0,  // commanded not in proto feedback
                proto.getCurrent(),
                proto.getTemperature(),
                proto.getErrorCode(),
                proto.getTimestamp()
            );
        }
        
        public boolean hasError() {
            return errorCode != 0;
        }
        
        public float rpsError() {
            return commandedRps - actualRps;
        }
    }
    
    /**
     * Combined state of all wheels.
     * 
     * <p>Aggregates feedback from both wheels into a single structure.
     */
    public record DriveState(
        WheelState leftWheel,
        WheelState rightWheel,
        boolean enabled,
        long timestamp
    ) implements Telemetry {
        
        /**
         * Create from two wheel feedbacks.
         */
        public static DriveState from(WheelState left, WheelState right, boolean enabled) {
            return new DriveState(left, right, enabled, System.currentTimeMillis());
        }
        
        public boolean hasAnyError() {
            return (leftWheel != null && leftWheel.hasError()) 
                || (rightWheel != null && rightWheel.hasError());
        }
        
        public float totalCurrent() {
            float sum = 0;
            if (leftWheel != null) sum += leftWheel.current();
            if (rightWheel != null) sum += rightWheel.current();
            return sum;
        }
    }
    
    /**
     * Computed odometry from wheel encoders.
     * 
     * <p>This is dead-reckoning based on wheel rotations.
     * For better accuracy, fuse with SLAM or IMU via {@link com.onetouch.robot.sensors.SensorHub}.
     */
    public record Odometry(
        float x,                // Position X (meters)
        float y,                // Position Y (meters)
        float theta,            // Heading (radians)
        float linearVelocity,   // Forward velocity (m/s)
        float angularVelocity,  // Rotation rate (rad/s)
        long timestamp
    ) implements Telemetry {
        
        public float headingDegrees() {
            return (float) Math.toDegrees(theta);
        }
    }
}
