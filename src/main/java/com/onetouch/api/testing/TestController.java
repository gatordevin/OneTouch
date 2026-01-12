package com.onetouch.api.testing;

import com.onetouch.api.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Test double for Controller - use in unit tests without real network connections.
 * 
 * <pre>{@code
 * @Test
 * void testSendCommand() {
 *     var controller = TestController.create();
 *     
 *     // Configure mock responses
 *     controller.whenCommand(Commands.Drive.class, cmd -> Result.success("OK"));
 *     
 *     controller.start();
 *     
 *     var result = controller.send(Commands.Drive.forward(0.5f));
 *     
 *     assertTrue(result.isSuccess());
 *     assertEquals(1, controller.getSentCommands().size());
 * }
 * }</pre>
 */
public final class TestController implements AutoCloseable {
    
    private final Map<Class<? extends Command>, Function<Command, Result<String>>> commandResponses = new ConcurrentHashMap<>();
    private final List<Command> sentCommands = new CopyOnWriteArrayList<>();
    private final List<Telemetry> receivedTelemetry = new CopyOnWriteArrayList<>();
    private final Map<Class<? extends Telemetry>, Consumer<Telemetry>> telemetryHandlers = new ConcurrentHashMap<>();
    
    private volatile boolean running = false;
    private volatile boolean connected = true; // Starts connected by default
    private Result<String> defaultResponse = Result.success("OK");
    
    private TestController() {}
    
    // ==================== FACTORY ====================
    
    public static TestController create() {
        return new TestController();
    }
    
    // ==================== CONFIGURATION ====================
    
    /**
     * Configure response for a specific command type.
     */
    @SuppressWarnings("unchecked")
    public <T extends Command> TestController whenCommand(Class<T> type, Function<T, Result<String>> response) {
        commandResponses.put(type, cmd -> response.apply((T) cmd));
        return this;
    }
    
    /**
     * Configure a success response for a command type.
     */
    public TestController whenCommandSucceeds(Class<? extends Command> type) {
        commandResponses.put(type, cmd -> Result.success("OK"));
        return this;
    }
    
    /**
     * Configure a failure response for a command type.
     */
    public TestController whenCommandFails(Class<? extends Command> type, String message) {
        commandResponses.put(type, cmd -> Result.failure(message));
        return this;
    }
    
    /**
     * Configure default response for unhandled commands.
     */
    public TestController setDefaultResponse(Result<String> response) {
        this.defaultResponse = response;
        return this;
    }
    
    /**
     * Register a telemetry handler.
     */
    @SuppressWarnings("unchecked")
    public <T extends Telemetry> TestController onTelemetry(Class<T> type, Consumer<T> handler) {
        telemetryHandlers.put(type, t -> handler.accept((T) t));
        return this;
    }
    
    // ==================== LIFECYCLE ====================
    
    public TestController start() {
        running = true;
        return this;
    }
    
    public void stop() {
        running = false;
    }
    
    @Override
    public void close() {
        stop();
    }
    
    // ==================== COMMANDS ====================
    
    /**
     * Send a command and get response.
     */
    public Result<String> send(Command cmd) {
        if (!running) {
            return Result.failure("Controller not running", Result.ErrorKind.INVALID);
        }
        
        if (!connected) {
            return Result.notConnected();
        }
        
        sentCommands.add(cmd);
        
        Function<Command, Result<String>> response = commandResponses.get(cmd.getClass());
        if (response != null) {
            return response.apply(cmd);
        }
        
        return defaultResponse;
    }
    
    // Convenience methods
    public Result<String> drive(float left, float right) {
        return send(new Commands.Drive(left, right));
    }
    
    public Result<String> forward(float speed) {
        return send(Commands.Drive.forward(speed));
    }
    
    public Result<String> stop_() {
        return send(new Commands.Stop());
    }
    
    public Result<String> emergencyStop() {
        return send(new Commands.EmergencyStop());
    }
    
    // ==================== SIMULATION ====================
    
    /**
     * Simulate receiving telemetry from robot.
     */
    public void simulateTelemetry(Telemetry data) {
        receivedTelemetry.add(data);
        
        Consumer<Telemetry> handler = telemetryHandlers.get(data.getClass());
        if (handler != null) {
            handler.accept(data);
        }
    }
    
    /**
     * Simulate connection loss.
     */
    public void simulateDisconnect() {
        connected = false;
    }
    
    /**
     * Simulate reconnection.
     */
    public void simulateReconnect() {
        connected = true;
    }
    
    // ==================== ASSERTIONS ====================
    
    /**
     * Get all sent commands.
     */
    public List<Command> getSentCommands() {
        return Collections.unmodifiableList(sentCommands);
    }
    
    /**
     * Get sent commands of a specific type.
     */
    @SuppressWarnings("unchecked")
    public <T extends Command> List<T> getSentCommands(Class<T> type) {
        return sentCommands.stream()
            .filter(type::isInstance)
            .map(c -> (T) c)
            .toList();
    }
    
    /**
     * Get the last sent command.
     */
    public Optional<Command> getLastCommand() {
        return sentCommands.isEmpty() ?
            Optional.empty() :
            Optional.of(sentCommands.get(sentCommands.size() - 1));
    }
    
    /**
     * Get all received telemetry.
     */
    public List<Telemetry> getReceivedTelemetry() {
        return Collections.unmodifiableList(receivedTelemetry);
    }
    
    /**
     * Get count of sent commands.
     */
    public int getCommandCount() {
        return sentCommands.size();
    }
    
    /**
     * Check if a specific command type was sent.
     */
    public boolean sentCommand(Class<? extends Command> type) {
        return sentCommands.stream().anyMatch(type::isInstance);
    }
    
    /**
     * Clear all recorded commands and telemetry.
     */
    public void reset() {
        sentCommands.clear();
        receivedTelemetry.clear();
    }
    
    // ==================== STATE ====================
    
    public boolean isRunning() {
        return running;
    }
    
    public boolean isConnected() {
        return connected;
    }
}

