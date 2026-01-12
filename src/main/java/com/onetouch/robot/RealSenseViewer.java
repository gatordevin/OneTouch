package com.onetouch.robot;

import javax.imageio.ImageIO;
import javax.swing.*;
import java.awt.*;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.awt.image.BufferedImage;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * RealSense Viewer - Displays camera frames and live IMU data from RealSense server.
 * 
 * Usage:
 *   java -cp onetouch-robot.jar com.onetouch.robot.RealSenseViewer [server-ip]
 * 
 * Example:
 *   java -cp onetouch-robot.jar com.onetouch.robot.RealSenseViewer 10.0.0.99
 */
public class RealSenseViewer extends JFrame {
    
    private static final int IMAGE_REFRESH_MS = 50;  // 20 FPS polling
    private static final int GRAPH_HISTORY = 300;     // 3 seconds at 100Hz
    
    private final String serverUrl;
    private final AtomicBoolean running = new AtomicBoolean(true);
    
    // UI Components
    private final JLabel colorImageLabel;
    private final JLabel depthImageLabel;
    private final JLabel imuDataLabel;
    private final IMUGraphPanel accelGraph;
    private final IMUGraphPanel gyroGraph;
    private final JLabel statusLabel;
    
    // IMU data
    private volatile double accelX, accelY, accelZ;
    private volatile double gyroX, gyroY, gyroZ;
    private volatile long imuCount = 0;
    private volatile long lastImuTime = System.currentTimeMillis();
    private volatile int imuHz = 0;
    
    // Executors
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(3);
    private final ExecutorService imuExecutor = Executors.newSingleThreadExecutor();
    
    public RealSenseViewer(String serverIp) {
        this.serverUrl = "http://" + serverIp + ":8585";
        
        setTitle("🎥 RealSense Viewer - " + serverIp);
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout(10, 10));
        getContentPane().setBackground(new Color(26, 26, 46));
        
        // Create components
        colorImageLabel = createImageLabel("Color");
        depthImageLabel = createImageLabel("Depth");
        imuDataLabel = createIMULabel();
        accelGraph = new IMUGraphPanel("Accelerometer (m/s²)", -20, 20, 
            new Color(255, 107, 107), new Color(78, 205, 196), new Color(255, 230, 109));
        gyroGraph = new IMUGraphPanel("Gyroscope (rad/s)", -10, 10,
            new Color(255, 159, 67), new Color(162, 155, 254), new Color(95, 209, 249));
        statusLabel = new JLabel("Connecting...", SwingConstants.CENTER);
        statusLabel.setForeground(Color.YELLOW);
        statusLabel.setFont(new Font("Monospace", Font.BOLD, 14));
        
        // Layout
        JPanel imagePanel = new JPanel(new GridLayout(1, 2, 10, 10));
        imagePanel.setOpaque(false);
        imagePanel.add(wrapWithTitle(colorImageLabel, "Color Camera"));
        imagePanel.add(wrapWithTitle(depthImageLabel, "Depth Camera"));
        
        JPanel imuPanel = new JPanel(new BorderLayout(10, 10));
        imuPanel.setOpaque(false);
        imuPanel.add(imuDataLabel, BorderLayout.NORTH);
        
        JPanel graphPanel = new JPanel(new GridLayout(2, 1, 5, 5));
        graphPanel.setOpaque(false);
        graphPanel.add(accelGraph);
        graphPanel.add(gyroGraph);
        imuPanel.add(graphPanel, BorderLayout.CENTER);
        
        JPanel mainPanel = new JPanel(new BorderLayout(10, 10));
        mainPanel.setOpaque(false);
        mainPanel.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        mainPanel.add(imagePanel, BorderLayout.CENTER);
        mainPanel.add(imuPanel, BorderLayout.SOUTH);
        
        add(statusLabel, BorderLayout.NORTH);
        add(mainPanel, BorderLayout.CENTER);
        
