package com.onetouch.api.testing;

import com.onetouch.api.*;

import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Test double for Robot - use in unit tests without real network connections.
 * 
 * <pre>{@code
 * @Test
 * void testDriveCommand() {
 *     var robot = TestRobot.create("test");
 *     var state = new AtomicReference<Commands.Drive>();
 *     
 *     robot.onCommand(Commands.Drive.class, cmd -> state.set(cmd));
 *     robot.start();
 *     
 *     // Simulate receiving a command
 *     robot.simulateCommand(Commands.Drive.forward(0.5f));
 *     
 *     assertEquals(0.5f, state.get().left());
 *     assertEquals(0.5f, state.get().right());
 * }
 * }</pre>
 */
public final class TestRobot implements AutoCloseable {
    
    private final String name;
    private final Map<Class<? extends Command>, Consumer<Command>> handlers = new ConcurrentHashMap<>();
    private final List<Command> receivedCommands = new CopyOnWriteArrayList<>();
    private final List<Telemetry> publishedTelemetry = new CopyOnWriteArrayList<>();
    private final BlockingQueue<Command> commandQueue = new LinkedBlockingQueue<>();
    
    private volatile boolean running = false;
    private Robot.SafetyState safetyState = Robot.SafetyState.NORMAL;
    
    private TestRobot(String name) {
        this.name = name;
    }
    
    // ==================== FACTORY ====================
    
    public static TestRobot create(String name) {
        return new TestRobot(name);
    }
    
    // ==================== CONFIGURATION ====================
    
    @SuppressWarnings("unchecked")
    public <T extends Command> TestRobot onCommand(Class<T> type, Consumer<T> handler) {
        handlers.put(type, cmd -> handler.accept((T) cmd));
        return this;
    }
    
    // ==================== LIFECYCLE ====================
    
    public TestRobot start() {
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
    
    // ==================== SIMULATION ====================
    
    /**
     * Simulate receiving a command from a controller.
     */
    public Result<String> simulateCommand(Command cmd) {
        receivedCommands.add(cmd);
        
        if (!running) {
            return Result.failure("Robot not running", Result.ErrorKind.INVALID);
        }
        
        if (safetyState == Robot.SafetyState.EMERGENCY_STOP && cmd instanceof Commands.Drive) {
            return Result.failure("E-STOP active", Result.ErrorKind.SAFETY);
        }
        
        Consumer<Command> handler = handlers.get(cmd.getClass());
        if (handler != null) {
            try {
                handler.accept(cmd);
                return Result.success("OK");
            } catch (Exception e) {
                return Result.failure(e.getMessage(), e);
            }
        }
        
        return Result.failure("No handler for " + cmd.type());
    }
    
    /**
     * Simulate publishing telemetry.
     */
    public void publish(Telemetry data) {
        publishedTelemetry.add(data);
    }
    
    /**
     * Simulate triggering an emergency stop.
     */
    public void simulateEmergencyStop() {
        safetyState = Robot.SafetyState.EMERGENCY_STOP;
    }
    
    /**
     * Simulate resetting from emergency stop.
     */
    public void simulateReset() {
        safetyState = Robot.SafetyState.NORMAL;
    }
    
    // ==================== ASSERTIONS ====================
    
    /**
     * Get all received commands.
     */
    public List<Command> getReceivedCommands() {
        return Collections.unmodifiableList(receivedCommands);
    }
    
    /**
     * Get received commands of a specific type.
     */
    @SuppressWarnings("unchecked")
    public <T extends Command> List<T> getReceivedCommands(Class<T> type) {
        return receivedCommands.stream()
            .filter(type::isInstance)
            .map(c -> (T) c)
            .toList();
    }
    
    /**
     * Get the last received command.
     */
    public Optional<Command> getLastCommand() {
        return receivedCommands.isEmpty() ? 
            Optional.empty() : 
            Optional.of(receivedCommands.get(receivedCommands.size() - 1));
    }
    
    /**
     * Get all published telemetry.
     */
    public List<Telemetry> getPublishedTelemetry() {
        return Collections.unmodifiableList(publishedTelemetry);
    }
    
    /**
     * Get count of received commands.
     */
    public int getCommandCount() {
        return receivedCommands.size();
    }
    
    /**
     * Check if a specific command type was received.
     */
    public boolean receivedCommand(Class<? extends Command> type) {
        return receivedCommands.stream().anyMatch(type::isInstance);
    }
    
    /**
     * Clear all recorded commands and telemetry.
     */
    public void reset() {
        receivedCommands.clear();
        publishedTelemetry.clear();
    }
    
    // ==================== STATE ====================
    
    public boolean isRunning() {
        return running;
    }
    
    public Robot.SafetyState getSafetyState() {
        return safetyState;
    }
    
    public String getName() {
        return name;
    }
}

