package com.onetouch.gps.examples;

import com.onetouch.core.OneTouchContext;
import com.onetouch.discovery.Discovery;
import com.onetouch.gps.*;
import com.onetouch.proto.GpsProtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Example showing how to use the GPS system.
 * 
 * <h2>Running</h2>
 * <pre>
 * # List available ports
 * java -cp onetouch.jar com.onetouch.gps.GpsScanner
 * 
 * # Run GPS example
 * java -cp onetouch.jar com.onetouch.gps.examples.GpsExample COM3
 * 
 * # With RTK corrections
 * java -cp onetouch.jar com.onetouch.gps.examples.GpsExample COM3 rtk.example.com 2101
 * </pre>
 */
public class GpsExample {
    
    private static final Logger log = LoggerFactory.getLogger(GpsExample.class);
    private static final int DEFAULT_RATE_HZ = 10;  // 10 Hz default (good for RTK)
    
    public static void main(String[] args) {
        // Parse arguments: PORT [RTK_HOST] [RTK_PORT] [RATE_HZ]
        String port = args.length > 0 && !args[0].isEmpty() ? args[0] : null;
        String rtkHost = args.length > 1 && !args[1].isEmpty() ? args[1] : null;
        int rtkPort = args.length > 2 ? parseIntOrDefault(args[2], 2101) : 2101;
        int rateHz = args.length > 3 ? parseIntOrDefault(args[3], DEFAULT_RATE_HZ) : DEFAULT_RATE_HZ;
        
        printBanner();
        
        // Auto-detect or use specified port
        ZedF9P gps;
        if (port != null) {
            log.info("Connecting to GPS on {} at {} Hz...", port, rateHz);
            ZedF9P.Builder builder = ZedF9P.onPort(port)
                .updateRate(rateHz);
            if (rtkHost != null) {
                builder.withRtk(rtkHost, rtkPort);
            }
            gps = builder.connect();
        } else {
            log.info("Auto-detecting GPS...");
            gps = GpsScanner.autoConnect(rtkHost, rtkPort)
                .orElseThrow(() -> new RuntimeException("No GPS device found"));
        }
        
        // Setup listeners
        gps.onPosition(pos -> printPosition(pos));
        gps.onStatusChange(status -> printStatus(status));
        gps.onError(err -> log.error("GPS Error: {} - {}", err.type(), err.message()));
        
        // Publish over ZMQ with discovery
        try (OneTouchContext ctx = OneTouchContext.create()) {
            GpsPublisher publisher = GpsPublisher.create(ctx, gps)
                .port(5590)
                .start();
            
            // Start discovery so dashboard can find us
            String deviceId = gps.getId();
            Discovery discovery = Discovery.create(ctx, deviceId)
                .header("service", "gps")
                .header("telemetry-port", "5590")
                .header("device", "ZED-F9P")
                .header("topics", publisher.getTopics().toHeaderValue())
                .start();
            
            log.info("");
            log.info("GPS running. Published topics:");
            log.info("  tcp://*:5590  {}", publisher.getTopics().topic("gps/position"));
            log.info("");
            log.info("Broadcasting on discovery port (visible in dashboard)");
            log.info("Press Ctrl+C to exit...");
            
            // Add shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                log.info("Shutting down...");
                discovery.stop();
                publisher.stop();
                gps.disconnect();
            }));
            
            // Run forever
            Thread.currentThread().join();
            
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            gps.disconnect();
        }
    }
    
    private static void printPosition(GpsPosition pos) {
        String fixStr = switch (pos.getFixType()) {
            case FIX_NONE -> "No Fix";
            case FIX_2D -> "2D";
            case FIX_3D -> "3D";
            case FIX_3D_DGNSS -> "DGNSS";
            case FIX_RTK_FLOAT -> "RTK Float";
            case FIX_RTK_FIXED -> "RTK Fixed ✓";
            default -> pos.getFixType().name();
        };
        
        // ENU position if available (relative to base station)
        String enuStr = "";
        if (pos.getEnuEast() != 0 || pos.getEnuNorth() != 0) {
            enuStr = String.format(" | ENU: (%.3f, %.3f, %.3f)m",
                pos.getEnuEast() / 100.0,  // cm to m
                pos.getEnuNorth() / 100.0,
                pos.getEnuUp() / 100.0);
        }
        
        System.out.printf("\r[%s] Lat: %.7f° Lon: %.7f° Alt: %.1fm | Acc: %.2fm | Sats: %d | Spd: %.1f m/s%s    ",
            fixStr,
            pos.getLatitude(),
            pos.getLongitude(),
            pos.getAltitude(),
            pos.getHorizontalAccuracy() / 100.0,  // mm to m
            pos.getSatellitesUsed(),
            pos.getGroundSpeed(),
            enuStr
        );
    }
    
    private static void printStatus(GpsStatus status) {
        log.info("");
        log.info("GPS Status Changed: {}", status.getState());
        log.info("  Port: {} @ {} baud", status.getPort(), status.getBaudRate());
        log.info("  Messages: {} received, {} errors", 
            status.getMessagesReceived(), status.getParseErrors());
        if (!status.getRtkServer().isEmpty()) {
            log.info("  RTK: {} ({})", status.getRtkServer(), 
                status.getRtkConnected() ? "connected" : "disconnected");
            log.info("  RTCM messages: {}", status.getRtcmMessagesReceived());
        }
    }
    
    private static int parseIntOrDefault(String value, int defaultValue) {
        if (value == null || value.isEmpty()) return defaultValue;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
    
    private static void printBanner() {
        System.out.println("""
            
            ╔═══════════════════════════════════════════════════════════════╗
            ║           OneTouch GPS Example                                ║
            ╠═══════════════════════════════════════════════════════════════╣
            ║  Supports: u-blox ZED-F9P with RTK corrections                ║
            ╚═══════════════════════════════════════════════════════════════╝
            """);
    }
}

