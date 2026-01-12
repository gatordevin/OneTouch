package com.onetouch.examples;

import com.onetouch.OneTouch;
import com.onetouch.reliable.Heartbeat;
import com.onetouch.serial.BinarySerializer;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Example: Complete Hybrid System
 * 
 * <p>Demonstrates the full architecture combining:
 * - Pub-Sub for sensor telemetry (lossy, high-frequency)
 * - Push-Pull for motor commands (reliable, guaranteed)
 * - Request-Reply for configuration queries
 * - Heartbeat monitoring for system health
 * 
 * <p>This simulates a robotics system with:
 * - Sensor nodes publishing IMU/LIDAR data
 * - Control node sending motor commands
 * - Worker nodes executing commands
 * - Health monitor tracking all nodes
 */
public class HybridSystemExample {
    
    // Ports
    private static final String TELEMETRY_PORT = "tcp://*:5555";
    private static final String COMMANDS_PORT = "tcp://*:5556";
    private static final String CONFIG_PORT = "tcp://*:5557";
    private static final String HEARTBEAT_SENSOR = "tcp://*:5600";
    private static final String HEARTBEAT_MOTOR = "tcp://*:5601";
    
    public static void main(String[] args) throws Exception {
        System.out.println("╔══════════════════════════════════════════╗");
        System.out.println("║   OneTouch Hybrid Robotics System Demo   ║");
        System.out.println("╚══════════════════════════════════════════╝\n");
        
        AtomicBoolean running = new AtomicBoolean(true);
        
        try (var ctx = OneTouch.context(2)) { // 2 I/O threads for performance
            
            // ============================================================
            // LAYER 1: Health Monitoring (Paranoid Pirate Pattern)
            // ============================================================
            System.out.println("Starting health monitor...");
            
            var healthMonitor = Heartbeat.monitor(ctx)
                .timeout(2000)
                .onNodeAlive(id -> System.out.println("  [HEALTH] Node online: " + id))
                .onNodeDead(id -> System.out.println("  [HEALTH] ⚠ Node offline: " + id))
                .connect("tcp://localhost:5600", "tcp://localhost:5601")
                .start();
            
            // ============================================================
            // LAYER 2: Telemetry (Pub-Sub, Lossy)
            // ============================================================
            System.out.println("Starting sensor telemetry...");
            
            // Sensor node (publisher)
            var sensorPub = ctx.publisher("telemetry")
                .highWaterMark(10)  // Small buffer - drop old data
                .bind(TELEMETRY_PORT);
            
            // Sensor heartbeat
            var sensorHeartbeat = Heartbeat.sender(ctx, "sensor-node")
                .interval(500)
                .bind(HEARTBEAT_SENSOR)
                .start();
            
            // Telemetry subscriber (visualization/logging)
            ctx.subscriber("telemetry")
                .highWaterMark(10)
                .connect("tcp://localhost:5555")
                .onMessage(msg -> {
                    if (msg.topic().contains("imu")) {
                        double[] values = BinarySerializer.unpackDoubles(msg.payload());
                        System.out.printf("  [IMU] roll=%.2f pitch=%.2f yaw=%.2f%n",
                            values[0], values[1], values[2]);
                    }
                });
            
            // ============================================================
            // LAYER 3: Commands (Push-Pull, Reliable)
            // ============================================================
            System.out.println("Starting command pipeline...");
            
            // Command pusher (control node)
            var commandPusher = ctx.pusher("motor-commands")
                .highWaterMark(100)  // Queue commands if workers busy
                .bind(COMMANDS_PORT);
            
            // Motor heartbeat
            var motorHeartbeat = Heartbeat.sender(ctx, "motor-node")
                .interval(500)
                .bind(HEARTBEAT_MOTOR)
                .start();
            
            // Motor worker (command executor)
            ctx.puller("motor-commands")
                .connect("tcp://localhost:5556")
                .onStringTask(cmd -> {
                    System.out.println("  [MOTOR] Executing: " + cmd);
                    // Simulate motor execution time
                    try { Thread.sleep(100); } catch (InterruptedException e) {}
                });
            
            // ============================================================
            // LAYER 4: Configuration (Request-Reply)
            // ============================================================
            System.out.println("Starting config server...");
            
            ctx.responder()
                .bind(CONFIG_PORT)
                .onStringRequest(query -> switch (query) {
                    case "get-speed-limit" -> "100";
                    case "get-mode" -> "autonomous";
                    case "get-status" -> healthMonitor.getAliveNodes().toString();
                    default -> "UNKNOWN";
                });
            
            var configClient = ctx.requester()
                .timeout(1000)
                .connect("tcp://localhost:5557");
            
            // ============================================================
            // SIMULATION LOOP
            // ============================================================
            System.out.println("\n--- System Running ---\n");
            Thread.sleep(500); // Let everything connect
            
            // Query configuration
            System.out.println("Querying configuration...");
            configClient.request("get-speed-limit")
                .ifPresent(r -> System.out.println("  Speed limit: " + r));
            configClient.request("get-mode")
                .ifPresent(r -> System.out.println("  Mode: " + r));
            System.out.println();
            
            // Simulate system operation
            for (int tick = 0; tick < 10 && running.get(); tick++) {
                System.out.println("--- Tick " + tick + " ---");
                
                // Publish sensor data (high frequency telemetry)
                double roll = Math.random() * 10 - 5;
                double pitch = Math.random() * 10 - 5;
                double yaw = Math.random() * 360;
                sensorPub.send("telemetry.imu", 
                    BinarySerializer.packDoubles(roll, pitch, yaw));
                
                // Send motor commands (reliable, queued)
                commandPusher.send("SET_VELOCITY:" + (50 + tick * 5));
                
                if (tick == 5) {
                    commandPusher.send("ROTATE:90");
                }
                
                Thread.sleep(300);
            }
            
            // ============================================================
            // SHUTDOWN
            // ============================================================
            System.out.println("\n--- Shutting down ---");
            
            // Check final system state
            configClient.request("get-status")
                .ifPresent(r -> System.out.println("Final active nodes: " + r));
            
            sensorHeartbeat.stop();
            motorHeartbeat.stop();
            healthMonitor.stop();
            
            System.out.println("\nSystem shutdown complete.");
        }
    }
}

