package com.onetouch.robot;

import com.onetouch.api.Command;

/**
 * Java convenience types for wheel commands.
 * 
 * <p>For wire communication, use the Protobuf types in {@link com.onetouch.proto.WheelCommand}
 * per SPECIFICATION.md Section 4.2.
 * 
 * <p>These Java records provide a convenient API while the protobuf types handle serialization.
 * 
 * @see com.onetouch.proto.WheelCommand
 */
public final class WheelCommand {
    
    private WheelCommand() {}
    
    /**
     * Velocity command (high-level, converted to wheel RPS by DriveRobot).
     * 
     * <p>This is the main API for controlling robot motion. The kinematic
     * conversion to wheel speeds happens internally via {@link DriveConfig#velocityToWheelRps}.
     */
    public record SetVelocity(
        float linearVelocity,   // m/s forward
        float angularVelocity,  // rad/s counterclockwise
        long timestamp
    ) implements Command {
        
        public SetVelocity(float linear, float angular) {
            this(linear, angular, System.currentTimeMillis());
        }
        
        @Override
        public String type() { return "VELOCITY"; }
        
        public static SetVelocity stop() {
            return new SetVelocity(0, 0);
        }
    }
    
    /**
     * Direct wheel speeds command.
     * 
     * <p>Lower-level than {@link SetVelocity} - bypasses kinematic conversion.
     * Corresponds directly to {@link com.onetouch.proto.DriveCommand} on the wire.
     */
    public record SetWheelSpeeds(
        float leftRps,          // Left wheel RPS
        float rightRps,         // Right wheel RPS
        long timestamp
    ) implements Command {
        
        public SetWheelSpeeds(float leftRps, float rightRps) {
            this(leftRps, rightRps, System.currentTimeMillis());
        }
        
        @Override
        public String type() { return "WHEEL_SPEEDS"; }
        
        /**
         * Convert to protobuf for wire transmission.
         */
        public com.onetouch.proto.DriveCommand toProto(String commandId) {
            return com.onetouch.proto.DriveCommand.newBuilder()
                .setCommandId(commandId)
                .setLeftRps(leftRps)
                .setRightRps(rightRps)
                .setTimestamp(timestamp)
                .build();
        }
    }
    
    /**
     * Stop all wheels immediately.
     */
    public record Stop(long timestamp) implements Command {
        
        public Stop() {
            this(System.currentTimeMillis());
        }
        
        @Override
        public String type() { return "STOP"; }
    }
    
    /**
     * Emergency stop - cut power to motors.
     */
    public record EmergencyStop(String reason, long timestamp) implements Command {
        
        public EmergencyStop(String reason) {
            this(reason, System.currentTimeMillis());
        }
        
        @Override
        public String type() { return "ESTOP"; }
    }
    
    /**
     * Enable/disable motors.
     */
    public record SetEnabled(boolean enabled, long timestamp) implements Command {
        
        public SetEnabled(boolean enabled) {
            this(enabled, System.currentTimeMillis());
        }
        
        @Override
        public String type() { return "ENABLE"; }
    }
}
