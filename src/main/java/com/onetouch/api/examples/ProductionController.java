package com.onetouch.api.examples;

import com.onetouch.api.*;

/**
 * Production Controller Example - Controller with error handling.
 * 
 * Demonstrates:
 * - Result handling with pattern matching
 * - Emergency stop
 * - Reset after E-stop
 * 
 * Run:
 *   Terminal 1: gradlew run -PmainClass=com.onetouch.api.examples.ProductionRobot
 *   Terminal 2: gradlew run -PmainClass=com.onetouch.api.examples.ProductionController
 */
public class ProductionController {
    
    public static void main(String[] args) throws Exception {
        
        var controller = Controller.create()
            .onTelemetry(Telemetries.RobotState.class, state -> {
                System.out.printf("\r📊 (%.1f,%.1f) %.0f° [%s] %s    ",
                    state.x(), state.y(), state.heading(),
                    state.safetyState(), state.state());
            })
            .build();
        
        controller.start();
        System.out.println("✅ Controller connected!\n");
        Thread.sleep(500);
        
        // Test sequence
        
        // 1. Normal driving
        System.out.println("\n=== Normal Operation ===");
        sendAndLog(controller, Commands.Drive.forward(0.5f));
        Thread.sleep(2000);
        
        sendAndLog(controller, new Commands.Drive(0.3f, -0.3f)); // Turn
        Thread.sleep(1000);
        
        // 2. Try to exceed speed limit
        System.out.println("\n=== Speed Limit Test (request 1.0, should be limited) ===");
        sendAndLog(controller, new Commands.Drive(1.0f, 1.0f));
        Thread.sleep(1000);
        
        // 3. Emergency stop
        System.out.println("\n=== Emergency Stop Test ===");
        sendAndLog(controller, new Commands.EmergencyStop("Test E-STOP"));
        Thread.sleep(1000);
        
        // 4. Try to drive during E-stop (should fail)
        System.out.println("\n=== Try to drive during E-STOP (should fail) ===");
        sendAndLog(controller, Commands.Drive.forward(0.5f));
        Thread.sleep(500);
        
        // 5. Reset
        System.out.println("\n=== Reset ===");
        sendAndLog(controller, new Commands.Reset());
        Thread.sleep(500);
        
        // 6. Drive again (should work now)
        System.out.println("\n=== Drive after Reset (should work) ===");
        sendAndLog(controller, Commands.Drive.forward(0.3f));
        Thread.sleep(1000);
        
        // 7. Stop
        sendAndLog(controller, new Commands.Stop());
        
        // 8. Final status
        System.out.println("\n=== Final Status ===");
        sendAndLog(controller, new Commands.Status());
        
        Thread.sleep(1000);
        System.out.println("\n\n✅ Test complete!");
        System.out.println("Stats: " + controller.getStats());
        
        controller.close();
    }
    
    static void sendAndLog(Controller controller, Command cmd) {
        System.out.printf("→ %s ", cmd.type());
        
        Result<String> result = controller.send(cmd);
        
        // Clean result handling with pattern matching
        switch (result) {
            case Result.Success<String> s -> System.out.println("✓ " + s.value());
            case Result.Failure<String> f -> System.out.println("✗ " + f.message() + " [" + f.kind() + "]");
        }
    }
}

