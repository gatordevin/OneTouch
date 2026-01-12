package com.onetouch.control;

/**
 * Differential drive kinematics and odometry.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create drive model
 * var drive = new DifferentialDrive(
 *     0.4,   // track width (m)
 *     0.08   // wheel radius (m)
 * );
 * 
 * // Forward kinematics: wheel speeds -> robot velocity
 * DifferentialDrive.Velocity vel = drive.wheelToRobot(leftRps, rightRps);
 * 
 * // Inverse kinematics: robot velocity -> wheel speeds  
 * DifferentialDrive.WheelSpeeds wheels = drive.robotToWheel(linear, angular);
 * 
 * // Odometry: integrate wheel encoder readings
 * Pose2D newPose = drive.updateOdometry(leftDelta, rightDelta);
 * }</pre>
 */
public class DifferentialDrive {
    
    private final double trackWidth;     // Distance between wheels (m)
    private final double wheelRadius;    // Wheel radius (m)
    private final double wheelCircumference;
    
    // Odometry state
    private Pose2D pose = Pose2D.ZERO;
    
    // ==================== RECORDS ====================
    
    /**
     * Robot velocity (linear + angular).
     */
    public record Velocity(double linear, double angular) {
        
        public static Velocity of(double linear, double angular) {
            return new Velocity(linear, angular);
        }
        
        public static Velocity stop() {
            return new Velocity(0, 0);
        }
        
        /**
         * Scale velocity by factor.
         */
        public Velocity scale(double factor) {
            return new Velocity(linear * factor, angular * factor);
        }
        
        /**
         * Limit velocity to max values.
         */
        public Velocity limit(double maxLinear, double maxAngular) {
            double l = Math.max(-maxLinear, Math.min(maxLinear, linear));
            double a = Math.max(-maxAngular, Math.min(maxAngular, angular));
            return new Velocity(l, a);
        }
        
        /**
         * Check if effectively stopped.
         */
        public boolean isStopped(double tolerance) {
            return Math.abs(linear) < tolerance && Math.abs(angular) < tolerance;
        }
    }
    
    /**
     * Wheel speeds (left + right).
     */
    public record WheelSpeeds(double left, double right) {
        
        public static WheelSpeeds of(double left, double right) {
            return new WheelSpeeds(left, right);
        }
        
        public static WheelSpeeds stop() {
            return new WheelSpeeds(0, 0);
        }
        
        /**
         * Scale wheel speeds.
         */
        public WheelSpeeds scale(double factor) {
            return new WheelSpeeds(left * factor, right * factor);
        }
        
        /**
         * Limit wheel speeds symmetrically.
         */
        public WheelSpeeds limit(double maxSpeed) {
            double max = Math.max(Math.abs(left), Math.abs(right));
            if (max > maxSpeed) {
                double scale = maxSpeed / max;
                return new WheelSpeeds(left * scale, right * scale);
            }
            return this;
        }
        
        /**
         * Average speed.
         */
        public double average() {
            return (left + right) / 2;
        }
        
        /**
         * Speed difference (right - left).
         */
        public double difference() {
            return right - left;
        }
    }
    
    // ==================== CONSTRUCTOR ====================
    
    /**
     * Create differential drive model.
     * 
     * @param trackWidth  Distance between wheel centers (m)
     * @param wheelRadius Wheel radius (m)
     */
    public DifferentialDrive(double trackWidth, double wheelRadius) {
        this.trackWidth = trackWidth;
        this.wheelRadius = wheelRadius;
        this.wheelCircumference = 2 * Math.PI * wheelRadius;
    }
    
    // ==================== FORWARD KINEMATICS ====================
    
    /**
     * Convert wheel speeds (RPS) to robot velocity.
     * 
     * @param leftRps  Left wheel rotations per second
     * @param rightRps Right wheel rotations per second
     * @return Robot velocity (linear m/s, angular rad/s)
     */
    public Velocity wheelToRobot(double leftRps, double rightRps) {
        double leftVel = leftRps * wheelCircumference;
        double rightVel = rightRps * wheelCircumference;
        
        double linear = (leftVel + rightVel) / 2;
        double angular = (rightVel - leftVel) / trackWidth;
        
        return new Velocity(linear, angular);
    }
    
    /**
     * Convert wheel speeds to robot velocity.
     */
    public Velocity wheelToRobot(WheelSpeeds wheels) {
        return wheelToRobot(wheels.left, wheels.right);
    }
    
