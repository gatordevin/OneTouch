package com.onetouch.robot.testing;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Subscriber;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.proto.DriveState;
import com.onetouch.proto.WheelFeedback;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Real-time telemetry dashboard.
 * 
 * Shows live data from robot including:
 *   - Position and orientation
 *   - Linear and angular velocity
 *   - Wheel speeds (RPS)
 *   - Motor currents
 *   - Message rates and latency
 *   - Connection status
 *   - Errors
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.TelemetryDashboard
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.TelemetryDashboard -Pargs="192.168.1.50"
 */
public class TelemetryDashboard {
    
    // ANSI escape codes for colors and cursor control
    private static final String CLEAR = "\033[2J\033[H";
    private static final String RESET = "\033[0m";
    private static final String BOLD = "\033[1m";
    private static final String RED = "\033[31m";
    private static final String GREEN = "\033[32m";
    private static final String YELLOW = "\033[33m";
    private static final String BLUE = "\033[34m";
    private static final String CYAN = "\033[36m";
    private static final String DIM = "\033[2m";
    
    // State
    private final String robotHost;
    private final int telemetryPort;
    private final OneTouchContext ctx;
    private Subscriber telemetrySub;
    
    // Latest telemetry
    private volatile DriveTelemetry latest;
    private volatile long lastReceiveTime = 0;
    
    // Statistics
    private final AtomicLong messageCount = new AtomicLong(0);
    private final AtomicLong totalLatency = new AtomicLong(0);
    private final ConcurrentHashMap<String, ChannelStats> channelStats = new ConcurrentHashMap<>();
    
    // Rate calculation
    private long lastRateTime = System.currentTimeMillis();
    private long lastRateCount = 0;
    private double currentRate = 0;
    
    // History for sparklines
    private final float[] posXHistory = new float[60];
    private final float[] posYHistory = new float[60];
    private final float[] velHistory = new float[60];
    private final float[] leftRpsHistory = new float[60];
    private final float[] rightRpsHistory = new float[60];
    private int historyIndex = 0;
    
    public TelemetryDashboard(String robotHost, int telemetryPort) {
        this.robotHost = robotHost;
        this.telemetryPort = telemetryPort;
        this.ctx = OneTouchContext.create();
    }
    
    public void start() {
        // Subscribe to telemetry
        String endpoint = String.format("tcp://%s:%d", robotHost, telemetryPort);
        telemetrySub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> handleTelemetry(msg.payload()));
        
        // Start display refresh
        ScheduledExecutorService display = Executors.newSingleThreadScheduledExecutor();
        display.scheduleAtFixedRate(this::refresh, 0, 100, TimeUnit.MILLISECONDS);
        
