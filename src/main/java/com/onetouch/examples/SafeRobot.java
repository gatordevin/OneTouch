package com.onetouch.examples;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.OneTouch;
import com.onetouch.reliable.CommunicationMonitor;
import com.onetouch.reliable.ReliableCommandChannel;
import com.onetouch.reliable.SafetyController;

/**
 * SafeRobot - Production-ready robot with safety features.
 * 
 * Features:
 * - Reliable command delivery (guaranteed ACK)
 * - Communication health monitoring  
 * - Safety controller with watchdog
 * - Graceful degradation
 * - Emergency stop
 * 
 * Run:
 *   Robot:      gradlew run -PmainClass=com.onetouch.examples.SafeRobot
 *   Controller: gradlew run -PmainClass=com.onetouch.examples.SafeRobot -Pargs=controller
 */
public class SafeRobot {
    
    private static final Logger log = LoggerFactory.getLogger(SafeRobot.class);
    
    public static void main(String[] args) throws Exception {
        String role = args.length > 0 ? args[0] : "robot";
        
        if (role.equals("controller")) {
            new Controller().run();
        } else {
            new Robot().run();
        }
    }
    
    // ==================== ROBOT ====================
    
    static class Robot {
        private final Logger log = LoggerFactory.getLogger(Robot.class);
        
        // State
        private float x = 0, y = 0, heading = 0;
        private float leftPower = 0, rightPower = 0;
        private String status = "READY";
        
        void run() throws Exception {
            log.info("🤖 Starting Safe Robot...");
            
            try (var ctx = OneTouch.context()) {
                var json = OneTouch.jsonSerializer();
                
                // 1. Setup health monitoring
                var monitor = new CommunicationMonitor(50);
                var cmdHealth = monitor.registerChannel(
                    CommunicationMonitor.ChannelConfig.forCommands("commands"));
                
                // 2. Setup safety controller
                var safety = new SafetyController(monitor);
                safety.setCommandWatchdogTimeout(500); // 500ms without commands = SAFE_STOP
                
                safety.onState(SafetyController.SafetyState.SAFE_STOP, (state, reason) -> {
                    leftPower = 0;
                    rightPower = 0;
                    status = "SAFE_STOP: " + reason.description();
                    log.warn("⚠️ {}", status);
                });
                
                safety.onState(SafetyController.SafetyState.EMERGENCY_STOP, (state, reason) -> {
                    leftPower = 0;
                    rightPower = 0;
                    status = "E-STOP: " + reason.description();
                    log.error("🛑 {}", status);
                });
                
                // 3. Command server (reliable delivery)
                var cmdServer = new ReliableCommandChannel.Server(ctx, "tcp://*:5580", monitor)
                    .onCommand(cmd -> {
                        safety.commandReceived();
                        cmdHealth.recordMessage();
                        
                        // Check if command allowed in current safety state
                        if (!safety.isCommandAllowed(cmd.commandType())) {
                            return ReliableCommandChannel.CommandResult.fail(
                                "Command not allowed in " + safety.getCurrentState());
                        }
                        
                        switch (cmd.commandType()) {
                            case "DRIVE" -> {
                                String[] parts = cmd.payloadAsString().split(",");
                                float reqLeft = Float.parseFloat(parts[0]);
                                float reqRight = Float.parseFloat(parts[1]);
                                
                                // Apply safety speed limits
                                leftPower = (float) safety.limitSpeed(reqLeft);
                                rightPower = (float) safety.limitSpeed(reqRight);
                                status = "DRIVING";
                                log.info("🚗 L={:.2f} R={:.2f} (limited by {})", 
                                    leftPower, rightPower, safety.getCurrentState());
                            }
                            case "STOP" -> {
                                leftPower = 0;
                                rightPower = 0;
                                status = "STOPPED";
                                log.info("🛑 Stopped");
                            }
                            case "ESTOP" -> {
                                safety.emergencyStop("Remote E-STOP");
                            }
                            case "RESET" -> {
                                if (safety.reset()) {
                                    status = "READY";
                                    log.info("✅ Reset successful");
                                } else {
                                    return ReliableCommandChannel.CommandResult.fail("Reset failed");
                                }
                            }
                            case "STATUS" -> {
                                return ReliableCommandChannel.CommandResult.ok(
                                    String.format("x=%.1f y=%.1f h=%.1f state=%s safety=%s", 
                                        x, y, heading, status, safety.getCurrentState()));
                            }
                        }
                        return ReliableCommandChannel.CommandResult.ok();
                    });
                
                // 4. Telemetry publisher
                var telemetry = ctx.publisher("robot/telemetry").bind("tcp://*:5581");
                
                // 5. Start monitoring
                monitor.start();
                safety.start();
                
                log.info("✅ Safe Robot ready!");
                log.info("   Commands: tcp://*:5580 (reliable)");
                log.info("   Telemetry: tcp://*:5581 (pub/sub)");
                
                // 6. Main loop
                long lastTelemetry = 0;
                while (true) {
                    // Physics update
                    float dt = 0.02f;
                    float speed = (leftPower + rightPower) / 2f;
                    float turn = (rightPower - leftPower) * 90f;
                    heading += turn * dt;
                    x += speed * Math.cos(Math.toRadians(heading)) * dt * 5;
                    y += speed * Math.sin(Math.toRadians(heading)) * dt * 5;
                    
                    // Telemetry at 20Hz
                    long now = System.currentTimeMillis();
                    if (now - lastTelemetry > 50) {
                        lastTelemetry = now;
                        var data = new TelemetryData(x, y, heading, leftPower, rightPower, 
                            status, safety.getCurrentState().name(), now);
                        telemetry.send(json.serialize(data));
                    }
                    
                    Thread.sleep(20);
                }
            }
        }
    }
    
