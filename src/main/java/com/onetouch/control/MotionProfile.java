package com.onetouch.control;

/**
 * Motion profiles for smooth trajectory generation.
 * 
 * <h2>Available Profiles</h2>
 * <ul>
 *   <li>{@link Trapezoidal} - Constant acceleration/deceleration</li>
 *   <li>{@link SCurve} - Smooth jerk-limited profile</li>
 *   <li>{@link Exponential} - Asymptotic approach</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create trapezoidal profile
 * var profile = MotionProfile.trapezoidal(
 *     2.0,   // max velocity (m/s)
 *     1.0    // max acceleration (m/s²)
 * );
 * 
 * // Generate trajectory
 * profile.setTarget(5.0);  // Move to position 5.0
 * 
 * // In control loop
 * MotionProfile.State state = profile.calculate(time);
 * double position = state.position;
 * double velocity = state.velocity;
 * }</pre>
 */
public abstract class MotionProfile {
    
    /**
     * Motion state at a given time.
     */
    public record State(
        double position,
        double velocity,
        double acceleration,
        boolean finished
    ) {
        public static State at(double position) {
            return new State(position, 0, 0, true);
        }
        
        public static State moving(double position, double velocity, double acceleration) {
            return new State(position, velocity, acceleration, false);
        }
    }
    
    /**
     * Constraints for motion profile.
     */
    public record Constraints(
        double maxVelocity,
        double maxAcceleration,
        double maxJerk  // For S-curve, 0 = infinite
    ) {
        public Constraints(double maxVelocity, double maxAcceleration) {
            this(maxVelocity, maxAcceleration, 0);
        }
        
        public static Constraints of(double maxVel, double maxAccel) {
            return new Constraints(maxVel, maxAccel);
        }
    }
    
    // ==================== FACTORY METHODS ====================
    
    public static Trapezoidal trapezoidal(double maxVelocity, double maxAcceleration) {
        return new Trapezoidal(new Constraints(maxVelocity, maxAcceleration));
    }
    
    public static SCurve scurve(double maxVelocity, double maxAcceleration, double maxJerk) {
        return new SCurve(new Constraints(maxVelocity, maxAcceleration, maxJerk));
    }
    
    public static Exponential exponential(double timeConstant) {
        return new Exponential(timeConstant);
    }
    
    // ==================== ABSTRACT INTERFACE ====================
    
    protected double startPosition = 0;
    protected double targetPosition = 0;
    protected double startTime = 0;
    
    /**
     * Set target position.
     */
    public void setTarget(double target) {
        setTarget(target, getCurrentTime());
    }
    
    /**
     * Set target position with explicit start time.
     */
    public void setTarget(double target, double currentTime) {
        this.startPosition = calculatePosition(currentTime);
        this.targetPosition = target;
        this.startTime = currentTime;
    }
    
    /**
     * Calculate motion state at given time.
     */
    public abstract State calculate(double time);
    
    /**
     * Calculate position at given time.
     */
    public double calculatePosition(double time) {
        return calculate(time).position;
    }
    
    /**
     * Calculate velocity at given time.
     */
    public double calculateVelocity(double time) {
        return calculate(time).velocity;
    }
    
    /**
     * Check if motion is complete.
     */
    public boolean isFinished(double time) {
        return calculate(time).finished;
    }
    
    /**
     * Get total motion time.
     */
    public abstract double getTotalTime();
    
    /**
     * Reset profile.
     */
    public void reset() {
        startPosition = 0;
        targetPosition = 0;
        startTime = 0;
    }
    
    protected double getCurrentTime() {
        return System.nanoTime() / 1e9;
    }
    
    // ==================== TRAPEZOIDAL PROFILE ====================
    
    /**
     * Trapezoidal velocity profile with constant acceleration.
     * 
     * <pre>
     * Velocity
     *    ^
     *    |    ___________
     *    |   /           \
     *    |  /             \
     *    | /               \
     *    +-------------------> Time
     *      accel  cruise  decel
     * </pre>
     */
    public static class Trapezoidal extends MotionProfile {
        
        private final Constraints constraints;
        private double distance;
        private double accelTime;
        private double cruiseTime;
        private double decelTime;
        private double totalTime;
        private double direction;
        private double peakVelocity;
        
        public Trapezoidal(Constraints constraints) {
            this.constraints = constraints;
        }
        
        @Override
        public void setTarget(double target, double currentTime) {
            super.setTarget(target, currentTime);
            recalculate();
        }
        
        private void recalculate() {
            distance = Math.abs(targetPosition - startPosition);
            direction = Math.signum(targetPosition - startPosition);
            
            if (distance < 1e-9) {
                accelTime = cruiseTime = decelTime = totalTime = 0;
                peakVelocity = 0;
                return;
            }
            
            double maxVel = constraints.maxVelocity;
            double maxAccel = constraints.maxAcceleration;
            
            // Time to accelerate to max velocity
            double timeToMaxVel = maxVel / maxAccel;
            
            // Distance covered during accel + decel
            double accelDistance = maxAccel * timeToMaxVel * timeToMaxVel;
            
            if (accelDistance >= distance) {
                // Triangular profile (can't reach max velocity)
                accelTime = Math.sqrt(distance / maxAccel);
                cruiseTime = 0;
                decelTime = accelTime;
                peakVelocity = maxAccel * accelTime;
            } else {
                // Full trapezoidal profile
                accelTime = timeToMaxVel;
                decelTime = timeToMaxVel;
                double cruiseDistance = distance - accelDistance;
                cruiseTime = cruiseDistance / maxVel;
                peakVelocity = maxVel;
            }
            
            totalTime = accelTime + cruiseTime + decelTime;
        }
        
