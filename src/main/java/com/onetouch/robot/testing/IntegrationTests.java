package com.onetouch.robot.testing;

import com.onetouch.proto.DriveTelemetry;
import com.onetouch.proto.DriveState;
import com.onetouch.robot.DriveRobot;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Integration tests that run the full mock system.
 * 
 * Tests:
 *   - Full message flow (mock arduinos <-> robot)
 *   - Telemetry publishing
 *   - Command handling
 *   - State transitions
 *   - Stress tests
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.IntegrationTests
 */
public class IntegrationTests {
    
    private static final Logger log = LoggerFactory.getLogger(IntegrationTests.class);
    
    private static int passed = 0;
    private static int failed = 0;
    
    // Shared test infrastructure
    private static MockArduino leftArduino;
    private static MockArduino rightArduino;
    private static DriveRobot robot;
    private static final AtomicReference<DriveTelemetry> lastTelemetry = new AtomicReference<>();
    private static final AtomicInteger telemetryCount = new AtomicInteger();
    
    public static void main(String[] args) throws Exception {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Integration Test Suite                          ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("Starting mock Arduinos and robot for integration tests...\n");
        
        try {
            // Setup shared infrastructure
            setup();
            
            // Run all tests with shared robot
            testRobotStartStop();
            testTelemetryPublishing();
            testDriveCommands();
            testEstopBehavior();
            testOdometryAccumulation();
            testHighFrequencyCommands();
            
        } finally {
            // Cleanup
            teardown();
        }
        
        System.out.println("\n══════════════════════════════════════════════════════════════");
        System.out.printf("Results: %d passed, %d failed%n", passed, failed);
        System.out.println("══════════════════════════════════════════════════════════════");
        
        if (failed > 0) {
            System.exit(1);
        }
    }
    
    // ==================== SETUP/TEARDOWN ====================
    
    private static void setup() throws Exception {
        // Start mock Arduinos
        leftArduino = new MockArduino("left", 15000);
        rightArduino = new MockArduino("right", 15001);
        Thread.sleep(200);
        
        // Create and start robot with unique ports for tests
        robot = DriveRobot.connect("localhost", "localhost")
            .ports(15000, 15001)
            .telemetryPort(15580)  // Unique port for test
            .commandPort(15581)   // Unique port for test
            .preset(DriveRobot.WheelPreset.STANDARD)
            .controlHz(50)
            .build();
        
        robot.onTelemetry(t -> {
            lastTelemetry.set(t);
            telemetryCount.incrementAndGet();
        });
        
        robot.start();
        robot.setEnabled(true);
        Thread.sleep(500); // Let everything initialize
    }
    
    private static void teardown() {
        if (robot != null) {
            robot.close();
        }
        if (leftArduino != null) {
            leftArduino.close();
        }
        if (rightArduino != null) {
            rightArduino.close();
        }
    }
    
    // ==================== TEST CASES ====================
    
    private static void testRobotStartStop() throws Exception {
        section("Robot Start/Stop");
        
        test("Robot is running", () -> robot.isRunning());
        test("Robot is enabled", () -> robot.isEnabled());
        test("Robot is not E-stopped", () -> !robot.isEstopped());
    }
    
    private static void testTelemetryPublishing() throws Exception {
        section("Telemetry Publishing");
        
        // Reset counter
        telemetryCount.set(0);
        
        test("Telemetry received within 1 second", () -> {
            Thread.sleep(1000);
            return telemetryCount.get() > 0;
        });
        
        test("Telemetry has valid robot ID", () -> {
            DriveTelemetry t = lastTelemetry.get();
            return t != null && t.getRobotId() != null && !t.getRobotId().isEmpty();
        });
        
        test("Telemetry has wheel data", () -> {
            DriveTelemetry t = lastTelemetry.get();
            return t != null && t.hasLeftWheel() && t.hasRightWheel();
        });
        
        test("Telemetry rate ~50Hz", () -> {
            int before = telemetryCount.get();
            Thread.sleep(1000);
            int after = telemetryCount.get();
            int rate = after - before;
            // Allow some tolerance (40-60 Hz)
            return rate >= 40 && rate <= 60;
        });
    }
    
