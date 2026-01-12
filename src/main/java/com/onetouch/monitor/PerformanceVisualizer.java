package com.onetouch.monitor;

import javax.swing.*;
import java.awt.*;
import java.awt.geom.*;
import java.util.*;
import java.util.List;

/**
 * Real-time performance dashboard visualizing system and network metrics.
 */
public class PerformanceVisualizer extends JFrame {
    
    private final SystemMonitor systemMonitor;
    private final NetworkMonitor networkMonitor;
    private final Map<String, LatencyTracker> latencyTrackers;
    private final MessageProfiler messageProfiler;
    
    private javax.swing.Timer updateTimer;
    
    // Panels
    private SystemPanel systemPanel;
    private NetworkPanel networkPanel;
    private LatencyPanel latencyPanel;
    private MessagePanel messagePanel;
    
    // ==================== CONSTRUCTOR ====================
    
    public PerformanceVisualizer() {
        this(new SystemMonitor(), new NetworkMonitor(), new HashMap<>(), new MessageProfiler());
    }
    
    public PerformanceVisualizer(SystemMonitor system, NetworkMonitor network, 
            Map<String, LatencyTracker> trackers, MessageProfiler profiler) {
        super("OneTouch Performance Monitor");
        this.systemMonitor = system;
        this.networkMonitor = network;
        this.latencyTrackers = trackers;
        this.messageProfiler = profiler;
        
        initUI();
        startMonitoring();
    }
    
    private void initUI() {
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1400, 900);
        setLocationRelativeTo(null);
        
