package com.onetouch.control;

import javax.swing.*;
import javax.swing.Timer;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.util.*;
import java.util.List;

/**
 * Interactive control systems visualizer.
 * 
 * Run: ./gradlew run -PmainClass=com.onetouch.control.ControlVisualizer
 * 
 * Visualizes:
 *   - PID Controller response
 *   - Kalman Filter noise reduction
 *   - Signal Filters (LowPass, HighPass, Median, etc.)
 *   - Motion Profiles (Trapezoidal, S-curve)
 *   - Differential Drive kinematics & odometry
 */
public class ControlVisualizer extends JFrame {
    
    private final JTabbedPane tabs;
    
    public ControlVisualizer() {
        super("OneTouch Control Visualizer");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        
        tabs = new JTabbedPane();
        tabs.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        
        tabs.addTab("PID Controller", new PIDPanel());
        tabs.addTab("Kalman Filter", new KalmanPanel());
        tabs.addTab("Signal Filters", new FilterPanel());
        tabs.addTab("Motion Profiles", new MotionProfilePanel());
        tabs.addTab("Differential Drive", new DrivePanel());
        
        add(tabs);
        
        setSize(1100, 700);
        setLocationRelativeTo(null);
    }
    
    // ==================== PID PANEL ====================
    
    private static class PIDPanel extends JPanel {
        
        private final PlotCanvas plot;
        private final JSlider kpSlider, kiSlider, kdSlider;
        private final JSlider setpointSlider;
        private final JComboBox<String> systemType;
        
        private final List<Double> setpointHistory = new ArrayList<>();
        private final List<Double> outputHistory = new ArrayList<>();
        private final List<Double> errorHistory = new ArrayList<>();
        
        private Timer simulationTimer;
        private PIDController pid;
        private double position = 0;
        private double velocity = 0;
        private double setpoint = 50;
        
        PIDPanel() {
            setLayout(new BorderLayout());
            setBackground(new Color(35, 35, 40));
            
            plot = new PlotCanvas("Time (s)", "Value", 400);
            add(plot, BorderLayout.CENTER);
            
            JPanel controls = new JPanel();
            controls.setBackground(new Color(45, 45, 50));
            controls.setLayout(new GridLayout(0, 2, 10, 5));
            controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            controls.add(createLabel("System:"));
            systemType = new JComboBox<>(new String[]{"Position (2nd order)", "Velocity (1st order)", "Temperature"});
            controls.add(systemType);
            
            controls.add(createLabel("Setpoint:"));
            setpointSlider = createSlider(0, 100, 50);
            controls.add(setpointSlider);
            
            controls.add(createLabel("Kp (Proportional):"));
            kpSlider = createSlider(0, 200, 50);
            controls.add(kpSlider);
            
            controls.add(createLabel("Ki (Integral):"));
            kiSlider = createSlider(0, 100, 10);
            controls.add(kiSlider);
            
            controls.add(createLabel("Kd (Derivative):"));
            kdSlider = createSlider(0, 100, 20);
            controls.add(kdSlider);
            
            JButton resetBtn = new JButton("Reset Simulation");
            resetBtn.addActionListener(e -> resetSimulation());
            controls.add(resetBtn);
            
            JButton disturbBtn = new JButton("Add Disturbance");
            disturbBtn.addActionListener(e -> position += 20);
            controls.add(disturbBtn);
            
            add(controls, BorderLayout.EAST);
            
            resetSimulation();
            
            simulationTimer = new Timer(20, e -> simulate());
            simulationTimer.start();
        }
        
        private void resetSimulation() {
            position = 0;
            velocity = 0;
            setpointHistory.clear();
            outputHistory.clear();
            errorHistory.clear();
            
            pid = new PIDController(
                kpSlider.getValue() / 100.0,
                kiSlider.getValue() / 1000.0,
                kdSlider.getValue() / 100.0
            ).setOutputLimits(-100, 100);
        }
        
