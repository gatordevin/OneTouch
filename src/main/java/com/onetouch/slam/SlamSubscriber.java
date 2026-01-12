package com.onetouch.slam;

import com.onetouch.core.Message;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.TopicRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Subscribes to SLAM pose data from the Python SLAM publisher.
 * 
 * <p>Usage:
 * <pre>{@code
 * var slam = SlamSubscriber.create(ctx)
 *     .connect("tcp://localhost:5591")
 *     .onPose(pose -> System.out.println(pose))
 *     .start();
 * }</pre>
 */
public class SlamSubscriber implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(SlamSubscriber.class);
    
    private final OneTouchContext context;
    private final String robotId;
    private String endpoint = "tcp://localhost:5591";
    
    // Listeners
    private final List<Consumer<SlamPose>> poseListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<SlamStatus>> statusListeners = new CopyOnWriteArrayList<>();
    
    // State
    private final AtomicReference<SlamPose> latestPose = new AtomicReference<>();
    private final AtomicReference<SlamStatus> latestStatus = new AtomicReference<>();
    private final AtomicLong posesReceived = new AtomicLong(0);
    private volatile boolean running = false;
    
    private SlamSubscriber(OneTouchContext context, String robotId) {
        this.context = context;
        this.robotId = robotId;
    }
    
    /**
     * Create a SLAM subscriber.
     */
    public static SlamSubscriber create(OneTouchContext ctx, String robotId) {
        return new SlamSubscriber(ctx, robotId);
    }
    
    /**
     * Set the endpoint to connect to.
     */
    public SlamSubscriber connect(String endpoint) {
        this.endpoint = endpoint;
        return this;
    }
    
    /**
     * Register a pose listener.
     */
    public SlamSubscriber onPose(Consumer<SlamPose> listener) {
        poseListeners.add(listener);
        return this;
    }
    
    /**
     * Register a status listener.
     */
    public SlamSubscriber onStatus(Consumer<SlamStatus> listener) {
        statusListeners.add(listener);
        return this;
    }
    
    /**
     * Start receiving SLAM data.
     */
    public SlamSubscriber start() {
        if (running) return this;
        running = true;
        
        String poseTopic = robotId + "/slam/pose";
        String statusTopic = robotId + "/slam/status";
        
        log.info("Starting SLAM subscriber...");
        log.info("  Endpoint: {}", endpoint);
        log.info("  Topics: {}, {}", poseTopic, statusTopic);
        
        // Subscribe to SLAM topics
        context.subscriber(poseTopic, statusTopic)
            .connect(endpoint)
            .onMessage(this::handleMessage);
        
        log.info("✓ SLAM subscriber started");
        return this;
    }
    
    private void handleMessage(Message msg) {
        String topic = msg.topic();
        byte[] data = msg.payload();
        
        try {
            if (topic.endsWith("/slam/pose")) {
                SlamPose pose = SlamPose.fromBytes(data);
                latestPose.set(pose);
                posesReceived.incrementAndGet();
                
                for (var listener : poseListeners) {
                    try {
                        listener.accept(pose);
                    } catch (Exception e) {
                        log.warn("Pose listener error: {}", e.getMessage());
                    }
                }
            } else if (topic.endsWith("/slam/status")) {
                SlamStatus status = SlamStatus.fromBytes(data);
                latestStatus.set(status);
                
                for (var listener : statusListeners) {
                    try {
                        listener.accept(status);
                    } catch (Exception e) {
                        log.warn("Status listener error: {}", e.getMessage());
                    }
                }
            }
        } catch (Exception e) {
            log.warn("Failed to parse SLAM message on {}: {}", topic, e.getMessage());
        }
    }
    
    /**
     * Get the latest pose (may be null if none received).
     */
    public SlamPose getLatestPose() {
        return latestPose.get();
    }
    
    /**
     * Get the latest status (may be null if none received).
     */
    public SlamStatus getLatestStatus() {
        return latestStatus.get();
    }
    
    /**
     * Get total poses received.
     */
    public long getPosesReceived() {
        return posesReceived.get();
    }
    
    /**
     * Check if SLAM is tracking (based on recent status).
     */
    public boolean isTracking() {
        SlamStatus status = latestStatus.get();
        return status != null && status.isRunning() && status.state() == SlamState.TRACKING;
    }
    
    @Override
    public void close() {
        running = false;
        log.info("SLAM subscriber stopped");
    }
    
    // ========================================================================
    // Data Classes
    // ========================================================================
    
    /**
     * SLAM tracking state.
     */
    public enum SlamState {
        INITIALIZING(0),
        TRACKING(1),
        LOST(2),
        RELOCALIZING(3),
        ERROR(4);
        
        private final int value;
        
        SlamState(int value) {
            this.value = value;
        }
        
        public int getValue() {
            return value;
        }
        
        public static SlamState fromValue(int value) {
            for (SlamState s : values()) {
                if (s.value == value) return s;
            }
            return ERROR;
        }
    }
    
    /**
     * 6-DOF pose from SLAM.
     */
    public record SlamPose(
        String robotId,
        long timestampNs,
        double x, double y, double z,
        double qw, double qx, double qy, double qz,
        float vx, float vy, float vz,
        float wx, float wy, float wz,
        SlamState state,
        float confidence,
        int trackedFeatures,
        int mapPoints,
        float covX, float covY, float covZ
    ) {
        /**
         * Get yaw angle in radians from quaternion.
         */
        public double getYaw() {
            return Math.atan2(2.0 * (qw * qz + qx * qy), 1.0 - 2.0 * (qy * qy + qz * qz));
        }
        
        /**
         * Get pitch angle in radians from quaternion.
         */
        public double getPitch() {
            double sinp = 2.0 * (qw * qy - qz * qx);
            return Math.abs(sinp) >= 1 ? Math.copySign(Math.PI / 2, sinp) : Math.asin(sinp);
        }
        
        /**
         * Get roll angle in radians from quaternion.
         */
        public double getRoll() {
            return Math.atan2(2.0 * (qw * qx + qy * qz), 1.0 - 2.0 * (qx * qx + qy * qy));
        }
        
        /**
         * Parse from binary format (matches Python SlamPose.to_bytes()).
         */
        public static SlamPose fromBytes(byte[] data) {
            ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            
            // Read robot_id
            int robotIdLen = buf.getShort() & 0xFFFF;
            byte[] robotIdBytes = new byte[robotIdLen];
            buf.get(robotIdBytes);
            String robotId = new String(robotIdBytes, StandardCharsets.UTF_8);
            
            // Read rest of fields
            long timestampNs = buf.getLong();
            double x = buf.getDouble();
            double y = buf.getDouble();
            double z = buf.getDouble();
            double qw = buf.getDouble();
            double qx = buf.getDouble();
            double qy = buf.getDouble();
            double qz = buf.getDouble();
            float vx = buf.getFloat();
            float vy = buf.getFloat();
            float vz = buf.getFloat();
            float wx = buf.getFloat();
            float wy = buf.getFloat();
            float wz = buf.getFloat();
            int stateVal = buf.getInt();
            float confidence = buf.getFloat();
            int trackedFeatures = buf.getInt();
            int mapPoints = buf.getInt();
            float covX = buf.getFloat();
            float covY = buf.getFloat();
            float covZ = buf.getFloat();
            
            return new SlamPose(
                robotId, timestampNs,
                x, y, z,
                qw, qx, qy, qz,
                vx, vy, vz, wx, wy, wz,
                SlamState.fromValue(stateVal),
                confidence,
                trackedFeatures, mapPoints,
                covX, covY, covZ
            );
        }
        
        @Override
        public String toString() {
            return String.format("SlamPose[%.2f, %.2f, %.2f | yaw=%.1f° | %s | conf=%.0f%%]",
                x, y, z, Math.toDegrees(getYaw()), state, confidence * 100);
        }
    }
    
    /**
     * SLAM system status.
     */
    public record SlamStatus(
        String robotId,
        long timestamp,
        SlamState state,
        boolean isRunning,
        float fps,
        float latencyMs,
        long framesProcessed,
        long framesDropped,
        int totalKeyframes,
        int totalMapPoints,
        String cameraModel,
        int imageWidth,
        int imageHeight,
        String lastError
    ) {
        /**
         * Parse from binary format (matches Python SlamStatus.to_bytes()).
         */
        public static SlamStatus fromBytes(byte[] data) {
            ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
            
            // Read robot_id
            int robotIdLen = buf.getShort() & 0xFFFF;
            byte[] robotIdBytes = new byte[robotIdLen];
            buf.get(robotIdBytes);
            String robotId = new String(robotIdBytes, StandardCharsets.UTF_8);
            
            long timestamp = buf.getLong();
            int stateVal = buf.getInt();
            boolean isRunning = buf.get() != 0;
            float fps = buf.getFloat();
            float latencyMs = buf.getFloat();
            long framesProcessed = buf.getLong();
            long framesDropped = buf.getLong();
            int totalKeyframes = buf.getInt();
            int totalMapPoints = buf.getInt();
            
            // Camera model string
            int cameraLen = buf.getShort() & 0xFFFF;
            byte[] cameraBytes = new byte[cameraLen];
            buf.get(cameraBytes);
            String cameraModel = new String(cameraBytes, StandardCharsets.UTF_8);
            
            int imageWidth = buf.getInt();
            int imageHeight = buf.getInt();
            
            // Last error string
            int errorLen = buf.getShort() & 0xFFFF;
            byte[] errorBytes = new byte[errorLen];
            buf.get(errorBytes);
            String lastError = new String(errorBytes, StandardCharsets.UTF_8);
            
            return new SlamStatus(
                robotId, timestamp,
                SlamState.fromValue(stateVal),
                isRunning,
                fps, latencyMs,
                framesProcessed, framesDropped,
                totalKeyframes, totalMapPoints,
                cameraModel, imageWidth, imageHeight,
                lastError
            );
        }
    }
    
    /**
     * Register SLAM topics with a topic registry.
     */
    public static void registerTopics(TopicRegistry registry) {
        registry.register("slam/pose", "6-DOF camera pose")
                .register("slam/status", "SLAM system status");
    }
}