        System.out.println("Dashboard started. Press Ctrl+C to exit.");
    }
    
    private void handleTelemetry(byte[] data) {
        try {
            DriveTelemetry telem = DriveTelemetry.parseFrom(data);
            long now = System.currentTimeMillis();
            long latency = now - telem.getTimestamp();
            
            latest = telem;
            lastReceiveTime = now;
            messageCount.incrementAndGet();
            totalLatency.addAndGet(latency);
            
            // Update channel stats
            updateChannelStats("telemetry", data.length, latency);
            
        } catch (InvalidProtocolBufferException e) {
            // Ignore
        }
    }
    
    private void updateChannelStats(String channel, int bytes, long latency) {
        channelStats.computeIfAbsent(channel, k -> new ChannelStats())
            .update(bytes, latency);
    }
    
    private void refresh() {
        // Calculate rate
        long now = System.currentTimeMillis();
        long count = messageCount.get();
        if (now - lastRateTime >= 1000) {
            currentRate = (count - lastRateCount) * 1000.0 / (now - lastRateTime);
            lastRateTime = now;
            lastRateCount = count;
        }
        
        // Update history
        if (latest != null) {
            posXHistory[historyIndex] = latest.getX();
            posYHistory[historyIndex] = latest.getY();
            velHistory[historyIndex] = latest.getLinearVelocity();
            leftRpsHistory[historyIndex] = latest.hasLeftWheel() ? latest.getLeftWheel().getActualRps() : 0;
            rightRpsHistory[historyIndex] = latest.hasRightWheel() ? latest.getRightWheel().getActualRps() : 0;
            historyIndex = (historyIndex + 1) % 60;
        }
        
        // Render
        StringBuilder sb = new StringBuilder();
        sb.append(CLEAR);
        
        renderHeader(sb);
        renderConnection(sb);
        renderPosition(sb);
        renderVelocity(sb);
        renderWheels(sb);
        renderStats(sb);
        renderSparklines(sb);
        renderErrors(sb);
        
        System.out.print(sb);
    }
    
    private void renderHeader(StringBuilder sb) {
        sb.append(BOLD).append(CYAN);
        sb.append("╔══════════════════════════════════════════════════════════════════════════╗\n");
        sb.append("║                    ONETOUCH TELEMETRY DASHBOARD                          ║\n");
        sb.append("╚══════════════════════════════════════════════════════════════════════════╝\n");
        sb.append(RESET);
    }
    
    private void renderConnection(StringBuilder sb) {
        long timeSinceMsg = System.currentTimeMillis() - lastReceiveTime;
        boolean connected = lastReceiveTime > 0 && timeSinceMsg < 2000;
        
        sb.append("\n");
        sb.append(BOLD).append("CONNECTION").append(RESET).append("\n");
        sb.append("  Host: ").append(robotHost).append(":").append(telemetryPort).append("\n");
        sb.append("  Status: ");
        if (connected) {
            sb.append(GREEN).append("● CONNECTED").append(RESET);
        } else if (lastReceiveTime > 0) {
            sb.append(YELLOW).append("● STALE (").append(timeSinceMsg).append("ms ago)").append(RESET);
        } else {
            sb.append(RED).append("● WAITING").append(RESET);
        }
        sb.append("\n");
    }
    
    private void renderPosition(StringBuilder sb) {
        sb.append("\n");
        sb.append(BOLD).append("POSITION").append(RESET).append("\n");
        
        if (latest != null) {
            sb.append(String.format("  X: %s%8.3f m%s    ", CYAN, latest.getX(), RESET));
            sb.append(String.format("Y: %s%8.3f m%s    ", CYAN, latest.getY(), RESET));
            sb.append(String.format("θ: %s%7.1f°%s\n", CYAN, Math.toDegrees(latest.getTheta()), RESET));
            
            // ASCII compass
            float theta = latest.getTheta();
            sb.append("  Heading: ");
            sb.append(getCompassArrow(theta));
            sb.append("\n");
        } else {
            sb.append("  ").append(DIM).append("No data").append(RESET).append("\n");
        }
    }
    
    private void renderVelocity(StringBuilder sb) {
        sb.append("\n");
        sb.append(BOLD).append("VELOCITY").append(RESET).append("\n");
        
        if (latest != null) {
            float linear = latest.getLinearVelocity();
            float angular = latest.getAngularVelocity();
            
            sb.append(String.format("  Linear:  %s%+6.2f m/s%s  ", 
                linear != 0 ? CYAN : DIM, linear, RESET));
            sb.append(renderBar(linear, -2, 2, 20));
            sb.append("\n");
            
            sb.append(String.format("  Angular: %s%+6.2f rad/s%s  ", 
                angular != 0 ? CYAN : DIM, angular, RESET));
            sb.append(renderBar(angular, -3, 3, 20));
            sb.append("\n");
        } else {
            sb.append("  ").append(DIM).append("No data").append(RESET).append("\n");
        }
    }
    
    private void renderWheels(StringBuilder sb) {
        sb.append("\n");
        sb.append(BOLD).append("WHEELS").append(RESET).append("\n");
        
        if (latest != null) {
            WheelFeedback left = latest.hasLeftWheel() ? latest.getLeftWheel() : null;
            WheelFeedback right = latest.hasRightWheel() ? latest.getRightWheel() : null;
            
            // Headers
            sb.append("              LEFT                    RIGHT\n");
            
            // RPS
            float leftRps = left != null ? left.getActualRps() : 0;
            float rightRps = right != null ? right.getActualRps() : 0;
            sb.append(String.format("  RPS:    %s%+6.2f%s ", leftRps != 0 ? GREEN : DIM, leftRps, RESET));
            sb.append(renderBar(leftRps, -10, 10, 10));
            sb.append("  ");
            sb.append(renderBar(rightRps, -10, 10, 10));
            sb.append(String.format(" %s%+6.2f%s\n", rightRps != 0 ? GREEN : DIM, rightRps, RESET));
            
            // Current
            float leftCurrent = left != null ? left.getCurrent() : 0;
            float rightCurrent = right != null ? right.getCurrent() : 0;
            sb.append(String.format("  Amps:   %s%5.2f A%s  ", YELLOW, leftCurrent, RESET));
            sb.append(renderBar(leftCurrent, 0, 10, 10));
            sb.append("  ");
            sb.append(renderBar(rightCurrent, 0, 10, 10));
            sb.append(String.format("  %s%5.2f A%s\n", YELLOW, rightCurrent, RESET));
            
            // Errors
            int leftErr = left != null ? left.getErrorCode() : 0;
            int rightErr = right != null ? right.getErrorCode() : 0;
            sb.append("  Status: ");
            sb.append(leftErr == 0 ? GREEN + "OK" : RED + "ERR " + leftErr);
            sb.append(RESET).append("                     ");
            sb.append(rightErr == 0 ? GREEN + "OK" : RED + "ERR " + rightErr);
            sb.append(RESET).append("\n");
        } else {
            sb.append("  ").append(DIM).append("No data").append(RESET).append("\n");
        }
    }
    
    private void renderStats(StringBuilder sb) {
        sb.append("\n");
        sb.append(BOLD).append("STATISTICS").append(RESET).append("\n");
        
        long count = messageCount.get();
        double avgLatency = count > 0 ? (double) totalLatency.get() / count : 0;
        
        sb.append(String.format("  Messages: %,d\n", count));
        sb.append(String.format("  Rate: %.1f Hz ", currentRate));
        if (currentRate >= 45) {
            sb.append(GREEN).append("✓").append(RESET);
        } else if (currentRate >= 20) {
            sb.append(YELLOW).append("⚠").append(RESET);
        } else if (currentRate > 0) {
            sb.append(RED).append("✗").append(RESET);
        }
        sb.append("\n");
        sb.append(String.format("  Avg Latency: %.1f ms\n", avgLatency));
    }
    
    private void renderSparklines(StringBuilder sb) {
        sb.append("\n");
        sb.append(BOLD).append("HISTORY (60s)").append(RESET).append("\n");
        
        sb.append("  Velocity: ");
        sb.append(renderSparkline(velHistory, historyIndex, -2, 2));
        sb.append("\n");
        
        sb.append("  Left RPS: ");
        sb.append(renderSparkline(leftRpsHistory, historyIndex, -10, 10));
        sb.append("\n");
        
        sb.append("  Right RPS:");
        sb.append(renderSparkline(rightRpsHistory, historyIndex, -10, 10));
        sb.append("\n");
    }
    
    private void renderErrors(StringBuilder sb) {
        if (latest != null && latest.getState() != DriveState.DRIVE_RUNNING) {
            sb.append("\n");
            sb.append(RED).append(BOLD);
            sb.append("╔══════════════════════════════════════════════════════════════════════════╗\n");
            sb.append("║  STATE: ").append(latest.getState().name());
            sb.append("                                                         ║\n");
            sb.append("╚══════════════════════════════════════════════════════════════════════════╝\n");
            sb.append(RESET);
        }
    }
    
    // ==================== HELPERS ====================
    
    private String renderBar(float value, float min, float max, int width) {
        StringBuilder bar = new StringBuilder();
        bar.append("[");
        
        float range = max - min;
        float normalized = (value - min) / range;
        int pos = (int) (normalized * width);
        int center = (int) ((-min) / range * width);
        
        for (int i = 0; i < width; i++) {
            if (i == center) {
                bar.append("|");
            } else if ((i >= center && i < pos) || (i < center && i >= pos)) {
                bar.append("█");
            } else {
                bar.append("░");
            }
        }
        
        bar.append("]");
        return bar.toString();
    }
    
    private String renderSparkline(float[] data, int currentIndex, float min, float max) {
        char[] blocks = {'▁', '▂', '▃', '▄', '▅', '▆', '▇', '█'};
        StringBuilder spark = new StringBuilder();
        
        for (int i = 0; i < 60; i++) {
            int idx = (currentIndex + i) % 60;
            float value = data[idx];
            float normalized = (value - min) / (max - min);
            normalized = Math.max(0, Math.min(1, normalized));
            int blockIdx = (int) (normalized * 7);
            spark.append(blocks[blockIdx]);
        }
        
        return spark.toString();
    }
    
    private String getCompassArrow(float theta) {
        // Normalize to 0-2π
        while (theta < 0) theta += 2 * Math.PI;
        while (theta > 2 * Math.PI) theta -= 2 * Math.PI;
        
        // 8 directions
        String[] arrows = {"→", "↗", "↑", "↖", "←", "↙", "↓", "↘"};
        int idx = (int) Math.round(theta / (Math.PI / 4)) % 8;
        return arrows[idx];
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) throws Exception {
        String robotHost = args.length > 0 ? args[0] : "localhost";
        int telemetryPort = args.length > 1 ? Integer.parseInt(args[1]) : 5581;
        
        // Check if terminal supports ANSI
        String term = System.getenv("TERM");
        if (term == null && System.getProperty("os.name").toLowerCase().contains("win")) {
            // Enable ANSI on Windows
            try {
                new ProcessBuilder("cmd", "/c", "chcp 65001").inheritIO().start().waitFor();
            } catch (Exception e) {
                // Ignore
            }
        }
        
        System.out.println("Starting Telemetry Dashboard...");
        System.out.println("Connecting to " + robotHost + ":" + telemetryPort);
        System.out.println();
        
        TelemetryDashboard dashboard = new TelemetryDashboard(robotHost, telemetryPort);
        dashboard.start();
        
        // Keep running
        Thread.currentThread().join();
    }
    
    // ==================== HELPER CLASSES ====================
    
    private static class ChannelStats {
        long messageCount = 0;
        long totalBytes = 0;
        long totalLatency = 0;
        long minLatency = Long.MAX_VALUE;
        long maxLatency = 0;
        
        void update(int bytes, long latency) {
            messageCount++;
            totalBytes += bytes;
            totalLatency += latency;
            minLatency = Math.min(minLatency, latency);
            maxLatency = Math.max(maxLatency, latency);
        }
        
        double avgLatency() {
            return messageCount > 0 ? (double) totalLatency / messageCount : 0;
        }
    }
}



