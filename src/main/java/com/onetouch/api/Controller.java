package com.onetouch.api;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Requester;
import com.onetouch.core.Subscriber;
import com.onetouch.serial.JsonSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * High-level Controller API - the main entry point for controller-side code.
 * 
 * Provides type-safe command sending and telemetry receiving.
 * 
 * <pre>{@code
 * // Create and configure controller
 * var controller = Controller.create()
 *     .onTelemetry(Telemetries.Position.class, pos -> {
 *         System.out.println("Robot at: " + pos.x() + ", " + pos.y());
 *     })
 *     .build();
 * 
 * // Connect to robot
 * controller.start();
 * 
 * // Send commands (type-safe!)
 * Result<String> result = controller.send(Commands.Drive.forward(0.5f));
 * 
 * if (result.isSuccess()) {
 *     System.out.println("Command acknowledged");
 * }
 * 
 * // Cleanup
 * controller.close();
 * }</pre>
 */
public final class Controller implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(Controller.class);
    
    private final ControllerConfig config;
    private final OneTouchContext ctx;
    private final JsonSerializer json;
    
    // Communication
    private Requester commandClient;
    private Subscriber telemetrySubscriber;
    
    // Telemetry handlers
    private final Map<Class<? extends Telemetry>, Consumer<Telemetry>> telemetryHandlers;
    private Consumer<Telemetry> defaultTelemetryHandler;
    private Consumer<byte[]> rawTelemetryHandler;
    
    // State
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<Telemetry> lastTelemetry = new AtomicReference<>();
    
    // Statistics
    private final AtomicLong commandsSent = new AtomicLong(0);
    private final AtomicLong commandsAcked = new AtomicLong(0);
    private final AtomicLong commandsFailed = new AtomicLong(0);
    private final AtomicLong telemetryReceived = new AtomicLong(0);
    
    // ==================== CONSTRUCTION ====================
    
    private Controller(Builder builder) {
        this.config = builder.config;
        this.telemetryHandlers = new ConcurrentHashMap<>(builder.telemetryHandlers);
        this.defaultTelemetryHandler = builder.defaultTelemetryHandler;
        this.rawTelemetryHandler = builder.rawTelemetryHandler;
        this.json = new JsonSerializer();
        
        // Create context
        this.ctx = OneTouchContext.create();
        
        if (config.enableLogging()) {
            log.info("🎮 Controller created");
            log.info("   Target: {}:{} (cmd), {}:{} (tel)", 
                config.host(), config.commandPort(),
                config.host(), config.telemetryPort());
        }
    }
    
    // ==================== PUBLIC API ====================
    
    /**
     * Start the controller and connect to robot.
     */
    public Controller start() {
        if (running.compareAndSet(false, true)) {
            connect();
            
            if (config.enableLogging()) {
                log.info("✅ Controller started");
            }
        }
        return this;
    }
    
    /**
     * Stop the controller.
     */
    public void stop() {
        running.set(false);
        disconnect();
        
        if (config.enableLogging()) {
            log.info("⏹️ Controller stopped");
        }
    }
    
    /**
     * Send a command to the robot.
     * Returns a Result indicating success or failure.
     */
    public Result<String> send(Command cmd) {
        if (!connected.get()) {
            if (config.autoReconnect()) {
                connect();
            }
            if (!connected.get()) {
                return Result.notConnected();
            }
        }
        
        commandsSent.incrementAndGet();
        
        try {
            // Create envelope
            var envelope = new CommandEnvelope(cmd.type(), cmd, System.currentTimeMillis());
            byte[] request = json.serialize(envelope);
            
            if (config.enableLogging()) {
                log.debug("→ Sending: {}", cmd.type());
            }
            
            // Send and wait for response
            Optional<byte[]> response = commandClient.request(request);
            
            if (response.isEmpty()) {
                commandsFailed.incrementAndGet();
                return Result.timeout("Command timed out after " + config.sendTimeout().toMillis() + "ms");
            }
            
            // Parse response
            ResponseEnvelope resp = json.deserialize(response.get(), ResponseEnvelope.class);
            
            if (resp.success()) {
                commandsAcked.incrementAndGet();
                return Result.success(resp.message() != null ? resp.message() : "OK");
            } else {
                commandsFailed.incrementAndGet();
                return Result.failure(resp.message(), Result.ErrorKind.REJECTED);
            }
            
        } catch (Exception e) {
            commandsFailed.incrementAndGet();
            if (config.enableLogging()) {
                log.error("Command failed: {}", e.getMessage());
            }
            return Result.failure(e.getMessage(), e);
        }
    }
    
    /**
     * Send a drive command.
     */
    public Result<String> drive(float left, float right) {
        return send(new Commands.Drive(left, right));
    }
    
    /**
     * Send a forward drive command.
     */
    public Result<String> forward(float speed) {
        return send(Commands.Drive.forward(speed));
    }
    
    /**
     * Send a stop command.
     */
    public Result<String> stop_() {
        return send(new Commands.Stop());
    }
    
    /**
     * Send an emergency stop.
     */
    public Result<String> emergencyStop() {
        return send(new Commands.EmergencyStop());
    }
    
    /**
     * Send a reset command.
     */
    public Result<String> reset() {
        return send(new Commands.Reset());
    }
    
    /**
     * Request robot status.
     */
    public Result<String> status() {
        return send(new Commands.Status());
    }
    
    /**
     * Ping the robot.
     */
    public Result<String> ping() {
        return send(new Commands.Ping());
    }
    
    /**
     * Check if connected to robot.
     */
    public boolean isConnected() {
        return connected.get();
    }
    
    /**
     * Get the last received telemetry.
     */
    public Optional<Telemetry> getLastTelemetry() {
        return Optional.ofNullable(lastTelemetry.get());
    }
    
    /**
     * Get the last telemetry of a specific type.
     */
    @SuppressWarnings("unchecked")
    public <T extends Telemetry> Optional<T> getLastTelemetry(Class<T> type) {
        Telemetry t = lastTelemetry.get();
        if (t != null && type.isInstance(t)) {
            return Optional.of((T) t);
        }
        return Optional.empty();
    }
    
    /**
     * Get statistics.
     */
    public Stats getStats() {
        return new Stats(
            commandsSent.get(),
            commandsAcked.get(),
            commandsFailed.get(),
            telemetryReceived.get()
        );
    }
    
    /**
     * Get the configuration.
     */
    public ControllerConfig getConfig() {
        return config;
    }
    
    @Override
    public void close() {
        stop();
        ctx.close();
        
        if (config.enableLogging()) {
            log.info("👋 Controller closed");
        }
    }
    
    // ==================== PRIVATE ====================
    
    private void connect() {
        try {
            // Create command client
            commandClient = ctx.requester()
                .timeout((int) config.sendTimeout().toMillis())
                .retries(config.maxRetries())
                .connect(config.commandEndpoint());
            
            // Create telemetry subscriber
            telemetrySubscriber = ctx.subscriber("telemetry")
                .connect(config.telemetryEndpoint())
                .onMessage(msg -> handleTelemetry(msg.payload()));
            
            connected.set(true);
            
        } catch (Exception e) {
            if (config.enableLogging()) {
                log.error("Connection failed: {}", e.getMessage());
            }
            connected.set(false);
        }
    }
    
    private void disconnect() {
        connected.set(false);
        
        if (telemetrySubscriber != null) {
            telemetrySubscriber.close();
            telemetrySubscriber = null;
        }
        
        if (commandClient != null) {
            commandClient.close();
            commandClient = null;
        }
    }
    
    private void handleTelemetry(byte[] data) {
        telemetryReceived.incrementAndGet();
        
        // Call raw handler if present
        if (rawTelemetryHandler != null) {
            rawTelemetryHandler.accept(data);
        }
        
        // Try to deserialize to known types
        Telemetry telemetry = deserializeTelemetry(data);
        if (telemetry != null) {
            lastTelemetry.set(telemetry);
            
            // Find and call handler
            Consumer<Telemetry> handler = telemetryHandlers.get(telemetry.getClass());
            if (handler != null) {
                handler.accept(telemetry);
            } else if (defaultTelemetryHandler != null) {
                defaultTelemetryHandler.accept(telemetry);
            }
        }
    }
    
    private Telemetry deserializeTelemetry(byte[] data) {
        // Try each registered type
        for (Class<? extends Telemetry> type : telemetryHandlers.keySet()) {
            try {
                return json.deserialize(data, type);
            } catch (Exception ignored) {
                // Try next type
            }
        }
        
        // Try common types
        try {
            return json.deserialize(data, Telemetries.RobotState.class);
        } catch (Exception ignored) {}
        
        try {
            return json.deserialize(data, Telemetries.Position.class);
        } catch (Exception ignored) {}
        
        return null;
    }
    
    // ==================== FACTORY ====================
    
    /**
     * Create a new controller with default configuration.
     */
    public static Builder create() {
        return new Builder(ControllerConfig.defaults());
    }
    
    /**
     * Create a new controller with custom configuration.
     */
    public static Builder create(ControllerConfig config) {
        return new Builder(config);
    }
    
    /**
     * Create a controller for a specific host.
     */
    public static Builder forHost(String host) {
        return new Builder(ControllerConfig.forHost(host));
    }
    
    // ==================== TYPES ====================
    
    /**
     * Controller statistics.
     */
    public record Stats(
        long commandsSent,
        long commandsAcked,
        long commandsFailed,
        long telemetryReceived
    ) {
        public double successRate() {
            long total = commandsAcked + commandsFailed;
            return total > 0 ? (double) commandsAcked / total : 1.0;
        }
    }
    
    // Internal envelopes
    record CommandEnvelope(String type, Object payload, long timestamp) {}
    record ResponseEnvelope(boolean success, String message, Object data) {}
    
    // ==================== BUILDER ====================
    
    public static final class Builder {
        private final ControllerConfig config;
        private final Map<Class<? extends Telemetry>, Consumer<Telemetry>> telemetryHandlers = new ConcurrentHashMap<>();
        private Consumer<Telemetry> defaultTelemetryHandler;
        private Consumer<byte[]> rawTelemetryHandler;
        
        Builder(ControllerConfig config) {
            this.config = config;
        }
        
        /**
         * Register a type-safe telemetry handler.
         */
        @SuppressWarnings("unchecked")
        public <T extends Telemetry> Builder onTelemetry(Class<T> type, Consumer<T> handler) {
            telemetryHandlers.put(type, t -> handler.accept((T) t));
            return this;
        }
        
        /**
         * Register a handler for all telemetry.
         */
        public Builder onAnyTelemetry(Consumer<Telemetry> handler) {
            this.defaultTelemetryHandler = handler;
            return this;
        }
        
        /**
         * Register a handler for raw telemetry bytes.
         */
        public Builder onRawTelemetry(Consumer<byte[]> handler) {
            this.rawTelemetryHandler = handler;
            return this;
        }
        
        /**
         * Build the controller instance.
         */
        public Controller build() {
            return new Controller(this);
        }
    }
}

