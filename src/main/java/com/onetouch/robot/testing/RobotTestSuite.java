package com.onetouch.robot.testing;

import com.onetouch.proto.DriveCommand;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.proto.WheelCommand;
import com.onetouch.proto.WheelFeedback;
import com.onetouch.proto.WheelState;
import com.onetouch.robot.DriveConfig;
import com.onetouch.robot.DriveRobot;
import com.onetouch.robot.Joystick;
import com.onetouch.robot.WheelCommand.SetVelocity;

import java.util.ArrayList;
import java.util.List;

/**
 * Comprehensive test suite for the robot API.
 * 
 * Tests:
 *   - Kinematics (velocity <-> wheel RPS)
 *   - Joystick processing (deadzone, curves, modes)
 *   - Protobuf serialization (roundtrip)
 *   - Edge cases (NaN, infinity, limits)
 *   - Configuration validation
 *   - Builder patterns
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.RobotTestSuite
 */
public class RobotTestSuite {
    
    private static int totalPassed = 0;
    private static int totalFailed = 0;
    private static final List<String> failures = new ArrayList<>();
    
    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              OneTouch Robot Test Suite                       ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        
        runKinematicsTests();
        runJoystickTests();
        runProtobufTests();
        runEdgeCaseTests();
        runBuilderTests();
        runPresetTests();
        
        // Summary
        System.out.println("\n══════════════════════════════════════════════════════════════");
        System.out.printf("TOTAL: %d passed, %d failed%n", totalPassed, totalFailed);
        System.out.println("══════════════════════════════════════════════════════════════");
        
