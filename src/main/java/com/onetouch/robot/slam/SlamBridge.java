package com.onetouch.robot.slam;

import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Subscriber;
import com.onetouch.robot.sensors.SensorData;
import com.onetouch.serial.JsonSerializer;

/**
 * Bridge between SLAM system and DriveRobot.
 * 
 * Can operate in two modes:
 * 1. SUBSCRIBER: Receives SLAM poses from an external SLAM node
 * 2. PUBLISHER: Publishes camera frames to an external SLAM node
 * 
 * This allows flexible integration with various SLAM systems:
 * - ORB-SLAM3
 * - RTAB-Map
 * - Custom Python SLAM
 * - etc.
 */
public class SlamBridge implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(SlamBridge.class);
    
    private final OneTouchContext ctx;
    private final JsonSerializer json;
    
    // Subscribe to SLAM poses
    private Subscriber poseSub;
    private Consumer<SensorData.SlamPose> poseCallback;
    
    // Publish camera frames
    private Publisher framePub;
    
    // Config
    private String slamHost = "localhost";
    private int posePort = 5700;
    private int framePort = 5701;
    
    public SlamBridge() {
        this.ctx = OneTouchContext.create();
        this.json = new JsonSerializer();
    }
    
    /**
     * Configure SLAM host/ports.
     */
    public SlamBridge configure(String host, int posePort, int framePort) {
        this.slamHost = host;
        this.posePort = posePort;
        this.framePort = framePort;
        return this;
    }
    
    /**
     * Start receiving SLAM poses.
     */
    public SlamBridge subscribeToPoses(Consumer<SensorData.SlamPose> callback) {
        this.poseCallback = callback;
        
        poseSub = ctx.subscriber("slam/pose")
            .connect(String.format("tcp://%s:%d", slamHost, posePort))
            .onMessage(msg -> {
                try {
                    SensorData.SlamPose pose = json.deserialize(msg.payload(), SensorData.SlamPose.class);
                    callback.accept(pose);
                } catch (Exception e) {
                    log.warn("Failed to parse SLAM pose: {}", e.getMessage());
                }
            });
        
        log.info("📍 Subscribed to SLAM poses on {}:{}", slamHost, posePort);
        return this;
    }
    
    /**
     * Start publishing camera frames (for external SLAM processing).
     */
    public SlamBridge publishFrames() {
        framePub = ctx.publisher("slam/frames")
            .bind(String.format("tcp://*:%d", framePort));
        
        log.info("📷 Publishing camera frames on port {}", framePort);
        return this;
    }
    
    /**
     * Send a camera frame to SLAM.
     */
    public void sendFrame(SensorData.CameraFrame frame, byte[] imageData) {
        if (framePub != null) {
            // Send metadata and image as two-part message
            framePub.send("meta", json.serialize(frame));
            framePub.send("image", imageData);
        }
    }
    
    /**
     * Send IMU data to SLAM (for visual-inertial SLAM).
     */
    public void sendIMU(SensorData.IMU imu) {
        if (framePub != null) {
            framePub.send("imu", json.serialize(imu));
        }
    }
    
    @Override
    public void close() {
        if (poseSub != null) poseSub.close();
        if (framePub != null) framePub.close();
        ctx.close();
    }
}

