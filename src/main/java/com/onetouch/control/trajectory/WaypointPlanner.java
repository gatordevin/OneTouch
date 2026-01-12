package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import com.onetouch.control.MotionProfile;
import java.util.ArrayList;
import java.util.List;

/**
 * Waypoint-based trajectory planning with velocity profiles.
 * 
 * <h2>Features</h2>
 * <ul>
 *   <li>Velocity profiling along path</li>
 *   <li>Curvature-based speed limiting</li>
 *   <li>Acceleration constraints</li>
 *   <li>Time-optimal trajectories</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create planner with constraints
 * var planner = new WaypointPlanner()
 *     .setMaxVelocity(2.0)      // m/s
 *     .setMaxAcceleration(1.0)  // m/s²
 *     .setMaxCurvatureVelocity(0.5);  // m/s at max curvature
 * 
 * // Plan trajectory
 * var trajectory = planner.plan(waypoints);
 * 
 * // Sample at time
 * TrajectoryPoint point = trajectory.sample(1.5);  // at t=1.5s
 * }</pre>
 */
public class WaypointPlanner {
    
    private double maxVelocity = 2.0;        // m/s
    private double maxAcceleration = 1.0;    // m/s²
    private double maxDeceleration = 2.0;    // m/s² (often higher than accel)
    private double maxCurvatureVel = 0.3;    // m/s at high curvature
    private double curvatureThreshold = 1.0; // 1/m - curvature for max slowdown
    
    // ==================== CONFIGURATION ====================
    
    public WaypointPlanner setMaxVelocity(double vel) {
        this.maxVelocity = vel;
        return this;
    }
    
    public WaypointPlanner setMaxAcceleration(double accel) {
        this.maxAcceleration = accel;
        return this;
    }
    
    public WaypointPlanner setMaxDeceleration(double decel) {
        this.maxDeceleration = decel;
        return this;
    }
    
    public WaypointPlanner setMaxCurvatureVelocity(double vel) {
        this.maxCurvatureVel = vel;
        return this;
    }
    
    public WaypointPlanner setCurvatureThreshold(double curvature) {
        this.curvatureThreshold = curvature;
        return this;
    }
    
    // ==================== PLANNING ====================
    
    /**
     * Plan time-optimal trajectory through waypoints.
     */
    public Trajectory plan(List<Pose2D> waypoints) {
        if (waypoints.size() < 2) {
            return new Trajectory(waypoints, new double[0], new double[0]);
        }
        
        int n = waypoints.size();
        double[] distances = new double[n];
        double[] velocities = new double[n];
        double[] times = new double[n];
        
        // Calculate distances
        distances[0] = 0;
        for (int i = 1; i < n; i++) {
            distances[i] = distances[i-1] + waypoints.get(i-1).distanceTo(waypoints.get(i));
        }
        
        // Calculate curvature-limited velocities
        for (int i = 0; i < n; i++) {
            double curvature = estimateCurvature(waypoints, i);
            velocities[i] = velocityFromCurvature(curvature);
        }
        
        // Forward pass: apply acceleration limit
        velocities[0] = 0;  // Start from rest
        for (int i = 1; i < n; i++) {
            double ds = distances[i] - distances[i-1];
            double maxVel = Math.sqrt(velocities[i-1] * velocities[i-1] + 2 * maxAcceleration * ds);
            velocities[i] = Math.min(velocities[i], maxVel);
        }
        
        // Backward pass: apply deceleration limit
        velocities[n-1] = 0;  // End at rest
        for (int i = n - 2; i >= 0; i--) {
            double ds = distances[i+1] - distances[i];
            double maxVel = Math.sqrt(velocities[i+1] * velocities[i+1] + 2 * maxDeceleration * ds);
            velocities[i] = Math.min(velocities[i], maxVel);
        }
        
        // Calculate times
        times[0] = 0;
        for (int i = 1; i < n; i++) {
            double ds = distances[i] - distances[i-1];
            double avgVel = (velocities[i-1] + velocities[i]) / 2;
            if (avgVel < 0.001) avgVel = 0.001;  // Avoid division by zero
            times[i] = times[i-1] + ds / avgVel;
        }
        
        return new Trajectory(waypoints, velocities, times);
    }
    
