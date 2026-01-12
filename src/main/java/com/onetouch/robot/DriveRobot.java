package com.onetouch.robot;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Requester;
import com.onetouch.proto.DriveState;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.proto.WheelCommand;
import com.onetouch.proto.WheelFeedback;
import com.onetouch.proto.WheelState;
import com.onetouch.robot.control.PositionController;
import com.onetouch.robot.sensors.SensorData;
import com.onetouch.robot.sensors.SensorHub;
import com.onetouch.serial.ProtobufSerializer;

/**
 * Two-wheel differential drive robot controller.
 * 
 * <h2>Quick Start (3 lines!)</h2>
 * <pre>{@code
 * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102").go();
 * robot.drive(0.5f, 0);   // Forward 0.5 m/s
 * robot.close();
 * }</pre>
 * 
 * <h2>With Configuration</h2>
 * <pre>{@code
 * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102")
 *     .wheels(0.4f, 0.08f)           // trackWidth, wheelRadius
 *     .maxSpeed(2.0f, 3.0f)          // linear, angular
 *     .preset(WheelPreset.STANDARD)  // Or use a preset
 *     .go();
 * 
 * robot.drive(1.0f, 0.5f);  // Forward + turn
 * }</pre>
 * 
 * <h2>For Testing (localhost)</h2>
 * <pre>{@code
 * var robot = DriveRobot.localhost().go();
 * }</pre>
 * 
 * @see <a href="../../proto/onetouch/wheel.proto">wheel.proto</a>
 */
