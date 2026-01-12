package com.onetouch.robot.examples;

import com.onetouch.proto.DriveState;
import com.onetouch.robot.DriveRobot;
import com.onetouch.robot.slam.SlamBridge;

/**
 * Example: Two-wheel robot running on Jetson Nano.
 * 
 * Run on Jetson:
 *   ./gradlew run -PmainClass=com.onetouch.robot.examples.JetsonRobot
 *   ./gradlew run -PmainClass=com.onetouch.robot.examples.JetsonRobot -Pargs="--demo"
 */
public class JetsonRobot {
    
    public static void main(String[] args) throws Exception {
        
        // ============ CREATE ROBOT (simplified API!) ============
        
        var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102")
            .name("jetson-bot")
            .wheels(0.4f, 0.08f)              // trackWidth, wheelRadius
            .maxSpeed(1.5f, 2.0f)             // linear, angular
            // Or use a preset:
            // .preset(DriveRobot.WheelPreset.STANDARD)
            .go();  // Creates, starts, and enables!
        
        // Add callbacks
        robot.onTelemetry(telemetry -> {
            if (telemetry.getState() == DriveState.DRIVE_ERROR) {
                System.err.println("⚠️ Motor error detected");
            }
        });
        
        robot.onStateUpdate(state -> {
            System.out.printf("\r📍 (%.2f, %.2f) %.1f° conf=%.0f%%   ",
                state.x(), state.y(), Math.toDegrees(state.theta()),
                state.confidence() * 100);
        });
        
        // ============ OPTIONAL: SLAM ============
        
        if (hasArg(args, "--slam")) {
            var slamBridge = new SlamBridge()
                .configure("localhost", 5700, 5701)
                .subscribeToPoses(pose -> {
                    robot.updateSlam(pose);
                    if (!pose.isReliable()) {
                        System.err.println("\n⚠️ SLAM tracking lost!");
                    }
                });
            System.out.println("📍 SLAM enabled");
        } else {
            System.out.println("📍 Open-loop mode (run with --slam to enable SLAM)");
        }
        
        System.out.println("\n✅ Robot ready!");
        System.out.println("   Control from laptop:");
        System.out.println("     RemoteController.create(\"<jetson-ip>\").go()");
        System.out.println();
        
        // ============ MAIN LOOP ============
        
        if (hasArg(args, "--demo")) {
            runDemo(robot);
        } else {
            // Wait for remote commands
            while (robot.isRunning()) {
                Thread.sleep(1000);
            }
        }
        
        robot.close();
    }
    
    static void runDemo(DriveRobot robot) throws Exception {
        System.out.println("🎬 Running demo...\n");
        
        System.out.println("→ Forward");
        robot.forward(0.5f);
        Thread.sleep(2000);
        
        System.out.println("↺ Turn left");
        robot.turnLeft(1.0f);
        Thread.sleep(1000);
        
        System.out.println("→ Forward");
        robot.forward(0.5f);
        Thread.sleep(2000);
        
        System.out.println("↷ Arc right");
        robot.arc(0.3f, -0.5f);
        Thread.sleep(2000);
        
        System.out.println("■ Stop");
        robot.stop();
        
        // Autonomous if SLAM available
        if (robot.hasReliablePose()) {
            System.out.println("\n🎯 Going back to origin");
            robot.goTo(0, 0);
            while (!robot.isAtTarget()) Thread.sleep(100);
            System.out.println("✅ Reached origin!");
        }
        
        System.out.println("\n✅ Demo complete!");
    }
    
    static boolean hasArg(String[] args, String arg) {
        for (String a : args) if (a.equals(arg)) return true;
        return false;
    }
}
