package com.onetouch.robot;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Subscriber;
import com.onetouch.monitor.LatencyTracker;
import com.onetouch.monitor.NetworkMonitor;
import com.onetouch.proto.DriveTelemetry;

/**
 * Connection monitor for tracking network quality to robot.
 * 
 * <p>Run from laptop to monitor connection to Jetson robot.
 */
public class ConnectionMonitor implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(ConnectionMonitor.class);
    
    private final String robotHost;
    private final int telemetryPort;
    private final int statusPort;
    
    private final OneTouchContext ctx;
    private final NetworkMonitor networkMonitor;
    private final LatencyTracker latencyTracker;
    
    private Subscriber telemetrySub;
    private Subscriber statusSub;
    
    private final ScheduledExecutorService displayLoop;
    private final Instant startTime = Instant.now();
    
    // Stats
    private final AtomicLong messagesReceived = new AtomicLong();
    private final AtomicLong bytesReceived = new AtomicLong();
    private final AtomicLong lastMessageTime = new AtomicLong();
    
    // Last telemetry
    private volatile DriveTelemetry lastTelemetry;
    private volatile long lastTelemetryTime;
    
    public ConnectionMonitor(String robotHost) {
        this(robotHost, 5580, 5582);  // Default: telemetry=5580, status=5582
    }
    
    public ConnectionMonitor(String robotHost, int telemetryPort, int statusPort) {
        this.robotHost = robotHost;
        this.telemetryPort = telemetryPort;
        this.statusPort = statusPort;
        
        this.ctx = OneTouchContext.create();
        this.networkMonitor = new NetworkMonitor(1000);
        this.latencyTracker = new LatencyTracker("inter-message", 10000);
        
        this.displayLoop = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "display-loop");
            t.setDaemon(true);
            return t;
        });
    }
    
    public void start() {
        System.out.println();
        System.out.println("╔═══════════════════════════════════════════════════════════════╗");
        System.out.println("║           OneTouch Connection Monitor                         ║");
        System.out.println("╚═══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.println("  Connecting to " + robotHost + "...");
        System.out.println("    Telemetry port: " + telemetryPort);
        System.out.println("    Status port: " + statusPort);
        System.out.println();
        
        // Subscribe to telemetry
        var telemetryChannel = networkMonitor.register("telemetry");
        telemetrySub = ctx.subscriber("telemetry")
            .connect(String.format("tcp://%s:%d", robotHost, telemetryPort))
            .onMessage(msg -> {
                long now = System.currentTimeMillis();
                byte[] data = msg.payload();
                
                // Track network stats
                telemetryChannel.recordReceived(data.length);
                messagesReceived.incrementAndGet();
                bytesReceived.addAndGet(data.length);
                
                // Track inter-message latency
                long lastTime = lastMessageTime.getAndSet(now);
                if (lastTime > 0) {
                    latencyTracker.recordMs(now - lastTime);
                }
                
                // Parse telemetry
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(data);
                    lastTelemetry = telem;
                    lastTelemetryTime = now;
                    
                    // Track message latency (time since robot sent it)
                    long robotTime = telem.getTimestamp();
                    if (robotTime > 0) {
                        long networkLatency = now - robotTime;
                        telemetryChannel.recordLatency(networkLatency);
                    }
                } catch (InvalidProtocolBufferException e) {
                    telemetryChannel.recordError();
                }
            });
        
        // Subscribe to status
        var statusChannel = networkMonitor.register("status");
        statusSub = ctx.subscriber("status")
            .connect(String.format("tcp://%s:%d", robotHost, statusPort))
            .onMessage(msg -> {
                statusChannel.recordReceived(msg.payload().length);
            });
        
        // Start monitoring
        networkMonitor.start();
        
        // Start display loop (every 2 seconds)
        displayLoop.scheduleAtFixedRate(this::printStats, 2, 2, TimeUnit.SECONDS);
        
        System.out.println("  Connected! Monitoring... (Ctrl+C to stop)");
        System.out.println();
        System.out.println("─────────────────────────────────────────────────────────────────");
    }
    
    private void printStats() {
        try {
            Duration uptime = Duration.between(startTime, Instant.now());
            String uptimeStr = String.format("%02d:%02d:%02d",
                uptime.toHours(), uptime.toMinutesPart(), uptime.toSecondsPart());
            
            var netStats = networkMonitor.getLatest();
            var latStats = latencyTracker.getStats();
            
            StringBuilder sb = new StringBuilder();
            sb.append("\n");
            
            // Header
            sb.append(String.format("  [%s] Robot: %s%n", uptimeStr, robotHost));
            
            if (netStats != null && netStats.channels().containsKey("telemetry")) {
                var telemStats = netStats.channels().get("telemetry");
                
                // Connection quality
                String quality = getQualityIndicator(telemStats.avgLatencyMs());
                String qualityText = getQualityText(telemStats.avgLatencyMs());
                
                sb.append(String.format("  %s Connection: %s%n", quality, qualityText));
                sb.append(String.format("     Network Latency:  avg=%.1fms  p95=%.1fms  p99=%.1fms%n",
                    telemStats.avgLatencyMs(), telemStats.p95LatencyMs(), telemStats.p99LatencyMs()));
                sb.append(String.format("     Message Interval: avg=%.1fms  jitter=%.2fms%n",
                    latStats.avgMs(), latStats.jitterMs()));
                sb.append(String.format("     Throughput:       %.1f msg/s  (%.1f KB/s)%n",
                    telemStats.messagesPerSecond(), telemStats.throughputKBps()));
                sb.append(String.format("     Total:            %,d messages  (%.2f MB)%n",
                    messagesReceived.get(), bytesReceived.get() / (1024.0 * 1024.0)));
                
                if (telemStats.errorCount() > 0) {
                    sb.append(String.format("     Errors:           %d%n", telemStats.errorCount()));
                }
            } else {
                sb.append("  ⏳ Waiting for data...\n");
                sb.append(String.format("     Messages received: %d%n", messagesReceived.get()));
            }
            
            // Robot state
            if (lastTelemetry != null) {
                long age = System.currentTimeMillis() - lastTelemetryTime;
                sb.append(String.format("  🤖 Robot State: (age: %dms)%n", age));
                sb.append(String.format("     Position: (%.2f, %.2f) heading=%.1f°%n",
                    lastTelemetry.getX(), lastTelemetry.getY(), 
                    Math.toDegrees(lastTelemetry.getTheta())));
                sb.append(String.format("     Velocity: %.2f m/s, %.2f rad/s%n",
                    lastTelemetry.getLinearVelocity(), lastTelemetry.getAngularVelocity()));
                sb.append(String.format("     State:    %s%n", lastTelemetry.getState()));
            }
            
            sb.append("─────────────────────────────────────────────────────────────────");
            
            System.out.println(sb.toString());
            
        } catch (Exception e) {
            System.out.println("  Error: " + e.getMessage());
        }
    }
    
    private String getQualityIndicator(double latencyMs) {
        if (latencyMs < 10) return "🟢";
        if (latencyMs < 50) return "🟡";
        if (latencyMs < 100) return "🟠";
        return "🔴";
    }
    
    private String getQualityText(double latencyMs) {
        if (latencyMs < 10) return "EXCELLENT (<10ms)";
        if (latencyMs < 50) return "GOOD (<50ms)";
        if (latencyMs < 100) return "FAIR (<100ms)";
        return "POOR (>100ms)";
    }
    
    @Override
    public void close() {
        displayLoop.shutdown();
        networkMonitor.stop();
        ctx.close();
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        String robotHost = args.length > 0 ? args[0] : "10.0.1.79";
        int telemetryPort = 5580;  // Default telemetry port
        int statusPort = 5582;
        
        // Parse args
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--telemetry-port", "-t" -> {
                    if (i + 1 < args.length) telemetryPort = Integer.parseInt(args[++i]);
                }
                case "--status-port", "-s" -> {
                    if (i + 1 < args.length) statusPort = Integer.parseInt(args[++i]);
                }
                case "--help", "-h" -> {
                    System.out.println("""
                        OneTouch Connection Monitor
                        
                        Usage: run-monitor.bat [robot-ip] [options]
                        
                        Options:
                          --telemetry-port, -t <port>   Telemetry port (default: 5581)
                          --status-port, -s <port>      Status port (default: 5582)
                          --help, -h                    Show this help
                        
                        Example:
                          run-monitor.bat 10.0.1.79
                        """);
                    return;
                }
            }
        }
        
        try (var monitor = new ConnectionMonitor(robotHost, telemetryPort, statusPort)) {
            monitor.start();
            
            // Run until interrupted
            while (true) {
                Thread.sleep(1000);
            }
        } catch (InterruptedException e) {
            System.out.println("\nMonitor stopped.");
        }
    }
}