        private void simulate() {
            setpoint = setpointSlider.getValue();
            
            pid.setP(kpSlider.getValue() / 100.0);
            pid.setI(kiSlider.getValue() / 1000.0);
            pid.setD(kdSlider.getValue() / 100.0);
            
            double output = pid.calculate(setpoint, position, 0.02);
            
            // Simulate system
            String system = (String) systemType.getSelectedItem();
            if (system.contains("Position")) {
                // 2nd order: acceleration = force/mass
                double accel = output * 0.1 - velocity * 0.5;  // With damping
                velocity += accel * 0.02;
                position += velocity * 0.02;
            } else if (system.contains("Velocity")) {
                // 1st order: direct velocity response
                velocity += (output - velocity) * 0.1;
                position = velocity;
            } else {
                // Temperature-like: slow thermal response
                position += (output - position) * 0.02;
            }
            
            // Record history
            setpointHistory.add(setpoint);
            outputHistory.add(position);
            errorHistory.add(setpoint - position);
            
            // Keep last N samples
            int maxSamples = 400;
            if (setpointHistory.size() > maxSamples) {
                setpointHistory.remove(0);
                outputHistory.remove(0);
                errorHistory.remove(0);
            }
            
            // Update plot
            plot.clear();
            plot.addSeries("Setpoint", setpointHistory, new Color(100, 200, 100));
            plot.addSeries("Output", outputHistory, new Color(100, 150, 255));
            plot.addSeries("Error", errorHistory, new Color(255, 100, 100));
            plot.repaint();
        }
    }
    
    // ==================== KALMAN PANEL ====================
    
    private static class KalmanPanel extends JPanel {
        
        private final PlotCanvas plot;
        private final JSlider processNoiseSlider, measurementNoiseSlider;
        private final JSlider signalNoiseSlider;
        private final JComboBox<String> signalType;
        
        private final List<Double> trueSignal = new ArrayList<>();
        private final List<Double> noisySignal = new ArrayList<>();
        private final List<Double> filteredSignal = new ArrayList<>();
        
        private Timer simulationTimer;
        private KalmanFilter kalman;
        private double time = 0;
        
        KalmanPanel() {
            setLayout(new BorderLayout());
            setBackground(new Color(35, 35, 40));
            
            plot = new PlotCanvas("Time", "Value", 400);
            add(plot, BorderLayout.CENTER);
            
            JPanel controls = new JPanel();
            controls.setBackground(new Color(45, 45, 50));
            controls.setLayout(new GridLayout(0, 2, 10, 5));
            controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            controls.add(createLabel("Signal Type:"));
            signalType = new JComboBox<>(new String[]{"Sine Wave", "Step", "Ramp", "Random Walk"});
            controls.add(signalType);
            
            controls.add(createLabel("Signal Noise:"));
            signalNoiseSlider = createSlider(0, 100, 30);
            controls.add(signalNoiseSlider);
            
            controls.add(createLabel("Process Noise (Q):"));
            processNoiseSlider = createSlider(1, 100, 10);
            controls.add(processNoiseSlider);
            
            controls.add(createLabel("Measurement Noise (R):"));
            measurementNoiseSlider = createSlider(1, 200, 50);
            controls.add(measurementNoiseSlider);
            
            JButton resetBtn = new JButton("Reset");
            resetBtn.addActionListener(e -> resetSimulation());
            controls.add(resetBtn);
            
            add(controls, BorderLayout.EAST);
            
            resetSimulation();
            
            simulationTimer = new Timer(30, e -> simulate());
            simulationTimer.start();
        }
        
        private void resetSimulation() {
            time = 0;
            trueSignal.clear();
            noisySignal.clear();
            filteredSignal.clear();
            
            kalman = new KalmanFilter(
                processNoiseSlider.getValue() / 1000.0,
                measurementNoiseSlider.getValue() / 100.0
            );
        }
        