public class DriveRobot implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(DriveRobot.class);
    
    private final DriveConfig config;
    private final OneTouchContext ctx;
    
    // Protobuf serializers
    private final ProtobufSerializer<WheelCommand> wheelCmdSerializer;
    private final ProtobufSerializer<WheelFeedback> wheelFeedbackSerializer;
    private final ProtobufSerializer<DriveTelemetry> telemetrySerializer;
    
    // Communication with Arduinos
    private Requester leftArduino;
    private Requester rightArduino;
    
    // Remote control interface
    private Publisher telemetryPub;
    private com.onetouch.core.Responder cmdResponder;
    
    // Position controller
    private final PositionController positionController;
    
    // Sensors
    private final SensorHub sensors;
    
    // State
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean enabled = new AtomicBoolean(false);
    private final AtomicBoolean estop = new AtomicBoolean(false);
    private final AtomicReference<DriveMode> mode = new AtomicReference<>(DriveMode.OPEN_LOOP);
    
    // Current velocity command
    private final AtomicReference<float[]> currentVelocity = new AtomicReference<>(new float[]{0, 0});
    
    // Last feedback from wheels
    private volatile WheelFeedback lastLeftFeedback;
    private volatile WheelFeedback lastRightFeedback;
    
    // Control loop
    private ScheduledExecutorService controlLoop;
    
    // Odometry state
    private float odomX = 0, odomY = 0, odomTheta = 0;
    private long lastOdomTime = 0;
    
    // Callbacks
    private Consumer<DriveTelemetry> onTelemetry;
    private Consumer<SensorData.FusedState> onStateUpdate;
    
    // ==================== SIMPLIFIED API ====================
    
    /**
     * Connect to robot with two Arduino addresses.
     * 
     * <pre>{@code
     * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102").go();
     * robot.drive(0.5f, 0);
     * }</pre>
     * 
     * @param leftArduino  IP address of left wheel Arduino
     * @param rightArduino IP address of right wheel Arduino
     */
    public static Builder connect(String leftArduino, String rightArduino) {
        return new Builder(leftArduino, rightArduino);
    }
    
    /**
     * Connect to robot with Arduino addresses and port.
     */
    public static Builder connect(String leftArduino, String rightArduino, int port) {
        return new Builder(leftArduino, rightArduino).port(port);
    }
    
    /**
     * Create robot for localhost testing/simulation.
     * 
     * <pre>{@code
     * var robot = DriveRobot.localhost().go();
     * }</pre>
     */
    public static Builder localhost() {
        return new Builder("localhost", "localhost").port(5000);
    }
    
    /**
     * Drive the robot (simplified name for setVelocity).
     * 
     * @param forward Forward speed in m/s (positive = forward)
     * @param turn    Turn rate in rad/s (positive = left)
     */
    public void drive(float forward, float turn) {
        setVelocity(forward, turn);
    }
    
    /**
     * Drive forward at given speed.
     */
    public void forward(float speed) {
        drive(speed, 0);
    }
    
    /**
     * Drive backward at given speed.
     */
    public void backward(float speed) {
        drive(-speed, 0);
    }
    
    /**
     * Turn left (counterclockwise) at given rate.
     */
    public void turnLeft(float rate) {
        drive(0, rate);
    }
    
    /**
     * Turn right (clockwise) at given rate.
     */
    public void turnRight(float rate) {
        drive(0, -rate);
    }
    
    /**
     * Arc turn: forward + turn simultaneously.
     */
    public void arc(float forward, float turn) {
        drive(forward, turn);
    }
    
    // Mock mode flag
    private final boolean mockMode;
    
    // ==================== CONSTRUCTION ====================
    
    private DriveRobot(DriveConfig config) {
        this(config, false);
    }
    
    private DriveRobot(DriveConfig config, boolean mockMode) {
        this.config = config;
        this.mockMode = mockMode;
        this.ctx = OneTouchContext.create();
        
        this.wheelCmdSerializer = ProtobufSerializer.of(WheelCommand.class);
        this.wheelFeedbackSerializer = ProtobufSerializer.of(WheelFeedback.class);
        this.telemetrySerializer = ProtobufSerializer.of(DriveTelemetry.class);
        
        this.positionController = new PositionController(config);
        this.sensors = new SensorHub();
        
        sensors.onStateUpdate(state -> {
            if (onStateUpdate != null) {
                onStateUpdate.accept(state);
            }
        });
        
        log.info("🤖 DriveRobot [{}] created{}", config.name(), mockMode ? " (MOCK MODE)" : "");
    }
    
    // ==================== LIFECYCLE ====================
    
    /**
     * Start the robot (call go() instead for simplified API).
     */
    public DriveRobot start() {
        if (running.compareAndSet(false, true)) {
            if (!mockMode) {
                connectToArduinos();
            } else {
                log.info("🎭 Mock mode: skipping Arduino connections");
            }
            setupRemoteInterface();
            startControlLoop();
            
            log.info("✅ DriveRobot [{}] started{}", config.name(), mockMode ? " (MOCK)" : "");
            if (!mockMode) {
                log.info("   Arduinos: {}:{}, {}:{}", 
                    config.leftArduinoHost(), config.leftArduinoPort(),
                    config.rightArduinoHost(), config.rightArduinoPort());
            }
        }
        return this;
    }
    
    /**
     * Check if running in mock mode.
     */
    public boolean isMockMode() {
        return mockMode;
    }
    
    /**
     * Stop motors (robot stays running).
     */
    public void stop() {
        setVelocity(0, 0);
    }
    
    /**
     * Emergency stop.
     */
    public void emergencyStop(String reason) {
        estop.set(true);
        enabled.set(false);
        sendToLeftWheel(0);
        sendToRightWheel(0);
        log.error("🛑 E-STOP: {}", reason);
    }
    
    /**
     * Reset from emergency stop.
     */
    public boolean reset() {
        if (!estop.get()) return true;
        estop.set(false);
        odomX = odomY = odomTheta = 0;
        log.info("✅ Reset from E-STOP");
        return true;
    }
    
    @Override
    public void close() {
        running.set(false);
        stop();
        
        if (controlLoop != null) {
            controlLoop.shutdown();
            try {
                controlLoop.awaitTermination(1, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        
        sensors.close();
        ctx.close();
        log.info("👋 DriveRobot closed");
    }
    
    // ==================== CONTROL API ====================
    
    /**
     * Set robot velocity.
     * 
     * @param linearVelocity Forward speed in m/s
     * @param angularVelocity Turn rate in rad/s
     */
    public void setVelocity(float linearVelocity, float angularVelocity) {
        mode.set(DriveMode.OPEN_LOOP);
        linearVelocity = config.limitLinear(linearVelocity);
        angularVelocity = config.limitAngular(angularVelocity);
        currentVelocity.set(new float[]{linearVelocity, angularVelocity});
    }
    
    /**
     * Process joystick input.
     */
    public void handleJoystick(Joystick.Input input) {
        var processor = new Joystick.Processor();
        var vel = processor.process(input);
        setVelocity(vel.linearVelocity(), vel.angularVelocity());
        
        if (input.isBPressed()) {
            emergencyStop("Joystick E-STOP");
        }
        if (input.isStartPressed() && estop.get()) {
            reset();
        }
    }
    
    /**
     * Drive to position (requires SLAM).
     */
    public void goTo(float x, float y) {
        if (!hasReliablePose()) {
            log.warn("⚠️ goTo() requires SLAM or IMU feedback");
            return;
        }
        mode.set(DriveMode.CLOSED_LOOP);
        positionController.setTarget(x, y);
        log.info("🎯 Going to ({}, {})", x, y);
    }
    
    public boolean isAtTarget() {
        return positionController.isTargetReached();
    }
    
    public void cancelNavigation() {
        positionController.cancel();
        mode.set(DriveMode.OPEN_LOOP);
        setVelocity(0, 0);
    }
    
    /**
     * Enable/disable motors.
     */
    public void setEnabled(boolean enable) {
        enabled.set(enable);
        if (!enable) {
            sendToLeftWheel(0);
            sendToRightWheel(0);
        }
    }
    
    // ==================== SENSORS ====================
    
    public SensorHub sensors() { return sensors; }
    
    public void updateIMU(SensorData.IMU data) {
        sensors.updateIMU(data);
    }
    
    public void updateSlam(SensorData.SlamPose pose) {
        sensors.updateSlam(pose);
    }
    
    public Optional<SensorData.FusedState> getState() {
        return sensors.getState();
    }
    
    public boolean hasReliablePose() {
        var state = sensors.getState();
        return state.isPresent() && state.get().isReliable();
    }
    
    // ==================== STATUS ====================
    
    public boolean isRunning() { return running.get(); }
    public boolean isEnabled() { return enabled.get(); }
    public boolean isEstopped() { return estop.get(); }
    public DriveMode getMode() { return mode.get(); }
    public DriveConfig getConfig() { return config; }
    
    public Optional<WheelFeedback> getLeftWheelFeedback() { 
        return Optional.ofNullable(lastLeftFeedback); 
    }
    
    public Optional<WheelFeedback> getRightWheelFeedback() { 
        return Optional.ofNullable(lastRightFeedback); 
    }
    
    // ==================== CALLBACKS ====================
    
    public DriveRobot onTelemetry(Consumer<DriveTelemetry> callback) {
        this.onTelemetry = callback;
        return this;
    }
    
    public DriveRobot onStateUpdate(Consumer<SensorData.FusedState> callback) {
        this.onStateUpdate = callback;
        return this;
    }
    
    // ==================== PRIVATE ====================
    
    private void connectToArduinos() {
        int timeout = (int) config.commandTimeout().toMillis();
        
        leftArduino = ctx.requester()
            .timeout(timeout)
            .noRetry()
            .connect(String.format("tcp://%s:%d", config.leftArduinoHost(), config.leftArduinoPort()));
        
        rightArduino = ctx.requester()
            .timeout(timeout)
            .noRetry()
            .connect(String.format("tcp://%s:%d", config.rightArduinoHost(), config.rightArduinoPort()));
    }
    
    private void setupRemoteInterface() {
        telemetryPub = ctx.publisher("telemetry")
            .bind(String.format("tcp://*:%d", config.telemetryPort()));
        
        cmdResponder = ctx.responder()
            .bind(String.format("tcp://*:%d", config.commandPort()));
        cmdResponder.onRequest(this::handleRemoteCommand);
    }
    
    private void startControlLoop() {
        controlLoop = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "drive-control");
            t.setPriority(Thread.MAX_PRIORITY - 1);
            return t;
        });
        
        long periodMs = 1000 / config.controlLoopHz();
        controlLoop.scheduleAtFixedRate(this::controlUpdate, periodMs, periodMs, TimeUnit.MILLISECONDS);
    }
    
    private void controlUpdate() {
        try {
            if (!running.get() || estop.get()) return;
            
            float linearVel, angularVel;
            
            if (mode.get() == DriveMode.CLOSED_LOOP && !positionController.isTargetReached()) {
                var state = sensors.getState().orElse(null);
                if (state != null && state.isReliable()) {
                    var vel = positionController.compute(state);
                    linearVel = vel.linearVelocity();
                    angularVel = vel.angularVelocity();
                } else {
                    linearVel = 0;
                    angularVel = 0;
                    log.warn("⚠️ Lost pose tracking, stopping");
                }
            } else {
                float[] vel = currentVelocity.get();
                linearVel = vel[0];
                angularVel = vel[1];
            }
            
            float[] wheelRps = config.velocityToWheelRps(linearVel, angularVel);
            
            if (enabled.get()) {
                lastLeftFeedback = sendToLeftWheel(wheelRps[0]);
                lastRightFeedback = sendToRightWheel(wheelRps[1]);
            }
            
            updateOdometry(wheelRps[0], wheelRps[1]);
            publishTelemetry(linearVel, angularVel);
            
        } catch (Exception e) {
            log.error("Control loop error", e);
        }
    }
    
    private WheelFeedback sendToLeftWheel(float rps) {
        if (mockMode) {
            return createMockFeedback("left", rps);
        }
        return sendWheelCommand("left", rps, leftArduino);
    }
    
    private WheelFeedback sendToRightWheel(float rps) {
        if (mockMode) {
            return createMockFeedback("right", rps);
        }
        return sendWheelCommand("right", rps, rightArduino);
    }
    
    private WheelFeedback createMockFeedback(String wheelId, float targetRps) {
        // Simulate realistic motor response with slight lag/noise
        float actualRps = targetRps * 0.98f; // 2% efficiency loss simulation
        return WheelFeedback.newBuilder()
            .setWheelId(wheelId)
            .setActualRps(actualRps)
            .setTimestamp(System.currentTimeMillis())
            .setCurrent(Math.abs(targetRps) * 0.5f)  // Simulated current draw
            .setTemperature(35.0f)  // Simulated temperature
            .setBusVoltage(24.0f)   // Simulated bus voltage
            .setErrorCode(0)
            .setState(WheelState.WHEEL_RUNNING)
            .build();
    }
    
    private WheelFeedback sendWheelCommand(String wheelId, float rps, Requester arduino) {
        try {
            WheelCommand cmd = WheelCommand.newBuilder()
                .setCommandId(UUID.randomUUID().toString())
                .setWheelId(wheelId)
                .setTargetRps(rps)
                .setTimestamp(System.currentTimeMillis())
                .build();
            
            var response = arduino.request(cmd.toByteArray());
            if (response.isPresent()) {
                return WheelFeedback.parseFrom(response.get());
            }
        } catch (InvalidProtocolBufferException e) {
            log.warn("Invalid protobuf from {} Arduino", wheelId);
        } catch (Exception e) {
            log.warn("Failed to send to {} Arduino: {}", wheelId, e.getMessage());
        }
        return null;
    }
    
    private void updateOdometry(float leftRps, float rightRps) {
        long now = System.currentTimeMillis();
        if (lastOdomTime > 0) {
            float dt = (now - lastOdomTime) / 1000f;
            
            float actualLeftRps = lastLeftFeedback != null ? lastLeftFeedback.getActualRps() : leftRps;
            float actualRightRps = lastRightFeedback != null ? lastRightFeedback.getActualRps() : rightRps;
            
            float[] vel = config.wheelRpsToVelocity(actualLeftRps, actualRightRps);
            float linearVel = vel[0];
            float angularVel = vel[1];
            
            odomTheta += angularVel * dt;
            odomX += (float)(linearVel * Math.cos(odomTheta) * dt);
            odomY += (float)(linearVel * Math.sin(odomTheta) * dt);
            
            sensors.updateOdometry(new com.onetouch.robot.WheelFeedback.Odometry(
                odomX, odomY, odomTheta, linearVel, angularVel, now
            ));
        }
        lastOdomTime = now;
    }
    
    private byte[] handleRemoteCommand(byte[] data) {
        try {
            var cmd = com.onetouch.proto.DriveCommand.parseFrom(data);
            if (cmd.getLeftRps() != 0 || cmd.getRightRps() != 0) {
                currentVelocity.set(config.wheelRpsToVelocity(cmd.getLeftRps(), cmd.getRightRps()));
            }
            return "OK".getBytes();
        } catch (InvalidProtocolBufferException e) {
            log.warn("Invalid protobuf command: {}", e.getMessage());
            return "ERROR".getBytes();
        }
    }
    
    private void publishTelemetry(float linearVel, float angularVel) {
        var state = sensors.getState().orElse(null);
        
        DriveTelemetry.Builder builder = DriveTelemetry.newBuilder()
            .setRobotId(config.name())
            .setTimestamp(System.currentTimeMillis())
            .setX(state != null ? state.x() : odomX)
            .setY(state != null ? state.y() : odomY)
            .setTheta(state != null ? state.theta() : odomTheta)
            .setLinearVelocity(linearVel)
            .setAngularVelocity(angularVel)
            .setState(toProtoState());
        
        if (lastLeftFeedback != null) builder.setLeftWheel(lastLeftFeedback);
        if (lastRightFeedback != null) builder.setRightWheel(lastRightFeedback);
        
        DriveTelemetry telemetry = builder.build();
        telemetryPub.send(telemetry.toByteArray());
        
        if (onTelemetry != null) onTelemetry.accept(telemetry);
    }
    
    private DriveState toProtoState() {
        if (estop.get()) return DriveState.DRIVE_ESTOP;
        if (!enabled.get()) return DriveState.DRIVE_IDLE;
        
        boolean hasError = (lastLeftFeedback != null && lastLeftFeedback.getErrorCode() != 0)
            || (lastRightFeedback != null && lastRightFeedback.getErrorCode() != 0);
        if (hasError) return DriveState.DRIVE_ERROR;
        
        return DriveState.DRIVE_RUNNING;
    }
    
    // ==================== LEGACY FACTORY ====================
    
    /**
     * Create with full config (legacy API).
     */
    public static DriveRobot create(DriveConfig config) {
        return new DriveRobot(config);
    }
    
    // ==================== TYPES ====================
    
    public enum DriveMode {
        OPEN_LOOP,
        CLOSED_LOOP
    }
    
    /**
     * Common wheel presets.
     */
    public enum WheelPreset {
        /** 4" wheels, 30cm track */
        SMALL(0.30f, 0.05f),
        
        /** 6" wheels, 40cm track (default) */
        STANDARD(0.40f, 0.076f),
        
        /** 8" wheels, 50cm track */
        LARGE(0.50f, 0.10f),
        
        /** 10" wheels, 60cm track */
        XLARGE(0.60f, 0.127f);
        
        public final float trackWidth;
        public final float wheelRadius;
        
        WheelPreset(float trackWidth, float wheelRadius) {
            this.trackWidth = trackWidth;
            this.wheelRadius = wheelRadius;
        }
    }
    
    // ==================== BUILDER ====================
    
    /**
     * Simplified robot builder.
     * 
     * <pre>{@code
     * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102")
     *     .wheels(0.4f, 0.08f)
     *     .maxSpeed(2.0f, 3.0f)
     *     .go();
     * }</pre>
     */
    public static final class Builder {
        private String name = "robot";
        private final String leftHost;
        private final String rightHost;
        private int leftPort = 5000;
        private int rightPort = 5001;
        private int telemetryPort = 5580;
        private int commandPort = 5581;
        private float trackWidth = 0.4f;
        private float wheelRadius = 0.08f;
        private float gearRatio = 1.0f;
        private float maxWheelRps = 10f;
        private float maxLinear = 2f;
        private float maxAngular = 3f;
        private int controlHz = 50;
        private boolean mockMode = false;
        
        Builder(String leftHost, String rightHost) {
            this.leftHost = leftHost;
            this.rightHost = rightHost;
        }
        
        /** Enable mock mode (no hardware connections). */
        public Builder mock() {
            this.mockMode = true;
            return this;
        }
        
        /** Enable or disable mock mode. */
        public Builder mock(boolean enabled) {
            this.mockMode = enabled;
            return this;
        }
        
        /** Set robot name. */
        public Builder name(String name) {
            this.name = name;
            return this;
        }
        
        /** Set Arduino port (same for both). */
        public Builder port(int port) {
            this.leftPort = port;
            this.rightPort = port;
            return this;
        }
        
        /** Set different ports for left and right Arduinos (for localhost testing). */
        public Builder ports(int leftPort, int rightPort) {
            this.leftPort = leftPort;
            this.rightPort = rightPort;
            return this;
        }
        
        /** Set wheel dimensions (trackWidth, wheelRadius in meters). */
        public Builder wheels(float trackWidth, float wheelRadius) {
            this.trackWidth = trackWidth;
            this.wheelRadius = wheelRadius;
            return this;
        }
        
        /** Use a wheel preset. */
        public Builder preset(WheelPreset preset) {
            this.trackWidth = preset.trackWidth;
            this.wheelRadius = preset.wheelRadius;
            return this;
        }
        
        /** Set gear ratio (motor:wheel). */
        public Builder gearRatio(float ratio) {
            this.gearRatio = ratio;
            return this;
        }
        
        /** Set max speeds (linear m/s, angular rad/s). */
        public Builder maxSpeed(float linear, float angular) {
            this.maxLinear = linear;
            this.maxAngular = angular;
            return this;
        }
        
        /** Set max wheel RPS. */
        public Builder maxWheelRps(float rps) {
            this.maxWheelRps = rps;
            return this;
        }
        
        /** Set control loop frequency. */
        public Builder controlHz(int hz) {
            this.controlHz = hz;
            return this;
        }
        
        /** Set telemetry publish port. */
        public Builder telemetryPort(int port) {
            this.telemetryPort = port;
            return this;
        }
        
        /** Set command listen port. */
        public Builder commandPort(int port) {
            this.commandPort = port;
            return this;
        }
        
        /**
         * Build and start the robot (replaces create + start + setEnabled).
         */
        public DriveRobot go() {
            DriveConfig config = new DriveConfig(
                name, trackWidth, wheelRadius, gearRatio,
                maxWheelRps, maxLinear, maxAngular,
                leftHost, leftPort, rightHost, rightPort,
                commandPort, telemetryPort,  // Fixed order: command, telemetry
                Duration.ofMillis(50), controlHz
            );
            
            DriveRobot robot = new DriveRobot(config, mockMode);
            robot.start();
            robot.setEnabled(true);
            return robot;
        }
        
        /**
         * Build without starting (for manual control).
         */
        public DriveRobot build() {
            DriveConfig config = new DriveConfig(
                name, trackWidth, wheelRadius, gearRatio,
                maxWheelRps, maxLinear, maxAngular,
                leftHost, leftPort, rightHost, rightPort,
                commandPort, telemetryPort,  // Fixed order: command, telemetry
                Duration.ofMillis(50), controlHz
            );
            return new DriveRobot(config, mockMode);
        }
    }
}
