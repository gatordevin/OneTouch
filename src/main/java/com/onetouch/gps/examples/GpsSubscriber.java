package com.onetouch.gps.examples;

import com.onetouch.core.Message;
import com.onetouch.core.OneTouchContext;
import com.onetouch.proto.GpsProtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicLong;

/**
 * GPS data subscriber - view GPS stream from another terminal.
 * 
 * <h2>Usage</h2>
 * <pre>
 * java -cp onetouch.jar com.onetouch.gps.examples.GpsSubscriber [HOST] [PORT]
 * 
 * # Default: localhost:5590
 * java -cp onetouch.jar com.onetouch.gps.examples.GpsSubscriber
 * 
 * # Remote host
 * java -cp onetouch.jar com.onetouch.gps.examples.GpsSubscriber 10.0.1.79 5590
 * </pre>
 */
public class GpsSubscriber {
    
    private static final Logger log = LoggerFactory.getLogger(GpsSubscriber.class);
    
    private static final AtomicLong messageCount = new AtomicLong(0);
    private static final AtomicLong startTime = new AtomicLong(0);
    
    public static void main(String[] args) {
        String host = args.length > 0 ? args[0] : "localhost";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 5590;
        
        printBanner(host, port);
        
        try (OneTouchContext ctx = OneTouchContext.create()) {
            String endpoint = String.format("tcp://%s:%d", host, port);
            log.info("Connecting to {}...", endpoint);
            
            // Subscribe to all topics (empty string = all)
            ctx.subscriber("")
                .connect(endpoint)
                .onMessage(msg -> handleMessage(msg));
            
            log.info("Subscribed. Waiting for GPS data...");
            log.info("Press Ctrl+C to exit.");
            log.info("");
            
            // Print stats periodically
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
    
    private static void handleMessage(Message msg) {
        if (startTime.get() == 0) {
            startTime.set(System.currentTimeMillis());
        }
        
        String topic = msg.topic();
        byte[] payload = msg.payload();
        
        try {
            if (topic.contains("/gps/position")) {
                GpsPosition pos = GpsPosition.parseFrom(payload);
                printPosition(pos);
            } else if (topic.contains("/gps/satellites")) {
                GpsSatellites sats = GpsSatellites.parseFrom(payload);
                printSatellites(sats);
            } else if (topic.contains("/gps/status")) {
                GpsStatus status = GpsStatus.parseFrom(payload);
                printStatus(status);
            }
        } catch (Exception e) {
            log.warn("Parse error on {}: {}", topic, e.getMessage());
        }
        
        messageCount.incrementAndGet();
    }
    
    private static void printPosition(GpsPosition pos) {
        String fixStr = switch (pos.getFixType()) {
            case FIX_NONE -> "❌ No Fix";
            case FIX_2D -> "📍 2D";
            case FIX_3D -> "📍 3D";
            case FIX_3D_DGNSS -> "🛰️ DGNSS";
            case FIX_RTK_FLOAT -> "🟡 RTK Float";
            case FIX_RTK_FIXED -> "🟢 RTK Fixed";
            default -> pos.getFixType().name();
        };
        
        double accM = pos.getHorizontalAccuracy() / 1000.0;  // mm to m
        
        System.out.printf("\r%s  Lat: %11.7f°  Lon: %12.7f°  Alt: %6.1fm  |  Acc: %5.2fm  Sats: %2d  Spd: %4.1f m/s   ",
            fixStr,
            pos.getLatitude(),
            pos.getLongitude(),
            pos.getAltitude(),
            accM,
            pos.getSatellitesUsed(),
            pos.getGroundSpeed()
        );
    }
    
    private static void printSatellites(GpsSatellites sats) {
        // Just log occasionally, don't spam
        if (messageCount.get() % 50 == 0) {
            int total = sats.getSatellitesCount();
            long used = sats.getSatellitesList().stream().filter(SatelliteInfo::getUsedInSolution).count();
            log.debug("Satellites: {}/{} used", used, total);
        }
    }
    
    private static void printStatus(GpsStatus status) {
        System.out.println();
        log.info("═══════════════════════════════════════");
        log.info("GPS Status: {}", status.getState());
        log.info("  Port: {} @ {} baud", status.getPort(), status.getBaudRate());
        log.info("  Messages: {} received", status.getMessagesReceived());
        if (status.getParseErrors() > 0) {
            log.warn("  Parse errors: {}", status.getParseErrors());
        }
        if (!status.getRtkServer().isEmpty()) {
            log.info("  RTK: {} ({})", status.getRtkServer(),
                status.getRtkConnected() ? "✓ connected" : "✗ disconnected");
            log.info("  RTCM messages: {}", status.getRtcmMessagesReceived());
        }
        log.info("═══════════════════════════════════════");
    }
    
    private static void printStats() {
        long elapsed = System.currentTimeMillis() - startTime.get();
        if (elapsed <= 0) return;
        
        long count = messageCount.get();
        double rate = count / (elapsed / 1000.0);
        
        System.out.printf("\n[Stats] %d messages in %.1fs (%.1f Hz)\n", count, elapsed / 1000.0, rate);
    }
    
    private static void printBanner(String host, int port) {
        System.out.println("""
            
            ╔═══════════════════════════════════════════════════════════════╗
            ║           OneTouch GPS Subscriber                             ║
            ╠═══════════════════════════════════════════════════════════════╣
            ║  View GPS data stream from another terminal                   ║
            ╚═══════════════════════════════════════════════════════════════╝
            """);
        System.out.printf("Endpoint: tcp://%s:%d%n%n", host, port);
    }
}

