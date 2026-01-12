package com.onetouch.control;

import com.onetouch.control.Pose2D.Vec2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure Pursuit path following controller.
 * 
 * <h2>How It Works</h2>
 * <p>Pure pursuit finds a "lookahead point" on the path ahead of the robot
 * and calculates the curvature needed to reach it. This creates smooth
 * path following behavior.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create path
 * List<Pose2D> waypoints = List.of(
 *     Pose2D.of(0, 0, 0),
 *     Pose2D.of(2, 0, 0),
 *     Pose2D.of(2, 2, Math.PI/2),
 *     Pose2D.of(0, 2, Math.PI)
 * );
 * 
 * // Create controller
 * var pursuit = new PurePursuit(waypoints)
 *     .setLookahead(0.5)    // 0.5m lookahead
 *     .setMaxVelocity(1.0); // 1 m/s max
 * 
 * // In control loop
 * Pose2D robotPose = getRobotPose();
 * DifferentialDrive.Velocity cmd = pursuit.calculate(robotPose);
 * 
 * if (pursuit.isFinished()) {
 *     // Path complete
 * }
 * }</pre>
 * 
 * <h2>Tuning</h2>
 * <ul>
 *   <li><b>Lookahead distance</b>: Larger = smoother but less accurate path tracking</li>
 *   <li><b>Velocity</b>: Should decrease with curvature for stability</li>
 * </ul>
 */
public class PurePursuit {
    
    private final List<Pose2D> path;
    private int currentSegment = 0;
    
    // Parameters
    private double lookaheadDistance = 0.5;  // meters
    private double maxVelocity = 1.0;        // m/s
    private double minVelocity = 0.1;        // m/s
    private double goalTolerance = 0.1;      // meters
    private boolean adaptiveLookahead = true;
    private double minLookahead = 0.2;
    private double maxLookahead = 1.0;
    
    // State
    private Pose2D lookaheadPoint;
    private double curvature;
    private boolean finished = false;
    
    // ==================== CONSTRUCTOR ====================
    
    public PurePursuit(List<Pose2D> path) {
        this.path = new ArrayList<>(path);
    }
    
    public PurePursuit(Pose2D... waypoints) {
        this.path = List.of(waypoints);
    }
    
    // ==================== CONFIGURATION ====================
    
    public PurePursuit setLookahead(double distance) {
        this.lookaheadDistance = distance;
        return this;
    }
    
    public PurePursuit setAdaptiveLookahead(double min, double max) {
        this.adaptiveLookahead = true;
        this.minLookahead = min;
        this.maxLookahead = max;
        return this;
    }
    
    public PurePursuit setMaxVelocity(double velocity) {
        this.maxVelocity = velocity;
        return this;
    }
    
    public PurePursuit setMinVelocity(double velocity) {
        this.minVelocity = velocity;
        return this;
    }
    
    public PurePursuit setGoalTolerance(double tolerance) {
        this.goalTolerance = tolerance;
        return this;
    }
    
    // ==================== CALCULATE ====================
    
    /**
     * Calculate velocity command to follow path.
     * 
     * @param robotPose Current robot pose
     * @return Velocity command (linear, angular)
     */
    public DifferentialDrive.Velocity calculate(Pose2D robotPose) {
        if (path.isEmpty() || finished) {
            return DifferentialDrive.Velocity.stop();
        }
        
        // Check if at goal
        Pose2D goal = path.get(path.size() - 1);
        if (robotPose.distanceTo(goal) < goalTolerance) {
            finished = true;
            return DifferentialDrive.Velocity.stop();
        }
        
        // Find lookahead point
        lookaheadPoint = findLookaheadPoint(robotPose);
        if (lookaheadPoint == null) {
            return DifferentialDrive.Velocity.stop();
        }
        
        // Calculate curvature to lookahead point
        curvature = calculateCurvature(robotPose, lookaheadPoint);
        
        // Calculate velocity (slow down for sharp turns)
        double velocity = calculateVelocity(curvature);
        double angular = velocity * curvature;
        
        return new DifferentialDrive.Velocity(velocity, angular);
    }
    
    /**
     * Find the lookahead point on the path.
     */
    private Pose2D findLookaheadPoint(Pose2D robotPose) {
        double effectiveLookahead = lookaheadDistance;
        
        // Adaptive lookahead based on velocity or curvature
        if (adaptiveLookahead) {
            // Use larger lookahead when going straight, smaller when turning
            double pathCurvature = estimatePathCurvature();
            effectiveLookahead = maxLookahead - (maxLookahead - minLookahead) 
                * Math.min(1, Math.abs(pathCurvature) * 2);
        }
        
        // Search for intersection with lookahead circle
        for (int i = currentSegment; i < path.size() - 1; i++) {
            Pose2D start = path.get(i);
            Pose2D end = path.get(i + 1);
            
            Pose2D intersection = circleLineIntersection(
                robotPose.x(), robotPose.y(), effectiveLookahead,
                start.x(), start.y(), end.x(), end.y()
            );
            
            if (intersection != null) {
                currentSegment = i;
                return intersection;
            }
        }
        
        // If no intersection, use closest point on path ahead
        return findClosestPointAhead(robotPose);
    }
    
