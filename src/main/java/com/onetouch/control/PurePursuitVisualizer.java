package com.onetouch.control;

import com.onetouch.control.trajectory.*;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.*;
import java.util.List;

/**
 * Interactive Pure Pursuit path following visualizer.
 * 
 * Run: ./gradlew run -PmainClass=com.onetouch.control.PurePursuitVisualizer
 * 
 * Features:
 *   - Click to create waypoints
 *   - Watch robot follow path with pure pursuit
 *   - Adjust lookahead distance
 *   - See curvature and velocity
 */
public class PurePursuitVisualizer extends JFrame {
    
    private final Canvas canvas;
    private final JSlider lookaheadSlider, velocitySlider;
    private final JLabel statsLabel;
    
    private List<Pose2D> waypoints = new ArrayList<>();
    private List<Pose2D> path = new ArrayList<>();
    private PurePursuit pursuit;
    private DifferentialDrive drive;
    
    // Robot state
    private Pose2D robotPose = Pose2D.of(-4, -3, 0);
    private double robotVelocity = 0;
    private List<Pose2D> robotTrail = new ArrayList<>();
    
    // Animation
    private Timer animationTimer;
    private boolean running = false;
    
    public PurePursuitVisualizer() {
        super("Pure Pursuit Path Following");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout());
        
        canvas = new Canvas();
        add(canvas, BorderLayout.CENTER);
        
        // Controls
        JPanel controls = new JPanel();
        controls.setBackground(new Color(45, 45, 50));
        controls.setLayout(new BoxLayout(controls, BoxLayout.Y_AXIS));
        controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
        controls.setPreferredSize(new Dimension(200, 0));
        
        addLabel(controls, "─── PATH ───");
        addButton(controls, "Clear Waypoints", () -> {
            waypoints.clear();
            path.clear();
            pursuit = null;
            robotTrail.clear();
            canvas.repaint();
        });
        
        addButton(controls, "Generate Zigzag", () -> {
            var bounds = new CoveragePatterns.Rectangle(-4, -3, 8, 6);
            waypoints = CoveragePatterns.zigzag(bounds, 1.5);
            waypoints = PathSmoothing.chaikinSmooth(waypoints, 2);
            createPath();
        });
        
        addButton(controls, "Generate Spiral", () -> {
            waypoints = CoveragePatterns.spiral(Pose2D.ZERO, 3.5, 0.8, true);
            createPath();
        });
        
        addButton(controls, "Generate Figure-8", () -> {
            waypoints = new ArrayList<>();
            for (double t = 0; t <= 2 * Math.PI; t += 0.2) {
                double x = 3 * Math.sin(t);
                double y = 2 * Math.sin(2 * t);
                waypoints.add(Pose2D.of(x, y));
            }
            waypoints = PathSmoothing.chaikinSmooth(waypoints, 2);
            createPath();
        });
        
        addSpacer(controls);
        addLabel(controls, "─── PURE PURSUIT ───");
        
        controls.add(createLabel("Lookahead (m):"));
        lookaheadSlider = new JSlider(10, 100, 50);
        lookaheadSlider.setBackground(new Color(45, 45, 50));
        lookaheadSlider.addChangeListener(e -> {
            if (pursuit != null) {
                pursuit.setLookahead(lookaheadSlider.getValue() / 50.0);
            }
        });
        controls.add(lookaheadSlider);
        
        controls.add(createLabel("Max Velocity (m/s):"));
        velocitySlider = new JSlider(10, 100, 50);
        velocitySlider.setBackground(new Color(45, 45, 50));
        velocitySlider.addChangeListener(e -> {
            if (pursuit != null) {
                pursuit.setMaxVelocity(velocitySlider.getValue() / 50.0);
            }
        });
        controls.add(velocitySlider);
        
        addSpacer(controls);
        addLabel(controls, "─── SIMULATION ───");
        
        addButton(controls, "▶ Start / Stop", () -> {
            running = !running;
            if (running && pursuit != null) {
                animationTimer.start();
            } else {
                animationTimer.stop();
            }
        });
        
