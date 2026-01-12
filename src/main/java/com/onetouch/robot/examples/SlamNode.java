package com.onetouch.robot.examples;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.robot.sensors.SensorData;
import com.onetouch.robot.sensors.SensorData.*;
import com.onetouch.serial.JsonSerializer;

/**
 * Example: Mock SLAM node.
 * 
 * This simulates a SLAM system publishing pose estimates.
 * Replace with your actual SLAM integration (ORB-SLAM3, RTAB-Map, etc.)
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.examples.SlamNode
 */
public class SlamNode {
    
    public static void main(String[] args) throws Exception {
        
        System.out.println("📍 Starting mock SLAM node...\n");
        
        try (var ctx = OneTouchContext.create()) {
            var json = new JsonSerializer();
            var posePub = ctx.publisher("slam/pose").bind("tcp://*:5700");
            
            System.out.println("✅ Publishing SLAM poses on port 5700");
            System.out.println("   Robot should subscribe to receive poses\n");
            
            // Simulate robot moving in a circle
            float x = 0, y = 0, theta = 0;
            float linearVel = 0.5f;  // m/s
            float angularVel = 0.3f; // rad/s
            float dt = 0.1f;         // 10 Hz
            
            TrackingState trackingState = TrackingState.TRACKING;
            int frame = 0;
            
            while (true) {
                // Simulate pose update
                theta += angularVel * dt;
                x += linearVel * Math.cos(theta) * dt;
                y += linearVel * Math.sin(theta) * dt;
                
                // Add some noise to simulate real SLAM
                float noiseX = (float) (Math.random() - 0.5) * 0.01f;
                float noiseY = (float) (Math.random() - 0.5) * 0.01f;
                float noiseTheta = (float) (Math.random() - 0.5) * 0.02f;
                
                // Occasionally lose tracking
                if (frame % 200 == 199) {
                    trackingState = TrackingState.LOST;
                } else if (frame % 200 == 210) {
                    trackingState = TrackingState.TRACKING;
                }
                
                var pose = new SlamPose(
                    x + noiseX, y + noiseY, 0,  // x, y, z
                    0, 0, theta + noiseTheta,    // roll, pitch, yaw
                    linearVel, 0, angularVel,    // velocities
                    0.05f, 0.02f,                // uncertainties
                    trackingState,
                    150 + (int)(Math.random() * 50), // tracked features
                    trackingState == TrackingState.TRACKING ? 0.9f : 0.2f,
                    System.currentTimeMillis()
                );
                
                posePub.send(json.serialize(pose));
                
                System.out.printf("\r📍 Publishing: (%.2f, %.2f) %.1f° [%s]    ",
                    pose.x(), pose.y(), Math.toDegrees(pose.yaw()), trackingState);
                
                frame++;
                Thread.sleep((long)(dt * 1000));
            }
        }
    }
}

