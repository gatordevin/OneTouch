package com.onetouch.robot.testing;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Responder;
import com.onetouch.proto.WheelCommand;
import com.onetouch.proto.WheelFeedback;
import com.onetouch.proto.WheelState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Mock Arduino for testing without hardware.
 * 
 * Simulates an Arduino + ODrive responding to WheelCommand messages
 * with realistic WheelFeedback (with optional noise/lag).
 * 
 * <pre>{@code
 * // Terminal 1: Start mock Arduinos
 * MockArduino.main(new String[]{});
 * 
 * // Terminal 2: Run robot
 * var robot = DriveRobot.localhost().go();
 * robot.drive(0.5f, 0);
 * }</pre>
 * 
 * Or run directly:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.MockArduino
 */
public class MockArduino implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(MockArduino.class);
    
    private final String wheelId;
    private final int port;
    private final OneTouchContext ctx;
    private final Responder responder;
    private final AtomicBoolean running = new AtomicBoolean(true);
    
    // Simulation state
    private float currentRps = 0;
    private float targetRps = 0;
    private final float maxAcceleration;  // RPS per second
    private final float noise;
    private final Random random = new Random();
    private long lastUpdateTime = System.currentTimeMillis();
    
    // Stats
    private long commandsReceived = 0;
    
    public MockArduino(String wheelId, int port) {
        this(wheelId, port, 20f, 0.05f);  // Default: 20 RPS/s accel, 5% noise
    }
    
    public MockArduino(String wheelId, int port, float maxAcceleration, float noise) {
        this.wheelId = wheelId;
        this.port = port;
        this.maxAcceleration = maxAcceleration;
        this.noise = noise;
        this.ctx = OneTouchContext.create();
        
        this.responder = ctx.responder()
            .bind("tcp://*:" + port);
        
        // Handle incoming commands
        responder.onRequest(this::handleCommand);
        
        log.info("🤖 MockArduino [{}] listening on port {}", wheelId, port);
    }
    
    private byte[] handleCommand(byte[] data) {
        try {
            WheelCommand cmd = WheelCommand.parseFrom(data);
            commandsReceived++;
            
            // Update target
            targetRps = cmd.getTargetRps();
            
            // Simulate motor dynamics (can't instantly change speed)
            updateSimulation();
            
            // Build response
            WheelFeedback feedback = WheelFeedback.newBuilder()
                .setWheelId(wheelId)
                .setTimestamp(System.currentTimeMillis())
                .setActualRps(currentRps + (float)(random.nextGaussian() * noise * currentRps))
                .setCurrent(Math.abs(currentRps) * 0.5f + random.nextFloat() * 0.1f)  // Fake current
                .setTemperature(25f + Math.abs(currentRps) * 0.5f)  // Fake temp
                .setBusVoltage(24f + random.nextFloat() * 0.5f)
                .setErrorCode(0)
                .setState(currentRps == 0 ? WheelState.WHEEL_IDLE : WheelState.WHEEL_RUNNING)
                .build();
            
            // Log occasionally
            if (commandsReceived % 50 == 0) {
                log.info("[{}] cmd={:.2f} actual={:.2f} RPS ({} cmds)", 
                    wheelId, targetRps, currentRps, commandsReceived);
            }
            
            return feedback.toByteArray();
            
        } catch (InvalidProtocolBufferException e) {
            log.warn("[{}] Invalid protobuf: {}", wheelId, e.getMessage());
            return WheelFeedback.newBuilder()
                .setWheelId(wheelId)
                .setErrorCode(1)
                .build()
                .toByteArray();
        }
    }
    
    private void updateSimulation() {
        long now = System.currentTimeMillis();
        float dt = (now - lastUpdateTime) / 1000f;
        lastUpdateTime = now;
        
        // Simulate motor acceleration limit
        float error = targetRps - currentRps;
        float maxChange = maxAcceleration * dt;
        
        if (Math.abs(error) <= maxChange) {
            currentRps = targetRps;
        } else {
            currentRps += Math.signum(error) * maxChange;
        }
    }
    
    @Override
    public void close() {
        running.set(false);
        ctx.close();
        log.info("🛑 MockArduino [{}] stopped", wheelId);
    }
    
    // ==================== MAIN ====================
    
    /**
     * Run two mock Arduinos (left on 5000, right on 5001).
     */
    public static void main(String[] args) throws Exception {
        int leftPort = 5000;
        int rightPort = 5001;
        
        // Parse args
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--left-port") && i + 1 < args.length) {
                leftPort = Integer.parseInt(args[++i]);
            } else if (args[i].equals("--right-port") && i + 1 < args.length) {
                rightPort = Integer.parseInt(args[++i]);
            }
        }
        
        System.out.println("╔══════════════════════════════════════════════╗");
        System.out.println("║         Mock Arduino Simulator               ║");
        System.out.println("╠══════════════════════════════════════════════╣");
        System.out.println("║  Simulates Arduino + ODrive wheel control    ║");
        System.out.println("╚══════════════════════════════════════════════╝");
        System.out.println();
        
        try (
            MockArduino left = new MockArduino("left", leftPort);
            MockArduino right = new MockArduino("right", rightPort)
        ) {
            System.out.println("✅ Mock Arduinos running!");
            System.out.println("   Left wheel:  tcp://localhost:" + leftPort);
            System.out.println("   Right wheel: tcp://localhost:" + rightPort);
            System.out.println();
            System.out.println("Now run your robot:");
            System.out.println("   var robot = DriveRobot.localhost().port(5000).go();");
            System.out.println();
            System.out.println("Press Ctrl+C to stop...");
            
            // Wait forever
            Thread.currentThread().join();
        }
    }
}



