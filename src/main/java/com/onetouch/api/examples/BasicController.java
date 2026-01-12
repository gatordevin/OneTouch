package com.onetouch.api.examples;

import com.onetouch.api.*;

/**
 * Basic Controller Example - Control a robot with type-safe commands.
 * 
 * Run:
 *   Terminal 1: gradlew run -PmainClass=com.onetouch.api.examples.BasicRobot
 *   Terminal 2: gradlew run -PmainClass=com.onetouch.api.examples.BasicController
 */
public class BasicController {
    
    public static void main(String[] args) throws Exception {
        
        // Create controller with telemetry handler
        var controller = Controller.create()
            
            // Handle telemetry - type-safe!
            .onTelemetry(Telemetries.RobotState.class, state -> {
                System.out.printf("\r📍 (%.1f, %.1f) %.0f° | L:%.1f R:%.1f | %s    ",
                    state.x(), state.y(), state.heading(),
                    state.leftPower(), state.rightPower(),
                    state.safetyState());
            })
            
            .build();
        
        // Connect to robot
        controller.start();
        System.out.println("✅ Controller connected!\n");
        
        Thread.sleep(500);
        
        // Send commands - type-safe! No string parsing!
        System.out.println("\n→ Driving forward...");
        var result = controller.send(Commands.Drive.forward(0.5f));
        printResult(result);
        Thread.sleep(2000);
        
        System.out.println("\n→ Turning right...");
        result = controller.send(Commands.Drive.turnRight(0.3f));
        printResult(result);
        Thread.sleep(1000);
        
        System.out.println("\n→ Driving forward fast...");
        result = controller.send(new Commands.Drive(0.8f, 0.8f));
        printResult(result);
        Thread.sleep(2000);
        
        System.out.println("\n→ Stopping...");
        result = controller.send(new Commands.Stop());
        printResult(result);
        
        System.out.println("\n→ Getting status...");
        result = controller.send(new Commands.Status());
        printResult(result);
        
        Thread.sleep(1000);
        System.out.println("\n\n✅ Done! Stats: " + controller.getStats());
        
        controller.close();
    }
    
    static void printResult(Result<String> result) {
        if (result.isSuccess()) {
            System.out.println("   ✓ " + result.get());
        } else {
            System.out.println("   ✗ " + result.message());
        }
    }
}

