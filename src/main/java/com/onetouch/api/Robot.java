package com.onetouch.api;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Responder;
import com.onetouch.reliable.CommunicationMonitor;
import com.onetouch.reliable.SafetyController;
import com.onetouch.serial.JsonSerializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * High-level Robot API - the main entry point for robot-side code.
 * 
 * Provides type-safe command handling and telemetry publishing with
 * integrated safety features.
 * 
 * <pre>{@code
 * // Create and configure robot
 * var robot = Robot.create("my-robot")
 *     .onCommand(Commands.Drive.class, cmd -> {
 *         // Handle drive command
 *         motors.set(cmd.left(), cmd.right());
 *     })
 *     .onCommand(Commands.Stop.class, cmd -> {
 *         motors.stop();
 *     })
 *     .build();
 * 
 * // Start robot
 * robot.start();
 * 
 * // In your loop, publish telemetry
 * robot.publish(new Telemetries.Position(x, y, heading));
 * 
 * // Cleanup
 * robot.close();
 * }</pre>
 */
public final class Robot implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(Robot.class);
    
    private final RobotConfig config;
    private final OneTouchContext ctx;
    private final JsonSerializer json;
    
    // Communication
    private final Responder commandServer;
    private final Publisher telemetryPublisher;
    
    // Command handlers
    private final Map<Class<? extends Command>, Function<Command, Result<String>>> handlers;
    private Function<Command, Result<String>> defaultHandler;
    
    // Safety (optional)
    private final CommunicationMonitor monitor;
    private final SafetyController safety;
    private final CommunicationMonitor.ChannelHealth commandHealth;
    
    // State
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean started = new AtomicBoolean(false);
    private final AtomicReference<SafetyState> safetyState = new AtomicReference<>(SafetyState.NORMAL);
    
    // Telemetry timing
    private long lastTelemetryTime = 0;
    
    // ==================== CONSTRUCTION ====================
    
    private Robot(Builder builder) {
        this.config = builder.config;
        this.handlers = new ConcurrentHashMap<>(builder.handlers);
        this.defaultHandler = builder.defaultHandler;
        this.json = new JsonSerializer();
        
        // Create context
        this.ctx = OneTouchContext.create();
        
        // Create monitoring if enabled
        if (config.enableMonitoring()) {
            this.monitor = new CommunicationMonitor(50);
            this.commandHealth = monitor.registerChannel(
                CommunicationMonitor.ChannelConfig.forCommands("commands"));
        } else {
            this.monitor = null;
            this.commandHealth = null;
        }
        
        // Create safety controller if enabled
        if (config.enableSafety()) {
            this.safety = new SafetyController(monitor);
            safety.setCommandWatchdogTimeout(config.watchdogTimeout().toMillis());
            safety.setSpeedLimit(SafetyController.SafetyState.NOMINAL, config.maxSpeed());
            safety.setSpeedLimit(SafetyController.SafetyState.DEGRADED, config.degradedSpeed());
            
            // Wire safety state changes
            safety.onState(SafetyController.SafetyState.SAFE_STOP, (s, r) -> {
                safetyState.set(SafetyState.SAFE_STOP);
                if (config.enableLogging()) {
                    log.warn("⚠️ Safety: SAFE_STOP - {}", r.description());
                }
            });
            safety.onState(SafetyController.SafetyState.EMERGENCY_STOP, (s, r) -> {
                safetyState.set(SafetyState.EMERGENCY_STOP);
                if (config.enableLogging()) {
                    log.error("🛑 Safety: EMERGENCY_STOP - {}", r.description());
                }
            });
        } else {
            this.safety = null;
        }
        
        // Create command server
        this.commandServer = ctx.responder().bind(config.commandEndpoint());
        setupCommandHandler();
        
        // Create telemetry publisher
        this.telemetryPublisher = ctx.publisher("telemetry")
            .highWaterMark(100)
            .bind(config.telemetryEndpoint());
        
        if (config.enableLogging()) {
            log.info("🤖 Robot [{}] created", config.name());
            log.info("   Commands: {}", config.commandEndpoint());
            log.info("   Telemetry: {}", config.telemetryEndpoint());
        }
    }
    
    private void setupCommandHandler() {
        commandServer.onRequest(data -> {
            long startNanos = System.nanoTime();
            
            try {
                // Parse incoming command
                CommandEnvelope envelope = json.deserialize(data, CommandEnvelope.class);
                Command cmd = deserializeCommand(envelope);
                
                if (config.enableLogging()) {
                    log.debug("← Received: {}", cmd.type());
                }
                
                // Record health
                if (commandHealth != null) {
                    commandHealth.recordMessageWithLatency(System.nanoTime() - startNanos);
                }
                
                // Notify safety controller
                if (safety != null) {
                    safety.commandReceived();
                }
                
                // Check safety state for movement commands
                if (safety != null && cmd instanceof Commands.Drive) {
                    if (!safety.isCommandAllowed(cmd.type())) {
                        return createResponse(false, 
                            "Command not allowed in " + safety.getCurrentState(), null);
                    }
                }
                
                // Handle emergency stop specially
                if (cmd instanceof Commands.EmergencyStop estop) {
                    if (safety != null) {
                        safety.emergencyStop(estop.reason());
                    }
                    safetyState.set(SafetyState.EMERGENCY_STOP);
                    return createResponse(true, "Emergency stop activated", null);
                }
                
                // Handle reset specially
                if (cmd instanceof Commands.Reset) {
                    if (safety != null && safety.reset()) {
                        safetyState.set(SafetyState.NORMAL);
                        return createResponse(true, "Reset successful", null);
                    } else if (safety == null) {
                        safetyState.set(SafetyState.NORMAL);
                        return createResponse(true, "Reset successful", null);
                    }
                    return createResponse(false, "Reset failed", null);
                }
                
                // Find and execute handler
                Function<Command, Result<String>> handler = handlers.get(cmd.getClass());
                if (handler == null) {
                    handler = defaultHandler;
                }
                
                if (handler != null) {
                    Result<String> result = handler.apply(cmd);
                    return createResponse(result.isSuccess(), 
                        result.isSuccess() ? result.get() : result.message(), null);
                } else {
                    return createResponse(false, "No handler for " + cmd.type(), null);
                }
                
            } catch (Exception e) {
                if (commandHealth != null) {
                    commandHealth.recordError();
                }
                log.error("Error processing command", e);
                return createResponse(false, "Error: " + e.getMessage(), null);
            }
        });
    }
    
    private byte[] createResponse(boolean success, String message, Object data) {
        var response = new ResponseEnvelope(success, message, data);
        return json.serialize(response);
    }
    
    private Command deserializeCommand(CommandEnvelope envelope) {
        // Map type string to command class
        return switch (envelope.type()) {
            case "DRIVE" -> json.deserialize(json.serialize(envelope.payload()), Commands.Drive.class);
            case "STOP" -> new Commands.Stop();
            case "ESTOP" -> json.deserialize(json.serialize(envelope.payload()), Commands.EmergencyStop.class);
            case "RESET" -> new Commands.Reset();
            case "STATUS" -> new Commands.Status();
            case "PING" -> new Commands.Ping();
            case "MOVE_TO" -> json.deserialize(json.serialize(envelope.payload()), Commands.MoveTo.class);
            case "ROTATE_TO" -> json.deserialize(json.serialize(envelope.payload()), Commands.RotateTo.class);
            case "CONFIG" -> json.deserialize(json.serialize(envelope.payload()), Commands.SetConfig.class);
            default -> new Commands.Custom(envelope.type(), envelope.payload());
        };
    }
    
    // ==================== PUBLIC API ====================
    
    /**
     * Start the robot (begins accepting commands).
     */
    public Robot start() {
        if (started.compareAndSet(false, true)) {
            running.set(true);
            
            if (monitor != null) {
                monitor.start();
            }
            if (safety != null) {
                safety.start();
            }
            
            if (config.enableLogging()) {
                log.info("✅ Robot [{}] started", config.name());
            }
        }
        return this;
    }
    
    /**
     * Stop the robot (stops accepting commands).
     */
    public void stop() {
        running.set(false);
        
        if (safety != null) {
            safety.close();
        }
        if (monitor != null) {
            monitor.stop();
        }
        
        if (config.enableLogging()) {
            log.info("⏹️ Robot [{}] stopped", config.name());
        }
    }
    
    /**
     * Publish telemetry data.
     * Respects the configured telemetry rate.
     */
    public void publish(Telemetry data) {
        long now = System.currentTimeMillis();
        if (now - lastTelemetryTime >= config.telemetryIntervalMs()) {
            lastTelemetryTime = now;
            telemetryPublisher.send(json.serialize(data));
        }
    }
    
    /**
     * Publish telemetry immediately, ignoring rate limit.
     */
    public void publishNow(Telemetry data) {
        telemetryPublisher.send(json.serialize(data));
    }
    
    /**
     * Get current safety state.
     */
    public SafetyState getSafetyState() {
        return safetyState.get();
    }
    
    /**
     * Check if robot is in a safe operational state.
     */
    public boolean isSafe() {
        return safetyState.get() == SafetyState.NORMAL;
    }
    
    /**
     * Check if robot is running.
     */
    public boolean isRunning() {
        return running.get();
    }
    
    /**
     * Get the configuration.
     */
    public RobotConfig getConfig() {
        return config;
    }
    
    /**
     * Apply safety limits to a speed value.
     */
    public float limitSpeed(float speed) {
        if (safety != null) {
            return (float) safety.limitSpeed(speed);
        }
        return Math.max(-config.maxSpeed(), Math.min(config.maxSpeed(), speed));
    }
    
    /**
     * Trigger an emergency stop.
     */
    public void emergencyStop(String reason) {
        if (safety != null) {
            safety.emergencyStop(reason);
        }
        safetyState.set(SafetyState.EMERGENCY_STOP);
        if (config.enableLogging()) {
            log.error("🛑 Emergency stop: {}", reason);
        }
    }
    
    @Override
    public void close() {
        stop();
        
        commandServer.close();
        telemetryPublisher.close();
        
        if (monitor != null) {
            monitor.close();
        }
        
        ctx.close();
        
        if (config.enableLogging()) {
            log.info("👋 Robot [{}] closed", config.name());
        }
    }
    
    // ==================== FACTORY ====================
    
    /**
     * Create a new robot with default configuration.
     */
    public static Builder create(String name) {
        return new Builder(RobotConfig.defaults(name));
    }
    
    /**
     * Create a new robot with custom configuration.
     */
    public static Builder create(RobotConfig config) {
        return new Builder(config);
    }
    
    // ==================== TYPES ====================
    
    /**
     * Robot safety state.
     */
    public enum SafetyState {
        NORMAL,         // All systems go
        DEGRADED,       // Some issues, reduced capability
        SAFE_STOP,      // Stopped due to timeout/error
        EMERGENCY_STOP  // E-stop triggered
    }
    
    // Internal envelope for JSON serialization
    record CommandEnvelope(String type, Object payload, long timestamp) {}
    record ResponseEnvelope(boolean success, String message, Object data) {}
    
    // ==================== BUILDER ====================
    
    public static final class Builder {
        private final RobotConfig config;
        private final Map<Class<? extends Command>, Function<Command, Result<String>>> handlers = new ConcurrentHashMap<>();
        private Function<Command, Result<String>> defaultHandler;
        
        Builder(RobotConfig config) {
            this.config = config;
        }
        
        /**
         * Register a type-safe command handler.
         */
        @SuppressWarnings("unchecked")
        public <T extends Command> Builder onCommand(Class<T> type, Consumer<T> handler) {
            handlers.put(type, cmd -> {
                handler.accept((T) cmd);
                return Result.success("OK");
            });
            return this;
        }
        
        /**
         * Register a type-safe command handler that returns a result.
         */
        @SuppressWarnings("unchecked")
        public <T extends Command> Builder onCommandWithResult(Class<T> type, Function<T, Result<String>> handler) {
            handlers.put(type, cmd -> handler.apply((T) cmd));
            return this;
        }
        
        /**
         * Register a handler for commands without specific handlers.
         */
        public Builder onUnknownCommand(Function<Command, Result<String>> handler) {
            this.defaultHandler = handler;
            return this;
        }
        
        /**
         * Build the robot instance.
         */
        public Robot build() {
            // Add default ping handler if not provided
            if (!handlers.containsKey(Commands.Ping.class)) {
                handlers.put(Commands.Ping.class, cmd -> Result.success("PONG"));
            }
            
            // Add default status handler if not provided
            if (!handlers.containsKey(Commands.Status.class)) {
                handlers.put(Commands.Status.class, cmd -> Result.success("OK"));
            }
            
            return new Robot(this);
        }
    }
}

