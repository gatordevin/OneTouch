package com.onetouch.robot.testing;

import com.onetouch.robot.DriveConfig;
import com.onetouch.robot.DriveRobot;

/**
 * Tests for differential drive kinematics.
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.KinematicsTest
 */
public class KinematicsTest {
    
    private static int passed = 0;
    private static int failed = 0;
    
    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════╗");
        System.out.println("║         Kinematics Unit Tests                ║");
        System.out.println("╚══════════════════════════════════════════════╝");
        System.out.println();
        
        // Standard robot config
        DriveConfig config = DriveConfig.create("test")
            .trackWidth(0.4f)      // 40cm between wheels
            .wheelRadius(0.08f)    // 8cm radius
            .gearRatio(1.0f)
            .maxWheelRps(10f)
            .build();
        
        // Test 1: Forward motion
        test("Forward motion - same wheel speeds", () -> {
            float[] rps = config.velocityToWheelRps(1.0f, 0);  // 1 m/s forward
            assertClose(rps[0], rps[1], 0.001f);  // Both wheels same
            assertTrue(rps[0] > 0);  // Both positive (forward)
        });
        
        // Test 2: Turn in place
        test("Turn in place - opposite wheel speeds", () -> {
            float[] rps = config.velocityToWheelRps(0, 1.0f);  // Turn left
            assertClose(rps[0], -rps[1], 0.001f);  // Opposite speeds
            assertTrue(rps[0] < 0);  // Left wheel backward
            assertTrue(rps[1] > 0);  // Right wheel forward
        });
        
        // Test 3: Arc turn
        test("Arc turn - both positive, different speeds", () -> {
            float[] rps = config.velocityToWheelRps(1.0f, 0.5f);  // Forward + turn left
            assertTrue(rps[0] > 0);  // Both forward
            assertTrue(rps[1] > 0);
            assertTrue(rps[1] > rps[0]);  // Right faster than left
        });
        
        // Test 4: Roundtrip conversion
        test("Velocity -> RPS -> Velocity roundtrip", () -> {
            float linear = 0.8f;
            float angular = 0.3f;
            
            float[] rps = config.velocityToWheelRps(linear, angular);
            float[] vel = config.wheelRpsToVelocity(rps[0], rps[1]);
            
            assertClose(vel[0], linear, 0.01f);
            assertClose(vel[1], angular, 0.01f);
        });
        
        // Test 5: Stop
        test("Zero velocity = zero RPS", () -> {
            float[] rps = config.velocityToWheelRps(0, 0);
            assertClose(rps[0], 0, 0.001f);
            assertClose(rps[1], 0, 0.001f);
        });
        
        // Test 6: Speed limiting
        test("Speed limiting works", () -> {
            float limited = config.limitLinear(100f);  // Way over limit
            assertTrue(limited <= config.maxLinearSpeed());
            
            limited = config.limitLinear(-100f);
            assertTrue(limited >= -config.maxLinearSpeed());
        });
        
        // Test 7: Backward motion
        test("Backward motion - negative RPS", () -> {
            float[] rps = config.velocityToWheelRps(-1.0f, 0);
            assertTrue(rps[0] < 0);
            assertTrue(rps[1] < 0);
        });
        
        // Test 8: Circumference calculation
        test("Wheel circumference sanity check", () -> {
            // At 1 RPS, wheel moves 2*pi*r meters per second
            float circumference = 2f * (float)Math.PI * config.wheelRadius();
            float[] rps = config.velocityToWheelRps(circumference, 0);  // 1 rotation/sec
            assertClose(rps[0], 1.0f, 0.01f);
        });
        
        // Test 9: Preset values
        test("Wheel presets have valid values", () -> {
            for (DriveRobot.WheelPreset preset : DriveRobot.WheelPreset.values()) {
                assertTrue(preset.trackWidth > 0);
                assertTrue(preset.wheelRadius > 0);
                assertTrue(preset.wheelRadius < preset.trackWidth);
            }
        });
        
        // Summary
        System.out.println();
        System.out.println("════════════════════════════════════════════════");
        System.out.printf("Results: %d passed, %d failed%n", passed, failed);
        System.out.println("════════════════════════════════════════════════");
        
        if (failed > 0) {
            System.exit(1);
        }
    }
    
    // ==================== TEST HELPERS ====================
    
    private static void test(String name, Runnable test) {
        try {
            test.run();
            System.out.println("✅ " + name);
            passed++;
        } catch (AssertionError e) {
            System.out.println("❌ " + name + ": " + e.getMessage());
            failed++;
        } catch (Exception e) {
            System.out.println("❌ " + name + ": Exception - " + e.getMessage());
            failed++;
        }
    }
    
    private static void assertTrue(boolean condition) {
        if (!condition) {
            throw new AssertionError("Expected true");
        }
    }
    
    private static void assertClose(float actual, float expected, float tolerance) {
        if (Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(
                String.format("Expected %.4f ± %.4f, got %.4f", expected, tolerance, actual));
        }
    }
}

