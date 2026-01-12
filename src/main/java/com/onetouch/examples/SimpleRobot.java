package com.onetouch.examples;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.OneTouch;
import com.onetouch.reliable.ReliableCommandChannel;

/**
 * SimpleRobot - The simplest possible robot using OneTouch.
 * 
 * This example shows how to create a complete robot control system
 * with just a few lines of code.
 * 
 * Run with: gradlew run -PmainClass=com.onetouch.examples.SimpleRobot
 */
public class SimpleRobot {
    
    private static final Logger log = LoggerFactory.getLogger(SimpleRobot.class);
    
    public static void main(String[] args) throws Exception {
        // Pick a role based on command line args
        String role = args.length > 0 ? args[0] : "robot";
        
        if (role.equals("controller")) {
            runController();
        } else {
            runRobot();
        }
    }
    
    // ==================== ROBOT SIDE ====================
    
    static void runRobot() throws Exception {
        log.info("🤖 Starting Robot...");
        
        try (var ctx = OneTouch.context()) {
            var json = OneTouch.jsonSerializer();
            
            // Robot state
            var state = new RobotState();
            
            // 1. Listen for drive commands (reliable delivery)
            var cmdServer = new ReliableCommandChannel.Server(ctx, "tcp://*:5580", null)
                .onCommand(cmd -> {
                    switch (cmd.commandType()) {
                        case "DRIVE" -> {
                            String[] parts = cmd.payloadAsString().split(",");
                            state.leftPower = Float.parseFloat(parts[0]);
                            state.rightPower = Float.parseFloat(parts[1]);
                            log.info("🚗 Driving: L={}, R={}", state.leftPower, state.rightPower);
                        }
                        case "STOP" -> {
                            state.leftPower = 0;
                            state.rightPower = 0;
                            log.info("🛑 Stopped");
                        }
                        case "STATUS" -> {
                            return ReliableCommandChannel.CommandResult.ok(
                                String.format("pos=%.1f,%.1f heading=%.1f", state.x, state.y, state.heading));
                        }
                    }
                    return ReliableCommandChannel.CommandResult.ok();
                });
            
            // 2. Publish telemetry at 20 Hz
            var telemetry = ctx.publisher("robot/telemetry").bind("tcp://*:5581");
            
            // 3. Simulation loop
            log.info("✅ Robot ready! Waiting for commands on tcp://*:5580");
            
            long lastTelemetry = 0;
            while (true) {
                // Update position based on motor power (simple simulation)
                state.update(0.05f); // 50ms step
                
                // Publish telemetry every 50ms
                long now = System.currentTimeMillis();
                if (now - lastTelemetry > 50) {
                    lastTelemetry = now;
                    telemetry.send(json.serialize(state));
                }
                
                Thread.sleep(50);
            }
        }
    }
    
    // ==================== CONTROLLER SIDE ====================
    
    static void runController() throws Exception {
        log.info("🎮 Starting Controller...");
        
        try (var ctx = OneTouch.context()) {
            var json = OneTouch.jsonSerializer();
            
            // 1. Connect to robot commands
            var cmdClient = new ReliableCommandChannel.Client(
                ctx, "tcp://localhost:5580", 1000, 3, null);
            
            // 2. Subscribe to telemetry
            ctx.subscriber("robot/telemetry")
                .connect("tcp://localhost:5581")
                .onMessage(msg -> {
                    var state = json.deserialize(msg.payload(), RobotState.class);
                    System.out.printf("\r📍 Position: (%.1f, %.1f) Heading: %.1f°   ", 
                        state.x, state.y, state.heading);
                });
            
            log.info("✅ Controller ready! Sending commands...\n");
            
            // 3. Send some test commands
            Thread.sleep(500);
            
            // Drive forward
            log.info("→ Sending: DRIVE forward");
            var result = cmdClient.send("DRIVE", "0.5,0.5");
            log.info("  Response: {}", result.acknowledged() ? "ACK" : "FAILED");
            Thread.sleep(2000);
            
            // Turn right
            log.info("→ Sending: DRIVE turn right");
            result = cmdClient.send("DRIVE", "0.5,-0.5");
            log.info("  Response: {}", result.acknowledged() ? "ACK" : "FAILED");
            Thread.sleep(1000);
            
            // Drive forward again
            log.info("→ Sending: DRIVE forward");
            result = cmdClient.send("DRIVE", "0.8,0.8");
            log.info("  Response: {}", result.acknowledged() ? "ACK" : "FAILED");
            Thread.sleep(2000);
            
            // Stop
            log.info("→ Sending: STOP");
            result = cmdClient.send("STOP", "");
            log.info("  Response: {}", result.acknowledged() ? "ACK" : "FAILED");
            
            // Get status
            Thread.sleep(500);
            log.info("→ Sending: STATUS");
            result = cmdClient.send("STATUS", "");
            log.info("  Status: {}", result.message());
            
            Thread.sleep(2000);
            log.info("\n✅ Controller finished!");
        }
    }
    
    // ==================== DATA CLASSES ====================
    
    static class RobotState {
        public float x = 0, y = 0, heading = 0;
        public float leftPower = 0, rightPower = 0;
        public long timestamp = System.currentTimeMillis();
        
        void update(float dt) {
            // Simple differential drive simulation
            float speed = (leftPower + rightPower) / 2f;
            float turn = (rightPower - leftPower) * 50f; // degrees per second
            
            heading += turn * dt;
            x += speed * Math.cos(Math.toRadians(heading)) * dt * 10;
            y += speed * Math.sin(Math.toRadians(heading)) * dt * 10;
            timestamp = System.currentTimeMillis();
        }
    }
}