        private void simulate() {
            time += 0.03;
            
            kalman.setProcessNoise(processNoiseSlider.getValue() / 1000.0);
            kalman.setMeasurementNoise(measurementNoiseSlider.getValue() / 100.0);
            
            // Generate true signal
            double trueValue;
            String type = (String) signalType.getSelectedItem();
            if (type.equals("Sine Wave")) {
                trueValue = 50 + 30 * Math.sin(time);
            } else if (type.equals("Step")) {
                trueValue = (Math.sin(time * 0.5) > 0) ? 70 : 30;
            } else if (type.equals("Ramp")) {
                trueValue = 20 + (time % 5) * 12;
            } else {
                trueValue = trueSignal.isEmpty() ? 50 : 
                    trueSignal.get(trueSignal.size() - 1) + (Math.random() - 0.5) * 5;
                trueValue = Math.max(10, Math.min(90, trueValue));
            }
            
            // Add noise
            double noise = (Math.random() - 0.5) * signalNoiseSlider.getValue();
            double noisy = trueValue + noise;
            
            // Filter
            double filtered = kalman.update(noisy);
            
            trueSignal.add(trueValue);
            noisySignal.add(noisy);
            filteredSignal.add(filtered);
            
            int maxSamples = 300;
            if (trueSignal.size() > maxSamples) {
                trueSignal.remove(0);
                noisySignal.remove(0);
                filteredSignal.remove(0);
            }
            
            plot.clear();
            plot.addSeries("True Signal", trueSignal, new Color(100, 200, 100));
            plot.addSeries("Noisy", noisySignal, new Color(255, 100, 100, 150));
            plot.addSeries("Kalman Filtered", filteredSignal, new Color(100, 150, 255));
            plot.repaint();
        }
    }
    
    // ==================== FILTER PANEL ====================
    
    private static class FilterPanel extends JPanel {
        
        private final PlotCanvas plot;
        private final JComboBox<String> filterType;
        private final JSlider paramSlider;
        
        private final List<Double> rawSignal = new ArrayList<>();
        private final List<Double> filteredSignal = new ArrayList<>();
        
        private Timer simulationTimer;
        private Filters.Filter currentFilter;
        private double time = 0;
        
        FilterPanel() {
            setLayout(new BorderLayout());
            setBackground(new Color(35, 35, 40));
            
            plot = new PlotCanvas("Time", "Value", 400);
            add(plot, BorderLayout.CENTER);
            
            JPanel controls = new JPanel();
            controls.setBackground(new Color(45, 45, 50));
            controls.setLayout(new GridLayout(0, 2, 10, 5));
            controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            controls.add(createLabel("Filter Type:"));
            filterType = new JComboBox<>(new String[]{
                "Low Pass", "High Pass", "Moving Average", 
                "Median", "Slew Rate Limiter", "Deadband"
            });
            filterType.addActionListener(e -> updateFilter());
            controls.add(filterType);
            
            controls.add(createLabel("Parameter:"));
            paramSlider = createSlider(1, 100, 30);
            paramSlider.addChangeListener(e -> updateFilter());
            controls.add(paramSlider);
            
            JButton resetBtn = new JButton("Reset");
            resetBtn.addActionListener(e -> resetSimulation());
            controls.add(resetBtn);
            
            // Info label
            JTextArea info = new JTextArea(
                "Filter Comparison:\n\n" +
                "• Low Pass: Smooths high frequency noise\n" +
                "• High Pass: Removes DC offset/drift\n" +
                "• Moving Avg: Simple averaging window\n" +
                "• Median: Removes spike outliers\n" +
                "• Slew Rate: Limits rate of change\n" +
                "• Deadband: Ignores small values"
            );
            info.setEditable(false);
            info.setBackground(new Color(45, 45, 50));
            info.setForeground(Color.LIGHT_GRAY);
            info.setFont(new Font("Consolas", Font.PLAIN, 11));
            controls.add(info);
            
            add(controls, BorderLayout.EAST);
            
            updateFilter();
            
            simulationTimer = new Timer(30, e -> simulate());
            simulationTimer.start();
        }
        
        private void updateFilter() {
            String type = (String) filterType.getSelectedItem();
            double param = paramSlider.getValue() / 100.0;
            
            currentFilter = switch (type) {
                case "Low Pass" -> new Filters.LowPass(param);
                case "High Pass" -> new Filters.HighPass(param);
                case "Moving Average" -> new Filters.MovingAverage(Math.max(2, paramSlider.getValue() / 5));
                case "Median" -> new Filters.MedianFilter(Math.max(3, paramSlider.getValue() / 10) | 1);
                case "Slew Rate Limiter" -> new Filters.SlewRateLimiter(param * 100);
                case "Deadband" -> new Filters.Deadband(param * 0.5);
                default -> input -> input;
            };
        }
        
        private void resetSimulation() {
            time = 0;
            rawSignal.clear();
            filteredSignal.clear();
            updateFilter();
        }
        
