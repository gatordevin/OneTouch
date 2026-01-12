package com.onetouch.api.examples;

import com.onetouch.api.*;
import com.onetouch.api.testing.*;

import java.util.concurrent.atomic.AtomicReference;

/**
 * Test Example - Demonstrates how to unit test robot code.
 * 
 * No network connections needed - uses test doubles!
 * 
 * Run: gradlew run -PmainClass=com.onetouch.api.examples.TestExample
 */
public class TestExample {
    
    public static void main(String[] args) {
        System.out.println("=== Unit Testing Robot Code ===\n");
        
        testDriveCommand();
        testStopCommand();
        testEmergencyStop();
        testControllerSend();
        testTelemetry();
        
        System.out.println("\n✅ All tests passed!");
    }
    
    static void testDriveCommand() {
        System.out.print("Test: Drive command... ");
        
        // Arrange
        var capturedDrive = new AtomicReference<Commands.Drive>();
        var robot = TestRobot.create("test")
            .onCommand(Commands.Drive.class, capturedDrive::set);
        robot.start();
        
        // Act
        var result = robot.simulateCommand(Commands.Drive.forward(0.5f));
        
        // Assert
        assert result.isSuccess() : "Expected success";
        assert capturedDrive.get() != null : "Handler should be called";
        assert capturedDrive.get().left() == 0.5f : "Left power should be 0.5";
        assert capturedDrive.get().right() == 0.5f : "Right power should be 0.5";
        
        System.out.println("✓");
    }
    
    static void testStopCommand() {
        System.out.print("Test: Stop command... ");
        
        // Arrange
        var stopped = new AtomicReference<>(false);
        var robot = TestRobot.create("test")
            .onCommand(Commands.Stop.class, cmd -> stopped.set(true));
        robot.start();
        
        // Act
        robot.simulateCommand(new Commands.Stop());
        
        // Assert
        assert stopped.get() : "Stop handler should be called";
        assert robot.receivedCommand(Commands.Stop.class) : "Should record command";
        
        System.out.println("✓");
    }
    
    static void testEmergencyStop() {
        System.out.print("Test: Emergency stop blocks drive... ");
        
        // Arrange
        var robot = TestRobot.create("test")
            .onCommand(Commands.Drive.class, cmd -> {});
        robot.start();
        
        // Act - trigger E-stop
        robot.simulateEmergencyStop();
        var result = robot.simulateCommand(Commands.Drive.forward(0.5f));
        
        // Assert
        assert result.isFailure() : "Drive should fail during E-stop";
        assert robot.getSafetyState() == Robot.SafetyState.EMERGENCY_STOP;
        
        System.out.println("✓");
    }
    
    static void testControllerSend() {
        System.out.print("Test: Controller send... ");
        
        // Arrange
        var controller = TestController.create()
            .whenCommandSucceeds(Commands.Drive.class)
            .whenCommandFails(Commands.Status.class, "Not implemented");
        controller.start();
        
        // Act
        var driveResult = controller.send(Commands.Drive.forward(0.5f));
        var statusResult = controller.send(new Commands.Status());
        
        // Assert
        assert driveResult.isSuccess() : "Drive should succeed";
        assert statusResult.isFailure() : "Status should fail";
        assert controller.getCommandCount() == 2 : "Should record 2 commands";
        assert controller.sentCommand(Commands.Drive.class) : "Should have sent Drive";
        
        System.out.println("✓");
    }
    
    static void testTelemetry() {
        System.out.print("Test: Telemetry handling... ");
        
        // Arrange
        var received = new AtomicReference<Telemetries.Position>();
        var controller = TestController.create()
            .onTelemetry(Telemetries.Position.class, received::set);
        controller.start();
        
        // Act
        controller.simulateTelemetry(new Telemetries.Position(1.0f, 2.0f, 90f));
        
        // Assert
        assert received.get() != null : "Telemetry handler should be called";
        assert received.get().x() == 1.0f : "X should be 1.0";
        assert received.get().y() == 2.0f : "Y should be 2.0";
        
        System.out.println("✓");
    }
}

