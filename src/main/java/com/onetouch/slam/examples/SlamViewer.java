package com.onetouch.slam.examples;

import com.onetouch.core.OneTouchContext;
import com.onetouch.slam.SlamSubscriber;
import com.onetouch.slam.SlamSubscriber.SlamPose;
import com.onetouch.slam.SlamSubscriber.SlamStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Simple SLAM pose viewer - displays incoming SLAM data in terminal.
 * 
 * <h2>Usage</h2>
 * <pre>
 * java -cp onetouch.jar com.onetouch.slam.examples.SlamViewer [HOST] [PORT]
 * </pre>
 */
public class SlamViewer {
    
    private static final Logger log = LoggerFactory.getLogger(SlamViewer.class);
    
    private static final AtomicLong poseCount = new AtomicLong(0);
    private static final AtomicLong startTime = new AtomicLong(0);
    
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 5591;
        
        printBanner(host, port);
        
        try (OneTouchContext ctx = OneTouchContext.create()) {
            String endpoint = String.format("tcp://%s:%d", host, port);
            log.info("Connecting to {}...", endpoint);
            
            SlamSubscriber slam = SlamSubscriber.create(ctx, "farmbot-1")
                .connect(endpoint)
                .onPose(SlamViewer::printPose)
                .onStatus(SlamViewer::printStatus)
                .start();
            
            log.info("Subscribed. Waiting for SLAM data...");
            log.info("Press Ctrl+C to exit.");
            log.info("");
            
            // Stats thread
            Thread statsThread = new Thread(() -> {
                while (!Thread.currentThread().isInterrupted()) {
                    try {
                        Thread.sleep(5000);
                        printStats();
                    } catch (InterruptedException e) {
                        break;
                    }
                }
            }, "stats-printer");
            statsThread.setDaemon(true);
            statsThread.start();
            
            // Run forever
            Thread.currentThread().join();
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    private static void printPose(SlamPose pose) {
        if (startTime.get() == 0) {
            startTime.set(System.currentTimeMillis());
        }
        
        poseCount.incrementAndGet();
        
        String stateIcon = switch (pose.state()) {
            case INITIALIZING -> "⏳";
            case TRACKING -> "🎯";
            case LOST -> "❌";
            case RELOCALIZING -> "🔄";
            case ERROR -> "⚠️";
        };
        
        System.out.printf("\r%s [%.2f, %.2f, %.2f] yaw=%.1f° | feat=%d pts=%d | conf=%.0f%%   ",
            stateIcon,
            pose.x(), pose.y(), pose.z(),
            Math.toDegrees(pose.getYaw()),
            pose.trackedFeatures(),
            pose.mapPoints(),
            pose.confidence() * 100
        );
    }
    
    private static void printStatus(SlamStatus status) {
        System.out.println();
        log.info("═══════════════════════════════════════");
        log.info("SLAM Status: {} {}", status.state(), status.isRunning() ? "✓" : "✗");
        log.info("  Camera: {} ({}x{})", status.cameraModel(), status.imageWidth(), status.imageHeight());
        log.info("  FPS: {} | Latency: {}ms", String.format("%.1f", status.fps()), String.format("%.1f", status.latencyMs()));
        log.info("  Frames: {} processed, {} dropped", status.framesProcessed(), status.framesDropped());
        log.info("  Map: {} keyframes, {} points", status.totalKeyframes(), status.totalMapPoints());
        if (!status.lastError().isEmpty()) {
            log.warn("  Error: {}", status.lastError());
        }
        log.info("═══════════════════════════════════════");
    }
    
    private static void printStats() {
        long elapsed = System.currentTimeMillis() - startTime.get();
        if (elapsed <= 0) return;
        
        long count = poseCount.get();
        double rate = count / (elapsed / 1000.0);
        
        System.out.printf("\n[Stats] %d poses in %.1fs (%.1f Hz)\n", count, elapsed / 1000.0, rate);
    }
    
    private static void printBanner(String host, int port) {
        System.out.println("""
            
            ╔═══════════════════════════════════════════════════════════════╗
            ║           OneTouch SLAM Viewer                                ║
            ╠═══════════════════════════════════════════════════════════════╣
            ║  View 6-DOF camera pose from cuVSLAM                          ║
            ╚═══════════════════════════════════════════════════════════════╝
            """);
        System.out.printf("Endpoint: tcp://%s:%d%n%n", host, port);
    }
}