        private void simulate() {
            time += 0.03;
            
            // Generate test signal: sine + noise + occasional spikes
            double signal = 50 + 20 * Math.sin(time * 2);
            signal += (Math.random() - 0.5) * 10;  // Noise
            if (Math.random() < 0.02) signal += (Math.random() - 0.5) * 50;  // Spike
            
            double filtered = currentFilter.apply(signal);
            
            rawSignal.add(signal);
            filteredSignal.add(filtered);
            
            int maxSamples = 300;
            if (rawSignal.size() > maxSamples) {
                rawSignal.remove(0);
                filteredSignal.remove(0);
            }
            
            plot.clear();
            plot.addSeries("Raw Signal", rawSignal, new Color(255, 100, 100, 150));
            plot.addSeries("Filtered", filteredSignal, new Color(100, 200, 255));
            plot.repaint();
        }
    }
    
    // ==================== MOTION PROFILE PANEL ====================
    
    private static class MotionProfilePanel extends JPanel {
        
        private final PlotCanvas posPlot, velPlot, accelPlot;
        private final JSlider maxVelSlider, maxAccelSlider, distanceSlider;
        private final JComboBox<String> profileType;
        
        MotionProfilePanel() {
            setLayout(new BorderLayout());
            setBackground(new Color(35, 35, 40));
            
            JPanel plotPanel = new JPanel(new GridLayout(3, 1, 5, 5));
            plotPanel.setBackground(new Color(35, 35, 40));
            
            posPlot = new PlotCanvas("", "Position", 200);
            velPlot = new PlotCanvas("", "Velocity", 200);
            accelPlot = new PlotCanvas("Time", "Acceleration", 200);
            
            plotPanel.add(posPlot);
            plotPanel.add(velPlot);
            plotPanel.add(accelPlot);
            
            add(plotPanel, BorderLayout.CENTER);
            
            JPanel controls = new JPanel();
            controls.setBackground(new Color(45, 45, 50));
            controls.setLayout(new GridLayout(0, 2, 10, 5));
            controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            controls.add(createLabel("Profile Type:"));
            profileType = new JComboBox<>(new String[]{"Trapezoidal", "Exponential"});
            profileType.addActionListener(e -> generateProfile());
            controls.add(profileType);
            
            controls.add(createLabel("Distance:"));
            distanceSlider = createSlider(10, 100, 50);
            distanceSlider.addChangeListener(e -> generateProfile());
            controls.add(distanceSlider);
            
            controls.add(createLabel("Max Velocity:"));
            maxVelSlider = createSlider(10, 100, 50);
            maxVelSlider.addChangeListener(e -> generateProfile());
            controls.add(maxVelSlider);
            
            controls.add(createLabel("Max Acceleration:"));
            maxAccelSlider = createSlider(10, 100, 30);
            maxAccelSlider.addChangeListener(e -> generateProfile());
            controls.add(maxAccelSlider);
            
            add(controls, BorderLayout.EAST);
            
            generateProfile();
        }
        
        private void generateProfile() {
            String type = (String) profileType.getSelectedItem();
            double distance = distanceSlider.getValue();
            double maxVel = maxVelSlider.getValue() / 10.0;
            double maxAccel = maxAccelSlider.getValue() / 10.0;
            
            MotionProfile profile;
            if (type.equals("Trapezoidal")) {
                profile = MotionProfile.trapezoidal(maxVel, maxAccel);
            } else {
                profile = MotionProfile.exponential(distance / maxVel);
            }
            profile.setTarget(distance, 0);
            
            List<Double> positions = new ArrayList<>();
            List<Double> velocities = new ArrayList<>();
            List<Double> accelerations = new ArrayList<>();
            
            double totalTime = profile.getTotalTime();
            int numPoints = 200;
            
            for (int i = 0; i <= numPoints; i++) {
                double t = i * totalTime / numPoints;
                var state = profile.calculate(t);
                positions.add(state.position());
                velocities.add(state.velocity());
                accelerations.add(state.acceleration());
            }
            
            posPlot.clear();
            posPlot.addSeries("Position", positions, new Color(100, 200, 100));
            posPlot.repaint();
            
            velPlot.clear();
            velPlot.addSeries("Velocity", velocities, new Color(100, 150, 255));
            velPlot.repaint();
            
            accelPlot.clear();
            accelPlot.addSeries("Acceleration", accelerations, new Color(255, 150, 100));
            accelPlot.repaint();
        }
    }
    
