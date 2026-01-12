package com.onetouch.robot.examples;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.pico.MotorController;
import com.onetouch.pico.MotorController.MotorException;
import com.onetouch.pico.OneTouchCodec.MotorTelemetry;
import com.onetouch.reliable.SafetyController;
import com.onetouch.reliable.SafetyController.SafetyState;

/**
 * Example differential drive robot using Pico motor controllers.
 * 
 * <h2>Safety Layers</h2>
 * <ol>
 *   <li><b>Jetson → Pico</b>: Heartbeat every 100ms. If missed for 500ms, Pico stops motor.</li>
 *   <li><b>Pico → ODrive</b>: Watchdog every 50ms. If missed for 200ms, ODrive stops.</li>
 *   <li><b>SafetyController</b>: Command watchdog, channel health monitoring.</li>
 * </ol>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Simple usage
 * var robot = JetsonDriveRobot.create()
 *     .leftMotor("pico-left")
 *     .rightMotor("pico-right")
 *     .go();
 * 
 * robot.drive(0.5f, 0);   // Forward at 0.5 m/s
 * robot.drive(0, 0.5f);   // Turn left at 0.5 rad/s
 * robot.stop();
 * robot.close();
 * 
 * // Direct IP (if discovery isn't working)
 * var robot = JetsonDriveRobot.create()
 *     .leftMotor("10.0.1.127", 5580)
 *     .rightMotor("10.0.1.128", 5580)
 *     .go();
 * }</pre>
 */
