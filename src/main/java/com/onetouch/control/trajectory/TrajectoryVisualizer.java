package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import com.onetouch.control.PurePursuit;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.ArrayList;
import java.util.List;

/**
 * Interactive trajectory visualization tool.
 * 
 * Run: ./gradlew run -PmainClass=com.onetouch.control.trajectory.TrajectoryVisualizer
 * 
 * Features:
 *   - Visualize coverage patterns (zigzag, spiral, grid)
 *   - View curves (Bezier, arcs, splines)
 *   - See path smoothing effects
 *   - Animate robot following path
 *   - Click to add custom waypoints
 */
public class TrajectoryVisualizer extends JFrame {
    
    private final Canvas canvas;
    private final ControlPanel controls;
    
    // Current visualization state
    private List<Pose2D> currentPath = new ArrayList<>();
    private List<Pose2D> originalPath = new ArrayList<>();
    private List<Pose2D> waypoints = new ArrayList<>();
    private WaypointPlanner.Trajectory trajectory;
    
    // Animation
    private Timer animationTimer;
    private double animationTime = 0;
    private boolean animating = false;
    private Pose2D robotPose = Pose2D.ZERO;
    
    // View settings
    private double scale = 30;  // pixels per meter
    private double offsetX = 400;
    private double offsetY = 300;
    
    public TrajectoryVisualizer() {
        super("OneTouch Trajectory Visualizer");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout());
        
        canvas = new Canvas();
        controls = new ControlPanel();
        
        add(canvas, BorderLayout.CENTER);
        add(controls, BorderLayout.EAST);
        
        setSize(1200, 700);
        setLocationRelativeTo(null);
        
        // Animation timer
        animationTimer = new Timer(50, e -> {
            if (animating && trajectory != null) {
                animationTime += 0.05;
                var point = trajectory.sample(animationTime);
                robotPose = point.pose();
                if (point.finished()) {
                    animationTime = 0;
                }
                canvas.repaint();
            }
        });
        
