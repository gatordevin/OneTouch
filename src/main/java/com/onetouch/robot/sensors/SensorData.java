package com.onetouch.robot.sensors;

import com.onetouch.api.Telemetry;
import java.util.List;

/**
 * Optional sensor data types.
 * 
 * These are plug-and-play - robot works without them, but can use
 * them for enhanced capabilities when available.
 */
public final class SensorData {
    
    private SensorData() {}
    
    // ==================== IMU ====================
    
    /**
     * IMU (Inertial Measurement Unit) data.
     */
    public record IMU(
        // Orientation (radians)
        float roll,
        float pitch,
        float yaw,
        
        // Angular velocity (rad/s)
        float gyroX,
        float gyroY,
        float gyroZ,
        
        // Linear acceleration (m/s²)
        float accelX,
        float accelY,
        float accelZ,
        
        // Quality
        float confidence,  // 0-1, how reliable the data is
        
        long timestamp
    ) implements Telemetry {
        
        public float yawDegrees() {
            return (float) Math.toDegrees(yaw);
        }
        
        /**
         * Check if robot is roughly level.
         */
        public boolean isLevel(float toleranceDegrees) {
            float tolRad = (float) Math.toRadians(toleranceDegrees);
            return Math.abs(roll) < tolRad && Math.abs(pitch) < tolRad;
        }
    }
    
    // ==================== SLAM ====================
    
    /**
     * Visual SLAM output - robot pose estimate.
     */
    public record SlamPose(
        // Position (meters)
        float x,
        float y,
        float z,
        
        // Orientation (radians)
        float roll,
        float pitch,
        float yaw,
        
        // Velocity estimates (m/s, rad/s)
        float linearVelocityX,
        float linearVelocityY,
        float angularVelocityZ,
        
        // Covariance (uncertainty)
        float positionUncertainty,   // meters
        float orientationUncertainty, // radians
        
        // Quality metrics
        TrackingState trackingState,
        int trackedFeatures,
        float confidence,
        
        long timestamp
    ) implements Telemetry {
        
        public float yawDegrees() {
            return (float) Math.toDegrees(yaw);
        }
        
        public boolean isReliable() {
            return trackingState == TrackingState.TRACKING && confidence > 0.5f;
        }
        
        /**
         * Get 2D pose (x, y, yaw) for differential drive control.
         */
        public float[] pose2D() {
            return new float[] { x, y, yaw };
        }
    }
    
    /**
     * SLAM tracking state.
     */
    public enum TrackingState {
        NOT_INITIALIZED,  // SLAM not ready
        INITIALIZING,     // Building initial map
        TRACKING,         // Normal operation
        LOST,            // Lost tracking, searching
        RELOCALIZING     // Found features, recovering
    }
    
    /**
     * SLAM map point for visualization.
     */
    public record MapPoint(float x, float y, float z) {}
    
    /**
     * Full SLAM state including map.
     */
    public record SlamState(
        SlamPose pose,
        List<MapPoint> mapPoints,
        int keyframeCount,
        boolean loopClosed,
        long timestamp
    ) implements Telemetry {}
    
    // ==================== CAMERA ====================
    
    /**
     * Camera frame metadata (actual image sent separately).
     */
    public record CameraFrame(
        String cameraId,
        int width,
        int height,
        String encoding,      // "rgb8", "bgr8", "mono8", "jpeg"
        int frameNumber,
        float exposureMs,
        float fps,
        long timestamp
    ) implements Telemetry {}
    
    // ==================== FUSED STATE ====================
    
    /**
     * Fused state estimate combining odometry, IMU, and SLAM.
     * 
     * This is what the control loop should use.
     */
    public record FusedState(
        // Position (meters) - best estimate
        float x,
        float y,
        float theta,
        
        // Velocity (m/s, rad/s) - best estimate
        float linearVelocity,
        float angularVelocity,
        
        // Source of pose estimate
        PoseSource poseSource,
        
        // Confidence (0-1)
        float confidence,
        
        // Individual sensor availability
        boolean hasOdometry,
        boolean hasImu,
        boolean hasSlam,
        
        long timestamp
    ) implements Telemetry {
        
        public boolean isReliable() {
            return confidence > 0.5f;
        }
        
        /**
         * Create from odometry only (when no other sensors available).
         */
        public static FusedState fromOdometry(float x, float y, float theta, 
                                               float linearVel, float angularVel) {
            return new FusedState(x, y, theta, linearVel, angularVel,
                PoseSource.ODOMETRY, 0.6f, true, false, false, System.currentTimeMillis());
        }
        
        /**
         * Create from SLAM (highest confidence).
         */
        public static FusedState fromSlam(SlamPose slam) {
            return new FusedState(
                slam.x(), slam.y(), slam.yaw(),
                slam.linearVelocityX(), slam.angularVelocityZ(),
                PoseSource.SLAM, slam.confidence(),
                true, true, true, System.currentTimeMillis()
            );
        }
    }
    
    public enum PoseSource {
        ODOMETRY,      // Wheel encoders only
        IMU_FUSED,     // Odometry + IMU
        SLAM,          // Visual SLAM
        SLAM_FUSED     // SLAM + IMU + Odometry
    }
}