    // ==================== CONTROLLER ====================
    
    static class Controller {
        private final Logger log = LoggerFactory.getLogger(Controller.class);
        
        void run() throws Exception {
            log.info("🎮 Starting Safe Controller...");
            
            try (var ctx = OneTouch.context()) {
                var json = OneTouch.jsonSerializer();
                
                // 1. Connect to robot
                var cmdClient = new ReliableCommandChannel.Client(
                    ctx, "tcp://localhost:5580", 1000, 3, null);
                
                // 2. Subscribe to telemetry
                ctx.subscriber("robot/telemetry")
                    .connect("tcp://localhost:5581")
                    .onMessage(msg -> {
                        var t = json.deserialize(msg.payload(), TelemetryData.class);
                        System.out.printf("\r📊 (%.1f, %.1f) %.0f° | L:%.1f R:%.1f | %s [%s]     ",
                            t.x, t.y, t.heading, t.leftPower, t.rightPower, t.status, t.safetyState);
                    });
                
                log.info("✅ Connected! Running test sequence...\n");
                Thread.sleep(500);
                
                // 3. Test sequence
                sendCmd(cmdClient, "STATUS", "");
                Thread.sleep(500);
                
                sendCmd(cmdClient, "DRIVE", "0.5,0.5");  // Forward
                Thread.sleep(2000);
                
                sendCmd(cmdClient, "DRIVE", "0.3,-0.3"); // Turn
                Thread.sleep(1000);
                
                sendCmd(cmdClient, "DRIVE", "1.0,1.0");  // Fast (may be limited)
                Thread.sleep(2000);
                
                sendCmd(cmdClient, "STOP", "");
                Thread.sleep(500);
                
                // Test E-STOP
                log.info("\n⚠️ Testing Emergency Stop...");
                sendCmd(cmdClient, "ESTOP", "");
                Thread.sleep(1000);
                
                // Try to drive (should fail)
                sendCmd(cmdClient, "DRIVE", "0.5,0.5");
                Thread.sleep(500);
                
                // Reset
                sendCmd(cmdClient, "RESET", "");
                Thread.sleep(500);
                
                // Should work now
                sendCmd(cmdClient, "DRIVE", "0.3,0.3");
                Thread.sleep(1000);
                
                sendCmd(cmdClient, "STOP", "");
                sendCmd(cmdClient, "STATUS", "");
                
                Thread.sleep(1000);
                log.info("\n\n✅ Test complete!");
            }
        }
        
        void sendCmd(ReliableCommandChannel.Client client, String type, String payload) {
            var result = client.send(type, payload);
            String status = result.acknowledged() ? "✓ ACK" : "✗ FAIL";
            String msg = result.message() != null ? " (" + result.message() + ")" : "";
            log.info("→ {} {} {}{}", type, payload, status, msg);
        }
    }
    
    // ==================== DATA ====================
    
    record TelemetryData(
        float x, float y, float heading,
        float leftPower, float rightPower,
        String status, String safetyState,
        long timestamp
    ) {}
}

