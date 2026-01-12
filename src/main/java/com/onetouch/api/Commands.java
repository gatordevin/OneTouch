package com.onetouch.api;

/**
 * Built-in command types for common robot operations.
 * 
 * Use these for standard operations, or create custom commands
 * by implementing the Command interface.
 */
public final class Commands {
    
    private Commands() {} // Utility class
    
    // ==================== MOVEMENT ====================
    
    /**
     * Drive command with left/right motor power.
     * 
     * @param left Left motor power (-1.0 to 1.0)
     * @param right Right motor power (-1.0 to 1.0)
     */
    public record Drive(float left, float right) implements Command {
        
        public Drive {
            // Validation - clamp to valid range
            left = Math.max(-1f, Math.min(1f, left));
            right = Math.max(-1f, Math.min(1f, right));
        }
        
        @Override
        public String type() { return "DRIVE"; }
        
        /** Create a drive command to go forward at given speed */
        public static Drive forward(float speed) {
            return new Drive(speed, speed);
        }
        
        /** Create a drive command to go backward at given speed */
        public static Drive backward(float speed) {
            return new Drive(-speed, -speed);
        }
        
        /** Create a drive command to turn left in place */
        public static Drive turnLeft(float speed) {
            return new Drive(-speed, speed);
        }
        
        /** Create a drive command to turn right in place */
        public static Drive turnRight(float speed) {
            return new Drive(speed, -speed);
        }
        
        /** Create a drive command for arcade-style control */
        public static Drive arcade(float forward, float turn) {
            return new Drive(forward - turn, forward + turn);
        }
    }
    
    /**
     * Stop all motors immediately.
     */
    public record Stop() implements Command {
        @Override
        public String type() { return "STOP"; }
    }
    
    /**
     * Emergency stop - triggers safety system.
     * 
     * @param reason Why the emergency stop was triggered
     */
    public record EmergencyStop(String reason) implements Command {
        
        public EmergencyStop() {
            this("Manual E-STOP");
        }
        
        @Override
        public String type() { return "ESTOP"; }
    }
    
    // ==================== SYSTEM ====================
    
    /**
     * Request robot status.
     */
    public record Status() implements Command {
        @Override
        public String type() { return "STATUS"; }
    }
    
    /**
     * Reset robot after emergency stop.
     */
    public record Reset() implements Command {
        @Override
        public String type() { return "RESET"; }
    }
    
    /**
     * Ping to check connection.
     */
    public record Ping() implements Command {
        @Override
        public String type() { return "PING"; }
    }
    
    /**
     * Set a configuration value.
     * 
     * @param key Configuration key
     * @param value Configuration value
     */
    public record SetConfig(String key, String value) implements Command {
        @Override
        public String type() { return "CONFIG"; }
    }
    
    // ==================== ACTIONS ====================
    
    /**
     * Move to a specific position.
     * 
     * @param x Target X coordinate
     * @param y Target Y coordinate
     */
    public record MoveTo(float x, float y) implements Command {
        @Override
        public String type() { return "MOVE_TO"; }
    }
    
    /**
     * Rotate to a specific heading.
     * 
     * @param degrees Target heading in degrees (0-360)
     */
    public record RotateTo(float degrees) implements Command {
        
        public RotateTo {
            // Normalize to 0-360
            degrees = ((degrees % 360) + 360) % 360;
        }
        
        @Override
        public String type() { return "ROTATE_TO"; }
    }
    
    /**
     * Custom command with arbitrary payload.
     * Use when built-in commands don't fit your needs.
     * 
     * @param name Command name
     * @param payload JSON-serializable payload
     */
    public record Custom(String name, Object payload) implements Command {
        @Override
        public String type() { return name; }
    }
}