        if (!failures.isEmpty()) {
            System.out.println("\nFailed tests:");
            for (String f : failures) {
                System.out.println("  ❌ " + f);
            }
            System.exit(1);
        } else {
            System.out.println("\n✅ All tests passed!");
        }
    }
    
    // ==================== KINEMATICS TESTS ====================
    
    private static void runKinematicsTests() {
        section("KINEMATICS");
        
        DriveConfig config = DriveConfig.create("test")
            .trackWidth(0.4f)
            .wheelRadius(0.08f)
            .gearRatio(1.0f)
            .maxWheelRps(10f)
            .build();
        
        test("Forward: equal wheel speeds", () -> {
            float[] rps = config.velocityToWheelRps(1.0f, 0);
            assertClose(rps[0], rps[1], 0.001f, "wheels should be equal");
            assertTrue(rps[0] > 0, "should be positive");
        });
        
        test("Backward: equal negative speeds", () -> {
            float[] rps = config.velocityToWheelRps(-1.0f, 0);
            assertClose(rps[0], rps[1], 0.001f, "wheels should be equal");
            assertTrue(rps[0] < 0, "should be negative");
        });
        
        test("Turn left: opposite speeds", () -> {
            float[] rps = config.velocityToWheelRps(0, 1.0f);
            assertTrue(rps[0] < 0, "left should be negative");
            assertTrue(rps[1] > 0, "right should be positive");
            assertClose(Math.abs(rps[0]), Math.abs(rps[1]), 0.001f, "magnitudes should match");
        });
        
        test("Turn right: opposite speeds", () -> {
            float[] rps = config.velocityToWheelRps(0, -1.0f);
            assertTrue(rps[0] > 0, "left should be positive");
            assertTrue(rps[1] < 0, "right should be negative");
        });
        
        test("Arc left: right faster", () -> {
            float[] rps = config.velocityToWheelRps(1.0f, 0.5f);
            assertTrue(rps[0] > 0 && rps[1] > 0, "both forward");
            assertTrue(rps[1] > rps[0], "right faster than left");
        });
        
        test("Arc right: left faster", () -> {
            float[] rps = config.velocityToWheelRps(1.0f, -0.5f);
            assertTrue(rps[0] > 0 && rps[1] > 0, "both forward");
            assertTrue(rps[0] > rps[1], "left faster than right");
        });
        
        test("Roundtrip: velocity -> RPS -> velocity", () -> {
            float linear = 0.75f, angular = 0.25f;
            float[] rps = config.velocityToWheelRps(linear, angular);
            float[] back = config.wheelRpsToVelocity(rps[0], rps[1]);
            assertClose(back[0], linear, 0.01f, "linear should match");
            assertClose(back[1], angular, 0.01f, "angular should match");
        });
        
        test("Zero velocity: zero RPS", () -> {
            float[] rps = config.velocityToWheelRps(0, 0);
            assertClose(rps[0], 0, 0.001f, "left should be zero");
            assertClose(rps[1], 0, 0.001f, "right should be zero");
        });
        
        test("Speed limiting: linear", () -> {
            float limited = config.limitLinear(100f);
            assertTrue(limited <= config.maxLinearSpeed(), "should be limited");
            limited = config.limitLinear(-100f);
            assertTrue(limited >= -config.maxLinearSpeed(), "should be limited negative");
        });
        
        test("Speed limiting: angular", () -> {
            float limited = config.limitAngular(100f);
            assertTrue(limited <= config.maxAngularSpeed(), "should be limited");
        });
        
        test("Gear ratio affects RPS", () -> {
            DriveConfig geared = DriveConfig.create("geared")
                .trackWidth(0.4f)
                .wheelRadius(0.08f)
                .gearRatio(2.0f)  // 2:1 gear ratio
                .build();
            
            float[] direct = config.velocityToWheelRps(1.0f, 0);
            float[] gearedRps = geared.velocityToWheelRps(1.0f, 0);
            assertClose(gearedRps[0], direct[0] * 2, 0.01f, "geared should be 2x");
        });
    }
    
    // ==================== JOYSTICK TESTS ====================
    
    private static void runJoystickTests() {
        section("JOYSTICK");
        
        Joystick.Processor processor = new Joystick.Processor(Joystick.Config.defaults());
        
        test("Deadzone: small inputs ignored", () -> {
            Joystick.Input input = new Joystick.Input(0.05f, 0.05f, 0.05f, 0.05f, 0, 0, 0, 0);
            SetVelocity vel = processor.process(input);
            assertClose(vel.linearVelocity(), 0, 0.001f, "should be zero");
            assertClose(vel.angularVelocity(), 0, 0.001f, "should be zero");
        });
        
        test("Full forward: max linear", () -> {
            Joystick.Input input = new Joystick.Input(0, -1.0f, 0, 0, 0, 0, 0, 0);  // Y is inverted
            SetVelocity vel = processor.process(input);
            assertTrue(vel.linearVelocity() > 0, "should be forward");
        });
        
        test("Full back: negative linear", () -> {
            Joystick.Input input = new Joystick.Input(0, 1.0f, 0, 0, 0, 0, 0, 0);  // Y is inverted
            SetVelocity vel = processor.process(input);
            assertTrue(vel.linearVelocity() < 0, "should be backward");
        });
        
        test("Button detection: A button", () -> {
            Joystick.Input input = new Joystick.Input(0, 0, 0, 0, 0, 0, Joystick.Input.BTN_A, 0);
            assertTrue(input.isAPressed(), "A should be pressed");
            assertTrue(!input.isBPressed(), "B should not be pressed");
        });
        
        test("Button detection: multiple buttons", () -> {
            int buttons = Joystick.Input.BTN_A | Joystick.Input.BTN_B | Joystick.Input.BTN_START;
            Joystick.Input input = new Joystick.Input(0, 0, 0, 0, 0, 0, buttons, 0);
            assertTrue(input.isAPressed(), "A pressed");
            assertTrue(input.isBPressed(), "B pressed");
            assertTrue(input.isStartPressed(), "Start pressed");
        });
        
        test("Tank mode: different stick behavior", () -> {
            Joystick.Processor tankProcessor = new Joystick.Processor(Joystick.Config.tank());
            Joystick.Input input = new Joystick.Input(0, -1.0f, 0, -1.0f, 0, 0, 0, 0);  // Both sticks forward
            SetVelocity vel = tankProcessor.process(input);
            assertTrue(vel.linearVelocity() > 0, "should move forward");
            assertClose(vel.angularVelocity(), 0, 0.1f, "should not turn");
        });
        
        test("Arcade mode: separate sticks", () -> {
            Joystick.Processor arcadeProcessor = new Joystick.Processor(Joystick.Config.arcade());
            Joystick.Input input = new Joystick.Input(0, -1.0f, -1.0f, 0, 0, 0, 0, 0);  // Forward + turn
            SetVelocity vel = arcadeProcessor.process(input);
            assertTrue(vel.linearVelocity() > 0, "should move forward");
            assertTrue(vel.angularVelocity() > 0, "should turn");
        });
    }
    
    // ==================== PROTOBUF TESTS ====================
    
    private static void runProtobufTests() {
        section("PROTOBUF");
        
        test("WheelCommand roundtrip", () -> {
            WheelCommand cmd = WheelCommand.newBuilder()
                .setCommandId("test-123")
                .setWheelId("left")
                .setTargetRps(3.5f)
                .setTimestamp(123456789L)
                .build();
            
            byte[] bytes = cmd.toByteArray();
            WheelCommand parsed = WheelCommand.parseFrom(bytes);
            
            assertEquals(cmd.getCommandId(), parsed.getCommandId(), "commandId");
            assertEquals(cmd.getWheelId(), parsed.getWheelId(), "wheelId");
            assertClose(cmd.getTargetRps(), parsed.getTargetRps(), 0.001f, "targetRps");
            assertEquals(cmd.getTimestamp(), parsed.getTimestamp(), "timestamp");
        });
        
        test("WheelFeedback roundtrip", () -> {
            WheelFeedback fb = WheelFeedback.newBuilder()
                .setWheelId("right")
                .setActualRps(3.45f)
                .setCurrent(1.23f)
                .setTemperature(45.6f)
                .setErrorCode(0)
                .setState(WheelState.WHEEL_RUNNING)
                .build();
            
            byte[] bytes = fb.toByteArray();
            WheelFeedback parsed = WheelFeedback.parseFrom(bytes);
            
            assertEquals(fb.getWheelId(), parsed.getWheelId(), "wheelId");
            assertClose(fb.getActualRps(), parsed.getActualRps(), 0.001f, "actualRps");
            assertClose(fb.getCurrent(), parsed.getCurrent(), 0.001f, "current");
            assertEquals(fb.getState(), parsed.getState(), "state");
        });
        
        test("DriveCommand roundtrip", () -> {
            DriveCommand cmd = DriveCommand.newBuilder()
                .setCommandId("drive-456")
                .setLeftRps(2.5f)
                .setRightRps(2.7f)
                .setTimestamp(987654321L)
                .build();
            
            byte[] bytes = cmd.toByteArray();
            DriveCommand parsed = DriveCommand.parseFrom(bytes);
            
            assertClose(cmd.getLeftRps(), parsed.getLeftRps(), 0.001f, "leftRps");
            assertClose(cmd.getRightRps(), parsed.getRightRps(), 0.001f, "rightRps");
        });
        
        test("DriveTelemetry roundtrip", () -> {
            DriveTelemetry telem = DriveTelemetry.newBuilder()
                .setRobotId("test-bot")
                .setX(1.5f)
                .setY(-2.3f)
                .setTheta(0.785f)
                .setLinearVelocity(0.5f)
                .setAngularVelocity(0.2f)
                .build();
            
            byte[] bytes = telem.toByteArray();
            DriveTelemetry parsed = DriveTelemetry.parseFrom(bytes);
            
            assertClose(telem.getX(), parsed.getX(), 0.001f, "x");
            assertClose(telem.getY(), parsed.getY(), 0.001f, "y");
            assertClose(telem.getTheta(), parsed.getTheta(), 0.001f, "theta");
        });
        
        test("Message size is reasonable", () -> {
            WheelCommand cmd = WheelCommand.newBuilder()
                .setCommandId("12345678-1234-1234-1234-123456789012")
                .setWheelId("left")
                .setTargetRps(10.0f)
                .setTimestamp(System.currentTimeMillis())
                .build();
            
            int size = cmd.toByteArray().length;
            assertTrue(size < 100, "WheelCommand should be < 100 bytes, was " + size);
        });
    }
    
    // ==================== EDGE CASE TESTS ====================
    
    private static void runEdgeCaseTests() {
        section("EDGE CASES");
        
        DriveConfig config = DriveConfig.create("test")
            .trackWidth(0.4f)
            .wheelRadius(0.08f)
            .maxWheelRps(10f)
            .build();
        
        test("Very small velocity", () -> {
            float[] rps = config.velocityToWheelRps(0.001f, 0);
            assertTrue(!Float.isNaN(rps[0]), "should not be NaN");
            assertTrue(!Float.isInfinite(rps[0]), "should not be infinite");
        });
        
        test("Very large velocity (clamped)", () -> {
            float[] rps = config.velocityToWheelRps(1000f, 0);
            assertTrue(!Float.isNaN(rps[0]), "should not be NaN");
            assertTrue(Math.abs(rps[0]) <= config.maxWheelRps(), "should be clamped");
        });
        
        test("Negative zero handling", () -> {
            float[] rps = config.velocityToWheelRps(-0.0f, 0);
            assertTrue(!Float.isNaN(rps[0]), "should not be NaN");
        });
        
        test("Max velocity produces valid RPS", () -> {
            float[] rps = config.velocityToWheelRps(config.maxLinearSpeed(), config.maxAngularSpeed());
            assertTrue(!Float.isNaN(rps[0]), "left should not be NaN");
            assertTrue(!Float.isNaN(rps[1]), "right should not be NaN");
        });
        
        test("Opposite max velocities", () -> {
            float[] rps = config.velocityToWheelRps(-config.maxLinearSpeed(), -config.maxAngularSpeed());
            assertTrue(!Float.isNaN(rps[0]), "should not be NaN");
        });
        
        test("Limit functions handle edge values", () -> {
            assertEquals(0f, config.limitLinear(0f), "zero");
            assertEquals(config.maxLinearSpeed(), config.limitLinear(Float.MAX_VALUE), "max");
            assertEquals(-config.maxLinearSpeed(), config.limitLinear(-Float.MAX_VALUE), "min");
        });
    }
    
    // ==================== BUILDER TESTS ====================
    
    private static void runBuilderTests() {
        section("BUILDER");
        
        test("DriveConfig builder with defaults", () -> {
            DriveConfig config = DriveConfig.create("test").build();
            assertTrue(config.trackWidth() > 0, "trackWidth should be positive");
            assertTrue(config.wheelRadius() > 0, "wheelRadius should be positive");
            assertTrue(config.maxWheelRps() > 0, "maxWheelRps should be positive");
        });
        
        test("DriveConfig builder with custom values", () -> {
            DriveConfig config = DriveConfig.create("custom")
                .trackWidth(0.5f)
                .wheelRadius(0.1f)
                .gearRatio(2.0f)
                .maxWheelRps(15f)
                .maxLinearSpeed(3.0f)
                .maxAngularSpeed(4.0f)
                .leftArduino("10.0.0.1", 8000)
                .rightArduino("10.0.0.2", 8000)
                .build();
            
            assertClose(config.trackWidth(), 0.5f, 0.001f, "trackWidth");
            assertClose(config.wheelRadius(), 0.1f, 0.001f, "wheelRadius");
            assertClose(config.gearRatio(), 2.0f, 0.001f, "gearRatio");
            assertEquals("10.0.0.1", config.leftArduinoHost(), "leftHost");
            assertEquals(8000, config.leftArduinoPort(), "leftPort");
        });
        
        test("DriveConfig.defaults() works", () -> {
            DriveConfig config = DriveConfig.defaults();
            assertTrue(config != null, "should not be null");
            assertTrue(config.name() != null, "name should not be null");
        });
        
        test("Joystick.Config presets", () -> {
            Joystick.Config defaults = Joystick.Config.defaults();
            Joystick.Config arcade = Joystick.Config.arcade();
            Joystick.Config tank = Joystick.Config.tank();
            
            assertEquals(Joystick.ControlMode.ARCADE, arcade.mode(), "arcade mode");
            assertEquals(Joystick.ControlMode.TANK, tank.mode(), "tank mode");
        });
    }
    
    // ==================== PRESET TESTS ====================
    
    private static void runPresetTests() {
        section("PRESETS");
        
        for (DriveRobot.WheelPreset preset : DriveRobot.WheelPreset.values()) {
            test("Preset " + preset.name() + " has valid dimensions", () -> {
                assertTrue(preset.trackWidth > 0, "trackWidth should be positive");
                assertTrue(preset.wheelRadius > 0, "wheelRadius should be positive");
                assertTrue(preset.wheelRadius < preset.trackWidth, "radius should be less than track");
            });
            
            test("Preset " + preset.name() + " produces valid kinematics", () -> {
                DriveConfig config = DriveConfig.create("preset-test")
                    .trackWidth(preset.trackWidth)
                    .wheelRadius(preset.wheelRadius)
                    .build();
                
                float[] fwd = config.velocityToWheelRps(1.0f, 0);
                assertTrue(!Float.isNaN(fwd[0]), "forward should not be NaN");
                
                float[] turn = config.velocityToWheelRps(0, 1.0f);
                assertTrue(!Float.isNaN(turn[0]), "turn should not be NaN");
            });
        }
    }
    
    // ==================== TEST HELPERS ====================
    
    private static void section(String name) {
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println(name);
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
    }
    
    private static void test(String name, TestRunnable test) {
        try {
            test.run();
            System.out.println("  ✅ " + name);
            totalPassed++;
        } catch (AssertionError e) {
            System.out.println("  ❌ " + name + ": " + e.getMessage());
            failures.add(name + ": " + e.getMessage());
            totalFailed++;
        } catch (Exception e) {
            System.out.println("  ❌ " + name + ": Exception - " + e.getMessage());
            failures.add(name + ": " + e.getClass().getSimpleName() + " - " + e.getMessage());
            totalFailed++;
        }
    }
    
    private static void assertTrue(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
    
    private static void assertClose(float actual, float expected, float tolerance, String message) {
        if (Float.isNaN(actual) || Float.isNaN(expected)) {
            throw new AssertionError(message + " (NaN detected)");
        }
        if (Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(message + String.format(" (expected %.4f, got %.4f)", expected, actual));
        }
    }
    
    private static void assertEquals(Object expected, Object actual, String message) {
        if (!expected.equals(actual)) {
            throw new AssertionError(message + String.format(" (expected %s, got %s)", expected, actual));
        }
    }
    
    private static void assertEquals(long expected, long actual, String message) {
        if (expected != actual) {
            throw new AssertionError(message + String.format(" (expected %d, got %d)", expected, actual));
        }
    }
    
    private static void assertEquals(float expected, float actual, String message) {
        assertClose(actual, expected, 0.0001f, message);
    }
    
    @FunctionalInterface
    interface TestRunnable {
        void run() throws Exception;
    }
}



