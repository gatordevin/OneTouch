package com.onetouch.sim;

/**
 * Represents the complete state of a simulated robot.
 * Published over OneTouch at high frequency for telemetry.
 */
public record RobotState(
    // Position and orientation
    float x,
    float y,
    float z,
    float yaw,      // Rotation around Y axis (heading)
    float pitch,
    float roll,
    
    // Velocity
    float velocityX,
    float velocityY,
    float velocityZ,
    float angularVelocity,
    
    // Motor states
    float leftMotorRpm,
    float rightMotorRpm,
    float leftMotorPower,
    float rightMotorPower,
    
    // Performance metrics
    long timestampNanos,
    double physicsStepMs,
    double renderFps,
    int messagesSentPerSecond,
    int messagesReceivedPerSecond,
    double avgLatencyMicros
) {
    public static RobotState initial() {
        return new RobotState(
            0, 0.5f, 0,  // Position (slightly elevated)
            0, 0, 0,     // Orientation
            0, 0, 0, 0,  // Velocity
            0, 0, 0, 0,  // Motors
            System.nanoTime(), 0, 0, 0, 0, 0
        );
    }
}