    // ==================== DRIVE PANEL ====================
    
    private static class DrivePanel extends JPanel {
        
        private final DriveCanvas driveCanvas;
        private final JSlider linearSlider, angularSlider;
        private final JSlider trackWidthSlider, wheelRadiusSlider;
        private final JLabel leftRpsLabel, rightRpsLabel;
        
        private DifferentialDrive drive;
        private Timer simulationTimer;
        private List<Pose2D> trail = new ArrayList<>();
        
        DrivePanel() {
            setLayout(new BorderLayout());
            setBackground(new Color(35, 35, 40));
            
            driveCanvas = new DriveCanvas();
            add(driveCanvas, BorderLayout.CENTER);
            
            JPanel controls = new JPanel();
            controls.setBackground(new Color(45, 45, 50));
            controls.setLayout(new GridLayout(0, 2, 10, 5));
            controls.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));
            
            controls.add(createLabel("Track Width (m):"));
            trackWidthSlider = createSlider(20, 100, 40);
            trackWidthSlider.addChangeListener(e -> updateDrive());
            controls.add(trackWidthSlider);
            
            controls.add(createLabel("Wheel Radius (m):"));
            wheelRadiusSlider = createSlider(5, 30, 8);
            wheelRadiusSlider.addChangeListener(e -> updateDrive());
            controls.add(wheelRadiusSlider);
            
            controls.add(createLabel("Linear Velocity (m/s):"));
            linearSlider = createSlider(-100, 100, 30);
            controls.add(linearSlider);
            
            controls.add(createLabel("Angular Velocity (rad/s):"));
            angularSlider = createSlider(-100, 100, 0);
            controls.add(angularSlider);
            
            controls.add(createLabel("Left Wheel RPS:"));
            leftRpsLabel = createLabel("0.00");
            controls.add(leftRpsLabel);
            
            controls.add(createLabel("Right Wheel RPS:"));
            rightRpsLabel = createLabel("0.00");
            controls.add(rightRpsLabel);
            
            JButton resetBtn = new JButton("Reset Position");
            resetBtn.addActionListener(e -> {
                drive.resetOdometry();
                trail.clear();
                driveCanvas.repaint();
            });
            controls.add(resetBtn);
            
            JButton circleBtn = new JButton("Drive Circle");
            circleBtn.addActionListener(e -> {
                linearSlider.setValue(50);
                angularSlider.setValue(30);
            });
            controls.add(circleBtn);
            
            add(controls, BorderLayout.EAST);
            
            updateDrive();
            