        addButton(controls, "Reset Robot", () -> {
            if (!path.isEmpty()) {
                robotPose = path.get(0);
            } else {
                robotPose = Pose2D.of(-4, -3, 0);
            }
            robotTrail.clear();
            if (pursuit != null) pursuit.reset();
            running = false;
            animationTimer.stop();
            canvas.repaint();
        });
        
        addSpacer(controls);
        statsLabel = new JLabel("<html>Click on canvas to<br>add waypoints</html>");
        statsLabel.setForeground(Color.LIGHT_GRAY);
        controls.add(statsLabel);
        
        addSpacer(controls);
        addLabel(controls, "─── CONTROLS ───");
        JLabel helpLabel = new JLabel("<html>" +
            "Left-click: Add waypoint<br>" +
            "Right-drag: Pan view<br>" +
            "Scroll: Zoom<br>" +
            "</html>");
        helpLabel.setForeground(new Color(150, 150, 160));
        helpLabel.setFont(new Font("Consolas", Font.PLAIN, 11));
        controls.add(helpLabel);
        
        add(controls, BorderLayout.EAST);
        
        // Initialize drive model
        drive = new DifferentialDrive(0.4, 0.08);
        
        // Animation timer
        animationTimer = new Timer(30, e -> simulate());
        
        setSize(1000, 700);
        setLocationRelativeTo(null);
    }
    
    private void createPath() {
        if (waypoints.size() < 2) return;
        
        path = PathSmoothing.assignHeadings(waypoints);
        path = Curves.resample(path, 0.1);
        
        pursuit = new PurePursuit(path)
            .setLookahead(lookaheadSlider.getValue() / 50.0)
            .setMaxVelocity(velocitySlider.getValue() / 50.0)
            .setGoalTolerance(0.2);
        
        robotPose = path.get(0);
        robotTrail.clear();
        
        canvas.repaint();
    }
    
    private void simulate() {
        if (pursuit == null || pursuit.isFinished()) {
            running = false;
            animationTimer.stop();
            return;
        }
        
        // Get velocity command from pure pursuit
        var cmd = pursuit.calculate(robotPose);
        robotVelocity = cmd.linear();
        
        // Convert to wheel speeds
        var wheels = drive.robotToWheel(cmd.linear(), cmd.angular());
        
        // Simulate robot motion
        double dt = 0.03;
        double leftDist = wheels.left() * drive.getWheelCircumference() * dt;
        double rightDist = wheels.right() * drive.getWheelCircumference() * dt;
        
        // Update pose using differential drive kinematics
        double linear = (leftDist + rightDist) / 2;
        double angular = (rightDist - leftDist) / drive.getTrackWidth();
        
        double newTheta = robotPose.theta() + angular;
        double dx = linear * Math.cos(robotPose.theta() + angular / 2);
        double dy = linear * Math.sin(robotPose.theta() + angular / 2);
        
        robotPose = Pose2D.of(
            robotPose.x() + dx,
            robotPose.y() + dy,
            Pose2D.normalizeAngle(newTheta)
        );
        
        // Record trail
        robotTrail.add(robotPose);
        if (robotTrail.size() > 1000) robotTrail.remove(0);
        
        // Update stats
        Pose2D lookahead = pursuit.getLookaheadPoint();
        double curvature = pursuit.getCurvature();
        statsLabel.setText(String.format("<html>" +
            "Progress: %.0f%%<br>" +
            "Velocity: %.2f m/s<br>" +
            "Curvature: %.2f<br>" +
            "Lookahead: %.2f m<br>" +
            "</html>",
            pursuit.getProgress() * 100,
            robotVelocity,
            curvature,
            lookaheadSlider.getValue() / 50.0
        ));
        
        canvas.repaint();
    }
    
    private void addLabel(JPanel panel, String text) {
        JLabel label = new JLabel(text);
        label.setForeground(new Color(150, 200, 255));
        label.setFont(new Font("Consolas", Font.BOLD, 12));
        label.setAlignmentX(Component.LEFT_ALIGNMENT);
        panel.add(label);
        panel.add(Box.createVerticalStrut(5));
    }
    
    private void addButton(JPanel panel, String text, Runnable action) {
        JButton btn = new JButton(text);
        btn.setAlignmentX(Component.LEFT_ALIGNMENT);
        btn.setMaximumSize(new Dimension(180, 28));
        btn.addActionListener(e -> action.run());
        panel.add(btn);
        panel.add(Box.createVerticalStrut(3));
    }
    
    private void addSpacer(JPanel panel) {
        panel.add(Box.createVerticalStrut(15));
    }
    
    private JLabel createLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(Color.WHITE);
        return label;
    }
    
    // ==================== CANVAS ====================
    
    private class Canvas extends JPanel {
        
        private double scale = 50;
        private double offsetX, offsetY;
        private Point dragStart;
        
        Canvas() {
            setBackground(new Color(30, 30, 35));
            
            addComponentListener(new ComponentAdapter() {
                @Override
                public void componentResized(ComponentEvent e) {
                    offsetX = getWidth() / 2.0;
                    offsetY = getHeight() / 2.0;
                }
            });
            
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e)) {
                        dragStart = e.getPoint();
                    } else if (SwingUtilities.isLeftMouseButton(e)) {
                        // Add waypoint
                        double wx = (e.getX() - offsetX) / scale;
                        double wy = -(e.getY() - offsetY) / scale;
                        waypoints.add(Pose2D.of(wx, wy));
                        createPath();
                    }
                }
                
                @Override
                public void mouseReleased(MouseEvent e) {
                    dragStart = null;
                }
            });
            
            addMouseMotionListener(new MouseMotionAdapter() {
                @Override
                public void mouseDragged(MouseEvent e) {
                    if (dragStart != null) {
                        offsetX += e.getX() - dragStart.x;
                        offsetY += e.getY() - dragStart.y;
                        dragStart = e.getPoint();
                        repaint();
                    }
                }
            });
            
            addMouseWheelListener(e -> {
                double factor = e.getWheelRotation() < 0 ? 1.1 : 0.9;
                scale *= factor;
                scale = Math.max(10, Math.min(200, scale));
                repaint();
            });
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            drawGrid(g2);
            drawPath(g2);
            drawWaypoints(g2);
            drawRobotTrail(g2);
            drawLookahead(g2);
            drawRobot(g2);
            drawInfo(g2);
        }
        
        private void drawGrid(Graphics2D g2) {
            g2.setColor(new Color(50, 50, 55));
            g2.setStroke(new BasicStroke(1));
            
            int gridSize = (int) scale;
            for (int x = (int) offsetX % gridSize; x < getWidth(); x += gridSize) {
                g2.drawLine(x, 0, x, getHeight());
            }
            for (int y = (int) offsetY % gridSize; y < getHeight(); y += gridSize) {
                g2.drawLine(0, y, getWidth(), y);
            }
            
            g2.setColor(new Color(80, 80, 90));
            g2.setStroke(new BasicStroke(2));
            g2.drawLine(0, (int) offsetY, getWidth(), (int) offsetY);
            g2.drawLine((int) offsetX, 0, (int) offsetX, getHeight());
        }
        
        private void drawPath(Graphics2D g2) {
            if (path.isEmpty()) return;
            
            g2.setColor(new Color(80, 80, 100));
            g2.setStroke(new BasicStroke(8, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            
            for (int i = 0; i < path.size() - 1; i++) {
                g2.drawLine(
                    worldToScreenX(path.get(i).x()),
                    worldToScreenY(path.get(i).y()),
                    worldToScreenX(path.get(i + 1).x()),
                    worldToScreenY(path.get(i + 1).y())
                );
            }
            
            // Highlight remaining path
            if (pursuit != null) {
                g2.setColor(new Color(100, 200, 255));
                g2.setStroke(new BasicStroke(3));
                int startIdx = pursuit.getCurrentSegment();
                for (int i = startIdx; i < path.size() - 1; i++) {
                    g2.drawLine(
                        worldToScreenX(path.get(i).x()),
                        worldToScreenY(path.get(i).y()),
                        worldToScreenX(path.get(i + 1).x()),
                        worldToScreenY(path.get(i + 1).y())
                    );
                }
            }
        }
        
        private void drawWaypoints(Graphics2D g2) {
            g2.setColor(new Color(255, 150, 50));
            for (int i = 0; i < waypoints.size(); i++) {
                Pose2D p = waypoints.get(i);
                int x = worldToScreenX(p.x());
                int y = worldToScreenY(p.y());
                g2.fillOval(x - 5, y - 5, 10, 10);
            }
        }
        
        private void drawRobotTrail(Graphics2D g2) {
            if (robotTrail.isEmpty()) return;
            
            g2.setStroke(new BasicStroke(2));
            for (int i = 1; i < robotTrail.size(); i++) {
                float alpha = (float) i / robotTrail.size();
                g2.setColor(new Color(50, 255, 50, (int)(alpha * 200)));
                g2.drawLine(
                    worldToScreenX(robotTrail.get(i - 1).x()),
                    worldToScreenY(robotTrail.get(i - 1).y()),
                    worldToScreenX(robotTrail.get(i).x()),
                    worldToScreenY(robotTrail.get(i).y())
                );
            }
        }
        
        private void drawLookahead(Graphics2D g2) {
            if (pursuit == null) return;
            
            Pose2D lookahead = pursuit.getLookaheadPoint();
            if (lookahead == null) return;
            
            int rx = worldToScreenX(robotPose.x());
            int ry = worldToScreenY(robotPose.y());
            int lx = worldToScreenX(lookahead.x());
            int ly = worldToScreenY(lookahead.y());
            
            // Lookahead circle
            int radius = (int)(lookaheadSlider.getValue() / 50.0 * scale);
            g2.setColor(new Color(255, 255, 100, 50));
            g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL, 0, new float[]{5}, 0));
            g2.drawOval(rx - radius, ry - radius, radius * 2, radius * 2);
            
            // Line to lookahead point
            g2.setColor(new Color(255, 255, 100));
            g2.setStroke(new BasicStroke(2));
            g2.drawLine(rx, ry, lx, ly);
            
            // Lookahead point
            g2.setColor(new Color(255, 255, 0));
            g2.fillOval(lx - 6, ly - 6, 12, 12);
        }
        
        private void drawRobot(Graphics2D g2) {
            int x = worldToScreenX(robotPose.x());
            int y = worldToScreenY(robotPose.y());
            int size = (int)(scale * 0.5);
            
            AffineTransform old = g2.getTransform();
            g2.translate(x, y);
            g2.rotate(-robotPose.theta());
            
            // Body
            g2.setColor(new Color(50, 200, 50));
            int[] xPts = {size, -size/2, -size/2};
            int[] yPts = {0, -size/2, size/2};
            g2.fillPolygon(xPts, yPts, 3);
            
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(2));
            g2.drawPolygon(xPts, yPts, 3);
            
            // Direction indicator
            g2.setColor(new Color(255, 255, 255, 150));
            g2.drawLine(0, 0, size + 10, 0);
            
            g2.setTransform(old);
        }
        
        private void drawInfo(Graphics2D g2) {
            g2.setColor(new Color(200, 200, 210));
            g2.setFont(new Font("Consolas", Font.PLAIN, 12));
            
            String status = running ? "🟢 RUNNING" : "⏸ PAUSED";
            if (pursuit != null && pursuit.isFinished()) status = "✅ FINISHED";
            
            g2.drawString(status, 10, 20);
            g2.drawString(String.format("Robot: (%.2f, %.2f) %.1f°", 
                robotPose.x(), robotPose.y(), Math.toDegrees(robotPose.theta())), 10, 35);
        }
        
        private int worldToScreenX(double x) {
            return (int)(offsetX + x * scale);
        }
        
        private int worldToScreenY(double y) {
            return (int)(offsetY - y * scale);
        }
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            
            new PurePursuitVisualizer().setVisible(true);
        });
    }
}

