package com.onetouch.api.examples;

import com.onetouch.api.*;

/**
 * Production Robot Example - Robot with full safety features.
 * 
 * Demonstrates:
 * - Custom configuration
 * - Safety controller integration
 * - Speed limiting
 * - Emergency stop handling
 * 
 * Run:
 *   Terminal 1: gradlew run -PmainClass=com.onetouch.api.examples.ProductionRobot
 *   Terminal 2: gradlew run -PmainClass=com.onetouch.api.examples.ProductionController
 */
public class ProductionRobot {
    
    static float x = 0, y = 0, heading = 0;
    static float leftPower = 0, rightPower = 0;
    
    public static void main(String[] args) throws Exception {
        
        // Custom configuration for production
        var config = RobotConfig.builder("production-robot")
            .ports(5580, 5581)
            .telemetryRate(20)        // 20 Hz telemetry
            .withSafety()             // Enable safety controller
            .withMonitoring()         // Enable health monitoring
            .maxSpeed(0.8f)           // Limit max speed
            .degradedSpeed(0.3f)      // Speed when degraded
            .build();
        
        // Create robot - we need to declare it first to avoid self-reference
        Robot robot;
        Robot.Builder robotBuilder = Robot.create(config)
            
            .onCommand(Commands.Drive.class, cmd -> {
                // Speed will be limited in the handler
                float requestedLeft = cmd.left();
                float requestedRight = cmd.right();
                leftPower = Math.max(-config.maxSpeed(), Math.min(config.maxSpeed(), requestedLeft));
                rightPower = Math.max(-config.maxSpeed(), Math.min(config.maxSpeed(), requestedRight));
                
                System.out.printf("🚗 Drive: L=%.2f R=%.2f (requested: %.2f, %.2f)%n",
                    leftPower, rightPower, requestedLeft, requestedRight);
            })
            
            .onCommand(Commands.Stop.class, cmd -> {
                leftPower = 0;
                rightPower = 0;
                System.out.println("🛑 Stopped");
            })
            
            .onCommand(Commands.MoveTo.class, cmd -> {
                System.out.printf("📍 Move to: (%.1f, %.1f)%n", cmd.x(), cmd.y());
                // In real robot, would start path planning here
            })
            
            .onCommandWithResult(Commands.Status.class, cmd -> {
                return Result.success(String.format(
                    "pos=(%.1f,%.1f) heading=%.1f",
                    x, y, heading));
            });
        
        robot = robotBuilder.build();
        
        robot.start();
        System.out.println("✅ Production robot ready!");
        System.out.println("   Safety: " + robot.getSafetyState());
        System.out.println("   Max Speed: " + config.maxSpeed());
        System.out.println();
        
        // Main loop
        while (robot.isRunning()) {
            // Only move if safe
            if (robot.isSafe()) {
                float dt = 0.05f;
                float speed = (leftPower + rightPower) / 2f;
                float turn = (rightPower - leftPower) * 50f;
                
                heading += turn * dt;
                x += speed * Math.cos(Math.toRadians(heading)) * dt * 5;
                y += speed * Math.sin(Math.toRadians(heading)) * dt * 5;
            } else {
                // Force stop when not safe
                leftPower = 0;
                rightPower = 0;
            }
            
            // Publish telemetry
            robot.publish(new Telemetries.RobotState(
                x, y, heading,
                leftPower, rightPower,
                robot.isSafe() ? "RUNNING" : "STOPPED",
                robot.getSafetyState().name(),
                100f
            ));
            
            Thread.sleep(50);
        }
    }
}