    /**
     * Plan with custom velocity at each waypoint.
     */
    public Trajectory planWithVelocities(List<Pose2D> waypoints, double[] targetVelocities) {
        if (waypoints.size() < 2 || targetVelocities.length != waypoints.size()) {
            return plan(waypoints);
        }
        
        int n = waypoints.size();
        double[] distances = new double[n];
        double[] velocities = targetVelocities.clone();
        double[] times = new double[n];
        
        // Calculate distances
        distances[0] = 0;
        for (int i = 1; i < n; i++) {
            distances[i] = distances[i-1] + waypoints.get(i-1).distanceTo(waypoints.get(i));
        }
        
        // Enforce acceleration limits
        for (int i = 1; i < n; i++) {
            double ds = distances[i] - distances[i-1];
            double maxVel = Math.sqrt(velocities[i-1] * velocities[i-1] + 2 * maxAcceleration * ds);
            velocities[i] = Math.min(velocities[i], maxVel);
        }
        
        // Enforce deceleration limits
        for (int i = n - 2; i >= 0; i--) {
            double ds = distances[i+1] - distances[i];
            double maxVel = Math.sqrt(velocities[i+1] * velocities[i+1] + 2 * maxDeceleration * ds);
            velocities[i] = Math.min(velocities[i], maxVel);
        }
        
        // Calculate times
        times[0] = 0;
        for (int i = 1; i < n; i++) {
            double ds = distances[i] - distances[i-1];
            double avgVel = (velocities[i-1] + velocities[i]) / 2;
            if (avgVel < 0.001) avgVel = 0.001;
            times[i] = times[i-1] + ds / avgVel;
        }
        
        return new Trajectory(waypoints, velocities, times);
    }
    
    private double estimateCurvature(List<Pose2D> waypoints, int index) {
        if (index <= 0 || index >= waypoints.size() - 1) return 0;
        
        Pose2D prev = waypoints.get(index - 1);
        Pose2D curr = waypoints.get(index);
        Pose2D next = waypoints.get(index + 1);
        
        // Three-point curvature estimation
        double dx1 = curr.x() - prev.x();
        double dy1 = curr.y() - prev.y();
        double dx2 = next.x() - curr.x();
        double dy2 = next.y() - curr.y();
        
        double cross = dx1 * dy2 - dy1 * dx2;
        double len1 = Math.sqrt(dx1*dx1 + dy1*dy1);
        double len2 = Math.sqrt(dx2*dx2 + dy2*dy2);
        
        if (len1 < 0.001 || len2 < 0.001) return 0;
        
        return 2 * cross / (len1 * len2 * (len1 + len2) / 2);
    }
    
    private double velocityFromCurvature(double curvature) {
        double absCurvature = Math.abs(curvature);
        if (absCurvature < 0.001) return maxVelocity;
        
        double factor = Math.max(0, 1 - absCurvature / curvatureThreshold);
        return maxCurvatureVel + factor * (maxVelocity - maxCurvatureVel);
    }
    
    // ==================== TRAJECTORY ====================
    
    /**
     * Time-parameterized trajectory.
     */
    public static class Trajectory {
        private final List<Pose2D> waypoints;
        private final double[] velocities;
        private final double[] times;
        
        Trajectory(List<Pose2D> waypoints, double[] velocities, double[] times) {
            this.waypoints = new ArrayList<>(waypoints);
            this.velocities = velocities;
            this.times = times;
        }
        
        /**
         * Sample trajectory at given time.
         */
        public TrajectoryPoint sample(double t) {
            if (waypoints.isEmpty()) {
                return new TrajectoryPoint(Pose2D.ZERO, 0, 0, true);
            }
            
            if (t <= 0) {
                return new TrajectoryPoint(waypoints.get(0), velocities[0], 0, false);
            }
            
            if (t >= getTotalTime()) {
                return new TrajectoryPoint(
                    waypoints.get(waypoints.size() - 1), 0, 0, true
                );
            }
            
            // Find segment
            int i = 0;
            while (i < times.length - 1 && times[i + 1] < t) {
                i++;
            }
            
            // Interpolate within segment
            double segmentTime = times[i + 1] - times[i];
            double localT = (t - times[i]) / segmentTime;
            
            Pose2D pose = waypoints.get(i).interpolate(waypoints.get(i + 1), localT);
            double velocity = velocities[i] + localT * (velocities[i + 1] - velocities[i]);
            double acceleration = (velocities[i + 1] - velocities[i]) / segmentTime;
            
            return new TrajectoryPoint(pose, velocity, acceleration, false);
        }
        
        /**
         * Get total trajectory time.
         */
        public double getTotalTime() {
            return times.length > 0 ? times[times.length - 1] : 0;
        }
        
        /**
         * Get total path length.
         */
        public double getTotalLength() {
            double length = 0;
            for (int i = 1; i < waypoints.size(); i++) {
                length += waypoints.get(i - 1).distanceTo(waypoints.get(i));
            }
            return length;
        }
        
        /**
         * Get all waypoints.
         */
        public List<Pose2D> getWaypoints() {
            return new ArrayList<>(waypoints);
        }
        
        /**
         * Get velocity profile.
         */
        public double[] getVelocities() {
            return velocities.clone();
        }
        
        /**
         * Get time stamps.
         */
        public double[] getTimes() {
            return times.clone();
        }
    }
    
    /**
     * Single point on trajectory with velocity info.
     */
    public record TrajectoryPoint(
        Pose2D pose,
        double velocity,
        double acceleration,
        boolean finished
    ) {}
}



