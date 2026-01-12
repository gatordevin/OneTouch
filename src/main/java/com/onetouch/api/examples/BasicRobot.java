package com.onetouch.api.examples;

import com.onetouch.api.*;

/**
 * Basic Robot Example - The simplest possible robot.
 * 
 * This demonstrates the new type-safe API with minimal boilerplate.
 * 
 * Run:
 *   Terminal 1: gradlew run -PmainClass=com.onetouch.api.examples.BasicRobot
 *   Terminal 2: gradlew run -PmainClass=com.onetouch.api.examples.BasicController
 */
public class BasicRobot {
    
    // Robot state
    static float x = 0, y = 0, heading = 0;
    static float leftPower = 0, rightPower = 0;
    
    public static void main(String[] args) throws Exception {
        
        // Create robot with type-safe command handlers
        var robot = Robot.create("basic-robot")
            
            // Handle drive command - fully typed!
            .onCommand(Commands.Drive.class, cmd -> {
                leftPower = cmd.left();
                rightPower = cmd.right();
                System.out.printf("🚗 Driving: L=%.2f R=%.2f%n", leftPower, rightPower);
            })
            
            // Handle stop command
            .onCommand(Commands.Stop.class, cmd -> {
                leftPower = 0;
                rightPower = 0;
                System.out.println("🛑 Stopped");
            })
            
            // Handle status request - return a value
            .onCommandWithResult(Commands.Status.class, cmd -> {
                return Result.success(String.format("pos=(%.1f,%.1f) heading=%.1f", x, y, heading));
            })
            
            .build();
        
        // Start accepting commands
        robot.start();
        System.out.println("✅ Robot ready! Waiting for commands...\n");
        
        // Main loop - update physics and publish telemetry
        while (robot.isRunning()) {
            // Simple physics
            float dt = 0.05f;
            float speed = (leftPower + rightPower) / 2f;
            float turn = (rightPower - leftPower) * 50f;
            
            heading += turn * dt;
            x += speed * Math.cos(Math.toRadians(heading)) * dt * 5;
            y += speed * Math.sin(Math.toRadians(heading)) * dt * 5;
            
            // Publish telemetry - type-safe!
            robot.publish(new Telemetries.RobotState(
                x, y, heading,
                leftPower, rightPower,
                "RUNNING",
                robot.getSafetyState().name(),
                100f  // battery
            ));
            
            Thread.sleep(50);
        }
    }
}

