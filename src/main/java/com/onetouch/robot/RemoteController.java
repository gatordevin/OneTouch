package com.onetouch.robot;

import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.api.Result;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Requester;
import com.onetouch.core.Subscriber;
import com.onetouch.proto.DriveCommand;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.serial.ProtobufSerializer;

/**
 * Remote controller for DriveRobot.
 * 
 * <h2>Quick Start</h2>
 * <pre>{@code
 * var remote = RemoteController.connect("192.168.1.50").go();
 * remote.drive(0.5f, 0);   // Forward
 * remote.close();
 * }</pre>
 * 
 * <h2>With Callbacks</h2>
 * <pre>{@code
 * var remote = RemoteController.connect("192.168.1.50")
 *     .onTelemetry(t -> System.out.printf("Robot at (%.2f, %.2f)%n", t.getX(), t.getY()))
 *     .go();
 * }</pre>
 */
public class RemoteController implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(RemoteController.class);
    
    private final String robotHost;
    private final int commandPort;
    private final int telemetryPort;
    private final DriveConfig driveConfig;
    
    private final OneTouchContext ctx;
    private final ProtobufSerializer<DriveCommand> cmdSerializer;
    private final ProtobufSerializer<DriveTelemetry> telemetrySerializer;
    
    private Requester commandClient;
    private Subscriber telemetrySub;
    
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicReference<DriveTelemetry> lastTelemetry = new AtomicReference<>();
    
    private Consumer<DriveTelemetry> onTelemetry;
    private final Joystick.Processor joystickProcessor;
    
    // ==================== SIMPLIFIED API ====================
    
    /**
     * Connect to robot.
     * 
     * <pre>{@code
     * var remote = RemoteController.connect("192.168.1.50").go();
     * remote.drive(0.5f, 0);
     * }</pre>
     */
    public static Builder connect(String robotHost) {
        return new Builder(robotHost);
    }
    
    /**
     * Connect to localhost (for testing).
     */
    public static Builder localhost() {
        return new Builder("localhost");
    }
    
    /**
     * Drive the robot.
     * 
     * @param forward Forward speed in m/s
     * @param turn    Turn rate in rad/s (positive = left)
     */
    public Result<Void> drive(float forward, float turn) {
        return setVelocity(forward, turn);
    }
    
    /**
     * Drive forward.
     */
    public Result<Void> forward(float speed) {
        return drive(speed, 0);
    }
    
    /**
     * Drive backward.
     */
    public Result<Void> backward(float speed) {
        return drive(-speed, 0);
    }
    
    /**
     * Turn left.
     */
    public Result<Void> turnLeft(float rate) {
        return drive(0, rate);
    }
    
    /**
     * Turn right.
     */
    public Result<Void> turnRight(float rate) {
        return drive(0, -rate);
    }
    
    // ==================== CONSTRUCTION ====================
    
    private RemoteController(Builder builder) {
        this.robotHost = builder.robotHost;
        this.commandPort = builder.commandPort;
        this.telemetryPort = builder.telemetryPort;
        this.driveConfig = builder.driveConfig;
        this.onTelemetry = builder.onTelemetry;
        this.ctx = OneTouchContext.create();
        this.cmdSerializer = ProtobufSerializer.of(DriveCommand.class);
        this.telemetrySerializer = ProtobufSerializer.of(DriveTelemetry.class);
        this.joystickProcessor = new Joystick.Processor(builder.joystickConfig);
    }
    
    // ==================== LIFECYCLE ====================
    
    /**
     * Start connection (use go() instead for simplified API).
     */
    public RemoteController start() {
        commandClient = ctx.requester()
            .timeout(1000)
            .retries(2)
            .connect(String.format("tcp://%s:%d", robotHost, commandPort));
        
        telemetrySub = ctx.subscriber("telemetry")
            .connect(String.format("tcp://%s:%d", robotHost, telemetryPort))
            .onMessage(msg -> handleTelemetry(msg.payload()));
        
        connected.set(true);
        log.info("✅ Connected to robot at {}", robotHost);
        
        return this;
    }
    
    @Override
    public void close() {
        connected.set(false);
        ctx.close();
        log.info("👋 Disconnected from robot");
    }
    
    // ==================== CONTROL ====================
    
    /**
     * Set velocity.
     */
    public Result<Void> setVelocity(float linear, float angular) {
        if (!connected.get()) {
            return Result.failure("Not connected", Result.ErrorKind.NOT_CONNECTED);
        }
        
        float[] wheelRps = driveConfig.velocityToWheelRps(linear, angular);
        return sendDriveCommand(wheelRps[0], wheelRps[1]);
    }
    
    /**
     * Set wheel speeds directly.
     */
    public Result<Void> setWheelSpeeds(float leftRps, float rightRps) {
        if (!connected.get()) {
            return Result.failure("Not connected", Result.ErrorKind.NOT_CONNECTED);
        }
        return sendDriveCommand(leftRps, rightRps);
    }
    
    /**
     * Stop.
     */
    public Result<Void> stop() {
        return sendDriveCommand(0, 0);
    }
    
    /**
     * Send joystick input.
     */
    public Result<Void> sendJoystick(Joystick.Input input) {
        if (!connected.get()) {
            return Result.failure("Not connected", Result.ErrorKind.NOT_CONNECTED);
        }
        var vel = joystickProcessor.process(input);
        return setVelocity(vel.linearVelocity(), vel.angularVelocity());
    }
    
    private Result<Void> sendDriveCommand(float leftRps, float rightRps) {
        DriveCommand cmd = DriveCommand.newBuilder()
            .setCommandId(UUID.randomUUID().toString())
            .setLeftRps(leftRps)
            .setRightRps(rightRps)
            .setTimestamp(System.currentTimeMillis())
            .build();
        
        var response = commandClient.request(cmd.toByteArray());
        if (response.isEmpty()) {
            return Result.failure("Timeout", Result.ErrorKind.TIMEOUT);
        }
        return Result.success(null);
    }
    
    // ==================== TELEMETRY ====================
    
    public Optional<DriveTelemetry> getTelemetry() {
        return Optional.ofNullable(lastTelemetry.get());
    }
    
    public Optional<float[]> getPosition() {
        return getTelemetry().map(t -> new float[] { t.getX(), t.getY(), t.getTheta() });
    }
    
    public Optional<float[]> getVelocity() {
        return getTelemetry().map(t -> new float[] { t.getLinearVelocity(), t.getAngularVelocity() });
    }
    
    public boolean isConnected() {
        return connected.get();
    }
    
    private void handleTelemetry(byte[] data) {
        try {
            DriveTelemetry telemetry = DriveTelemetry.parseFrom(data);
            lastTelemetry.set(telemetry);
            if (onTelemetry != null) onTelemetry.accept(telemetry);
        } catch (InvalidProtocolBufferException e) {
            log.warn("Failed to parse telemetry: {}", e.getMessage());
        }
    }
    
    // ==================== LEGACY FACTORY ====================
    
    /**
     * Create builder (legacy API).
     */
    public static Builder create(String robotHost) {
        return new Builder(robotHost);
    }
    
    // ==================== BUILDER ====================
    
    /**
     * RemoteController builder.
     */
    public static final class Builder {
        private final String robotHost;
        private int commandPort = 5580;
        private int telemetryPort = 5581;
        private DriveConfig driveConfig = DriveConfig.defaults();
        private Consumer<DriveTelemetry> onTelemetry;
        private Joystick.Config joystickConfig = Joystick.Config.defaults();
        
        Builder(String robotHost) {
            this.robotHost = robotHost;
        }
        
        public Builder commandPort(int port) {
            this.commandPort = port;
            return this;
        }
        
        public Builder telemetryPort(int port) {
            this.telemetryPort = port;
            return this;
        }
        
        public Builder ports(int command, int telemetry) {
            this.commandPort = command;
            this.telemetryPort = telemetry;
            return this;
        }
        
        public Builder driveConfig(DriveConfig config) {
            this.driveConfig = config;
            return this;
        }
        
        /**
         * Set wheel dimensions (needed for velocity conversion).
         */
        public Builder wheels(float trackWidth, float wheelRadius) {
            this.driveConfig = DriveConfig.create("remote")
                .trackWidth(trackWidth)
                .wheelRadius(wheelRadius)
                .build();
            return this;
        }
        
        public Builder onTelemetry(Consumer<DriveTelemetry> callback) {
            this.onTelemetry = callback;
            return this;
        }
        
        public Builder joystickConfig(Joystick.Config config) {
            this.joystickConfig = config;
            return this;
        }
        
        /**
         * Build and start (simplified API).
         */
        public RemoteController go() {
            RemoteController controller = new RemoteController(this);
            controller.start();
            return controller;
        }
        
        /**
         * Build without starting.
         */
        public RemoteController build() {
            return new RemoteController(this);
        }
    }
}
