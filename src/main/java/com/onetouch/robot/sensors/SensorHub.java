package com.onetouch.robot.sensors;

import com.onetouch.api.Result;
import com.onetouch.robot.WheelFeedback;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Central hub for all sensor data.
 * 
 * Provides a unified interface to:
 * - Odometry (from wheel encoders)
 * - IMU (optional)
 * - SLAM (optional)
 * - Fused state estimate
 * 
 * Sensors can be added/removed at runtime - the hub adapts automatically.
 */
public class SensorHub implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(SensorHub.class);
    
    // Latest data from each source
    private final AtomicReference<WheelFeedback.Odometry> odometry = new AtomicReference<>();
    private final AtomicReference<SensorData.IMU> imu = new AtomicReference<>();
    private final AtomicReference<SensorData.SlamPose> slam = new AtomicReference<>();
    private final AtomicReference<SensorData.FusedState> fused = new AtomicReference<>();
    
    // Callbacks
    private Consumer<SensorData.FusedState> onStateUpdate;
    private Consumer<SensorData.SlamPose> onSlamUpdate;
    
    // Data staleness thresholds (ms)
    private long odometryTimeout = 100;
    private long imuTimeout = 50;
    private long slamTimeout = 500;
    
    // State for fusion
    private float lastX = 0, lastY = 0, lastTheta = 0;
    
    public SensorHub() {
        log.info("SensorHub initialized");
    }
    
    // ==================== DATA INPUT ====================
    
    /**
     * Update odometry from wheel encoders.
     */
    public void updateOdometry(WheelFeedback.Odometry odom) {
        odometry.set(odom);
        updateFusedState();
    }
    
    /**
     * Update IMU data.
     */
    public void updateIMU(SensorData.IMU data) {
        imu.set(data);
        updateFusedState();
    }
    
    /**
     * Update SLAM pose estimate.
     */
    public void updateSlam(SensorData.SlamPose pose) {
        slam.set(pose);
        
        if (onSlamUpdate != null) {
            onSlamUpdate.accept(pose);
        }
        
        updateFusedState();
    }
    
    // ==================== DATA ACCESS ====================
    
    /**
     * Get the best available state estimate.
     */
    public Optional<SensorData.FusedState> getState() {
        return Optional.ofNullable(fused.get());
    }
    
    /**
     * Get raw odometry.
     */
    public Optional<WheelFeedback.Odometry> getOdometry() {
        return Optional.ofNullable(odometry.get());
    }
    
    /**
     * Get raw IMU data.
     */
    public Optional<SensorData.IMU> getIMU() {
        return Optional.ofNullable(imu.get());
    }
    
    /**
     * Get raw SLAM pose.
     */
    public Optional<SensorData.SlamPose> getSlamPose() {
        return Optional.ofNullable(slam.get());
    }
    
    // ==================== AVAILABILITY ====================
    
    /**
     * Check if odometry is available and fresh.
     */
    public boolean hasOdometry() {
        var odom = odometry.get();
        return odom != null && !isStale(odom.timestamp(), odometryTimeout);
    }
    
    /**
     * Check if IMU is available and fresh.
     */
    public boolean hasIMU() {
        var data = imu.get();
        return data != null && !isStale(data.timestamp(), imuTimeout);
    }
    
    /**
     * Check if SLAM is available and tracking.
     */
    public boolean hasSlam() {
        var pose = slam.get();
        return pose != null && 
               !isStale(pose.timestamp(), slamTimeout) &&
               pose.trackingState() == SensorData.TrackingState.TRACKING;
    }
    
    private boolean isStale(long timestamp, long timeout) {
        return System.currentTimeMillis() - timestamp > timeout;
    }
    
    // ==================== CALLBACKS ====================
    
    /**
     * Register callback for state updates.
     */
    public SensorHub onStateUpdate(Consumer<SensorData.FusedState> callback) {
        this.onStateUpdate = callback;
        return this;
    }
    
    /**
     * Register callback for SLAM updates specifically.
     */
    public SensorHub onSlamUpdate(Consumer<SensorData.SlamPose> callback) {
        this.onSlamUpdate = callback;
        return this;
    }
    
    // ==================== FUSION ====================
    
    private void updateFusedState() {
        long now = System.currentTimeMillis();
        SensorData.FusedState newState;
        
        // Priority: SLAM > IMU+Odom > Odom
        if (hasSlam()) {
            var slamPose = slam.get();
            newState = SensorData.FusedState.fromSlam(slamPose);
            lastX = slamPose.x();
            lastY = slamPose.y();
            lastTheta = slamPose.yaw();
            
        } else if (hasOdometry()) {
            var odom = odometry.get();
            float confidence = hasIMU() ? 0.7f : 0.5f;
            
            // Use IMU for heading if available
            float theta = odom.theta();
            if (hasIMU()) {
                theta = imu.get().yaw();
            }
            
            newState = new SensorData.FusedState(
                odom.x(), odom.y(), theta,
                odom.linearVelocity(), odom.angularVelocity(),
                hasIMU() ? SensorData.PoseSource.IMU_FUSED : SensorData.PoseSource.ODOMETRY,
                confidence,
                true, hasIMU(), false,
                now
            );
            lastX = odom.x();
            lastY = odom.y();
            lastTheta = theta;
            
        } else {
            // No data - return last known position with low confidence
            newState = new SensorData.FusedState(
                lastX, lastY, lastTheta,
                0, 0,
                SensorData.PoseSource.ODOMETRY,
                0.1f,
                false, false, false,
                now
            );
        }
        
        fused.set(newState);
        
        if (onStateUpdate != null) {
            onStateUpdate.accept(newState);
        }
    }
    
    // ==================== CONFIGURATION ====================
    
    public SensorHub setOdometryTimeout(long ms) { this.odometryTimeout = ms; return this; }
    public SensorHub setImuTimeout(long ms) { this.imuTimeout = ms; return this; }
    public SensorHub setSlamTimeout(long ms) { this.slamTimeout = ms; return this; }
    
    @Override
    public void close() {
        log.info("SensorHub closed");
    }
}