    /**
     * Convert wheel linear velocities (m/s) to robot velocity.
     */
    public Velocity wheelVelocityToRobot(double leftVel, double rightVel) {
        double linear = (leftVel + rightVel) / 2;
        double angular = (rightVel - leftVel) / trackWidth;
        return new Velocity(linear, angular);
    }
    
    // ==================== INVERSE KINEMATICS ====================
    
    /**
     * Convert robot velocity to wheel speeds (RPS).
     * 
     * @param linear  Forward velocity (m/s)
     * @param angular Angular velocity (rad/s, positive = counterclockwise)
     * @return Wheel speeds in RPS
     */
    public WheelSpeeds robotToWheel(double linear, double angular) {
        double leftVel = linear - angular * trackWidth / 2;
        double rightVel = linear + angular * trackWidth / 2;
        
        double leftRps = leftVel / wheelCircumference;
        double rightRps = rightVel / wheelCircumference;
        
        return new WheelSpeeds(leftRps, rightRps);
    }
    
    /**
     * Convert robot velocity to wheel speeds.
     */
    public WheelSpeeds robotToWheel(Velocity velocity) {
        return robotToWheel(velocity.linear, velocity.angular);
    }
    
    /**
     * Convert robot velocity to wheel linear velocities (m/s).
     */
    public WheelSpeeds robotToWheelVelocity(double linear, double angular) {
        double leftVel = linear - angular * trackWidth / 2;
        double rightVel = linear + angular * trackWidth / 2;
        return new WheelSpeeds(leftVel, rightVel);
    }
    
    // ==================== ODOMETRY ====================
    
    /**
     * Update odometry from wheel encoder deltas.
     * 
     * @param leftDelta  Left wheel distance traveled since last update (m)
     * @param rightDelta Right wheel distance traveled since last update (m)
     * @return Updated pose
     */
    public Pose2D updateOdometry(double leftDelta, double rightDelta) {
        double linear = (leftDelta + rightDelta) / 2;
        double angular = (rightDelta - leftDelta) / trackWidth;
        
        double newTheta;
        double dx, dy;
        
        if (Math.abs(angular) < 1e-9) {
            // Straight line motion
            dx = linear * Math.cos(pose.theta());
            dy = linear * Math.sin(pose.theta());
            newTheta = pose.theta();
        } else {
            // Arc motion
            double radius = linear / angular;
            newTheta = Pose2D.normalizeAngle(pose.theta() + angular);
            
            // More accurate arc integration
            dx = radius * (Math.sin(newTheta) - Math.sin(pose.theta()));
            dy = radius * (Math.cos(pose.theta()) - Math.cos(newTheta));
        }
        
        pose = new Pose2D(pose.x() + dx, pose.y() + dy, newTheta);
        return pose;
    }
    
    /**
     * Update odometry from wheel encoder rotations (not distance).
     * 
     * @param leftRotations  Left wheel rotations since last update
     * @param rightRotations Right wheel rotations since last update
     * @return Updated pose
     */
    public Pose2D updateOdometryRotations(double leftRotations, double rightRotations) {
        double leftDelta = leftRotations * wheelCircumference;
        double rightDelta = rightRotations * wheelCircumference;
        return updateOdometry(leftDelta, rightDelta);
    }
    
    /**
     * Reset odometry to origin.
     */
    public void resetOdometry() {
        pose = Pose2D.ZERO;
    }
    
    /**
     * Reset odometry to specific pose.
     */
    public void resetOdometry(Pose2D newPose) {
        pose = newPose;
    }
    
    /**
     * Get current pose estimate.
     */
    public Pose2D getPose() {
        return pose;
    }
    
    // ==================== GETTERS ====================
    
    public double getTrackWidth() { return trackWidth; }
    public double getWheelRadius() { return wheelRadius; }
    public double getWheelCircumference() { return wheelCircumference; }
    
    // ==================== UTILITIES ====================
    
    /**
     * Calculate turning radius for given linear and angular velocity.
     * Returns infinity for straight motion.
     */
    public static double turningRadius(double linear, double angular) {
        if (Math.abs(angular) < 1e-9) return Double.POSITIVE_INFINITY;
        return linear / angular;
    }
    
    /**
     * Calculate curvature (1/radius).
     */
    public static double curvature(double linear, double angular) {
        if (Math.abs(linear) < 1e-9) return angular > 0 ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
        return angular / linear;
    }
    
    @Override
    public String toString() {
        return String.format("DifferentialDrive(track=%.3fm, wheel=%.3fm)", trackWidth, wheelRadius);
    }
}



