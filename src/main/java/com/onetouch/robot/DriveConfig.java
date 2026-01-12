package com.onetouch.robot;

import java.time.Duration;

/**
 * Configuration for a two-wheel differential drive robot.
 * 
 * Hardware setup:
 *   Arduino 1 (left)  → ODrive → Left wheel
 *   Arduino 2 (right) → ODrive → Right wheel
 * 
 * The ODrive handles motor-level PID - we just send velocity setpoints (RPS).
 */
public record DriveConfig(
    // Robot identity
    String name,
    
    // Physical dimensions
    float trackWidth,        // Distance between left and right wheels (meters)
    float wheelRadius,       // Wheel radius (meters)
    float gearRatio,         // Motor to wheel gear ratio (1.0 if direct drive)
    
    // Limits
    float maxWheelRps,       // Maximum wheel RPS (rotations per second)
    float maxLinearSpeed,    // Maximum linear speed (m/s)
    float maxAngularSpeed,   // Maximum angular speed (rad/s)
    
    // Network - Arduino interfaces (one per wheel)
    String leftArduinoHost,   // Left Arduino IP
    int leftArduinoPort,      // Left Arduino port
    String rightArduinoHost,  // Right Arduino IP  
    int rightArduinoPort,     // Right Arduino port
    
    // Network - Remote control (for laptop/joystick)
    int commandPort,          // Port for receiving commands
    int telemetryPort,        // Port for sending telemetry
    
    // Timing
    Duration commandTimeout,
    int controlLoopHz
) {
    
    // ==================== VALIDATION ====================
    
    public DriveConfig {
        if (trackWidth <= 0) throw new IllegalArgumentException("Track width must be positive");
        if (wheelRadius <= 0) throw new IllegalArgumentException("Wheel radius must be positive");
        if (maxWheelRps <= 0) throw new IllegalArgumentException("Max wheel RPS must be positive");
    }
    
    // ==================== FACTORY ====================
    
    /**
     * Create a two-wheel differential drive config.
     */
    public static Builder create(String name) {
        return new Builder(name);
    }
    
    /**
     * Get default configuration (for testing/development).
     */
    public static DriveConfig defaults() {
        return create("default-robot").build();
    }
    
    // ==================== KINEMATICS ====================
    
    /**
     * Convert linear + angular velocity to left/right wheel RPS.
     * 
     * This is the core differential drive equation:
     *   v_left  = v - (ω * trackWidth / 2)
     *   v_right = v + (ω * trackWidth / 2)
     * 
     * @param linearVelocity Forward velocity in m/s
     * @param angularVelocity Rotation rate in rad/s (positive = counterclockwise)
     * @return [leftRps, rightRps]
     */
    public float[] velocityToWheelRps(float linearVelocity, float angularVelocity) {
        float halfTrack = trackWidth / 2f;
        
        // Differential drive: left slower when turning left (positive angular)
        float leftVelocity = linearVelocity - (angularVelocity * halfTrack);
        float rightVelocity = linearVelocity + (angularVelocity * halfTrack);
        
        // Convert m/s to RPS
        float circumference = 2f * (float) Math.PI * wheelRadius;
        float leftRps = (leftVelocity / circumference) * gearRatio;
        float rightRps = (rightVelocity / circumference) * gearRatio;
        
        // Clamp to limits
        leftRps = clamp(leftRps, -maxWheelRps, maxWheelRps);
        rightRps = clamp(rightRps, -maxWheelRps, maxWheelRps);
        
        return new float[] { leftRps, rightRps };
    }
    
    /**
     * Convert left/right wheel RPS to linear + angular velocity.
     * (For odometry calculation from wheel encoders)
     * 
     * @return [linearVelocity (m/s), angularVelocity (rad/s)]
     */
    public float[] wheelRpsToVelocity(float leftRps, float rightRps) {
        // Account for gear ratio
        float leftWheelRps = leftRps / gearRatio;
        float rightWheelRps = rightRps / gearRatio;
        
        // Convert RPS to m/s
        float circumference = 2f * (float) Math.PI * wheelRadius;
        float leftVelocity = leftWheelRps * circumference;
        float rightVelocity = rightWheelRps * circumference;
        
        // Inverse kinematics
        float linearVelocity = (leftVelocity + rightVelocity) / 2f;
        float angularVelocity = (rightVelocity - leftVelocity) / trackWidth;
        
        return new float[] { linearVelocity, angularVelocity };
    }
    
    /**
     * Limit a speed value to configured maximum.
     */
    public float limitLinear(float speed) {
        return clamp(speed, -maxLinearSpeed, maxLinearSpeed);
    }
    
    public float limitAngular(float speed) {
        return clamp(speed, -maxAngularSpeed, maxAngularSpeed);
    }
    
    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
    
    // ==================== BUILDER ====================
    
    public static final class Builder {
        private final String name;
        
        // Physical
        private float trackWidth = 0.4f;      // 40cm between wheels
        private float wheelRadius = 0.08f;    // 8cm radius (16cm diameter)
        private float gearRatio = 1.0f;       // Direct drive
        
        // Limits
        private float maxWheelRps = 10f;      // 10 rotations/second
        private float maxLinearSpeed = 2f;    // 2 m/s
        private float maxAngularSpeed = 3f;   // 3 rad/s (~170 deg/s)
        
        // Network - Arduinos
        private String leftArduinoHost = "192.168.1.101";
        private int leftArduinoPort = 5000;
        private String rightArduinoHost = "192.168.1.102";
        private int rightArduinoPort = 5000;
        
        // Network - Remote control
        private int commandPort = 5580;
        private int telemetryPort = 5581;
        
        // Timing
        private Duration commandTimeout = Duration.ofMillis(50);
        private int controlLoopHz = 50;
        
        Builder(String name) {
            this.name = name;
        }
        
        // Physical
        public Builder trackWidth(float meters) { this.trackWidth = meters; return this; }
        public Builder wheelRadius(float meters) { this.wheelRadius = meters; return this; }
        public Builder wheelDiameter(float meters) { this.wheelRadius = meters / 2f; return this; }
        public Builder gearRatio(float ratio) { this.gearRatio = ratio; return this; }
        
        // Limits
        public Builder maxWheelRps(float rps) { this.maxWheelRps = rps; return this; }
        public Builder maxLinearSpeed(float mps) { this.maxLinearSpeed = mps; return this; }
        public Builder maxAngularSpeed(float radps) { this.maxAngularSpeed = radps; return this; }
        
        /**
         * Configure the left wheel Arduino.
         */
        public Builder leftArduino(String host, int port) {
            this.leftArduinoHost = host;
            this.leftArduinoPort = port;
            return this;
        }
        
        /**
         * Configure the right wheel Arduino.
         */
        public Builder rightArduino(String host, int port) {
            this.rightArduinoHost = host;
            this.rightArduinoPort = port;
            return this;
        }
        
        /**
         * Configure both Arduinos with same port but different IPs.
         */
        public Builder arduinos(String leftHost, String rightHost, int port) {
            this.leftArduinoHost = leftHost;
            this.leftArduinoPort = port;
            this.rightArduinoHost = rightHost;
            this.rightArduinoPort = port;
            return this;
        }
        
        /**
         * Configure remote control ports (for laptop controller).
         */
        public Builder remotePorts(int command, int telemetry) {
            this.commandPort = command;
            this.telemetryPort = telemetry;
            return this;
        }
        
        public Builder commandTimeout(Duration timeout) { this.commandTimeout = timeout; return this; }
        public Builder controlLoopHz(int hz) { this.controlLoopHz = hz; return this; }
        
        public DriveConfig build() {
            return new DriveConfig(
                name, trackWidth, wheelRadius, gearRatio,
                maxWheelRps, maxLinearSpeed, maxAngularSpeed,
                leftArduinoHost, leftArduinoPort,
                rightArduinoHost, rightArduinoPort,
                commandPort, telemetryPort,
                commandTimeout, controlLoopHz
            );
        }
    }
}
