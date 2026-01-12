package com.onetouch.robot.control;

import com.onetouch.robot.DriveConfig;
import com.onetouch.robot.WheelCommand;
import com.onetouch.robot.sensors.SensorData;

/**
 * Position controller - drive to a target pose.
 * 
 * Uses SLAM or odometry feedback for closed-loop position control.
 * Produces velocity commands for the robot.
 * 
 * Only used when SLAM/IMU provides reliable pose feedback.
 * Without feedback, use open-loop velocity control instead.
 */
public class PositionController {
    
    private final DriveConfig config;
    private final float maxLinear;
    private final float maxAngular;
    
    // Target
    private float targetX = 0;
    private float targetY = 0;
    private float targetTheta = Float.NaN;  // NaN = don't care about final heading
    
    // Gains
    private float positionKp = 1.0f;
    private float headingKp = 2.0f;
    
    // Thresholds
    private float positionTolerance = 0.1f;  // meters
    private float headingTolerance = 0.1f;   // radians (~6 degrees)
    
    // State
    private boolean targetReached = false;
    
    public PositionController(DriveConfig config) {
        this.config = config;
        this.maxLinear = config.maxLinearSpeed();
        this.maxAngular = config.maxAngularSpeed();
    }
    
    /**
     * Set target position.
     */
    public PositionController setTarget(float x, float y) {
        this.targetX = x;
        this.targetY = y;
        this.targetTheta = Float.NaN;
        this.targetReached = false;
        return this;
    }
    
    /**
     * Set target position and heading.
     */
    public PositionController setTarget(float x, float y, float theta) {
        this.targetX = x;
        this.targetY = y;
        this.targetTheta = theta;
        this.targetReached = false;
        return this;
    }
    
    /**
     * Compute velocity command to reach target.
     * 
     * Returns null if target is reached or no valid feedback.
     */
    public WheelCommand.SetVelocity compute(SensorData.FusedState state) {
        if (state == null || !state.isReliable()) {
            return WheelCommand.SetVelocity.stop();
        }
        
        // Calculate error
        float dx = targetX - state.x();
        float dy = targetY - state.y();
        float distance = (float) Math.sqrt(dx * dx + dy * dy);
        
        // Check if position reached
        if (distance < positionTolerance) {
            // Check heading if specified
            if (!Float.isNaN(targetTheta)) {
                float headingError = normalizeAngle(targetTheta - state.theta());
                if (Math.abs(headingError) < headingTolerance) {
                    targetReached = true;
                    return WheelCommand.SetVelocity.stop();
                }
                // Turn in place to reach target heading
                float angular = headingKp * headingError;
                angular = clamp(angular, -maxAngular, maxAngular);
                return new WheelCommand.SetVelocity(0, angular);
            }
            targetReached = true;
            return WheelCommand.SetVelocity.stop();
        }
        
        // Calculate desired heading to target
        float desiredHeading = (float) Math.atan2(dy, dx);
        float headingError = normalizeAngle(desiredHeading - state.theta());
        
        // If heading error is large, turn first
        if (Math.abs(headingError) > Math.PI / 4) {  // > 45 degrees
            float angular = headingKp * headingError;
            angular = clamp(angular, -maxAngular, maxAngular);
            return new WheelCommand.SetVelocity(0, angular);
        }
        
        // Drive towards target
        float linear = positionKp * distance;
        float angular = headingKp * headingError;
        
        // Apply limits
        linear = clamp(linear, 0, maxLinear);
        angular = clamp(angular, -maxAngular, maxAngular);
        
        return new WheelCommand.SetVelocity(linear, angular);
    }
    
    /**
     * Check if target has been reached.
     */
    public boolean isTargetReached() {
        return targetReached;
    }
    
    /**
     * Get distance to target.
     */
    public float getDistanceToTarget(SensorData.FusedState state) {
        if (state == null) return Float.MAX_VALUE;
        float dx = targetX - state.x();
        float dy = targetY - state.y();
        return (float) Math.sqrt(dx * dx + dy * dy);
    }
    
    /**
     * Cancel current target.
     */
    public void cancel() {
        targetReached = true;
    }
    
    // ==================== CONFIGURATION ====================
    
    public PositionController setGains(float positionKp, float headingKp) {
        this.positionKp = positionKp;
        this.headingKp = headingKp;
        return this;
    }
    
    public PositionController setTolerances(float position, float heading) {
        this.positionTolerance = position;
        this.headingTolerance = heading;
        return this;
    }
    
    // ==================== UTILITIES ====================
    
    private static float normalizeAngle(float angle) {
        while (angle > Math.PI) angle -= 2 * Math.PI;
        while (angle < -Math.PI) angle += 2 * Math.PI;
        return angle;
    }
    
    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }
}

