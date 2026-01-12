package com.onetouch.api;

import java.time.Duration;

/**
 * Configuration for a Robot instance.
 * 
 * Use the builder for custom configuration, or use presets for common setups.
 * 
 * <pre>{@code
 * // Use sensible defaults
 * var config = RobotConfig.defaults("my-robot");
 * 
 * // Or customize
 * var config = RobotConfig.builder("my-robot")
 *     .commandPort(5580)
 *     .telemetryPort(5581)
 *     .telemetryRate(20)  // Hz
 *     .withSafety()
 *     .build();
 * }</pre>
 */
public record RobotConfig(
    // Identity
    String name,
    
    // Ports
    int commandPort,
    int telemetryPort,
    
    // Timing
    Duration commandTimeout,
    Duration watchdogTimeout,
    int telemetryRateHz,
    
    // Features
    boolean enableSafety,
    boolean enableMonitoring,
    boolean enableLogging,
    
    // Safety
    float maxSpeed,
    float degradedSpeed,
    
    // Network
    String bindAddress
) {
    
    // ==================== VALIDATION ====================
    
    public RobotConfig {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Robot name cannot be null or blank");
        }
        if (commandPort < 1 || commandPort > 65535) {
            throw new IllegalArgumentException("Command port must be between 1 and 65535");
        }
        if (telemetryPort < 1 || telemetryPort > 65535) {
            throw new IllegalArgumentException("Telemetry port must be between 1 and 65535");
        }
        if (commandPort == telemetryPort) {
            throw new IllegalArgumentException("Command and telemetry ports must be different");
        }
        if (telemetryRateHz < 1 || telemetryRateHz > 1000) {
            throw new IllegalArgumentException("Telemetry rate must be between 1 and 1000 Hz");
        }
        if (maxSpeed < 0 || maxSpeed > 1) {
            throw new IllegalArgumentException("Max speed must be between 0 and 1");
        }
    }
    
    // ==================== FACTORY METHODS ====================
    
    /**
     * Create a configuration with sensible defaults.
     */
    public static RobotConfig defaults(String name) {
        return builder(name).build();
    }
    
    /**
     * Create a minimal configuration (no safety, no monitoring).
     * Good for testing.
     */
    public static RobotConfig minimal(String name) {
        return builder(name)
            .noSafety()
            .noMonitoring()
            .build();
    }
    
    /**
     * Create a production configuration (all safety features enabled).
     */
    public static RobotConfig production(String name) {
        return builder(name)
            .withSafety()
            .withMonitoring()
            .watchdogTimeout(Duration.ofMillis(500))
            .maxSpeed(0.8f)
            .build();
    }
    
    /**
     * Start building a custom configuration.
     */
    public static Builder builder(String name) {
        return new Builder(name);
    }
    
    // ==================== DERIVED VALUES ====================
    
    /**
     * Get telemetry interval in milliseconds.
     */
    public long telemetryIntervalMs() {
        return 1000 / telemetryRateHz;
    }
    
    /**
     * Get command endpoint.
     */
    public String commandEndpoint() {
        return String.format("tcp://%s:%d", bindAddress, commandPort);
    }
    
    /**
     * Get telemetry endpoint.
     */
    public String telemetryEndpoint() {
        return String.format("tcp://%s:%d", bindAddress, telemetryPort);
    }
    
    // ==================== BUILDER ====================
    
    public static final class Builder {
        private final String name;
        private int commandPort = 5580;
        private int telemetryPort = 5581;
        private Duration commandTimeout = Duration.ofMillis(1000);
        private Duration watchdogTimeout = Duration.ofMillis(500);
        private int telemetryRateHz = 20;
        private boolean enableSafety = true;
        private boolean enableMonitoring = true;
        private boolean enableLogging = true;
        private float maxSpeed = 1.0f;
        private float degradedSpeed = 0.5f;
        private String bindAddress = "*";
        
        Builder(String name) {
            this.name = name;
        }
        
        public Builder commandPort(int port) {
            this.commandPort = port;
            return this;
        }
        
        public Builder telemetryPort(int port) {
            this.telemetryPort = port;
            return this;
        }
        
        /**
         * Set both ports at once.
         */
        public Builder ports(int command, int telemetry) {
            this.commandPort = command;
            this.telemetryPort = telemetry;
            return this;
        }
        
        public Builder commandTimeout(Duration timeout) {
            this.commandTimeout = timeout;
            return this;
        }
        
        public Builder watchdogTimeout(Duration timeout) {
            this.watchdogTimeout = timeout;
            return this;
        }
        
        /**
         * Telemetry publish rate in Hz.
         */
        public Builder telemetryRate(int hz) {
            this.telemetryRateHz = hz;
            return this;
        }
        
        public Builder withSafety() {
            this.enableSafety = true;
            return this;
        }
        
        public Builder noSafety() {
            this.enableSafety = false;
            return this;
        }
        
        public Builder withMonitoring() {
            this.enableMonitoring = true;
            return this;
        }
        
        public Builder noMonitoring() {
            this.enableMonitoring = false;
            return this;
        }
        
        public Builder withLogging() {
            this.enableLogging = true;
            return this;
        }
        
        public Builder noLogging() {
            this.enableLogging = false;
            return this;
        }
        
        public Builder maxSpeed(float speed) {
            this.maxSpeed = speed;
            return this;
        }
        
        public Builder degradedSpeed(float speed) {
            this.degradedSpeed = speed;
            return this;
        }
        
        /**
         * Bind to specific address instead of all interfaces.
         */
        public Builder bindAddress(String address) {
            this.bindAddress = address;
            return this;
        }
        
        /**
         * Bind to localhost only.
         */
        public Builder localhost() {
            this.bindAddress = "127.0.0.1";
            return this;
        }
        
        public RobotConfig build() {
            return new RobotConfig(
                name,
                commandPort,
                telemetryPort,
                commandTimeout,
                watchdogTimeout,
                telemetryRateHz,
                enableSafety,
                enableMonitoring,
                enableLogging,
                maxSpeed,
                degradedSpeed,
                bindAddress
            );
        }
    }
}

