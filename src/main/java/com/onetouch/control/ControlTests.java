package com.onetouch.control;

import java.util.List;

/**
 * Unit tests for control utilities.
 * 
 * Run: ./gradlew run -PmainClass=com.onetouch.control.ControlTests
 */
public class ControlTests {
    
    private static int passed = 0;
    private static int failed = 0;
    
    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Control Utilities Tests                         ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝\n");
        
        testPID();
        testKalman();
        testFilters();
        testMotionProfile();
        testPose2D();
        testDifferentialDrive();
        testPurePursuit();
        
        System.out.println("\n══════════════════════════════════════════════════════════════");
        System.out.printf("Results: %d passed, %d failed%n", passed, failed);
        System.out.println("══════════════════════════════════════════════════════════════");
        
        if (failed > 0) System.exit(1);
    }
    
    // ==================== PID TESTS ====================
    
    private static void testPID() {
        section("PID Controller");
        
        test("P-only reduces error", () -> {
            var pid = new PIDController(1.0, 0, 0);
            double output = pid.calculate(10, 5, 0.02);
            return output > 0;  // Should output positive to reduce error
        });
        
        test("I accumulates over time", () -> {
            var pid = new PIDController(0, 1.0, 0);
            pid.calculate(10, 5, 0.1);
            pid.calculate(10, 5, 0.1);
            double output = pid.calculate(10, 5, 0.1);
            return output > 1.0;  // Should be accumulating
        });
        
        test("D responds to change", () -> {
            var pid = new PIDController(0, 0, 1.0);
            pid.calculate(0, 0, 0.1);  // First call
            double output = pid.calculate(0, 5, 0.1);  // Measurement changed
            return output != 0;
        });
        
        test("Output limits work", () -> {
            var pid = new PIDController(10, 0, 0)
                .setOutputLimits(-1, 1);
            double output = pid.calculate(100, 0, 0.1);
            return output == 1.0;
        });
        
        test("Reset clears state", () -> {
            var pid = new PIDController(0, 1.0, 0);
            pid.calculate(10, 5, 0.1);
            pid.calculate(10, 5, 0.1);
            pid.reset();
            double output = pid.calculate(0, 0, 0.1);
            return output == 0;
        });
        
        test("Continuous input wraps angles", () -> {
            var pid = PIDController.headingController(1.0, 0);
            // Error from -170° to 170° should be 20°, not 340°
            double output = pid.calculate(
                Math.toRadians(170), 
                Math.toRadians(-170), 
                0.1
            );
            return Math.abs(output) < 1.0;  // Small error, small output
        });
    }
    
    // ==================== KALMAN TESTS ====================
    
    private static void testKalman() {
        section("Kalman Filter");
        
        test("Smooths noisy signal", () -> {
            var kalman = new KalmanFilter(0.01, 0.1);
            
            // Feed noisy signal
            double sum = 0;
            for (int i = 0; i < 100; i++) {
                double noisy = 10 + Math.random() * 2 - 1;  // 10 ± 1
                double filtered = kalman.update(noisy);
                if (i > 50) sum += Math.abs(filtered - 10);
            }
            
            // Filtered values should be closer to 10
            return sum / 50 < 0.5;
        });
        
        test("Tracks changing signal", () -> {
            var kalman = new KalmanFilter(0.1, 0.1);
            
            for (int i = 0; i < 50; i++) {
                kalman.update(i * 0.1);  // Ramp
            }
            
            double estimate = kalman.getEstimate();
            return estimate > 4 && estimate < 6;  // Should track ~5
        });
        
        test("Velocity estimation", () -> {
            var kalman = KalmanFilter.withVelocity(0.01, 0.1);
            
            for (int i = 0; i < 100; i++) {
                kalman.updateWithVelocity(i * 0.01, 0.02);  // Position increasing
            }
            
            return kalman.getVelocity() > 0;  // Should estimate positive velocity
        });
    }
    
    // ==================== FILTER TESTS ====================
    
    private static void testFilters() {
        section("Filters");
        
        test("LowPass smooths", () -> {
            var lp = new Filters.LowPass(0.1);
            lp.apply(0);
            double out = lp.apply(10);
            return out < 10;  // Should be smoothed
        });
        
        test("Deadband removes small values", () -> {
            var db = new Filters.Deadband(0.1);
            return db.apply(0.05) == 0 && db.apply(0.5) != 0;
        });
        
        test("SlewRateLimiter limits change", () -> {
            var slew = new Filters.SlewRateLimiter(1.0);  // 1 unit/sec
            slew.apply(0, 0.1);
            double out = slew.apply(10, 0.1);  // Try to jump to 10
            return out <= 0.2;  // Should be limited to 0.1 change
        });
        
        test("MovingAverage works", () -> {
            var ma = new Filters.MovingAverage(5);
            for (int i = 0; i < 5; i++) ma.apply(10);
            return Math.abs(ma.apply(10) - 10) < 0.01;
        });
        
        test("MedianFilter removes outliers", () -> {
            var mf = new Filters.MedianFilter(5);
            mf.apply(1); mf.apply(2); mf.apply(100); // outlier
            mf.apply(3); double out = mf.apply(4);
            return out < 10;  // Should ignore outlier
        });
        
        test("Filter chaining", () -> {
            var filter = Filters.chain(
                new Filters.Deadband(0.1),
                new Filters.LowPass(0.5),
                new Filters.Clamp(-1, 1)
            );
            return filter.apply(0.05) == 0 && filter.apply(10) == 1;
        });
    }
    
    // ==================== MOTION PROFILE TESTS ====================
    
    private static void testMotionProfile() {
        section("Motion Profile");
        
        test("Trapezoidal reaches target", () -> {
            var profile = MotionProfile.trapezoidal(1.0, 1.0);
            profile.setTarget(2.0, 0);
            
            double totalTime = profile.getTotalTime();
            var state = profile.calculate(totalTime);
            
            return state.finished() && Math.abs(state.position() - 2.0) < 0.01;
        });
        
        test("Trapezoidal respects velocity limit", () -> {
            var profile = MotionProfile.trapezoidal(1.0, 0.5);
            profile.setTarget(10, 0);
            
            // Check middle of profile
            var state = profile.calculate(profile.getTotalTime() / 2);
            return Math.abs(state.velocity()) <= 1.1;  // Allow small tolerance
        });
        
        test("Exponential approaches asymptotically", () -> {
            var profile = MotionProfile.exponential(1.0);
            profile.setTarget(10, 0);
            
            double pos1 = profile.calculatePosition(1);  // ~6.3
            double pos2 = profile.calculatePosition(2);  // ~8.6
            double pos3 = profile.calculatePosition(5);  // ~9.9
            
            return pos1 < pos2 && pos2 < pos3 && pos3 > 9;
        });
    }
    
    // ==================== POSE2D TESTS ====================
    
    private static void testPose2D() {
        section("Pose2D");
        
        test("Distance calculation", () -> {
            var p1 = Pose2D.of(0, 0, 0);
            var p2 = Pose2D.of(3, 4, 0);
            return Math.abs(p1.distanceTo(p2) - 5) < 0.01;
        });
        
        test("Angle normalization", () -> {
            double a1 = Pose2D.normalizeAngle(3 * Math.PI);
            double a2 = Pose2D.normalizeAngle(-3 * Math.PI);
            return Math.abs(a1 - Math.PI) < 0.01 && Math.abs(a2 - (-Math.PI)) < 0.01;
        });
        
        test("Transform local to global", () -> {
            var robot = Pose2D.of(1, 0, Math.PI / 2);  // At (1,0), facing up
            var local = Pose2D.of(1, 0, 0);  // 1m forward in robot frame
            var global = robot.transformLocalToGlobal(local);
            
            // Forward in robot frame = +Y in world
            return Math.abs(global.x() - 1) < 0.01 && Math.abs(global.y() - 1) < 0.01;
        });
        
        test("Interpolation", () -> {
            var p1 = Pose2D.of(0, 0, 0);
            var p2 = Pose2D.of(10, 10, Math.PI);
            var mid = p1.interpolate(p2, 0.5);
            
            return Math.abs(mid.x() - 5) < 0.01 && Math.abs(mid.y() - 5) < 0.01;
        });
    }
    
    // ==================== DIFFERENTIAL DRIVE TESTS ====================
    
    private static void testDifferentialDrive() {
        section("Differential Drive");
        
        var drive = new DifferentialDrive(0.4, 0.08);
        
        test("Forward: equal wheel speeds", () -> {
            var wheels = drive.robotToWheel(1.0, 0);
            return Math.abs(wheels.left() - wheels.right()) < 0.01;
        });
        
        test("Turn in place: opposite wheel speeds", () -> {
            var wheels = drive.robotToWheel(0, 1.0);
            return wheels.left() < 0 && wheels.right() > 0;
        });
        
        test("Inverse kinematics roundtrip", () -> {
            var wheels = drive.robotToWheel(0.5, 0.3);
            var velocity = drive.wheelToRobot(wheels);
            return Math.abs(velocity.linear() - 0.5) < 0.01 
                && Math.abs(velocity.angular() - 0.3) < 0.01;
        });
        
        test("Odometry: straight line", () -> {
            var d = new DifferentialDrive(0.4, 0.08);
            d.updateOdometry(0.5, 0.5);  // Both wheels 0.5m
            var pose = d.getPose();
            return pose.x() > 0.4 && Math.abs(pose.y()) < 0.01;
        });
        
        test("Odometry: turn in place", () -> {
            var d = new DifferentialDrive(0.4, 0.08);
            d.updateOdometry(-0.1, 0.1);  // Opposite wheel movement
            var pose = d.getPose();
            return Math.abs(pose.x()) < 0.01 && Math.abs(pose.theta()) > 0.1;
        });
    }
    
    // ==================== PURE PURSUIT TESTS ====================
    
    private static void testPurePursuit() {
        section("Pure Pursuit");
        
        test("Follows straight path", () -> {
            var path = List.of(
                Pose2D.of(0, 0, 0),
                Pose2D.of(5, 0, 0)
            );
            var pursuit = new PurePursuit(path)
                .setLookahead(0.5);
            
            var cmd = pursuit.calculate(Pose2D.of(0, 0, 0));
            return cmd.linear() > 0 && Math.abs(cmd.angular()) < 0.1;
        });
        
        test("Turns toward path", () -> {
            var path = List.of(
                Pose2D.of(0, 0, 0),
                Pose2D.of(5, 5, Math.PI/4)
            );
            var pursuit = new PurePursuit(path)
                .setLookahead(0.5);
            
            // Robot facing right but path goes up-right
            var cmd = pursuit.calculate(Pose2D.of(0, 0, 0));
            return cmd.angular() > 0;  // Should turn left
        });
        
        test("Detects path completion", () -> {
            var path = List.of(
                Pose2D.of(0, 0, 0),
                Pose2D.of(1, 0, 0)
            );
            var pursuit = new PurePursuit(path)
                .setGoalTolerance(0.5);
            
            pursuit.calculate(Pose2D.of(0.9, 0, 0));  // Near goal
            return pursuit.isFinished();
        });
        
        test("Generates line path", () -> {
            var path = PurePursuit.linePath(
                Pose2D.of(0, 0, 0),
                Pose2D.of(10, 0, 0),
                0.5
            );
            return path.size() >= 20 && path.get(path.size()-1).x() > 9;
        });
    }
    
    // ==================== HELPERS ====================
    
    private static void section(String name) {
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println(name);
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
    }
    
    private static void test(String name, java.util.function.BooleanSupplier test) {
        try {
            if (test.getAsBoolean()) {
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
}



