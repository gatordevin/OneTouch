package com.onetouch.api;

import java.time.Duration;

/**
 * Configuration for a Controller instance.
 * 
 * <pre>{@code
 * // Connect to robot on localhost
 * var config = ControllerConfig.defaults();
 * 
 * // Connect to remote robot
 * var config = ControllerConfig.builder()
 *     .host("192.168.1.100")
 *     .commandPort(5580)
 *     .telemetryPort(5581)
 *     .build();
 * }</pre>
 */
public record ControllerConfig(
    // Connection
    String host,
    int commandPort,
    int telemetryPort,
    
    // Timing
    Duration sendTimeout,
    int maxRetries,
    Duration retryDelay,
    
    // Features
    boolean autoReconnect,
    boolean enableLogging
) {
    
    // ==================== VALIDATION ====================
    
    public ControllerConfig {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("Host cannot be null or blank");
        }
        if (commandPort < 1 || commandPort > 65535) {
            throw new IllegalArgumentException("Command port must be between 1 and 65535");
        }
        if (telemetryPort < 1 || telemetryPort > 65535) {
            throw new IllegalArgumentException("Telemetry port must be between 1 and 65535");
        }
        if (maxRetries < 0) {
            throw new IllegalArgumentException("Max retries cannot be negative");
        }
    }
    
    // ==================== FACTORY METHODS ====================
    
    /**
     * Create configuration with defaults for localhost.
     */
    public static ControllerConfig defaults() {
        return builder().build();
    }
    
    /**
     * Create configuration for a specific host.
     */
    public static ControllerConfig forHost(String host) {
        return builder().host(host).build();
    }
    
    /**
     * Create configuration matching a robot config.
     */
    public static ControllerConfig forRobot(RobotConfig robotConfig, String host) {
        return builder()
            .host(host)
            .commandPort(robotConfig.commandPort())
            .telemetryPort(robotConfig.telemetryPort())
            .build();
    }
    
    /**
     * Start building a custom configuration.
     */
    public static Builder builder() {
        return new Builder();
    }
    
    // ==================== DERIVED VALUES ====================
    
    /**
     * Get command endpoint.
     */
    public String commandEndpoint() {
        return String.format("tcp://%s:%d", host, commandPort);
    }
    
    /**
     * Get telemetry endpoint.
     */
    public String telemetryEndpoint() {
        return String.format("tcp://%s:%d", host, telemetryPort);
    }
    
    // ==================== BUILDER ====================
    
    public static final class Builder {
        private String host = "localhost";
        private int commandPort = 5580;
        private int telemetryPort = 5581;
        private Duration sendTimeout = Duration.ofMillis(1000);
        private int maxRetries = 3;
        private Duration retryDelay = Duration.ofMillis(100);
        private boolean autoReconnect = true;
        private boolean enableLogging = true;
        
        Builder() {}
        
        public Builder host(String host) {
            this.host = host;
            return this;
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
        
        public Builder sendTimeout(Duration timeout) {
            this.sendTimeout = timeout;
            return this;
        }
        
        public Builder maxRetries(int retries) {
            this.maxRetries = retries;
            return this;
        }
        
        public Builder retryDelay(Duration delay) {
            this.retryDelay = delay;
            return this;
        }
        
        /**
         * No retries - fail immediately on timeout.
         */
        public Builder noRetry() {
            this.maxRetries = 0;
            return this;
        }
        
        public Builder autoReconnect(boolean enable) {
            this.autoReconnect = enable;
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
        
        public ControllerConfig build() {
            return new ControllerConfig(
                host,
                commandPort,
                telemetryPort,
                sendTimeout,
                maxRetries,
                retryDelay,
                autoReconnect,
                enableLogging
            );
        }
    }
}

