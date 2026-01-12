package com.onetouch.api;

/**
 * Marker interface for all robot commands.
 * 
 * Commands are type-safe messages sent from controller to robot.
 * Implement this interface to define custom commands.
 * 
 * <pre>{@code
 * public record DriveCommand(float left, float right) implements Command {
 *     @Override public String type() { return "DRIVE"; }
 * }
 * }</pre>
 */
public interface Command {
    
    /**
     * Returns the command type identifier.
     * Used for routing and logging.
     */
    String type();
}