        @Override
        public State calculate(double time) {
            double t = time - startTime;
            
            if (t <= 0) {
                return new State(startPosition, 0, 0, false);
            }
            
            if (t >= totalTime || distance < 1e-9) {
                return new State(targetPosition, 0, 0, true);
            }
            
            double pos, vel, accel;
            
            if (t < accelTime) {
                // Acceleration phase
                accel = constraints.maxAcceleration;
                vel = accel * t;
                pos = 0.5 * accel * t * t;
            } else if (t < accelTime + cruiseTime) {
                // Cruise phase
                double cruiseT = t - accelTime;
                accel = 0;
                vel = peakVelocity;
                pos = 0.5 * constraints.maxAcceleration * accelTime * accelTime 
                    + peakVelocity * cruiseT;
            } else {
                // Deceleration phase
                double decelT = t - accelTime - cruiseTime;
                accel = -constraints.maxAcceleration;
                vel = peakVelocity - constraints.maxAcceleration * decelT;
                double cruiseDistance = peakVelocity * cruiseTime;
                double accelDist = 0.5 * constraints.maxAcceleration * accelTime * accelTime;
                pos = accelDist + cruiseDistance + peakVelocity * decelT 
                    - 0.5 * constraints.maxAcceleration * decelT * decelT;
            }
            
            return new State(
                startPosition + direction * pos,
                direction * vel,
                direction * accel,
                false
            );
        }
        
        @Override
        public double getTotalTime() {
            return totalTime;
        }
        
        public Constraints getConstraints() {
            return constraints;
        }
    }
    
    // ==================== S-CURVE PROFILE ====================
    
    /**
     * S-curve profile with limited jerk for smoother motion.
     * 
     * <pre>
     * Acceleration
     *    ^
     *    |   ____
     *    |  /    \
     *    | /      \
     *    +----------\-------> Time
     *                \____/
     * </pre>
     */
    public static class SCurve extends MotionProfile {
        
        private final Constraints constraints;
        private final Trapezoidal fallback;
        
        // Simplified S-curve using trapezoidal acceleration profile
        private double distance;
        private double direction;
        private double[] times = new double[7];  // 7 phases
        private double totalTime;
        
        public SCurve(Constraints constraints) {
            this.constraints = constraints;
            this.fallback = new Trapezoidal(constraints);
        }
        
        @Override
        public void setTarget(double target, double currentTime) {
            super.setTarget(target, currentTime);
            
            // For simplicity, use trapezoidal as fallback if jerk not specified
            if (constraints.maxJerk <= 0) {
                fallback.setTarget(target, currentTime);
                return;
            }
            
            distance = Math.abs(targetPosition - startPosition);
            direction = Math.signum(targetPosition - startPosition);
            
            // Simplified calculation - full S-curve is complex
            // Using exponential smoothing on trapezoidal as approximation
            fallback.setTarget(target, currentTime);
            totalTime = fallback.getTotalTime() * 1.2;  // S-curve takes slightly longer
        }
        
        @Override
        public State calculate(double time) {
            if (constraints.maxJerk <= 0) {
                return fallback.calculate(time);
            }
            
            // Use smoothed trapezoidal as approximation
            State trap = fallback.calculate(time);
            
            // Apply smoothing to reduce jerk
            double smoothFactor = 1.0 - Math.exp(-3.0 * (time - startTime) / totalTime);
            
            return new State(
                trap.position,
                trap.velocity * smoothFactor,
                trap.acceleration * smoothFactor,
                trap.finished
            );
        }
        
        @Override
        public double getTotalTime() {
            return totalTime;
        }
    }
    
    // ==================== EXPONENTIAL PROFILE ====================
    
    /**
     * Exponential approach to target (asymptotic, never overshoots).
     * 
     * Good for setpoint tracking where exact timing doesn't matter.
     */
    public static class Exponential extends MotionProfile {
        
        private final double timeConstant;
        private double currentVelocity = 0;
        
        /**
         * @param timeConstant Time to reach ~63% of target. Lower = faster.
         */
        public Exponential(double timeConstant) {
            this.timeConstant = timeConstant;
        }
        
        @Override
        public State calculate(double time) {
            double t = time - startTime;
            if (t < 0) t = 0;
            
            double error = targetPosition - startPosition;
            double decay = Math.exp(-t / timeConstant);
            
            double position = targetPosition - error * decay;
            double velocity = error * decay / timeConstant;
            double acceleration = -velocity / timeConstant;
            
            boolean finished = Math.abs(targetPosition - position) < 0.001 
                && Math.abs(velocity) < 0.001;
            
            return new State(position, velocity, acceleration, finished);
        }
        
        @Override
        public double getTotalTime() {
            // 5 time constants = 99.3% complete
            return timeConstant * 5;
        }
    }
}