public class JetsonDriveRobot implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(JetsonDriveRobot.class);
    
    // Motors
    private final MotorController leftMotor;
    private final MotorController rightMotor;
    
    // Context and publishing
    private final OneTouchContext ctx;
    private Publisher telemetryPub;
    
    // Safety
    private final SafetyController safety;
    
    // Configuration
    private final float trackWidth;
    private final float wheelRadius;
    private final float maxLinearSpeed;
    private final float maxAngularSpeed;
    
    // State
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicReference<float[]> currentVelocity = new AtomicReference<>(new float[]{0, 0});
    
    // Control loop
    private final ScheduledExecutorService controlLoop;
    private final int controlHz = 50;
    
    // Callbacks
    private Consumer<RobotTelemetry> onTelemetry;
    
    private JetsonDriveRobot(Builder builder) {
        this.trackWidth = builder.trackWidth;
        this.wheelRadius = builder.wheelRadius;
        this.maxLinearSpeed = builder.maxLinearSpeed;
        this.maxAngularSpeed = builder.maxAngularSpeed;
        
        this.ctx = OneTouchContext.create();
        
        // Create safety controller (without comm monitor for simplicity)
        this.safety = new SafetyController(null);
        safety.setCommandWatchdogTimeout(200);  // 200ms command watchdog
        
        // Safety callbacks
        safety.onState(SafetyState.SAFE_STOP, (state, reason) -> {
            log.warn("⚠️ SafetyController triggered SAFE_STOP: {}", reason.description());
            emergencyStop("SafetyController");
        });
        
        safety.onState(SafetyState.EMERGENCY_STOP, (state, reason) -> {
            log.error("🛑 SafetyController triggered E-STOP: {}", reason.description());
            emergencyStop("E-STOP");
        });
        
        // Create motor controllers based on builder
        if (builder.leftAddress != null) {
            this.leftMotor = MotorController.connectDirect(builder.leftAddress, builder.leftPort)
                .enableSafety()
                .go();
        } else {
            this.leftMotor = MotorController.connect(builder.leftNodeId)
                .enableSafety()
                .go();
        }
        
        if (builder.rightAddress != null) {
            this.rightMotor = MotorController.connectDirect(builder.rightAddress, builder.rightPort)
                .enableSafety()
                .go();
        } else {
            this.rightMotor = MotorController.connect(builder.rightNodeId)
                .enableSafety()
                .go();
        }
        
        // Motor callbacks
        leftMotor.onSafetyTriggered(reason -> {
            log.warn("Left motor safety: {}", reason);
            safety.triggerState(SafetyState.SAFE_STOP, "left_motor", reason);
        });
        
        rightMotor.onSafetyTriggered(reason -> {
            log.warn("Right motor safety: {}", reason);
            safety.triggerState(SafetyState.SAFE_STOP, "right_motor", reason);
        });
        
        leftMotor.onDisconnected(() -> {
            log.warn("Left motor disconnected!");
            safety.triggerState(SafetyState.DEGRADED, "left_motor", "Disconnected");
        });
        
        rightMotor.onDisconnected(() -> {
            log.warn("Right motor disconnected!");
            safety.triggerState(SafetyState.DEGRADED, "right_motor", "Disconnected");
        });
        
        // Control loop executor
        this.controlLoop = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "drive-control");
            t.setPriority(Thread.MAX_PRIORITY - 1);
            return t;
        });
        
        log.info("🤖 JetsonDriveRobot created");
    }
    
    // ==================== FACTORY ====================
    
    public static Builder create() {
        return new Builder();
    }
    
    // ==================== LIFECYCLE ====================
    
    private JetsonDriveRobot start() {
        if (!running.compareAndSet(false, true)) return this;
        
        // Setup telemetry publishing
        telemetryPub = ctx.publisher("robot/telemetry")
            .bind("tcp://*:5590");
        
        // Start safety controller
        safety.start();
        
        // Start control loop
        long periodMs = 1000 / controlHz;
        controlLoop.scheduleAtFixedRate(this::controlUpdate, periodMs, periodMs, TimeUnit.MILLISECONDS);
        
        log.info("✅ JetsonDriveRobot started");
        log.info("   Track width: {}m, Wheel radius: {}m", trackWidth, wheelRadius);
        log.info("   Max speed: {} m/s linear, {} rad/s angular", maxLinearSpeed, maxAngularSpeed);
        
        return this;
    }
    
    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) return;
        
        log.info("Shutting down robot...");
        
        // Stop motors first
        emergencyStop("Shutdown");
        
        // Close motors
        leftMotor.close();
        rightMotor.close();
        
        // Stop control loop
        controlLoop.shutdown();
        try {
            controlLoop.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        // Close safety
        safety.close();
        
        // Close context
        ctx.close();
        
        log.info("👋 JetsonDriveRobot closed");
    }
    
    // ==================== DRIVE API ====================
    
    /**
     * Drive the robot with linear and angular velocity.
     * 
     * @param linearVelocity Forward speed in m/s (positive = forward)
     * @param angularVelocity Turn rate in rad/s (positive = counter-clockwise)
     */
    public void drive(float linearVelocity, float angularVelocity) {
        // Notify safety controller we got a command
        safety.commandReceived();
        
        // Check safety state
        if (safety.getCurrentState().ordinal() >= SafetyState.SAFE_STOP.ordinal()) {
            log.warn("Drive command blocked - safety state: {}", safety.getCurrentState());
            return;
        }
        
        // Apply limits
        linearVelocity = Math.max(-maxLinearSpeed, Math.min(maxLinearSpeed, linearVelocity));
        angularVelocity = Math.max(-maxAngularSpeed, Math.min(maxAngularSpeed, angularVelocity));
        
        // Apply safety speed limit
        linearVelocity *= (float) safety.getMaxSpeed();
        angularVelocity *= (float) safety.getMaxSpeed();
        
        currentVelocity.set(new float[]{linearVelocity, angularVelocity});
    }
    
    /**
     * Drive forward.
     */
    public void forward(float speed) {
        drive(speed, 0);
    }
    
    /**
     * Drive backward.
     */
    public void backward(float speed) {
        drive(-speed, 0);
    }
    
    /**
     * Turn left (counter-clockwise).
     */
    public void turnLeft(float rate) {
        drive(0, rate);
    }
    
    /**
     * Turn right (clockwise).
     */
    public void turnRight(float rate) {
        drive(0, -rate);
    }
    
    /**
     * Stop the robot (coast mode).
     */
    public void stop() {
        drive(0, 0);
        try {
            leftMotor.coast();
            rightMotor.coast();
        } catch (MotorException e) {
            log.warn("Failed to coast motors: {}", e.getMessage());
        }
    }
    
    /**
     * Emergency stop - immediately halt all motors.
     */
    public void emergencyStop(String reason) {
        log.warn("🛑 Emergency stop: {}", reason);
        currentVelocity.set(new float[]{0, 0});
        enabled.set(false);
        
        try {
            leftMotor.coast();
        } catch (Exception e) {
            log.error("Failed to stop left motor", e);
        }
        
        try {
            rightMotor.coast();
        } catch (Exception e) {
            log.error("Failed to stop right motor", e);
        }
    }
    
    /**
     * Enable/disable motor output.
     */
    public void setEnabled(boolean enable) {
        enabled.set(enable);
        if (!enable) {
            stop();
        }
        log.info("Robot {}", enable ? "ENABLED" : "DISABLED");
    }
    
    // ==================== STATUS ====================
    
    public boolean isRunning() { return running.get(); }
    public boolean isEnabled() { return enabled.get(); }
    
    public boolean isConnected() {
        return leftMotor.isConnected() && rightMotor.isConnected();
    }
    
    public SafetyState getSafetyState() {
        return safety.getCurrentState();
    }
    
    public MotorTelemetry getLeftMotorTelemetry() {
        return leftMotor.getTelemetry();
    }
    
    public MotorTelemetry getRightMotorTelemetry() {
        return rightMotor.getTelemetry();
    }
    
    // ==================== CALLBACKS ====================
    
    public JetsonDriveRobot onTelemetry(Consumer<RobotTelemetry> callback) {
        this.onTelemetry = callback;
        return this;
    }
    
    // ==================== INTERNALS ====================
    
    private void controlUpdate() {
        try {
            if (!running.get()) return;
            
            // Get current velocity command
            float[] vel = currentVelocity.get();
            float linear = vel[0];
            float angular = vel[1];
            
            // Convert to wheel velocities (differential drive kinematics)
            // v_left  = (linear - angular * trackWidth / 2) / wheelRadius
            // v_right = (linear + angular * trackWidth / 2) / wheelRadius
            float leftWheelVel = (linear - angular * trackWidth / 2) / wheelRadius;
            float rightWheelVel = (linear + angular * trackWidth / 2) / wheelRadius;
            
            // Convert rad/s to turns/s for ODrive
            float leftTurnsPerSec = leftWheelVel / (2 * (float)Math.PI);
            float rightTurnsPerSec = rightWheelVel / (2 * (float)Math.PI);
            
            // Send to motors
            if (enabled.get() && safety.getCurrentState() == SafetyState.NOMINAL) {
                try {
                    leftMotor.setVelocity(leftTurnsPerSec);
                } catch (MotorException e) {
                    if (!e.getMessage().contains("safety")) {
                        log.warn("Left motor command failed: {}", e.getMessage());
                    }
                }
                
                try {
                    rightMotor.setVelocity(rightTurnsPerSec);
                } catch (MotorException e) {
                    if (!e.getMessage().contains("safety")) {
                        log.warn("Right motor command failed: {}", e.getMessage());
                    }
                }
            }
            
            // Build and publish telemetry
            publishTelemetry(linear, angular, leftTurnsPerSec, rightTurnsPerSec);
            
        } catch (Exception e) {
            log.error("Control loop error", e);
        }
    }
    
    private void publishTelemetry(float linear, float angular, float leftVel, float rightVel) {
        var leftTelem = leftMotor.getTelemetry();
        var rightTelem = rightMotor.getTelemetry();
        
        RobotTelemetry telem = new RobotTelemetry(
            System.currentTimeMillis(),
            linear, angular,
            leftVel, rightVel,
            leftTelem != null ? leftTelem.current() : 0,
            rightTelem != null ? rightTelem.current() : 0,
            leftTelem != null ? leftTelem.position() : 0,
            rightTelem != null ? rightTelem.position() : 0,
            leftMotor.isConnected(),
            rightMotor.isConnected(),
            safety.getCurrentState().name(),
            enabled.get()
        );
        
        // Publish as JSON
        String json = telem.toJson();
        telemetryPub.send(json.getBytes());
        
        if (onTelemetry != null) {
            try { onTelemetry.accept(telem); } catch (Exception ignored) {}
        }
    }
    
    // ==================== TELEMETRY ====================
    
    public record RobotTelemetry(
        long timestamp,
        float linearVelocity,
        float angularVelocity,
        float leftWheelVelocity,
        float rightWheelVelocity,
        float leftCurrent,
        float rightCurrent,
        float leftPosition,
        float rightPosition,
        boolean leftConnected,
        boolean rightConnected,
        String safetyState,
        boolean enabled
    ) {
        public String toJson() {
            return "{" +
                "\"timestamp\":" + timestamp + "," +
                "\"linear_velocity\":" + linearVelocity + "," +
                "\"angular_velocity\":" + angularVelocity + "," +
                "\"left_wheel_velocity\":" + leftWheelVelocity + "," +
                "\"right_wheel_velocity\":" + rightWheelVelocity + "," +
                "\"left_current\":" + leftCurrent + "," +
                "\"right_current\":" + rightCurrent + "," +
                "\"left_position\":" + leftPosition + "," +
                "\"right_position\":" + rightPosition + "," +
                "\"left_connected\":" + leftConnected + "," +
                "\"right_connected\":" + rightConnected + "," +
                "\"safety_state\":\"" + safetyState + "\"," +
                "\"enabled\":" + enabled +
                "}";
        }
    }
    
    // ==================== BUILDER ====================
    
    public static class Builder {
        // Motors
        private String leftNodeId = "pico-left";
        private String rightNodeId = "pico-right";
        private String leftAddress;
        private String rightAddress;
        private int leftPort = 5580;
        private int rightPort = 5580;
        
        // Geometry
        private float trackWidth = 0.4f;     // meters
        private float wheelRadius = 0.1f;    // meters
        
        // Limits
        private float maxLinearSpeed = 2.0f;   // m/s
        private float maxAngularSpeed = 3.0f;  // rad/s
        
        /**
         * Set left motor by node ID (auto-discovered).
         */
        public Builder leftMotor(String nodeId) {
            this.leftNodeId = nodeId;
            this.leftAddress = null;
            return this;
        }
        
        /**
         * Set left motor by direct address.
         */
        public Builder leftMotor(String address, int port) {
            this.leftAddress = address;
            this.leftPort = port;
            return this;
        }
        
        /**
         * Set right motor by node ID (auto-discovered).
         */
        public Builder rightMotor(String nodeId) {
            this.rightNodeId = nodeId;
            this.rightAddress = null;
            return this;
        }
        
        /**
         * Set right motor by direct address.
         */
        public Builder rightMotor(String address, int port) {
            this.rightAddress = address;
            this.rightPort = port;
            return this;
        }
        
        /**
         * Set robot geometry.
         */
        public Builder geometry(float trackWidth, float wheelRadius) {
            this.trackWidth = trackWidth;
            this.wheelRadius = wheelRadius;
            return this;
        }
        
        /**
         * Set maximum speeds.
         */
        public Builder maxSpeed(float linear, float angular) {
            this.maxLinearSpeed = linear;
            this.maxAngularSpeed = angular;
            return this;
        }
        
        /**
         * Build and start the robot.
         */
        public JetsonDriveRobot go() {
            JetsonDriveRobot robot = new JetsonDriveRobot(this);
            robot.start();
            robot.setEnabled(true);
            return robot;
        }
    }
    
    // ==================== MAIN (EXAMPLE) ====================
    
    public static void main(String[] args) throws Exception {
        log.info("=== Jetson Drive Robot Example ===");
        
        // Parse command line for motor addresses
        String leftAddr = args.length > 0 ? args[0] : "10.0.1.127";
        String rightAddr = args.length > 1 ? args[1] : "10.0.1.128";
        int port = 5580;
        
        log.info("Connecting to motors: {} and {}", leftAddr, rightAddr);
        
        try (JetsonDriveRobot robot = JetsonDriveRobot.create()
                .leftMotor(leftAddr, port)
                .rightMotor(rightAddr, port)
                .geometry(0.4f, 0.1f)  // 40cm track, 10cm wheel radius
                .maxSpeed(1.0f, 2.0f)  // 1 m/s max linear, 2 rad/s max angular
                .go()) {
            
            robot.onTelemetry(telem -> {
                System.out.printf("\rLinear: %.2f m/s | Angular: %.2f rad/s | Left: %.2f A | Right: %.2f A | %s",
                    telem.linearVelocity(), telem.angularVelocity(),
                    telem.leftCurrent(), telem.rightCurrent(),
                    telem.safetyState());
            });
            
            log.info("Robot ready! Commands: w=forward, s=back, a=left, d=right, space=stop, q=quit");
            
            // Simple keyboard control
            java.io.BufferedReader reader = new java.io.BufferedReader(
                new java.io.InputStreamReader(System.in));
            
            while (true) {
                String line = reader.readLine();
                if (line == null || line.equals("q")) break;
                
                switch (line.toLowerCase()) {
                    case "w" -> robot.forward(0.5f);
                    case "s" -> robot.backward(0.5f);
                    case "a" -> robot.turnLeft(1.0f);
                    case "d" -> robot.turnRight(1.0f);
                    case " ", "" -> robot.stop();
                    case "e" -> robot.setEnabled(!robot.isEnabled());
                }
            }
            
            log.info("Shutting down...");
        }
    }
}

