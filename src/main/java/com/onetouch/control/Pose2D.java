package com.onetouch.control;

/**
 * 2D robot pose (position + heading).
 * 
 * <h2>Coordinate System</h2>
 * <ul>
 *   <li>X: Forward (positive = forward)</li>
 *   <li>Y: Left (positive = left)</li>
 *   <li>Theta: Heading in radians (0 = forward, positive = counterclockwise)</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create pose
 * var pose = Pose2D.of(1.0, 2.0, Math.PI/4);
 * 
 * // Transform operations
 * var translated = pose.plus(new Pose2D(0.5, 0, 0));
 * var rotated = pose.rotateBy(Math.PI/2);
 * 
 * // Distance calculations
 * double dist = pose.distanceTo(otherPose);
 * double angle = pose.angleTo(otherPose);
 * }</pre>
 */
public record Pose2D(double x, double y, double theta) {
    
    public static final Pose2D ZERO = new Pose2D(0, 0, 0);
    
    // ==================== FACTORIES ====================
    
    public static Pose2D of(double x, double y, double theta) {
        return new Pose2D(x, y, theta);
    }
    
    public static Pose2D of(double x, double y) {
        return new Pose2D(x, y, 0);
    }
    
    public static Pose2D fromDegrees(double x, double y, double thetaDegrees) {
        return new Pose2D(x, y, Math.toRadians(thetaDegrees));
    }
    
    // ==================== TRANSFORMATIONS ====================
    
    /**
     * Add another pose (translation in local frame, then rotation).
     */
    public Pose2D plus(Pose2D other) {
        double cos = Math.cos(theta);
        double sin = Math.sin(theta);
        return new Pose2D(
            x + other.x * cos - other.y * sin,
            y + other.x * sin + other.y * cos,
            normalizeAngle(theta + other.theta)
        );
    }
    
    /**
     * Subtract another pose.
     */
    public Pose2D minus(Pose2D other) {
        double cos = Math.cos(other.theta);
        double sin = Math.sin(other.theta);
        double dx = x - other.x;
        double dy = y - other.y;
        return new Pose2D(
            dx * cos + dy * sin,
            -dx * sin + dy * cos,
            normalizeAngle(theta - other.theta)
        );
    }
    
    /**
     * Translate by dx, dy in world frame.
     */
    public Pose2D translate(double dx, double dy) {
        return new Pose2D(x + dx, y + dy, theta);
    }
    
    /**
     * Rotate heading by given angle.
     */
    public Pose2D rotateBy(double angle) {
        return new Pose2D(x, y, normalizeAngle(theta + angle));
    }
    
    /**
     * Scale x and y by factor.
     */
    public Pose2D scale(double factor) {
        return new Pose2D(x * factor, y * factor, theta);
    }
    
    /**
     * Transform a point from local to global coordinates.
     */
    public Pose2D transformLocalToGlobal(Pose2D local) {
        return plus(local);
    }
    
    /**
     * Transform a point from global to local coordinates.
     */
    public Pose2D transformGlobalToLocal(Pose2D global) {
        return global.minus(this);
    }
    
    /**
     * Interpolate between this pose and another.
     * 
     * @param other Target pose
     * @param t     Interpolation factor (0 = this, 1 = other)
     */
    public Pose2D interpolate(Pose2D other, double t) {
        return new Pose2D(
            x + t * (other.x - x),
            y + t * (other.y - y),
            interpolateAngle(theta, other.theta, t)
        );
    }
    
    // ==================== DISTANCE & ANGLE ====================
    
    /**
     * Euclidean distance to another pose.
     */
    public double distanceTo(Pose2D other) {
        double dx = other.x - x;
        double dy = other.y - y;
        return Math.sqrt(dx * dx + dy * dy);
    }
    
    /**
     * Angle from this pose to another point.
     */
    public double angleTo(Pose2D other) {
        return Math.atan2(other.y - y, other.x - x);
    }
    
    /**
     * Angle error from current heading to face another pose.
     */
    public double headingErrorTo(Pose2D target) {
        double targetAngle = angleTo(target);
        return normalizeAngle(targetAngle - theta);
    }
    
    /**
     * Heading difference (angle between headings).
     */
    public double headingDifference(Pose2D other) {
        return normalizeAngle(other.theta - theta);
    }
    
    // ==================== ACCESSORS ====================
    
    public double thetaDegrees() {
        return Math.toDegrees(theta);
    }
    
    public Vec2D position() {
        return new Vec2D(x, y);
    }
    
    /**
     * Unit vector in heading direction.
     */
    public Vec2D headingVector() {
        return new Vec2D(Math.cos(theta), Math.sin(theta));
    }
    
    /**
     * Check if approximately equal to another pose.
     */
    public boolean isNear(Pose2D other, double posTolerance, double angleTolerance) {
        return distanceTo(other) < posTolerance 
            && Math.abs(normalizeAngle(theta - other.theta)) < angleTolerance;
    }
    
    // ==================== UTILITIES ====================
    
    /**
     * Normalize angle to [-π, π].
     */
    public static double normalizeAngle(double angle) {
        while (angle > Math.PI) angle -= 2 * Math.PI;
        while (angle < -Math.PI) angle += 2 * Math.PI;
        return angle;
    }
    
    /**
     * Interpolate between two angles (shortest path).
     */
    public static double interpolateAngle(double a1, double a2, double t) {
        double diff = normalizeAngle(a2 - a1);
        return normalizeAngle(a1 + t * diff);
    }
    
    @Override
    public String toString() {
        return String.format("Pose2D(%.3f, %.3f, %.1f°)", x, y, Math.toDegrees(theta));
    }
    
    // ==================== VEC2D HELPER ====================
    
    /**
     * Simple 2D vector.
     */
    public record Vec2D(double x, double y) {
        
        public static final Vec2D ZERO = new Vec2D(0, 0);
        
        public double magnitude() {
            return Math.sqrt(x * x + y * y);
        }
        
        public double angle() {
            return Math.atan2(y, x);
        }
        
        public Vec2D normalize() {
            double mag = magnitude();
            return mag > 0 ? new Vec2D(x / mag, y / mag) : ZERO;
        }
        
        public Vec2D plus(Vec2D other) {
            return new Vec2D(x + other.x, y + other.y);
        }
        
        public Vec2D minus(Vec2D other) {
            return new Vec2D(x - other.x, y - other.y);
        }
        
        public Vec2D times(double scalar) {
            return new Vec2D(x * scalar, y * scalar);
        }
        
        public double dot(Vec2D other) {
            return x * other.x + y * other.y;
        }
        
        public double cross(Vec2D other) {
            return x * other.y - y * other.x;
        }
        
        public Vec2D rotate(double angle) {
            double cos = Math.cos(angle);
            double sin = Math.sin(angle);
            return new Vec2D(x * cos - y * sin, x * sin + y * cos);
        }
    }
}