        // Dark theme
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}
        
        getContentPane().setBackground(new Color(25, 25, 30));
        setLayout(new BorderLayout(10, 10));
        
        // Header
        JPanel header = createHeader();
        add(header, BorderLayout.NORTH);
        
        // Main content - 2x2 grid
        JPanel content = new JPanel(new GridLayout(2, 2, 10, 10));
        content.setOpaque(false);
        content.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        
        systemPanel = new SystemPanel();
        networkPanel = new NetworkPanel();
        latencyPanel = new LatencyPanel();
        messagePanel = new MessagePanel();
        
        content.add(systemPanel);
        content.add(networkPanel);
        content.add(latencyPanel);
        content.add(messagePanel);
        
        add(content, BorderLayout.CENTER);
        
        // Status bar
        JPanel statusBar = createStatusBar();
        add(statusBar, BorderLayout.SOUTH);
    }
    
    private JPanel createHeader() {
        JPanel header = new JPanel(new BorderLayout());
        header.setBackground(new Color(30, 30, 40));
        header.setBorder(BorderFactory.createEmptyBorder(15, 20, 15, 20));
        
        JLabel title = new JLabel("Performance Monitor");
        title.setFont(new Font("Segoe UI", Font.BOLD, 24));
        title.setForeground(new Color(100, 200, 255));
        
        JPanel info = new JPanel(new FlowLayout(FlowLayout.RIGHT));
        info.setOpaque(false);
        
        JLabel jvm = new JLabel(SystemMonitor.getJvmInfo());
        jvm.setForeground(Color.GRAY);
        jvm.setFont(new Font("Consolas", Font.PLAIN, 12));
        
        JLabel os = new JLabel("  |  " + SystemMonitor.getOsInfo());
        os.setForeground(Color.GRAY);
        os.setFont(new Font("Consolas", Font.PLAIN, 12));
        
        JLabel cores = new JLabel("  |  " + SystemMonitor.getAvailableProcessors() + " cores");
        cores.setForeground(Color.GRAY);
        cores.setFont(new Font("Consolas", Font.PLAIN, 12));
        
        info.add(jvm);
        info.add(os);
        info.add(cores);
        
        header.add(title, BorderLayout.WEST);
        header.add(info, BorderLayout.EAST);
        
        return header;
    }
    
    private JPanel createStatusBar() {
        JPanel bar = new JPanel(new FlowLayout(FlowLayout.LEFT));
        bar.setBackground(new Color(30, 30, 40));
        bar.setBorder(BorderFactory.createEmptyBorder(5, 10, 5, 10));
        
        JLabel status = new JLabel("● Monitoring Active");
        status.setForeground(new Color(100, 255, 100));
        status.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        
        bar.add(status);
        
        return bar;
    }
    
    private void startMonitoring() {
        systemMonitor.start();
        networkMonitor.start();
        
        updateTimer = new javax.swing.Timer(500, e -> updatePanels());
        updateTimer.start();
    }
    
    private void updatePanels() {
        systemPanel.update(systemMonitor.getHistory(60));
        networkPanel.update(networkMonitor.getLatest());
        latencyPanel.update(latencyTrackers);
        messagePanel.update(messageProfiler);
    }
    
    // ==================== SYSTEM PANEL ====================
    
    class SystemPanel extends JPanel {
        private List<SystemMonitor.SystemStats> history = new ArrayList<>();
        
        SystemPanel() {
            setBackground(new Color(35, 35, 45));
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80)),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)
            ));
        }
        
        void update(List<SystemMonitor.SystemStats> history) {
            this.history = history;
            repaint();
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            // Title
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 16));
            g2.drawString("System Resources", 10, 25);
            
            if (history.isEmpty()) {
                g2.setColor(Color.GRAY);
                g2.drawString("Collecting data...", 10, 60);
                return;
            }
            
            SystemMonitor.SystemStats latest = history.get(history.size() - 1);
            
            // Current values
            g2.setFont(new Font("Consolas", Font.PLAIN, 13));
            int y = 50;
            
            g2.setColor(new Color(100, 200, 255));
            g2.drawString(String.format("CPU:     %5.1f%%", latest.cpuUsage()), 10, y);
            
            g2.setColor(new Color(255, 150, 100));
            g2.drawString(String.format("Memory:  %5.1f%% (%.0f / %.0f MB)", 
                latest.memoryUsagePercent(), latest.usedMemoryMB(), latest.maxMemoryMB()), 10, y + 18);
            
            g2.setColor(new Color(150, 255, 150));
            g2.drawString(String.format("Threads: %d (peak: %d, daemon: %d)", 
                latest.threadCount(), latest.peakThreadCount(), latest.daemonThreadCount()), 10, y + 36);
            
            g2.setColor(new Color(200, 150, 255));
            g2.drawString(String.format("GC:      %d runs, %d ms total", 
                latest.gcCount(), latest.gcTimeMs()), 10, y + 54);
            
            g2.setColor(Color.GRAY);
            g2.drawString("Uptime:  " + latest.uptimeFormatted(), 10, y + 72);
            
            // Graphs
            int graphY = 150;
            int graphH = getHeight() - graphY - 20;
            int graphW = getWidth() - 20;
            
            // CPU graph
            drawGraph(g2, 10, graphY, graphW / 2 - 15, graphH, 
                history.stream().map(s -> s.cpuUsage()).toList(),
                new Color(100, 200, 255, 100), new Color(100, 200, 255), "CPU %", 100);
            
            // Memory graph
            drawGraph(g2, graphW / 2 + 15, graphY, graphW / 2 - 15, graphH,
                history.stream().map(s -> s.memoryUsagePercent()).toList(),
                new Color(255, 150, 100, 100), new Color(255, 150, 100), "Memory %", 100);
        }
        
        void drawGraph(Graphics2D g2, int x, int y, int w, int h, 
                List<Double> data, Color fill, Color line, String label, double maxVal) {
            // Background
            g2.setColor(new Color(25, 25, 35));
            g2.fillRect(x, y, w, h);
            
            // Grid
            g2.setColor(new Color(50, 50, 60));
            for (int i = 1; i < 4; i++) {
                int gy = y + h * i / 4;
                g2.drawLine(x, gy, x + w, gy);
            }
            
            if (data.size() < 2) return;
            
            // Data
            Path2D path = new Path2D.Double();
            Path2D area = new Path2D.Double();
            
            area.moveTo(x, y + h);
            for (int i = 0; i < data.size(); i++) {
                double px = x + (double) i / (data.size() - 1) * w;
                double py = y + h - (data.get(i) / maxVal) * h;
                
                if (i == 0) {
                    path.moveTo(px, py);
                    area.lineTo(px, py);
                } else {
                    path.lineTo(px, py);
                    area.lineTo(px, py);
                }
            }
            area.lineTo(x + w, y + h);
            area.closePath();
            
            g2.setColor(fill);
            g2.fill(area);
            
            g2.setColor(line);
            g2.setStroke(new BasicStroke(2));
            g2.draw(path);
            
            // Label
            g2.setFont(new Font("Segoe UI", Font.PLAIN, 10));
            g2.setColor(Color.GRAY);
            g2.drawString(label, x + 5, y + 15);
        }
    }
    
    // ==================== NETWORK PANEL ====================
    
    class NetworkPanel extends JPanel {
        private NetworkMonitor.NetworkStats stats;
        
        NetworkPanel() {
            setBackground(new Color(35, 35, 45));
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80)),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)
            ));
        }
        
        void update(NetworkMonitor.NetworkStats stats) {
            this.stats = stats;
            repaint();
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 16));
            g2.drawString("Network Performance", 10, 25);
            
            if (stats == null) {
                g2.setColor(Color.GRAY);
                g2.drawString("No channels registered", 10, 60);
                return;
            }
            
            g2.setFont(new Font("Consolas", Font.PLAIN, 13));
            int y = 50;
            
            // Total stats
            g2.setColor(new Color(100, 255, 200));
            g2.drawString(String.format("Messages:   %,d sent / %,d recv", 
                stats.totalMessagesSent(), stats.totalMessagesReceived()), 10, y);
            
            g2.setColor(new Color(255, 200, 100));
            g2.drawString(String.format("Throughput: %.1f msg/s (%.1f KB/s)", 
                stats.totalMessagesPerSecond(), stats.totalThroughputKBps()), 10, y + 18);
            
            g2.setColor(new Color(255, 100, 100));
            g2.drawString(String.format("Errors:     %,d total", stats.totalErrors()), 10, y + 36);
            
            g2.setColor(Color.GRAY);
            g2.drawString(String.format("Channels:   %d active", stats.activeChannels()), 10, y + 54);
            
            // Channel details
            y = 120;
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 12));
            g2.drawString("Channels", 10, y);
            y += 20;
            
            g2.setFont(new Font("Consolas", Font.PLAIN, 11));
            for (var ch : stats.channels().values()) {
                Color statusColor = ch.isActive() ? new Color(100, 255, 100) : new Color(255, 100, 100);
                g2.setColor(statusColor);
                g2.fillOval(10, y - 8, 8, 8);
                
                g2.setColor(Color.LIGHT_GRAY);
                g2.drawString(String.format("%-15s %6.1f msg/s  avg=%5.1fms p99=%5.1fms",
                    ch.name(), ch.messagesPerSecond(), ch.avgLatencyMs(), ch.p99LatencyMs()), 25, y);
                y += 16;
                
                if (y > getHeight() - 20) break;
            }
        }
    }
    
    // ==================== LATENCY PANEL ====================
    
    class LatencyPanel extends JPanel {
        private Map<String, LatencyTracker> trackers = new HashMap<>();
        
        LatencyPanel() {
            setBackground(new Color(35, 35, 45));
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80)),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)
            ));
        }
        
        void update(Map<String, LatencyTracker> trackers) {
            this.trackers = trackers;
            repaint();
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 16));
            g2.drawString("Latency Analysis", 10, 25);
            
            if (trackers.isEmpty()) {
                g2.setColor(Color.GRAY);
                g2.drawString("No latency trackers registered", 10, 60);
                return;
            }
            
            // Header
            g2.setFont(new Font("Consolas", Font.BOLD, 11));
            g2.setColor(new Color(150, 150, 150));
            g2.drawString(String.format("%-20s %8s %8s %8s %8s %8s %8s", 
                "Name", "Samples", "Avg", "P50", "P95", "P99", "Max"), 10, 50);
            
            g2.setFont(new Font("Consolas", Font.PLAIN, 11));
            int y = 70;
            
            for (var entry : trackers.entrySet()) {
                var stats = entry.getValue().getStats();
                
                // Color by latency health
                Color color;
                if (stats.p99Ms() < 10) color = new Color(100, 255, 100);
                else if (stats.p99Ms() < 50) color = new Color(255, 255, 100);
                else color = new Color(255, 100, 100);
                
                g2.setColor(color);
                g2.drawString(String.format("%-20s %8d %7.2fms %7.2fms %7.2fms %7.2fms %7.2fms",
                    truncate(entry.getKey(), 20),
                    stats.sampleCount(),
                    stats.avgMs(), stats.p50Ms(), stats.p95Ms(), stats.p99Ms(), stats.maxMs()), 10, y);
                
                // Draw mini histogram
                int hx = getWidth() - 110;
                drawMiniHistogram(g2, hx, y - 10, 100, 12, entry.getValue());
                
                y += 18;
                if (y > getHeight() - 20) break;
            }
        }
        
        void drawMiniHistogram(Graphics2D g2, int x, int y, int w, int h, LatencyTracker tracker) {
            g2.setColor(new Color(50, 50, 60));
            g2.fillRect(x, y, w, h);
            
            // Simple histogram visualization based on snapshots
            var snapshots = tracker.getSnapshots();
            if (snapshots.isEmpty()) return;
            
            double maxAvg = snapshots.stream().mapToDouble(s -> s.avgMs()).max().orElse(1);
            
            int barW = w / Math.max(1, snapshots.size());
            for (int i = 0; i < snapshots.size(); i++) {
                double val = snapshots.get(i).avgMs();
                int barH = (int) (val / maxAvg * h);
                g2.setColor(new Color(100, 200, 255, 150));
                g2.fillRect(x + i * barW, y + h - barH, Math.max(1, barW - 1), barH);
            }
        }
        
        String truncate(String s, int max) {
            return s.length() > max ? s.substring(0, max - 2) + ".." : s;
        }
    }
    
    // ==================== MESSAGE PANEL ====================
    
    class MessagePanel extends JPanel {
        private MessageProfiler profiler;
        
        MessagePanel() {
            setBackground(new Color(35, 35, 45));
            setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(60, 60, 80)),
                BorderFactory.createEmptyBorder(10, 10, 10, 10)
            ));
        }
        
        void update(MessageProfiler profiler) {
            this.profiler = profiler;
            repaint();
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 16));
            g2.drawString("Message Profiling", 10, 25);
            
            var overall = profiler.getOverallAnalysis();
            
            g2.setFont(new Font("Consolas", Font.PLAIN, 13));
            int y = 50;
            
            g2.setColor(new Color(100, 200, 255));
            g2.drawString(String.format("Total:      %,d messages (%s)", 
                overall.totalMessages(), MessageProfiler.formatBytes(overall.totalBytes())), 10, y);
            
            g2.setColor(new Color(255, 200, 100));
            g2.drawString(String.format("Rate:       %.1f msg/s (%.1f KB/s)", 
                overall.messagesPerSecond(), overall.bytesPerSecond() / 1024), 10, y + 18);
            
            g2.setColor(new Color(150, 255, 150));
            g2.drawString(String.format("Types:      %d unique", overall.uniqueTypes()), 10, y + 36);
            
            if (overall.mostFrequentType() != null) {
                g2.setColor(Color.GRAY);
                g2.drawString(String.format("Top type:   %s", overall.mostFrequentType()), 10, y + 54);
            }
            
            // Message type breakdown
            y = 130;
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("Segoe UI", Font.BOLD, 12));
            g2.drawString("Message Types", 10, y);
            y += 20;
            
            g2.setFont(new Font("Consolas", Font.PLAIN, 11));
            var types = profiler.getAllTypeAnalysis();
            
            // Find max for bar scaling
            long maxCount = types.isEmpty() ? 1 : types.get(0).count();
            
            for (var type : types) {
                // Bar
                int barW = (int) ((double) type.count() / maxCount * (getWidth() - 200));
                g2.setColor(new Color(100, 200, 255, 80));
                g2.fillRect(10, y - 10, barW, 14);
                
                // Text
                g2.setColor(Color.LIGHT_GRAY);
                g2.drawString(String.format("%-25s %8d  %8s  avg=%5.0fB",
                    truncate(type.type(), 25), type.count(), 
                    MessageProfiler.formatBytes(type.totalBytes()), type.avgSize()), 10, y);
                
                y += 16;
                if (y > getHeight() - 20) break;
            }
        }
        
        String truncate(String s, int max) {
            return s.length() > max ? s.substring(0, max - 2) + ".." : s;
        }
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        // Demo with simulated data
        SystemMonitor system = new SystemMonitor(500);
        NetworkMonitor network = new NetworkMonitor(500);
        Map<String, LatencyTracker> trackers = new HashMap<>();
        MessageProfiler profiler = new MessageProfiler();
        
        // Register some channels
        var cmdChannel = network.register("commands");
        var telemetryChannel = network.register("telemetry");
        var slamChannel = network.register("slam-pose");
        
        // Register latency trackers
        trackers.put("command-response", new LatencyTracker("command-response"));
        trackers.put("telemetry-roundtrip", new LatencyTracker("telemetry-roundtrip"));
        trackers.put("slam-processing", new LatencyTracker("slam-processing"));
        
        SwingUtilities.invokeLater(() -> {
            PerformanceVisualizer viz = new PerformanceVisualizer(system, network, trackers, profiler);
            viz.setVisible(true);
        });
        
        // Simulate activity
        Thread simulator = new Thread(() -> {
            Random rand = new Random();
            while (true) {
                try {
                    // Simulate network activity
                    cmdChannel.recordSent(rand.nextInt(50) + 20);
                    cmdChannel.recordLatency(rand.nextDouble() * 10 + 1);
                    
                    telemetryChannel.recordReceived(rand.nextInt(200) + 100);
                    telemetryChannel.recordLatency(rand.nextDouble() * 5 + 0.5);
                    
                    if (rand.nextDouble() > 0.7) {
                        slamChannel.recordReceived(rand.nextInt(500) + 200);
                        slamChannel.recordLatency(rand.nextDouble() * 20 + 5);
                    }
                    
                    // Simulate latency
                    trackers.get("command-response").recordMs(rand.nextDouble() * 15 + 2);
                    trackers.get("telemetry-roundtrip").recordMs(rand.nextDouble() * 8 + 1);
                    trackers.get("slam-processing").recordMs(rand.nextDouble() * 30 + 10);
                    
                    // Take snapshots periodically
                    for (var tracker : trackers.values()) {
                        tracker.takeSnapshot();
                    }
                    
                    // Profile messages
                    profiler.profileSent("DriveCommand", rand.nextInt(50) + 20);
                    profiler.profileReceived("WheelFeedback", rand.nextInt(100) + 50);
                    profiler.profileReceived("DriveTelemetry", rand.nextInt(200) + 100);
                    
                    if (rand.nextDouble() > 0.5) {
                        profiler.profileReceived("SlamPose", rand.nextInt(80) + 40);
                    }
                    if (rand.nextDouble() > 0.8) {
                        profiler.profileReceived("CameraFrame", rand.nextInt(50000) + 30000);
                    }
                    
                    Thread.sleep(100);
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
        simulator.setDaemon(true);
        simulator.start();
    }
}