            simulationTimer = new Timer(50, e -> simulate());
            simulationTimer.start();
        }
        
        private void updateDrive() {
            drive = new DifferentialDrive(
                trackWidthSlider.getValue() / 100.0,
                wheelRadiusSlider.getValue() / 100.0
            );
        }
        
        private void simulate() {
            double linear = linearSlider.getValue() / 100.0;
            double angular = angularSlider.getValue() / 50.0;
            
            var wheels = drive.robotToWheel(linear, angular);
            leftRpsLabel.setText(String.format("%.2f", wheels.left()));
            rightRpsLabel.setText(String.format("%.2f", wheels.right()));
            
            // Simulate odometry
            double dt = 0.05;
            double leftDist = wheels.left() * drive.getWheelCircumference() * dt;
            double rightDist = wheels.right() * drive.getWheelCircumference() * dt;
            drive.updateOdometry(leftDist, rightDist);
            
            // Record trail
            trail.add(drive.getPose());
            if (trail.size() > 500) trail.remove(0);
            
            driveCanvas.setPose(drive.getPose());
            driveCanvas.setTrail(trail);
            driveCanvas.setWheelSpeeds(wheels);
            driveCanvas.repaint();
        }
        
        private class DriveCanvas extends JPanel {
            
            private Pose2D pose = Pose2D.ZERO;
            private List<Pose2D> trail = new ArrayList<>();
            private DifferentialDrive.WheelSpeeds wheelSpeeds = DifferentialDrive.WheelSpeeds.stop();
            private double scale = 50;
            
            DriveCanvas() {
                setBackground(new Color(30, 30, 35));
                
                addMouseWheelListener(e -> {
                    scale *= e.getWheelRotation() < 0 ? 1.1 : 0.9;
                    scale = Math.max(10, Math.min(200, scale));
                    repaint();
                });
            }
            
            void setPose(Pose2D pose) { this.pose = pose; }
            void setTrail(List<Pose2D> trail) { this.trail = trail; }
            void setWheelSpeeds(DifferentialDrive.WheelSpeeds speeds) { this.wheelSpeeds = speeds; }
            
            @Override
            protected void paintComponent(Graphics g) {
                super.paintComponent(g);
                Graphics2D g2 = (Graphics2D) g;
                g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                
                int cx = getWidth() / 2;
                int cy = getHeight() / 2;
                
                // Grid
                g2.setColor(new Color(50, 50, 55));
                for (int x = 0; x < getWidth(); x += (int) scale) {
                    g2.drawLine(cx + x, 0, cx + x, getHeight());
                    g2.drawLine(cx - x, 0, cx - x, getHeight());
                }
                for (int y = 0; y < getHeight(); y += (int) scale) {
                    g2.drawLine(0, cy + y, getWidth(), cy + y);
                    g2.drawLine(0, cy - y, getWidth(), cy - y);
                }
                
                // Axes
                g2.setColor(new Color(80, 80, 90));
                g2.setStroke(new BasicStroke(2));
                g2.drawLine(0, cy, getWidth(), cy);
                g2.drawLine(cx, 0, cx, getHeight());
                
                // Trail
                g2.setColor(new Color(100, 150, 255, 150));
                g2.setStroke(new BasicStroke(2));
                for (int i = 1; i < trail.size(); i++) {
                    Pose2D p1 = trail.get(i - 1);
                    Pose2D p2 = trail.get(i);
                    g2.drawLine(
                        cx + (int)(p1.x() * scale), cy - (int)(p1.y() * scale),
                        cx + (int)(p2.x() * scale), cy - (int)(p2.y() * scale)
                    );
                }
                
                // Robot
                int rx = cx + (int)(pose.x() * scale);
                int ry = cy - (int)(pose.y() * scale);
                int robotSize = (int)(scale * 0.4);
                
                g2.translate(rx, ry);
                g2.rotate(-pose.theta());
                
                // Body
                g2.setColor(new Color(50, 200, 50));
                g2.fillRect(-robotSize/2, -robotSize/3, robotSize, robotSize*2/3);
                
                // Direction arrow
                g2.setColor(Color.WHITE);
                g2.fillPolygon(
                    new int[]{robotSize/2, robotSize/2 + robotSize/3, robotSize/2},
                    new int[]{-robotSize/4, 0, robotSize/4},
                    3
                );
                
                // Wheels
                int wheelLen = robotSize / 3;
                g2.setColor(new Color(80, 80, 80));
                g2.fillRect(-robotSize/2 - 5, -robotSize/3 - 5, 10, wheelLen);
                g2.fillRect(-robotSize/2 - 5, robotSize/3 - wheelLen + 5, 10, wheelLen);
                
                // Wheel speed indicators
                g2.setColor(wheelSpeeds.left() > 0 ? Color.GREEN : Color.RED);
                int leftH = (int)(Math.abs(wheelSpeeds.left()) * 5);
                g2.fillRect(-robotSize/2 - 3, -robotSize/3 - leftH, 6, leftH);
                
                g2.setColor(wheelSpeeds.right() > 0 ? Color.GREEN : Color.RED);
                int rightH = (int)(Math.abs(wheelSpeeds.right()) * 5);
                g2.fillRect(-robotSize/2 - 3, robotSize/3, 6, rightH);
                
                g2.rotate(pose.theta());
                g2.translate(-rx, -ry);
                
                // Info
                g2.setColor(Color.WHITE);
                g2.setFont(new Font("Consolas", Font.PLAIN, 12));
                g2.drawString(String.format("Position: (%.2f, %.2f)", pose.x(), pose.y()), 10, 20);
                g2.drawString(String.format("Heading: %.1f°", Math.toDegrees(pose.theta())), 10, 35);
            }
        }
    }
    
    // ==================== PLOT CANVAS ====================
    
    private static class PlotCanvas extends JPanel {
        
        private final String xLabel, yLabel;
        private final int height;
        private final Map<String, List<Double>> series = new LinkedHashMap<>();
        private final Map<String, Color> colors = new HashMap<>();
        
        PlotCanvas(String xLabel, String yLabel, int height) {
            this.xLabel = xLabel;
            this.yLabel = yLabel;
            this.height = height;
            setPreferredSize(new Dimension(600, height));
            setBackground(new Color(30, 30, 35));
        }
        
        void clear() {
            series.clear();
            colors.clear();
        }
        
        void addSeries(String name, List<Double> data, Color color) {
            series.put(name, new ArrayList<>(data));
            colors.put(name, color);
        }
        
        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            
            int margin = 50;
            int plotWidth = getWidth() - margin * 2;
            int plotHeight = getHeight() - margin * 2;
            
            // Background
            g2.setColor(new Color(40, 40, 45));
            g2.fillRect(margin, margin, plotWidth, plotHeight);
            
            // Grid
            g2.setColor(new Color(60, 60, 65));
            for (int i = 0; i <= 10; i++) {
                int x = margin + i * plotWidth / 10;
                int y = margin + i * plotHeight / 10;
                g2.drawLine(x, margin, x, margin + plotHeight);
                g2.drawLine(margin, y, margin + plotWidth, y);
            }
            
            // Find data range
            double minY = Double.MAX_VALUE, maxY = Double.MIN_VALUE;
            for (var data : series.values()) {
                for (double v : data) {
                    minY = Math.min(minY, v);
                    maxY = Math.max(maxY, v);
                }
            }
            if (minY == maxY) { minY -= 1; maxY += 1; }
            double range = maxY - minY;
            minY -= range * 0.1;
            maxY += range * 0.1;
            
            // Draw series
            g2.setStroke(new BasicStroke(2));
            for (var entry : series.entrySet()) {
                String name = entry.getKey();
                List<Double> data = entry.getValue();
                Color color = colors.get(name);
                
                g2.setColor(color);
                
                int prevX = 0, prevY = 0;
                for (int i = 0; i < data.size(); i++) {
                    int x = margin + i * plotWidth / Math.max(1, data.size() - 1);
                    int y = margin + plotHeight - (int)((data.get(i) - minY) / (maxY - minY) * plotHeight);
                    
                    if (i > 0) {
                        g2.drawLine(prevX, prevY, x, y);
                    }
                    prevX = x;
                    prevY = y;
                }
            }
            
            // Axes labels
            g2.setColor(Color.LIGHT_GRAY);
            g2.setFont(new Font("Consolas", Font.PLAIN, 11));
            g2.drawString(xLabel, getWidth() / 2 - 20, getHeight() - 10);
            
            AffineTransform orig = g2.getTransform();
            g2.rotate(-Math.PI / 2);
            g2.drawString(yLabel, -getHeight() / 2 - 20, 15);
            g2.setTransform(orig);
            
            // Y axis values
            g2.drawString(String.format("%.1f", maxY), 5, margin + 10);
            g2.drawString(String.format("%.1f", minY), 5, margin + plotHeight);
            
            // Legend
            int legendX = margin + 10;
            int legendY = margin + 15;
            for (var entry : series.entrySet()) {
                g2.setColor(colors.get(entry.getKey()));
                g2.fillRect(legendX, legendY - 10, 15, 10);
                g2.setColor(Color.WHITE);
                g2.drawString(entry.getKey(), legendX + 20, legendY);
                legendY += 15;
            }
        }
    }
    
    // ==================== UTILITIES ====================
    
    private static JLabel createLabel(String text) {
        JLabel label = new JLabel(text);
        label.setForeground(Color.WHITE);
        label.setFont(new Font("Segoe UI", Font.PLAIN, 12));
        return label;
    }
    
    private static JSlider createSlider(int min, int max, int value) {
        JSlider slider = new JSlider(min, max, value);
        slider.setBackground(new Color(45, 45, 50));
        return slider;
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        SwingUtilities.invokeLater(() -> {
            try {
                UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
            } catch (Exception ignored) {}
            
            new ControlVisualizer().setVisible(true);
        });
    }
}

