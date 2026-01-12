package com.onetouch.robot;

import com.onetouch.api.Command;

/**
 * Joystick/gamepad input handling.
 * 
 * Converts raw joystick input to velocity commands with:
 * - Deadzone
 * - Exponential curve (for fine control at low speeds)
 * - Speed limiting
 */
public final class Joystick {
    
    private Joystick() {}
    
    // ==================== INPUT ====================
    
    /**
     * Raw joystick input from gamepad.
     */
    public record Input(
        float leftX,        // Left stick X (-1 to 1)
        float leftY,        // Left stick Y (-1 to 1, up = positive)
        float rightX,       // Right stick X
        float rightY,       // Right stick Y
        float leftTrigger,  // L2/LT (0 to 1)
        float rightTrigger, // R2/RT (0 to 1)
        int buttons,        // Button bitmask
        long timestamp
    ) implements Command {
        
        @Override
        public String type() { return "JOYSTICK"; }
        
        // Button masks
        public static final int BTN_A = 1;
        public static final int BTN_B = 2;
        public static final int BTN_X = 4;
        public static final int BTN_Y = 8;
        public static final int BTN_LB = 16;
        public static final int BTN_RB = 32;
        public static final int BTN_START = 64;
        public static final int BTN_SELECT = 128;
        
        public boolean isPressed(int button) {
            return (buttons & button) != 0;
        }
        
        public boolean isAPressed() { return isPressed(BTN_A); }
        public boolean isBPressed() { return isPressed(BTN_B); }
        public boolean isStartPressed() { return isPressed(BTN_START); }
    }
    
    // ==================== CONFIG ====================
    
    /**
     * Joystick processing configuration.
     */
    public record Config(
        float deadzone,         // Stick deadzone (0-1)
        float exponent,         // Response curve exponent (1 = linear, 2 = squared)
        float maxLinearSpeed,   // Max forward speed (m/s)
        float maxAngularSpeed,  // Max rotation speed (rad/s)
        boolean squareInputs,   // Square inputs for fine control
        ControlMode mode        // Tank vs arcade
    ) {
        public static Config defaults() {
            return new Config(0.1f, 2f, 1.5f, 2f, true, ControlMode.ARCADE);
        }
        
        public static Config tank() {
            return new Config(0.1f, 2f, 1.5f, 2f, true, ControlMode.TANK);
        }
        
        public static Config arcade() {
            return new Config(0.1f, 2f, 1.5f, 2f, true, ControlMode.ARCADE);
        }
    }
    
    public enum ControlMode {
        ARCADE,  // Left stick Y = forward, Right stick X = turn
        TANK,    // Left stick Y = left wheels, Right stick Y = right wheels
        SINGLE   // Single stick: Y = forward, X = turn
    }
    
    // ==================== PROCESSOR ====================
    
    /**
     * Processes joystick input into velocity commands.
     */
    public static class Processor {
        
        private final Config config;
        
        public Processor(Config config) {
            this.config = config;
        }
        
        public Processor() {
            this(Config.defaults());
        }
        
        /**
         * Process joystick input to velocity command.
         */
        public WheelCommand.SetVelocity process(Input input) {
            float linear, angular;
            
            switch (config.mode()) {
                case ARCADE -> {
                    linear = processAxis(-input.leftY());  // Forward
                    angular = processAxis(-input.rightX()); // Turn (inverted for CCW positive)
                }
                case TANK -> {
                    float left = processAxis(-input.leftY());
                    float right = processAxis(-input.rightY());
                    linear = (left + right) / 2f;
                    angular = (right - left) / 2f; // Simplified
                }
                case SINGLE -> {
                    linear = processAxis(-input.leftY());
                    angular = processAxis(-input.leftX());
                }
                default -> {
                    linear = 0;
                    angular = 0;
                }
            }
            
            // Apply speed limits
            linear *= config.maxLinearSpeed();
            angular *= config.maxAngularSpeed();
            
            return new WheelCommand.SetVelocity(linear, angular);
        }
        
        /**
         * Process a single axis value with deadzone and curve.
         */
        private float processAxis(float value) {
            // Apply deadzone
            if (Math.abs(value) < config.deadzone()) {
                return 0;
            }
            
            // Rescale to remove deadzone
            float sign = Math.signum(value);
            float magnitude = (Math.abs(value) - config.deadzone()) / (1f - config.deadzone());
            
            // Apply exponential curve
            if (config.squareInputs()) {
                magnitude = (float) Math.pow(magnitude, config.exponent());
            }
            
            return sign * magnitude;
        }
    }
}