    private static void testDriveCommands() throws Exception {
        section("Drive Commands");
        
        // Ensure robot is enabled and not E-stopped
        if (robot.isEstopped()) robot.reset();
        robot.setEnabled(true);
        Thread.sleep(300);
        
        test("Forward command increases wheel RPS", () -> {
            robot.drive(0.5f, 0);
            Thread.sleep(500);
            DriveTelemetry t = lastTelemetry.get();
            return t != null && 
                   t.getLeftWheel().getActualRps() > 0.1f && 
                   t.getRightWheel().getActualRps() > 0.1f;
        });
        
        test("Stop command reduces wheel RPS", () -> {
            robot.drive(0, 0);
            Thread.sleep(500);
            DriveTelemetry t = lastTelemetry.get();
            return t != null && 
                   Math.abs(t.getLeftWheel().getActualRps()) < 0.5f && 
                   Math.abs(t.getRightWheel().getActualRps()) < 0.5f;
        });
        
        test("Turn command creates differential", () -> {
            robot.drive(0, 1.0f);
            Thread.sleep(500);
            DriveTelemetry t = lastTelemetry.get();
            if (t == null) return false;
            float left = t.getLeftWheel().getActualRps();
            float right = t.getRightWheel().getActualRps();
            // Left should be negative, right positive for left turn
            return left < -0.1f && right > 0.1f;
        });
        
        test("Arc command (both positive, different)", () -> {
            robot.drive(0.5f, 0.3f);
            Thread.sleep(500);
            DriveTelemetry t = lastTelemetry.get();
            if (t == null) return false;
            float left = t.getLeftWheel().getActualRps();
            float right = t.getRightWheel().getActualRps();
            // Both forward, right faster for left arc
            return left > 0 && right > 0 && right > left;
        });
        
        // Stop for next tests
        robot.drive(0, 0);
        Thread.sleep(300);
    }
    
    private static void testEstopBehavior() throws Exception {
        section("E-Stop Behavior");
        
        // Ensure robot is running first
        robot.setEnabled(true);
        Thread.sleep(200);
        robot.drive(0.5f, 0);
        Thread.sleep(300);
        
        test("E-Stop changes state", () -> {
            robot.emergencyStop("test");
            Thread.sleep(300);
            return robot.isEstopped();
        });
        
        test("Telemetry shows E-Stop state", () -> {
            DriveTelemetry t = lastTelemetry.get();
            return t != null && t.getState() == DriveState.DRIVE_ESTOP;
        });
        
        test("Wheels stop on E-Stop", () -> {
            Thread.sleep(300);
            DriveTelemetry t = lastTelemetry.get();
            return t != null && Math.abs(t.getLeftWheel().getActualRps()) < 0.5f;
        });
        
        test("Reset clears E-Stop", () -> {
            boolean result = robot.reset();
            Thread.sleep(200);
            return result && !robot.isEstopped();
        });
        
        // Re-enable for next tests
        robot.setEnabled(true);
        Thread.sleep(200);
    }
    
    private static void testOdometryAccumulation() throws Exception {
        section("Odometry");
        
        // Reset robot state
        if (robot.isEstopped()) robot.reset();
        robot.setEnabled(true);
        Thread.sleep(200);
        
        // Get initial position
        DriveTelemetry initial = lastTelemetry.get();
        float initialX = initial != null ? initial.getX() : 0;
        
        test("Forward motion increases X", () -> {
            robot.drive(0.5f, 0);
            Thread.sleep(1000); // Drive for 1 second
            robot.drive(0, 0);
            Thread.sleep(200);
            
            DriveTelemetry t = lastTelemetry.get();
            return t != null && t.getX() > initialX + 0.1f;
        });
        
        test("Turn changes theta", () -> {
            float initialTheta = lastTelemetry.get() != null ? lastTelemetry.get().getTheta() : 0;
            robot.drive(0, 1.0f);
            Thread.sleep(500);
            robot.drive(0, 0);
            Thread.sleep(200);
            
            DriveTelemetry t = lastTelemetry.get();
            return t != null && Math.abs(t.getTheta() - initialTheta) > 0.1f;
        });
        
        // Stop for next tests
        robot.drive(0, 0);
        Thread.sleep(200);
    }
    
    private static void testHighFrequencyCommands() throws Exception {
        section("Stress Test: High Frequency Commands");
        
        // Ensure robot is enabled
        if (robot.isEstopped()) robot.reset();
        robot.setEnabled(true);
        Thread.sleep(200);
        
        int startCount = telemetryCount.get();
        
        test("1000 rapid commands don't crash", () -> {
            for (int i = 0; i < 1000; i++) {
                robot.drive((float) Math.sin(i * 0.1), (float) Math.cos(i * 0.1));
            }
            Thread.sleep(500);
            return true; // If we got here, no crash
        });
        
        test("Telemetry still flowing after stress", () -> {
            int before = telemetryCount.get();
            Thread.sleep(500);
            int after = telemetryCount.get();
            return after > before;
        });
        
        test("Robot still responsive", () -> {
            robot.drive(0.3f, 0);
            Thread.sleep(500);
            DriveTelemetry t = lastTelemetry.get();
            return t != null && t.getLeftWheel().getActualRps() > 0;
        });
        
        // Stop
        robot.drive(0, 0);
    }
    
    // ==================== HELPERS ====================
    
    private static void section(String name) {
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println(name);
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
    }
    
    private static void test(String name, TestSupplier test) throws Exception {
        try {
            if (test.get()) {
                System.out.println("  ✅ " + name);
                passed++;
            } else {
                System.out.println("  ❌ " + name);
                failed++;
            }
        } catch (Exception e) {
            System.out.println("  ❌ " + name + ": " + e.getMessage());
            failed++;
        }
    }
    
    @FunctionalInterface
    interface TestSupplier {
        boolean get() throws Exception;
    }
}