    /**
     * Calculate curvature to reach lookahead point.
     * Curvature = 2 * sin(alpha) / L
     * where alpha is heading error and L is lookahead distance.
     */
    private double calculateCurvature(Pose2D robot, Pose2D lookahead) {
        // Transform lookahead to robot frame
        double dx = lookahead.x() - robot.x();
        double dy = lookahead.y() - robot.y();
        double L = Math.sqrt(dx * dx + dy * dy);
        
        if (L < 0.001) return 0;
        
        // Rotate to robot frame
        double cos = Math.cos(robot.theta());
        double sin = Math.sin(robot.theta());
        double localY = -dx * sin + dy * cos;
        
        // Curvature formula
        return 2 * localY / (L * L);
    }
    
    /**
     * Calculate velocity based on curvature.
     */
    private double calculateVelocity(double curvature) {
        // Slow down for sharp turns
        double turnFactor = 1.0 / (1.0 + Math.abs(curvature) * 2);
        double velocity = maxVelocity * turnFactor;
        
        // Slow down near goal
        Pose2D goal = path.get(path.size() - 1);
        double distToGoal = Math.sqrt(
            Math.pow(lookaheadPoint.x() - goal.x(), 2) +
            Math.pow(lookaheadPoint.y() - goal.y(), 2)
        );
        if (distToGoal < lookaheadDistance * 2) {
            velocity *= distToGoal / (lookaheadDistance * 2);
        }
        
        return Math.max(minVelocity, velocity);
    }
    
    /**
     * Find intersection of circle with line segment.
     */
    private Pose2D circleLineIntersection(
            double cx, double cy, double r,
            double x1, double y1, double x2, double y2) {
        
        double dx = x2 - x1;
        double dy = y2 - y1;
        double fx = x1 - cx;
        double fy = y1 - cy;
        
        double a = dx * dx + dy * dy;
        double b = 2 * (fx * dx + fy * dy);
        double c = fx * fx + fy * fy - r * r;
        
        double discriminant = b * b - 4 * a * c;
        if (discriminant < 0) return null;
        
        discriminant = Math.sqrt(discriminant);
        double t1 = (-b - discriminant) / (2 * a);
        double t2 = (-b + discriminant) / (2 * a);
        
        // Use the intersection further along the path
        double t = (t2 >= 0 && t2 <= 1) ? t2 : t1;
        if (t < 0 || t > 1) return null;
        
        return Pose2D.of(x1 + t * dx, y1 + t * dy);
    }
    
    /**
     * Find closest point on path ahead of robot.
     */
    private Pose2D findClosestPointAhead(Pose2D robot) {
        double minDist = Double.MAX_VALUE;
        Pose2D closest = null;
        
        for (int i = currentSegment; i < path.size(); i++) {
            double dist = robot.distanceTo(path.get(i));
            if (dist < minDist) {
                minDist = dist;
                closest = path.get(i);
            }
        }
        
        return closest;
    }
    
    /**
     * Estimate path curvature at current segment.
     */
    private double estimatePathCurvature() {
        if (currentSegment >= path.size() - 2) return 0;
        
        Pose2D p1 = path.get(currentSegment);
        Pose2D p2 = path.get(currentSegment + 1);
        Pose2D p3 = path.get(Math.min(currentSegment + 2, path.size() - 1));
        
        double angle1 = Math.atan2(p2.y() - p1.y(), p2.x() - p1.x());
        double angle2 = Math.atan2(p3.y() - p2.y(), p3.x() - p2.x());
        
        return Pose2D.normalizeAngle(angle2 - angle1);
    }
    
    // ==================== STATE ====================
    
    public boolean isFinished() {
        return finished;
    }
    
    public void reset() {
        currentSegment = 0;
        finished = false;
    }
    
    public Pose2D getLookaheadPoint() {
        return lookaheadPoint;
    }
    
    public double getCurvature() {
        return curvature;
    }
    
    public int getCurrentSegment() {
        return currentSegment;
    }
    
    public double getProgress() {
        return (double) currentSegment / (path.size() - 1);
    }
    
    // ==================== PATH UTILITIES ====================
    
    /**
     * Generate straight line path.
     */
    public static List<Pose2D> linePath(Pose2D start, Pose2D end, double spacing) {
        List<Pose2D> path = new ArrayList<>();
        double dist = start.distanceTo(end);
        int numPoints = (int) Math.ceil(dist / spacing);
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            path.add(start.interpolate(end, t));
        }
        
        return path;
    }
    
    /**
     * Generate arc path.
     */
    public static List<Pose2D> arcPath(Pose2D center, double radius, 
            double startAngle, double endAngle, double spacing) {
        List<Pose2D> path = new ArrayList<>();
        double arc = Math.abs(endAngle - startAngle) * radius;
        int numPoints = (int) Math.ceil(arc / spacing);
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double angle = startAngle + t * (endAngle - startAngle);
            double x = center.x() + radius * Math.cos(angle);
            double y = center.y() + radius * Math.sin(angle);
            path.add(Pose2D.of(x, y, angle + Math.PI / 2));
        }
        
        return path;
    }
}