        // Window close handler
        addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosing(WindowEvent e) {
                shutdown();
            }
        });
        
        setSize(1200, 900);
        setLocationRelativeTo(null);
    }
    
    private JLabel createImageLabel(String name) {
        JLabel label = new JLabel("Loading " + name + "...", SwingConstants.CENTER);
        label.setPreferredSize(new Dimension(640, 480));
        label.setForeground(Color.GRAY);
        label.setBackground(new Color(15, 15, 35));
        label.setOpaque(true);
        label.setBorder(BorderFactory.createLineBorder(new Color(0, 212, 255), 2));
        return label;
    }
    
    private JLabel createIMULabel() {
        JLabel label = new JLabel("", SwingConstants.CENTER);
        label.setFont(new Font("Monospace", Font.PLAIN, 14));
        label.setForeground(Color.WHITE);
        label.setPreferredSize(new Dimension(600, 80));
        return label;
    }
    
    private JPanel wrapWithTitle(JComponent comp, String title) {
        JPanel panel = new JPanel(new BorderLayout(5, 5));
        panel.setOpaque(false);
        JLabel titleLabel = new JLabel(title, SwingConstants.CENTER);
        titleLabel.setForeground(new Color(0, 212, 255));
        titleLabel.setFont(new Font("SansSerif", Font.BOLD, 16));
        panel.add(titleLabel, BorderLayout.NORTH);
        panel.add(comp, BorderLayout.CENTER);
        return panel;
    }
    
    public void start() {
        System.out.println("🚀 Starting RealSenseViewer...");
        System.out.println("   Server URL: " + serverUrl);
        System.out.flush();
        
        // Start image polling threads
        scheduler.scheduleAtFixedRate(this::refreshColorImage, 0, IMAGE_REFRESH_MS, TimeUnit.MILLISECONDS);
        scheduler.scheduleAtFixedRate(this::refreshDepthImage, 25, IMAGE_REFRESH_MS, TimeUnit.MILLISECONDS);
        scheduler.scheduleAtFixedRate(this::updateIMUDisplay, 0, 20, TimeUnit.MILLISECONDS);
        
        // Start IMU SSE stream in separate thread
        Thread imuThread = new Thread(this::streamIMU, "IMU-Stream");
        imuThread.setDaemon(true);
        imuThread.start();
        
        setVisible(true);
        toFront();
        requestFocus();
        
        System.out.println("✅ Window visible, starting image fetch...");
        System.out.flush();
        statusLabel.setText("Connected to " + serverUrl);
        statusLabel.setForeground(new Color(0, 255, 128));
    }
    
    private volatile int colorFrameCount = 0;
    private volatile int depthFrameCount = 0;
    private volatile long totalColorBytes = 0;
    private volatile long totalColorRttMs = 0;
    private volatile long lastStatsTime = System.currentTimeMillis();
    
    private void refreshColorImage() {
        if (!running.get()) return;
        long startTime = System.currentTimeMillis();
        try {
            URL url = new URL(serverUrl + "/image/color");
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(2000);
            conn.setReadTimeout(2000);
            
            int responseCode = conn.getResponseCode();
            if (responseCode != 200) return;
            
            int contentLength = conn.getContentLength();
            
            try (InputStream is = conn.getInputStream()) {
                BufferedImage img = ImageIO.read(is);
                if (img != null) {
                    long rtt = System.currentTimeMillis() - startTime;
                    colorFrameCount++;
                    totalColorBytes += contentLength > 0 ? contentLength : 0;
                    totalColorRttMs += rtt;
                    
                    // Print stats every 5 seconds
                    long now = System.currentTimeMillis();
                    if (now - lastStatsTime >= 5000) {
                        double avgRtt = colorFrameCount > 0 ? (double) totalColorRttMs / colorFrameCount : 0;
                        double fps = colorFrameCount * 1000.0 / (now - lastStatsTime + 1);
                        double kbps = totalColorBytes * 8.0 / (now - lastStatsTime) ;
                        System.out.printf("📷 Color: %d frames, %.1f fps, avg RTT: %.0fms, %.1f Kbps%n", 
                            colorFrameCount, fps, avgRtt, kbps);
                        lastStatsTime = now;
                        colorFrameCount = 0;
                        totalColorBytes = 0;
                        totalColorRttMs = 0;
                    }
                    
                    Image scaled = img.getScaledInstance(
                        Math.max(100, colorImageLabel.getWidth()), 
                        Math.max(100, colorImageLabel.getHeight()), 
                        Image.SCALE_FAST);
                    SwingUtilities.invokeLater(() -> {
                        colorImageLabel.setIcon(new ImageIcon(scaled));
                        colorImageLabel.setText(null);
                    });
                }
            }
            conn.disconnect();
        } catch (Exception e) {
            // Ignore transient errors
        }
    }
    
    private void refreshDepthImage() {
        if (!running.get()) return;
        try {
            BufferedImage img = fetchImage("/image/depth");
            if (img != null) {
                depthFrameCount++;
                if (depthFrameCount == 1 || depthFrameCount % 100 == 0) {
                    System.out.println("🌊 Depth frames: " + depthFrameCount);
                }
                Image scaled = img.getScaledInstance(
                    Math.max(100, depthImageLabel.getWidth()), 
                    Math.max(100, depthImageLabel.getHeight()), 
                    Image.SCALE_FAST);
                SwingUtilities.invokeLater(() -> {
                    depthImageLabel.setIcon(new ImageIcon(scaled));
                    depthImageLabel.setText(null);
                });
            }
        } catch (Exception e) {
            if (depthFrameCount == 0) {
                System.out.println("❌ Depth error: " + e.getMessage());
            }
        }
    }
    
    private BufferedImage fetchImage(String path) throws Exception {
        URL url = new URL(serverUrl + path);
        HttpURLConnection conn = (HttpURLConnection) url.openConnection();
        conn.setConnectTimeout(2000);
        conn.setReadTimeout(2000);
        conn.setRequestProperty("Connection", "close");
        
        int responseCode = conn.getResponseCode();
        if (responseCode != 200) {
            throw new Exception("HTTP " + responseCode);
        }
        
        try (InputStream is = conn.getInputStream()) {
            BufferedImage img = ImageIO.read(is);
            return img;
        } finally {
            conn.disconnect();
        }
    }
    
    private void streamIMU() {
        System.out.println("🔄 Starting IMU stream connection to " + serverUrl + "/imu/stream");
        while (running.get()) {
            try {
                URL url = new URL(serverUrl + "/imu/stream");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setConnectTimeout(5000);
                conn.setReadTimeout(0);  // No timeout for SSE
                conn.setRequestProperty("Accept", "text/event-stream");
                
                System.out.println("📡 IMU stream connected!");
                int lineCount = 0;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                    String line;
                    while (running.get() && (line = reader.readLine()) != null) {
                        if (line.startsWith("data: ")) {
                            parseIMUData(line.substring(6));
                            lineCount++;
                            if (lineCount == 1 || lineCount % 500 == 0) {
                                System.out.println("📊 IMU packets received: " + lineCount);
                            }
                        }
                    }
                }
                System.out.println("⚠️ IMU stream ended");
            } catch (Exception e) {
                System.out.println("❌ IMU stream error: " + e.getMessage());
                if (running.get()) {
                    SwingUtilities.invokeLater(() -> {
                        statusLabel.setText("IMU stream error: " + e.getMessage());
                        statusLabel.setForeground(Color.ORANGE);
                    });
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) {
                        break;
                    }
                }
            }
        }
    }
    
    private void parseIMUData(String json) {
        try {
            // Simple JSON parsing without dependencies
            // Format: {"timestamp_ms":123,"accel_x":1.2,"accel_y":3.4,...}
            json = json.trim();
            if (json.startsWith("{") && json.endsWith("}")) {
                json = json.substring(1, json.length() - 1);
                String[] pairs = json.split(",");
                for (String pair : pairs) {
                    String[] kv = pair.split(":");
                    if (kv.length == 2) {
                        String key = kv[0].trim().replace("\"", "");
                        double value = Double.parseDouble(kv[1].trim());
                        switch (key) {
                            case "accel_x" -> accelX = value;
                            case "accel_y" -> accelY = value;
                            case "accel_z" -> accelZ = value;
                            case "gyro_x" -> gyroX = value;
                            case "gyro_y" -> gyroY = value;
                            case "gyro_z" -> gyroZ = value;
                        }
                    }
                }
                
                // Add to graphs
                accelGraph.addPoint(accelX, accelY, accelZ);
                gyroGraph.addPoint(gyroX, gyroY, gyroZ);
                
                // Calculate rate
                imuCount++;
                long now = System.currentTimeMillis();
                if (now - lastImuTime >= 1000) {
                    imuHz = (int) imuCount;
                    imuCount = 0;
                    lastImuTime = now;
                }
            }
        } catch (Exception e) {
            // Ignore parse errors
        }
    }
    
    private void updateIMUDisplay() {
        if (!running.get()) return;
        
        // Calculate accel magnitude for gravity reference
        double accelMag = Math.sqrt(accelX*accelX + accelY*accelY + accelZ*accelZ);
        
        String html = String.format(
            "<html><div style='text-align:center; font-family:monospace;'>" +
            "<span style='color:#ff6b6b'>Ax:%+6.2f</span> " +
            "<span style='color:#4ecdc4'>Ay:%+6.2f</span> " +
            "<span style='color:#ffe66d'>Az:%+6.2f</span> " +
            "<span style='color:#888'>(|A|=%.1f)</span> m/s² | " +
            "<span style='color:#ff9f43'>Gx:%+5.2f</span> " +
            "<span style='color:#a29bfe'>Gy:%+5.2f</span> " +
            "<span style='color:#5fd1f9'>Gz:%+5.2f</span> rad/s | " +
            "<span style='color:#00ff80; font-weight:bold'>%d Hz</span>" +
            "</div></html>",
            accelX, accelY, accelZ, accelMag, gyroX, gyroY, gyroZ, imuHz
        );
        
        SwingUtilities.invokeLater(() -> imuDataLabel.setText(html));
    }
    
    private void shutdown() {
        running.set(false);
        scheduler.shutdownNow();
        imuExecutor.shutdownNow();
    }
    
    // ==================== IMU Graph Panel ====================
    
    static class IMUGraphPanel extends JPanel {
        private final String title;
        private final double minVal, maxVal;
        private final Color colorX, colorY, colorZ;
        private final ConcurrentLinkedDeque<double[]> history = new ConcurrentLinkedDeque<>();
        
        IMUGraphPanel(String title, double min, double max, Color x, Color y, Color z) {
            this.title = title;
            this.minVal = min;
            this.maxVal = max;
            this.colorX = x;
            this.colorY = y;
            this.colorZ = z;
            setPreferredSize(new Dimension(600, 120));
            setBackground(new Color(15, 15, 35));
            setBorder(BorderFactory.createLineBorder(new Color(60, 60, 80)));
        }
        
        void addPoint(double x, double y, double z) {
            history.addLast(new double[]{x, y, z});
            while (history.size() > GRAPH_HISTORY) {
                history.pollFirst();
            }
            repaint();
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            int w = getWidth();
            int h = getHeight();
            int padding = 40;
            int graphW = w - padding * 2;
            int graphH = h - padding;
            
            // Title
            g2.setColor(Color.WHITE);
            g2.setFont(new Font("SansSerif", Font.BOLD, 12));
            g2.drawString(title, padding, 15);
            
            // Legend
            g2.setFont(new Font("SansSerif", Font.PLAIN, 10));
            g2.setColor(colorX);
            g2.fillRect(w - 100, 5, 10, 10);
            g2.drawString("X", w - 85, 14);
            g2.setColor(colorY);
            g2.fillRect(w - 70, 5, 10, 10);
            g2.drawString("Y", w - 55, 14);
            g2.setColor(colorZ);
            g2.fillRect(w - 40, 5, 10, 10);
            g2.drawString("Z", w - 25, 14);
            
            // Grid
            g2.setColor(new Color(50, 50, 70));
            int midY = padding / 2 + graphH / 2;
            g2.drawLine(padding, midY, w - padding, midY);
            
            // Y axis labels
            g2.setColor(Color.GRAY);
            g2.setFont(new Font("Monospace", Font.PLAIN, 9));
            g2.drawString(String.format("%.0f", maxVal), 5, padding / 2 + 5);
            g2.drawString("0", 5, midY + 3);
            g2.drawString(String.format("%.0f", minVal), 5, h - 5);
            
            // Draw lines
            double[][] points = history.toArray(new double[0][]);
            if (points.length < 2) return;
            
            double range = maxVal - minVal;
            
            for (int axis = 0; axis < 3; axis++) {
                g2.setColor(axis == 0 ? colorX : axis == 1 ? colorY : colorZ);
                g2.setStroke(new BasicStroke(1.5f));
                
                int prevX = -1, prevY = -1;
                for (int i = 0; i < points.length; i++) {
                    int px = padding + (int) ((double) i / GRAPH_HISTORY * graphW);
                    double val = Math.max(minVal, Math.min(maxVal, points[i][axis]));
                    int py = padding / 2 + (int) ((maxVal - val) / range * graphH);
                    
                    if (prevX >= 0) {
                        g2.drawLine(prevX, prevY, px, py);
                    }
                    prevX = px;
                    prevY = py;
                }
            }
        }
    }
    
    // ==================== Main ====================
    
    public static void main(String[] args) {
        String serverIp = args.length > 0 ? args[0] : "10.0.0.99";
        
        System.out.println("╔════════════════════════════════════════╗");
        System.out.println("║     RealSense Viewer                   ║");
        System.out.println("╚════════════════════════════════════════╝");
        System.out.println("Server: " + serverIp + ":8585");
        
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception e) {
                // Use default
            }
            
            RealSenseViewer viewer = new RealSenseViewer(serverIp);
            viewer.start();
        });
    }
}

