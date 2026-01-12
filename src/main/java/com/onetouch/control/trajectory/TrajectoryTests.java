package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import java.util.List;

/**
 * Unit tests for trajectory generation utilities.
 * 
 * Run: ./gradlew run -PmainClass=com.onetouch.control.trajectory.TrajectoryTests
 */
public class TrajectoryTests {
    
    private static int passed = 0;
    private static int failed = 0;
    
    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Trajectory Generation Tests                     ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝\n");
        
        testCoveragePatterns();
        testCurves();
        testPathSmoothing();
        testWaypointPlanner();
        
        System.out.println("\n══════════════════════════════════════════════════════════════");
        System.out.printf("Results: %d passed, %d failed%n", passed, failed);
        System.out.println("══════════════════════════════════════════════════════════════");
        
        if (failed > 0) System.exit(1);
    }
    
    // ==================== COVERAGE PATTERNS ====================
    
    private static void testCoveragePatterns() {
        section("Coverage Patterns");
        
        test("Zigzag generates correct number of passes", () -> {
            var bounds = new CoveragePatterns.Rectangle(0, 0, 10, 5);
            var path = CoveragePatterns.zigzag(bounds, 1.0);
            // 6 passes (0, 1, 2, 3, 4, 5), 2 points each = 12 points
            return path.size() >= 12;
        });
        
        test("Zigzag covers full width", () -> {
            var bounds = new CoveragePatterns.Rectangle(0, 0, 10, 2);
            var path = CoveragePatterns.zigzag(bounds, 0.5);
            double minX = path.stream().mapToDouble(Pose2D::x).min().orElse(0);
            double maxX = path.stream().mapToDouble(Pose2D::x).max().orElse(0);
            return minX <= 0.01 && maxX >= 9.99;
        });
        
        test("Spiral generates outward pattern", () -> {
            var path = CoveragePatterns.spiral(Pose2D.of(5, 5), 3.0, 0.5, true);
            // First point should be near center
            double startDist = path.get(0).distanceTo(Pose2D.of(5, 5));
            double endDist = path.get(path.size()-1).distanceTo(Pose2D.of(5, 5));
            return startDist < endDist;
        });
        
        test("Grid generates two passes", () -> {
            var bounds = new CoveragePatterns.Rectangle(0, 0, 5, 5);
            var path = CoveragePatterns.grid(bounds, 1.0);
            // Should have more points than single zigzag
            var zigzag = CoveragePatterns.zigzag(bounds, 1.0);
            return path.size() > zigzag.size();
        });
        
        test("Polygon coverage handles triangle", () -> {
            var triangle = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(4, 0),
                Pose2D.of(2, 3)
            );
            var path = CoveragePatterns.coverPolygon(triangle, 0.5);
            return path.size() > 0;
        });
        
        test("Path length calculation", () -> {
            var bounds = new CoveragePatterns.Rectangle(0, 0, 10, 10);
            var path = CoveragePatterns.zigzag(bounds, 1.0);
            double length = CoveragePatterns.pathLength(path);
            // Should be roughly 10*11 = 110m for 11 passes of 10m
            return length > 100 && length < 150;
        });
    }
    
    // ==================== CURVES ====================
    
    private static void testCurves() {
        section("Curves");
        
        test("Line generates correct endpoints", () -> {
            var line = Curves.line(Pose2D.of(0, 0), Pose2D.of(10, 0), 10);
            return Math.abs(line.get(0).x()) < 0.01 
                && Math.abs(line.get(line.size()-1).x() - 10) < 0.01;
        });
        
        test("Arc generates circle points", () -> {
            var arc = Curves.arc(Pose2D.of(0, 0), 5.0, 0, Math.PI, 20);
            // All points should be at radius 5 from center
            for (var p : arc) {
                double dist = Math.sqrt(p.x()*p.x() + p.y()*p.y());
                if (Math.abs(dist - 5) > 0.01) return false;
            }
            return true;
        });
        
        test("Bezier cubic passes through endpoints", () -> {
            var p0 = Pose2D.of(0, 0);
            var p3 = Pose2D.of(10, 10);
            var curve = Curves.bezierCubic(p0, Pose2D.of(0, 5), Pose2D.of(10, 5), p3, 20);
            
            return curve.get(0).distanceTo(p0) < 0.01 
                && curve.get(curve.size()-1).distanceTo(p3) < 0.01;
        });
        
        test("Catmull-Rom passes through control points", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(2, 1),
                Pose2D.of(4, 0),
                Pose2D.of(6, 1)
            );
            var spline = Curves.catmullRom(waypoints, 10);
            
            // Should pass near waypoints
            boolean passesNear = false;
            for (var p : spline) {
                if (p.distanceTo(Pose2D.of(2, 1)) < 0.5) {
                    passesNear = true;
                    break;
                }
            }
            return passesNear;
        });
        
        test("Clothoid has smooth curvature change", () -> {
            var clothoid = Curves.clothoid(Pose2D.of(0, 0, 0), 10.0, 0, 0.5, 50);
            // Should curve gradually
            double startHeading = clothoid.get(0).theta();
            double endHeading = clothoid.get(clothoid.size()-1).theta();
            return Math.abs(endHeading - startHeading) > 0.1;
        });
        
        test("S-curve is smooth", () -> {
            var curve = Curves.sCurve(Pose2D.of(0, 0), Pose2D.of(10, 10), 20);
            // Middle point should be near diagonal
            var mid = curve.get(curve.size() / 2);
            return mid.x() > 3 && mid.x() < 7 && mid.y() > 3 && mid.y() < 7;
        });
        
        test("Resample creates evenly spaced points", () -> {
            var line = Curves.line(Pose2D.of(0, 0), Pose2D.of(10, 0), 3);
            var resampled = Curves.resample(line, 1.0);
            
            // Check spacing
            for (int i = 1; i < resampled.size() - 1; i++) {
                double dist = resampled.get(i-1).distanceTo(resampled.get(i));
                if (Math.abs(dist - 1.0) > 0.1) return false;
            }
            return true;
        });
    }
    
    // ==================== PATH SMOOTHING ====================
    
    private static void testPathSmoothing() {
        section("Path Smoothing");
        
        test("Corner rounding reduces sharpness", () -> {
            // 90 degree corner
            var path = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(5, 0),
                Pose2D.of(5, 5)
            );
            var smoothed = PathSmoothing.roundCorners(path, 1.0);
            
            // Should have more points (arc instead of corner)
            return smoothed.size() > 3;
        });
        
        test("Iterative smoothing preserves endpoints", () -> {
            var path = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(3, 2),
                Pose2D.of(5, 1),
                Pose2D.of(10, 5)
            );
            var smoothed = PathSmoothing.smoothPath(path, 0.5, 0.001);
            
            return smoothed.get(0).distanceTo(path.get(0)) < 0.01
                && smoothed.get(smoothed.size()-1).distanceTo(path.get(path.size()-1)) < 0.01;
        });
        
        test("Chaikin doubles points each iteration", () -> {
            var path = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(5, 0),
                Pose2D.of(5, 5),
                Pose2D.of(0, 5)
            );
            var smooth1 = PathSmoothing.chaikinSmooth(path, 1);
            var smooth2 = PathSmoothing.chaikinSmooth(path, 2);
            
            return smooth2.size() > smooth1.size();
        });
        
        test("Bezier smoothing creates continuous curve", () -> {
            var path = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(3, 2),
                Pose2D.of(6, 1),
                Pose2D.of(10, 5)
            );
            var smoothed = PathSmoothing.bezierSmooth(path, 10);
            
            // Check continuity - no large jumps
            for (int i = 1; i < smoothed.size(); i++) {
                if (smoothed.get(i-1).distanceTo(smoothed.get(i)) > 2) {
                    return false;
                }
            }
            return true;
        });
        
        test("Heading assignment follows path", () -> {
            var path = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(5, 0),
                Pose2D.of(5, 5)
            );
            var withHeadings = PathSmoothing.assignHeadings(path);
            
            // First segment should be heading 0 (east)
            // Second segment should be heading π/2 (north)
            return Math.abs(withHeadings.get(0).theta()) < 0.1
                && Math.abs(withHeadings.get(1).theta() - Math.PI/2) < 0.1;
        });
    }
    
    // ==================== WAYPOINT PLANNER ====================
    
    private static void testWaypointPlanner() {
        section("Waypoint Planner");
        
        test("Trajectory starts and ends at rest", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(5, 0),
                Pose2D.of(10, 0)
            );
            var planner = new WaypointPlanner()
                .setMaxVelocity(2.0)
                .setMaxAcceleration(1.0);
            
            var traj = planner.plan(waypoints);
            var start = traj.sample(0);
            var end = traj.sample(traj.getTotalTime());
            
            return Math.abs(start.velocity()) < 0.01 
                && Math.abs(end.velocity()) < 0.01;
        });
        
        test("Trajectory respects velocity limit", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(10, 0),
                Pose2D.of(20, 0)
            );
            var planner = new WaypointPlanner()
                .setMaxVelocity(2.0)
                .setMaxAcceleration(1.0);
            
            var traj = planner.plan(waypoints);
            double[] vels = traj.getVelocities();
            
            for (double v : vels) {
                if (v > 2.1) return false;  // Small tolerance
            }
            return true;
        });
        
        test("Trajectory sampling interpolates correctly", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(10, 0)
            );
            var planner = new WaypointPlanner()
                .setMaxVelocity(2.0)
                .setMaxAcceleration(1.0);
            
            var traj = planner.plan(waypoints);
            var mid = traj.sample(traj.getTotalTime() / 2);
            
            // Should be somewhere in middle
            return mid.pose().x() > 2 && mid.pose().x() < 8;
        });
        
        test("Total time is reasonable", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(10, 0)
            );
            var planner = new WaypointPlanner()
                .setMaxVelocity(2.0)
                .setMaxAcceleration(1.0);
            
            var traj = planner.plan(waypoints);
            double time = traj.getTotalTime();
            
            // 10m at 2m/s with accel/decel should take 5-10 seconds
            return time > 4 && time < 15;
        });
        
        test("Finished flag set at end", () -> {
            var waypoints = List.of(
                Pose2D.of(0, 0),
                Pose2D.of(5, 0)
            );
            var traj = new WaypointPlanner().plan(waypoints);
            
            var before = traj.sample(traj.getTotalTime() - 0.1);
            var after = traj.sample(traj.getTotalTime() + 0.1);
            
            return !before.finished() && after.finished();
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
            e.printStackTrace();
            failed++;
        }
    }
}