        // Initial pattern
        generateZigzag();
    }
    
    // ==================== PATTERN GENERATORS ====================
    
    private void generateZigzag() {
        var bounds = new CoveragePatterns.Rectangle(-5, -4, 10, 8);
        currentPath = CoveragePatterns.zigzag(bounds, 1.0);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateSpiral() {
        currentPath = CoveragePatterns.spiral(Pose2D.ZERO, 4.0, 0.5, true);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateGrid() {
        var bounds = new CoveragePatterns.Rectangle(-4, -4, 8, 8);
        currentPath = CoveragePatterns.grid(bounds, 1.5);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateConcentric() {
        var bounds = new CoveragePatterns.Rectangle(-4, -4, 8, 8);
        currentPath = CoveragePatterns.concentric(bounds, 0.8, true);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateDiagonalZigzag() {
        var bounds = new CoveragePatterns.Rectangle(-4, -4, 8, 8);
        currentPath = CoveragePatterns.zigzagDiagonal(bounds, 1.0, Math.PI/4);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateBezier() {
        currentPath = Curves.bezierCubic(
            Pose2D.of(-4, -3),
            Pose2D.of(-2, 4),
            Pose2D.of(2, -4),
            Pose2D.of(4, 3),
            50
        );
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateSpline() {
        waypoints = List.of(
            Pose2D.of(-4, 0),
            Pose2D.of(-2, 3),
            Pose2D.of(0, -2),
            Pose2D.of(2, 2),
            Pose2D.of(4, -1)
        );
        currentPath = Curves.catmullRom(waypoints, 15);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateArc() {
        currentPath = Curves.arc(Pose2D.ZERO, 3.0, 0, Math.PI * 1.5, 40);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateDubins() {
        currentPath = Curves.dubins(
            Pose2D.of(-4, -2, 0),
            Pose2D.of(4, 2, Math.PI),
            1.5,  // min radius
            60
        );
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateClothoid() {
        currentPath = Curves.clothoid(
            Pose2D.of(-4, 0, 0),
            10.0,  // length
            0,     // start curvature
            0.3,   // end curvature
            60
        );
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateSCurve() {
        currentPath = Curves.sCurve(
            Pose2D.of(-4, -3),
            Pose2D.of(4, 3),
            50
        );
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    private void generateCustomWaypoints() {
        if (waypoints.size() < 2) {
            waypoints = List.of(
                Pose2D.of(-3, -2),
                Pose2D.of(0, 2),
                Pose2D.of(3, -1)
            );
        }
        currentPath = new ArrayList<>(waypoints);
        originalPath = new ArrayList<>(currentPath);
        createTrajectory();
        canvas.repaint();
    }
    
    // ==================== SMOOTHING ====================
    
    private void applyCornerRounding(double radius) {
        currentPath = PathSmoothing.roundCorners(originalPath, radius);
        createTrajectory();
        canvas.repaint();
    }
    
    private void applyChaikin(int iterations) {
        currentPath = PathSmoothing.chaikinSmooth(originalPath, iterations);
        createTrajectory();
        canvas.repaint();
    }
    
    private void applyIterativeSmooth(double weight) {
        currentPath = PathSmoothing.smoothPath(originalPath, weight, 0.001);
        createTrajectory();
        canvas.repaint();
    }
    
    private void applyBezierSmooth() {
        currentPath = PathSmoothing.bezierSmooth(originalPath, 15);
        createTrajectory();
        canvas.repaint();
    }
    
    private void resetSmoothing() {
        currentPath = new ArrayList<>(originalPath);
        createTrajectory();
        canvas.repaint();
    }
    
    // ==================== TRAJECTORY ====================
    
    private void createTrajectory() {
        if (currentPath.size() < 2) return;
        
        var planner = new WaypointPlanner()
            .setMaxVelocity(controls.getMaxVelocity())
            .setMaxAcceleration(controls.getMaxAcceleration());
        
        trajectory = planner.plan(currentPath);
        animationTime = 0;
        robotPose = currentPath.get(0);
    }
    
    private void toggleAnimation() {
        animating = !animating;
        if (animating) {
            animationTime = 0;
            animationTimer.start();
        } else {
            animationTimer.stop();
        }
    }
    
    // ==================== CANVAS ====================
    
    private class Canvas extends JPanel {
        
        private Point dragStart;
        
        Canvas() {
            setBackground(new Color(30, 30, 35));
            
            addMouseListener(new MouseAdapter() {
                @Override
                public void mousePressed(MouseEvent e) {
                    if (SwingUtilities.isRightMouseButton(e)) {
                        dragStart = e.getPoint();
                    } else if (SwingUtilities.isLeftMouseButton(e) && controls.isAddWaypointMode()) {
                        // Add waypoint
                        double wx = (e.getX() - offsetX) / scale;
                        double wy = -(e.getY() - offsetY) / scale;
                        waypoints = new ArrayList<>(waypoints);
                        waypoints.add(Pose2D.of(wx, wy));
                        generateCustomWaypoints();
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
                scale = Math.max(5, Math.min(200, scale));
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
            drawRobot(g2);
            drawInfo(g2);
        }
        
        private void drawGrid(Graphics2D g2) {
            g2.setColor(new Color(50, 50, 55));
            g2.setStroke(new BasicStroke(1));
            
            // Grid lines every meter
            int gridSize = (int) scale;
            if (gridSize < 10) gridSize = (int) (scale * 5);
            
            for (int x = (int) offsetX % gridSize; x < getWidth(); x += gridSize) {
                g2.drawLine(x, 0, x, getHeight());
            }
            for (int y = (int) offsetY % gridSize; y < getHeight(); y += gridSize) {
                g2.drawLine(0, y, getWidth(), y);
            }
            
            // Origin axes
            g2.setColor(new Color(100, 100, 110));
            g2.setStroke(new BasicStroke(2));
            g2.drawLine(0, (int) offsetY, getWidth(), (int) offsetY);  // X axis
            g2.drawLine((int) offsetX, 0, (int) offsetX, getHeight()); // Y axis
            
            // Axis labels
            g2.setColor(new Color(150, 150, 160));
            g2.setFont(new Font("Consolas", Font.PLAIN, 11));
            g2.drawString("X", getWidth() - 20, (int) offsetY - 5);
            g2.drawString("Y", (int) offsetX + 5, 20);
        }
        
        private void drawPath(Graphics2D g2) {
            if (currentPath.isEmpty()) return;
            
            // Draw path line
            g2.setStroke(new BasicStroke(2.5f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            
            for (int i = 0; i < currentPath.size() - 1; i++) {
                Pose2D p1 = currentPath.get(i);
                Pose2D p2 = currentPath.get(i + 1);
                
                // Color by velocity if trajectory exists
                if (trajectory != null) {
                    double[] vels = trajectory.getVelocities();
                    if (i < vels.length) {
                        float hue = (float) (0.3 - 0.3 * vels[i] / controls.getMaxVelocity());
                        g2.setColor(Color.getHSBColor(Math.max(0, hue), 0.8f, 0.9f));
                    }
                } else {
                    g2.setColor(new Color(0, 200, 255));
                }
                
                int x1 = worldToScreenX(p1.x());
                int y1 = worldToScreenY(p1.y());
                int x2 = worldToScreenX(p2.x());
                int y2 = worldToScreenY(p2.y());
                
                g2.drawLine(x1, y1, x2, y2);
            }
            
            // Draw direction arrows
            g2.setColor(new Color(255, 200, 0, 150));
            int step = Math.max(1, currentPath.size() / 20);
            for (int i = 0; i < currentPath.size(); i += step) {
                Pose2D p = currentPath.get(i);
                drawArrow(g2, p, 0.3);
            }
        }
        
        private void drawWaypoints(Graphics2D g2) {
            if (waypoints.isEmpty()) return;
            
            g2.setColor(new Color(255, 100, 100));
            for (int i = 0; i < waypoints.size(); i++) {
                Pose2D p = waypoints.get(i);
                int x = worldToScreenX(p.x());
                int y = worldToScreenY(p.y());
                
                g2.fillOval(x - 6, y - 6, 12, 12);
                g2.setColor(Color.WHITE);
                g2.setFont(new Font("Consolas", Font.BOLD, 10));
                g2.drawString(String.valueOf(i + 1), x - 3, y + 4);
                g2.setColor(new Color(255, 100, 100));
            }
        }
        
        private void drawRobot(Graphics2D g2) {
            if (robotPose == null) return;
            
            int x = worldToScreenX(robotPose.x());
            int y = worldToScreenY(robotPose.y());
            int size = (int) (scale * 0.4);
            
            // Robot body
            g2.setColor(new Color(50, 200, 50));
            AffineTransform old = g2.getTransform();
            g2.translate(x, y);
            g2.rotate(-robotPose.theta());
            
            // Triangle shape
            int[] xPoints = {size, -size/2, -size/2};
            int[] yPoints = {0, -size/2, size/2};
            g2.fillPolygon(xPoints, yPoints, 3);
            
            g2.setColor(Color.WHITE);
            g2.setStroke(new BasicStroke(2));
            g2.drawPolygon(xPoints, yPoints, 3);
            
            g2.setTransform(old);
        }
        
        private void drawArrow(Graphics2D g2, Pose2D p, double length) {
            int x = worldToScreenX(p.x());
            int y = worldToScreenY(p.y());
            int len = (int) (length * scale);
            
            int x2 = x + (int) (len * Math.cos(-p.theta()));
            int y2 = y + (int) (len * Math.sin(-p.theta()));
            
            g2.drawLine(x, y, x2, y2);
        }
        
        private void drawInfo(Graphics2D g2) {
            g2.setColor(new Color(200, 200, 210));
            g2.setFont(new Font("Consolas", Font.PLAIN, 12));
            
            int y = 20;
            g2.drawString("Path points: " + currentPath.size(), 10, y); y += 15;
            
            if (trajectory != null) {
                g2.drawString(String.format("Total length: %.1f m", trajectory.getTotalLength()), 10, y); y += 15;
                g2.drawString(String.format("Total time: %.1f s", trajectory.getTotalTime()), 10, y); y += 15;
            }
            
            if (animating) {
                g2.setColor(new Color(100, 255, 100));
                g2.drawString(String.format("Time: %.1f s", animationTime), 10, y); y += 15;
                
                if (trajectory != null) {
                    var point = trajectory.sample(animationTime);
                    g2.drawString(String.format("Velocity: %.2f m/s", point.velocity()), 10, y);
                }
            }
            
            // Controls hint
            g2.setColor(new Color(120, 120, 130));
            g2.drawString("Right-drag: Pan | Scroll: Zoom | Left-click: Add waypoint (in waypoint mode)", 10, getHeight() - 10);
        }
        
        private int worldToScreenX(double x) {
            return (int) (offsetX + x * scale);
        }
        
        private int worldToScreenY(double y) {
            return (int) (offsetY - y * scale);  // Flip Y
        }
    }
    
    // ==================== CONTROL PANEL ====================
    
    private class ControlPanel extends JPanel {
        
        private final JSlider velocitySlider;
        private final JSlider accelSlider;
        private final JSlider smoothSlider;
        private final JCheckBox waypointMode;
        
        ControlPanel() {
            setPreferredSize(new Dimension(220, 0));
            setBackground(new Color(45, 45, 50));
            setLayout(new BoxLayout(this, BoxLayout.Y_AXIS));
            setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            // Title
            addLabel("─── PATTERNS ───", true);
            
            addButton("Zigzag (Mow)", TrajectoryVisualizer.this::generateZigzag);
            addButton("Diagonal Zigzag", TrajectoryVisualizer.this::generateDiagonalZigzag);
            addButton("Spiral", TrajectoryVisualizer.this::generateSpiral);
            addButton("Grid", TrajectoryVisualizer.this::generateGrid);
            addButton("Concentric", TrajectoryVisualizer.this::generateConcentric);
            
            addSpacer();
            addLabel("─── CURVES ───", true);
            
            addButton("Bezier Cubic", TrajectoryVisualizer.this::generateBezier);
            addButton("Catmull-Rom Spline", TrajectoryVisualizer.this::generateSpline);
            addButton("Arc", TrajectoryVisualizer.this::generateArc);
            addButton("Dubins Path", TrajectoryVisualizer.this::generateDubins);
            addButton("Clothoid", TrajectoryVisualizer.this::generateClothoid);
            addButton("S-Curve", TrajectoryVisualizer.this::generateSCurve);
            
            addSpacer();
            addLabel("─── SMOOTHING ───", true);
            
            smoothSlider = addSlider("Amount", 0, 100, 50);
            
            addButton("Round Corners", () -> applyCornerRounding(smoothSlider.getValue() / 50.0));
            addButton("Chaikin (×2)", () -> applyChaikin(2));
            addButton("Chaikin (×4)", () -> applyChaikin(4));
            addButton("Iterative", () -> applyIterativeSmooth(smoothSlider.getValue() / 100.0));
            addButton("Bezier Smooth", TrajectoryVisualizer.this::applyBezierSmooth);
            addButton("Reset", TrajectoryVisualizer.this::resetSmoothing);
            
            addSpacer();
            addLabel("─── VELOCITY ───", true);
            
            velocitySlider = addSlider("Max Vel (m/s)", 1, 50, 20);
            velocitySlider.addChangeListener(e -> createTrajectory());
            
            accelSlider = addSlider("Max Accel", 1, 30, 10);
            accelSlider.addChangeListener(e -> createTrajectory());
            
            addSpacer();
            addLabel("─── ANIMATION ───", true);
            
            addButton("▶ Play / Pause", TrajectoryVisualizer.this::toggleAnimation);
            
            addSpacer();
            addLabel("─── CUSTOM ───", true);
            
            waypointMode = new JCheckBox("Add Waypoints Mode");
            waypointMode.setForeground(Color.WHITE);
            waypointMode.setBackground(new Color(45, 45, 50));
            add(waypointMode);
            
            addButton("Clear Waypoints", () -> {
                waypoints = new ArrayList<>();
                generateCustomWaypoints();
            });
        }
        
        private void addLabel(String text, boolean header) {
            JLabel label = new JLabel(text);
            label.setForeground(header ? new Color(150, 200, 255) : Color.LIGHT_GRAY);
            label.setFont(new Font("Consolas", header ? Font.BOLD : Font.PLAIN, 12));
            label.setAlignmentX(Component.LEFT_ALIGNMENT);
            add(label);
            add(Box.createVerticalStrut(5));
        }
        
        private void addButton(String text, Runnable action) {
            JButton btn = new JButton(text);
            btn.setAlignmentX(Component.LEFT_ALIGNMENT);
            btn.setMaximumSize(new Dimension(200, 28));
            btn.setFont(new Font("Segoe UI", Font.PLAIN, 11));
            btn.addActionListener(e -> action.run());
            add(btn);
            add(Box.createVerticalStrut(3));
        }
        
        private JSlider addSlider(String label, int min, int max, int value) {
            addLabel(label, false);
            JSlider slider = new JSlider(min, max, value);
            slider.setBackground(new Color(45, 45, 50));
            slider.setAlignmentX(Component.LEFT_ALIGNMENT);
            slider.setMaximumSize(new Dimension(200, 30));
            add(slider);
            add(Box.createVerticalStrut(5));
            return slider;
        }
        
        private void addSpacer() {
            add(Box.createVerticalStrut(15));
        }
        
        double getMaxVelocity() {
            return velocitySlider.getValue() / 10.0;
        }
        
        double getMaxAcceleration() {
            return accelSlider.getValue() / 10.0;
        }
        
        boolean isAddWaypointMode() {
            return waypointMode.isSelected();
        }
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            
            new TrajectoryVisualizer().setVisible(true);
        });
    }
}



