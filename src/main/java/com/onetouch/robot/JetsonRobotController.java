package com.onetouch.robot;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.PrintWriter;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import com.onetouch.gps.GpsScanner;
import com.onetouch.gps.ZedF9P;
import com.onetouch.pico.OneTouchCodec;
import com.onetouch.pico.OneTouchCodec.CommandType;
import com.onetouch.pico.OneTouchCodec.MotorCommand;
import com.onetouch.proto.GpsProtos.GpsPosition;
import com.onetouch.proto.GpsProtos.GpsSatellites;

/**
 * Jetson Robot Controller - Main orchestrator for differential drive robot.
 * 
 * This runs on the Jetson and:
 *   - Discovers and connects to Pico motor controllers
 *   - Handles arcade/tank drive mixing
 *   - Applies smooth acceleration/deceleration
 *   - Publishes robot telemetry
 *   - Subscribes to drive commands from remote clients
 * 
 * Network Architecture:
 *   - TCP 5590: Command input (clients send drive commands here)
 *   - TCP 5591: Telemetry output (clients subscribe for robot state)
 *   - UDP 5670: Discovery (finds Pico controllers automatically)
 * 
 * Run on Jetson:
 *   java -jar onetouch.jar com.onetouch.robot.JetsonRobotController
 * 
 * Or with Gradle:
 *   ./gradlew run -PmainClass=com.onetouch.robot.JetsonRobotController
 */
public class JetsonRobotController {
    
    // ==================== CONFIGURATION ====================
    
    private static final int COMMAND_PORT = 5590;      // Receive drive commands
    private static final int TELEMETRY_PORT = 5591;    // Publish robot telemetry
    // Pico -> Jetson motor telemetry (UDP, non-blocking)
    private static final int MOTOR_UDP_TELEMETRY_PORT = 5582;
    private static final int DISCOVERY_PORT = 5670;    // UDP discovery
    
    private static final int CONTROL_LOOP_HZ = 50;     // 50Hz control loop
    private static final int TELEMETRY_HZ = 20;        // 20Hz telemetry publish
    
    // Drive parameters
    private static float maxLinearSpeed = 1.5f;        // m/s (adjust for your robot)
    private static float maxAngularSpeed = 3.0f;       // rad/s
    private static float wheelBase = 0.3f;             // meters between wheels
    private static float wheelDiameter = 0.2032f;      // 8 inches in meters
    private static float wheelRadius = wheelDiameter / 2; // meters
    
    // Motor direction inversion (for differential drive, motors often face opposite directions)
    private static boolean invertLeftMotor = false;
    private static boolean invertRightMotor = true;    // Default: invert right motor
    
    // Acceleration limits (turns/sec²)
    private static float linearAccel = 2.0f;
    private static float linearDecel = 4.0f;
    private static float angularAccel = 5.0f;
    private static float angularDecel = 8.0f;
    
    // ==================== STATE ====================
    
    // Motor connections
    private static Motor leftMotor;
    private static Motor rightMotor;
    
    // GPS connection
    private static ZedF9P gps;
    private static volatile GpsPosition lastGpsPosition;
    private static volatile GpsSatellites lastGpsSatellites;
    private static volatile boolean gpsConnected = false;
    
    // GPS Boundary and Coverage Mode
    private static volatile GpsBoundary currentBoundary = null;
    private static volatile RandomCoverageMode coverageMode = null;
    private static volatile boolean coverageRunning = false;
    private static volatile float coverageSpeed = 0.4f;
    
    // Input from remote (normalized -1 to +1)
    private static volatile float inputThrottle = 0;
    private static volatile float inputSteering = 0;
    
    // Current smoothed velocities
    private static volatile float currentLinear = 0;   // m/s
    private static volatile float currentAngular = 0;  // rad/s
    
    // Actual wheel velocities (from motors)
    private static volatile float leftWheelVel = 0;    // turns/sec
    private static volatile float rightWheelVel = 0;
    
    // Robot state
    private static volatile boolean running = true;
    private static volatile boolean safetyEnabled = true;
    private static volatile boolean motorsReady = false;
    private static volatile long lastCommandTime = 0;
    private static final long COMMAND_TIMEOUT_MS = 500;  // Stop if no commands for 500ms
    
    // Network
    private static ServerSocket commandServer;
    private static ServerSocket telemetryServer;
    private static final List<Socket> telemetryClients = new CopyOnWriteArrayList<>();
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        printBanner();
        
        // Parse arguments
        String leftMotorIp = null;
        String rightMotorIp = null;
        
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--left", "-l" -> leftMotorIp = args[++i];
                case "--right", "-r" -> rightMotorIp = args[++i];
                case "--wheel-diameter", "-wd" -> {
                    wheelDiameter = Float.parseFloat(args[++i]);
                    wheelRadius = wheelDiameter / 2;
                }
                case "--wheel-base", "-w" -> wheelBase = Float.parseFloat(args[++i]);
                case "--max-speed", "-s" -> maxLinearSpeed = Float.parseFloat(args[++i]);
                case "--invert-left" -> invertLeftMotor = true;
                case "--invert-right" -> invertRightMotor = true;
                case "--no-invert-left" -> invertLeftMotor = false;
                case "--no-invert-right" -> invertRightMotor = false;
                case "--discover", "-d" -> {
                    discoverMotors();
                    return;
                }
                case "--help", "-h" -> {
                    printUsage();
                    return;
                }
            }
        }
        
        // Auto-discover ONLY if no IPs provided at all
        if (leftMotorIp == null) {
            System.out.println("🔍 Auto-discovering motor controllers...");
            var motors = discoverMotors();
            if (motors.size() >= 1) {
                leftMotorIp = motors.get(0);
                System.out.println("   Left motor: " + leftMotorIp);
            }
            if (motors.size() >= 2 && rightMotorIp == null) {
                rightMotorIp = motors.get(1);
                System.out.println("   Right motor: " + rightMotorIp);
            }
            if (leftMotorIp == null) {
                System.out.println("❌ No motors found! Use --left <ip> to specify manually.");
                return;
            }
        } else {
            System.out.println("📍 Using specified motor IPs:");
            System.out.println("   Left motor: " + leftMotorIp + (invertLeftMotor ? " (INVERTED)" : ""));
            if (rightMotorIp != null) {
                System.out.println("   Right motor: " + rightMotorIp + (invertRightMotor ? " (INVERTED)" : ""));
            }
        }
        
        System.out.println("\n⚙️ Motor direction: Left=" + (invertLeftMotor ? "INVERTED" : "normal") + 
                          ", Right=" + (invertRightMotor ? "INVERTED" : "normal"));
        System.out.println("   (Use --invert-left/--no-invert-right to change)");
        
        try {
            // Connect to motors
            System.out.println("\n🔌 Connecting to motors...");
            
            leftMotor = new Motor("LEFT", leftMotorIp);
            if (!leftMotor.connect()) {
                System.out.println("❌ Failed to connect to left motor: " + leftMotorIp);
                return;
            }
            System.out.println("   ✅ Left motor connected");
            
            if (rightMotorIp != null) {
                rightMotor = new Motor("RIGHT", rightMotorIp);
                if (!rightMotor.connect()) {
                    System.out.println("   ⚠️ Right motor failed, single-motor mode");
                    rightMotor = null;
                } else {
                    System.out.println("   ✅ Right motor connected");
                }
            }
            
            // Enable safety (CRITICAL - motors should stop if no commands received)
            System.out.println("🛡️ Enabling motor safety watchdogs...");
            if (leftMotor != null) {
                leftMotor.enableSafety();
                System.out.println("   Left motor safety enabled");
            }
            if (rightMotor != null) {
                rightMotor.enableSafety();
                System.out.println("   Right motor safety enabled");
            }
            motorsReady = true;
            
            // Connect to GPS
            startGps();
            
            // Start servers
            startCommandServer();
            startTelemetryServer();
            
            // Start control threads
            startMotorUdpTelemetryListener();
            startControlLoop();
            startHeartbeatLoop();
            startTelemetryPublisher();
            
            // Print ready message
            printReady();
            
            // Start session logging
            sessionLogger = new SessionLogger();
            
            // Shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                System.out.println("\n🛑 Shutting down...");
                running = false;
                stopMotors();
                cleanup();
                if (sessionLogger != null) sessionLogger.close();
                System.out.println("👋 Goodbye!");
            }, "shutdown-hook"));
            
            // Keep main thread alive but check running flag
            while (running) {
                Thread.sleep(500);
            }
            
        } catch (Exception e) {
            System.out.println("❌ Error: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    // ==================== GPS ====================
    
    static void startGps() {
        Thread t = new Thread(() -> {
            System.out.println("\n📡 Scanning for GPS...");
            
            // List available ports
            var ports = GpsScanner.listPorts();
            System.out.println("   Available ports: " + ports.size());
            for (var port : ports) {
                System.out.println("     " + port);
            }
            
            // Find u-blox devices
            var ubloxDevices = GpsScanner.findUbloxDevices();
            if (ubloxDevices.isEmpty()) {
                System.out.println("   ⚠️ No u-blox GPS found");
                return;
            }
            
            var device = ubloxDevices.get(0);
            System.out.println("   Found: " + device);
            
            try {
                gps = ZedF9P.onPort(device.portName())
                    .baudRate(115200)
                    .updateRate(20)  // 20 Hz (max for multi-GNSS RTK)
                    .connect();
                
                // Verify connection actually succeeded
                if (!gps.isConnected()) {
                    System.err.println("   ❌ GPS failed to connect on " + device.portName());
                    gpsConnected = false;
                    gps = null;
                    return;
                }
                
                // Add listeners after connection
                gps.onPosition(pos -> {
                    lastGpsPosition = pos;
                    gpsConnected = true;
                });
                gps.onSatellites(sats -> {
                    lastGpsSatellites = sats;
                });
                gps.onError(err -> {
                    System.err.println("   ⚠️ GPS error: " + err);
                    gpsConnected = false;
                });
                
                System.out.println("   ✅ GPS connected on " + device.portName());
                if (sessionLogger != null) sessionLogger.logEvent("gps_connected", device.portName());
                
            } catch (Exception e) {
                System.err.println("   ❌ GPS connection failed: " + e.getMessage());
                System.err.println("   💡 On Linux, ensure user is in 'dialout' group: sudo usermod -a -G dialout $USER");
                gpsConnected = false;
                gps = null;
            }
        }, "gps-init");
        t.setDaemon(true);
        t.start();
    }
    
    // ==================== CONTROL LOOP ====================
    
    static void startControlLoop() {
        Thread t = new Thread(() -> {
            final float dt = 1.0f / CONTROL_LOOP_HZ;
            
            while (running) {
                try {
                    long loopStart = System.nanoTime();
                    
                    // Check command timeout (safety)
                    if (System.currentTimeMillis() - lastCommandTime > COMMAND_TIMEOUT_MS) {
                        inputThrottle = 0;
                        inputSteering = 0;
                    }
                    
                    // Calculate target velocities from input
                    float targetLinear = inputThrottle * maxLinearSpeed;
                    float targetAngular = inputSteering * maxAngularSpeed;
                    
                    // Apply smooth ramping
                    currentLinear = smoothRamp(currentLinear, targetLinear, 
                        linearAccel, linearDecel, dt);
                    currentAngular = smoothRamp(currentAngular, targetAngular,
                        angularAccel, angularDecel, dt);
                    
                    // Convert to wheel velocities (differential drive kinematics)
                    // v_left = (linear - angular * wheelBase/2) / wheelRadius
                    // v_right = (linear + angular * wheelBase/2) / wheelRadius
                    float leftTarget = (currentLinear - currentAngular * wheelBase / 2) / wheelRadius;
                    float rightTarget = (currentLinear + currentAngular * wheelBase / 2) / wheelRadius;
                    
                    // Convert m/s at wheel to turns/sec
                    // turns/sec = (m/s) / (2 * pi * wheelRadius)
                    leftTarget = leftTarget / (2 * (float)Math.PI);
                    rightTarget = rightTarget / (2 * (float)Math.PI);
                    
                    // Apply motor direction inversion
                    // In differential drive, motors typically face opposite directions
                    // Invert right motor by default (common configuration)
                    float leftCommand = leftTarget * (invertLeftMotor ? -1 : 1);
                    float rightCommand = rightTarget * (invertRightMotor ? -1 : 1);
                    
                    // Always update wheel velocity targets for telemetry (even if motors disconnected)
                    leftWheelVel = leftTarget;
                    rightWheelVel = (rightMotor != null) ? rightTarget : leftTarget;
                    
                    // Send to motors (skip reconnection during shutdown)
                        if (motorsReady && running) {
                        // SAFETY: Check if one motor is down - stop the other immediately!
                        boolean leftOk = leftMotor != null && leftMotor.isConnected();
                        boolean rightOk = rightMotor != null && rightMotor.isConnected();
                        boolean oneMotorDown = (leftMotor != null && !leftOk) || (rightMotor != null && !rightOk);
                        
                        // If one motor is down, STOP EVERYTHING immediately (safety)
                        if (oneMotorDown) {
                            // Force input to zero so coverage mode can't override
                            inputThrottle = 0;
                            inputSteering = 0;
                            
                            // Send stop commands to any connected motor
                            if (leftOk) {
                                leftMotor.setVelocity(0);  // Emergency stop left
                            }
                            if (rightOk) {
                                rightMotor.setVelocity(0);  // Emergency stop right
                            }
                        } else {
                            // Both motors OK - send normal commands
                            if (leftMotor != null && leftOk) {
                                leftMotor.setVelocity(leftCommand);
                            }
                            if (rightMotor != null && rightOk) {
                                rightMotor.setVelocity(rightCommand);
                            }
                        }
                        
                        // Handle disconnection logging (non-blocking)
                        if (leftMotor != null && !leftOk && !leftMotor.disconnectLogged) {
                            System.out.println("   ⚠️ Left motor disconnected - STOPPING right motor for safety");
                            leftMotor.disconnectLogged = true;
                            if (sessionLogger != null) sessionLogger.logEvent("disconnect", "LEFT");
                        }
                        if (rightMotor != null && !rightOk && !rightMotor.disconnectLogged) {
                            System.out.println("   ⚠️ Right motor disconnected - STOPPING left motor for safety");
                            rightMotor.disconnectLogged = true;
                            if (sessionLogger != null) sessionLogger.logEvent("disconnect", "RIGHT");
                        }
                        
                        // Check telemetry health (logs warnings but doesn't stop motors)
                        if (leftMotor != null) leftMotor.checkTelemetryHealth();
                        if (rightMotor != null) rightMotor.checkTelemetryHealth();
                        
                        // Reconnection attempts AFTER commands sent (non-blocking due to cooldown)
                        if (leftMotor != null && !leftOk && running) {
                            if (leftMotor.reconnect()) {
                                leftMotor.enableSafety();
                                leftMotor.disconnectLogged = false;
                                System.out.println("   ✅ Left motor reconnected");
                                if (sessionLogger != null) sessionLogger.logEvent("reconnect", "LEFT");
                            }
                        }
                        if (rightMotor != null && !rightOk && running) {
                            if (rightMotor.reconnect()) {
                                rightMotor.enableSafety();
                                rightMotor.disconnectLogged = false;
                                System.out.println("   ✅ Right motor reconnected");
                                if (sessionLogger != null) sessionLogger.logEvent("reconnect", "RIGHT");
                            }
                        }
                    }
                    
                    // Sleep for remainder of control period
                    long elapsed = System.nanoTime() - loopStart;
                    long sleepNs = (1_000_000_000L / CONTROL_LOOP_HZ) - elapsed;
                    if (sleepNs > 0) {
                        Thread.sleep(sleepNs / 1_000_000, (int)(sleepNs % 1_000_000));
                    }
                    
                } catch (InterruptedException e) {
                    // Normal shutdown
                    break;
                } catch (Exception e) {
                    if (running) e.printStackTrace();
                }
            }
            System.out.println("🔄 Control loop stopped");
        }, "control-loop");
        t.setPriority(Thread.MAX_PRIORITY);
        t.start();
    }
    
    static float smoothRamp(float current, float target, float accel, float decel, float dt) {
        float diff = target - current;
        if (Math.abs(diff) < 0.001f) return target;
        
        float rate = (Math.abs(target) >= Math.abs(current)) ? accel : decel;
        if (Math.abs(target) < 0.01f) rate = decel;  // Stopping
        
        float maxChange = rate * dt;
        if (diff > maxChange) return current + maxChange;
        if (diff < -maxChange) return current - maxChange;
        return target;
    }
    
    // ==================== HEARTBEAT ====================
    
    static void startHeartbeatLoop() {
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    if (safetyEnabled && motorsReady) {
                        if (leftMotor != null) leftMotor.sendHeartbeat();
                        if (rightMotor != null) rightMotor.sendHeartbeat();
                    }
                    Thread.sleep(100);
                } catch (Exception e) { }
            }
        }, "heartbeat");
        t.setDaemon(true);
        t.start();
    }
    
    // ==================== COMMAND SERVER ====================
    
    static void startCommandServer() throws IOException {
        commandServer = new ServerSocket(COMMAND_PORT);
        commandServer.setSoTimeout(1000);  // 1 second timeout so we can check running flag
        
        Thread t = new Thread(() -> {
            System.out.println("📡 Command server listening on port " + COMMAND_PORT);
            
            while (running) {
                try {
                    Socket client = commandServer.accept();
                    client.setTcpNoDelay(true);
                    System.out.println("🎮 Command client connected: " + client.getInetAddress());
                    
                    // Handle client in separate thread
                    Thread handler = new Thread(() -> handleCommandClient(client));
                    handler.setDaemon(true);
                    handler.start();
                    
                } catch (java.net.SocketTimeoutException e) {
                    // Normal timeout, continue to check running flag
                } catch (Exception e) {
                    if (running) e.printStackTrace();
                }
            }
            System.out.println("📡 Command server stopped");
        }, "command-server");
        t.setDaemon(true);
        t.start();
    }
    
    static void handleCommandClient(Socket client) {
        String clientAddr = client.getInetAddress().toString();
        try (client) {
            // Set socket timeout so readLine() doesn't block forever during shutdown
            client.setSoTimeout(1000);  // 1 second timeout
            client.setKeepAlive(true);  // Enable TCP keepalive for connection health
            
            var in = new BufferedReader(new InputStreamReader(client.getInputStream()));
            var out = new PrintWriter(client.getOutputStream(), true);
            
            out.println("ONETOUCH ROBOT v1.0");
            out.println("Commands: DRIVE <throttle> <steering> | STOP | STATUS | QUIT");
            
            String line;
            long lastCommandReceived = System.currentTimeMillis();
            int commandCount = 0;
            
            while (running) {
                try {
                    line = in.readLine();
                    if (line == null) {
                        System.out.println("Command client " + clientAddr + " disconnected (EOF after " + commandCount + " commands)");
                        break;
                    }
                    lastCommandReceived = System.currentTimeMillis();
                    commandCount++;
                } catch (java.net.SocketTimeoutException e) {
                    // Check for stale client (no commands for a while but still "connected")
                    if (System.currentTimeMillis() - lastCommandReceived > 10000) {
                        System.out.println("Command client " + clientAddr + " appears stale (no commands for 10s)");
                    }
                    continue;  // Timeout, check running flag and continue
                }
                
                // Wrap command processing in try-catch so parsing errors don't kill connection
                try {
                    line = line.trim().toUpperCase();
                    if (line.isEmpty()) continue;  // Skip empty lines
                    
                    String[] parts = line.split("\\s+");
                    
                    switch (parts[0]) {
                        case "DRIVE" -> {
                            if (parts.length >= 3) {
                                // Ignore manual drive commands when coverage mode is active
                                if (coverageMode != null && coverageMode.isRunning()) {
                                    out.println("OK COVERAGE_ACTIVE");
                                } else {
                                    inputThrottle = clamp(Float.parseFloat(parts[1]), -1, 1);
                                    inputSteering = clamp(Float.parseFloat(parts[2]), -1, 1);
                                    lastCommandTime = System.currentTimeMillis();
                                    out.println("OK");
                                    // Log command (only significant changes to avoid spam)
                                    if (sessionLogger != null) {
                                        sessionLogger.logCommand("DRIVE", inputThrottle, inputSteering);
                                    }
                                }
                            } else {
                                out.println("ERROR: DRIVE <throttle> <steering>");
                            }
                        }
                        case "STOP" -> {
                            inputThrottle = 0;
                            inputSteering = 0;
                            lastCommandTime = System.currentTimeMillis();
                            out.println("OK STOPPED");
                            if (sessionLogger != null) {
                                sessionLogger.logCommand("STOP", 0, 0);
                            }
                        }
                        case "STATUS" -> {
                            out.printf("LINEAR=%.2f ANGULAR=%.2f LEFT=%.2f RIGHT=%.2f SAFETY=%s%n",
                                currentLinear, currentAngular, leftWheelVel, rightWheelVel,
                                safetyEnabled ? "ON" : "OFF");
                        }
                        case "SAFETY" -> {
                            if (parts.length >= 2) {
                                safetyEnabled = parts[1].equals("ON");
                                if (safetyEnabled) {
                                    if (leftMotor != null) leftMotor.enableSafety();
                                    if (rightMotor != null) rightMotor.enableSafety();
                                } else {
                                    if (leftMotor != null) leftMotor.disableSafety();
                                    if (rightMotor != null) rightMotor.disableSafety();
                                }
                                out.println("OK SAFETY " + (safetyEnabled ? "ON" : "OFF"));
                            }
                        }
                        case "CONFIG" -> {
                            if (parts.length >= 3) {
                                switch (parts[1]) {
                                    case "MAXSPEED" -> maxLinearSpeed = Float.parseFloat(parts[2]);
                                    case "WHEELBASE" -> wheelBase = Float.parseFloat(parts[2]);
                                    case "WHEELDIAMETER" -> {
                                        wheelDiameter = Float.parseFloat(parts[2]);
                                        wheelRadius = wheelDiameter / 2;
                                    }
                                    case "ACCEL" -> linearAccel = Float.parseFloat(parts[2]);
                                    case "DECEL" -> linearDecel = Float.parseFloat(parts[2]);
                                    case "CLEARERROR" -> {
                                        // Send clear error command to motors
                                        if (leftMotor != null) leftMotor.clearError();
                                        if (rightMotor != null) rightMotor.clearError();
                                    }
                                }
                                out.println("OK");
                            } else {
                                out.printf("MAXSPEED=%.2f WHEELBASE=%.2f WHEELDIAMETER=%.4f ACCEL=%.1f DECEL=%.1f%n",
                                    maxLinearSpeed, wheelBase, wheelDiameter, linearAccel, linearDecel);
                            }
                        }
                        case "BOUNDARY" -> {
                            // Set or clear GPS boundary for coverage mode
                            if (parts.length >= 2 && parts[1].equals("CLEAR")) {
                                currentBoundary = null;
                                if (coverageMode != null) {
                                    coverageMode.stop();
                                    coverageMode = null;
                                }
                                out.println("OK BOUNDARY CLEARED");
                                System.out.println("📍 Boundary cleared");
                            } else {
                                // Parse JSON boundary from rest of line
                                String jsonPart = line.substring(line.indexOf("{"));
                                try {
                                    currentBoundary = parseBoundaryJson(jsonPart);
                                    out.println("OK BOUNDARY SET " + currentBoundary.getPoints().size() + " points");
                                    System.out.println("📍 Boundary set: " + currentBoundary);
                                } catch (Exception e) {
                                    out.println("ERROR: Invalid boundary JSON: " + e.getMessage());
                                }
                            }
                        }
                        case "COVERAGE" -> {
                            if (parts.length < 2) {
                                out.println("ERROR: COVERAGE START|STOP [speed]");
                            } else if (parts[1].equals("START")) {
                                if (currentBoundary == null) {
                                    out.println("ERROR: No boundary set");
                                } else if (gps == null || !gpsConnected) {
                                    out.println("ERROR: GPS not connected");
                                } else {
                                    float speed = parts.length >= 3 ? Float.parseFloat(parts[2]) : 0.4f;
                                    startCoverageMode(speed);
                                    out.println("OK COVERAGE STARTED");
                                }
                            } else if (parts[1].equals("STOP")) {
                                stopCoverageMode();
                                out.println("OK COVERAGE STOPPED");
                            } else {
                                out.println("ERROR: COVERAGE START|STOP");
                            }
                        }
                        case "RECORDING" -> {
                            if (parts.length < 2) {
                                out.println("ERROR: RECORDING START|STOP|PAUSE|RESUME|STATUS");
                            } else if (parts[1].equals("START")) {
                                if (sessionLogger == null) {
                                    sessionLogger = new SessionLogger();
                                }
                                sessionLogger.start();
                                out.println("OK RECORDING STARTED");
                            } else if (parts[1].equals("STOP")) {
                                if (sessionLogger != null) {
                                    sessionLogger.stop();
                                    sessionLogger = null;
                                }
                                out.println("OK RECORDING STOPPED");
                            } else if (parts[1].equals("PAUSE")) {
                                if (sessionLogger != null) {
                                    sessionLogger.pause();
                                    out.println("OK RECORDING PAUSED");
                                } else {
                                    out.println("ERROR: No recording session");
                                }
                            } else if (parts[1].equals("RESUME")) {
                                if (sessionLogger != null) {
                                    sessionLogger.resume();
                                    out.println("OK RECORDING RESUMED");
                                } else {
                                    out.println("ERROR: No recording session");
                                }
                            } else if (parts[1].equals("STATUS")) {
                                boolean enabled = sessionLogger != null && sessionLogger.isEnabled();
                                boolean paused = sessionLogger != null && sessionLogger.isPaused();
                                out.printf("RECORDING STATUS=%s PAUSED=%s%n", enabled ? "ON" : "OFF", paused ? "YES" : "NO");
                            } else {
                                out.println("ERROR: RECORDING START|STOP|PAUSE|RESUME|STATUS");
                            }
                        }
                        case "QUIT", "EXIT" -> {
                            out.println("BYE");
                            return;
                        }
                        default -> out.println("ERROR: Unknown command");
                    }
                } catch (NumberFormatException e) {
                    out.println("ERROR: Invalid number format");
                } catch (ArrayIndexOutOfBoundsException e) {
                    out.println("ERROR: Missing arguments");
                }
            }
        } catch (java.net.SocketException e) {
            System.out.println("Command client " + clientAddr + " socket error: " + e.getMessage());
        } catch (java.io.IOException e) {
            System.out.println("Command client " + clientAddr + " IO error: " + e.getMessage());
        } catch (Exception e) {
            System.out.println("Command client " + clientAddr + " error: " + e.getClass().getSimpleName() + " - " + e.getMessage());
        }
    }
    
    // ==================== TELEMETRY SERVER ====================
    
    static void startTelemetryServer() throws IOException {
        telemetryServer = new ServerSocket(TELEMETRY_PORT);
        telemetryServer.setSoTimeout(1000);  // 1 second timeout so we can check running flag
        
        Thread t = new Thread(() -> {
            System.out.println("📊 Telemetry server listening on port " + TELEMETRY_PORT);
            
            while (running) {
                try {
                    Socket client = telemetryServer.accept();
                    client.setTcpNoDelay(true);
                    telemetryClients.add(client);
                    System.out.println("📊 Telemetry subscriber: " + client.getInetAddress());
                } catch (java.net.SocketTimeoutException e) {
                    // Normal timeout, continue to check running flag
                } catch (Exception e) {
                    if (running) e.printStackTrace();
                }
            }
            System.out.println("📊 Telemetry server stopped");
        }, "telemetry-server");
        t.setDaemon(true);
        t.start();
    }
    
    static void startTelemetryPublisher() {
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    // Get motor telemetry
                    int leftError = leftMotor != null ? leftMotor.getErrorFlags() : 0;
                    int rightError = rightMotor != null ? rightMotor.getErrorFlags() : 0;
                    int leftState = leftMotor != null ? leftMotor.getMotorState() : 0;
                    int rightState = rightMotor != null ? rightMotor.getMotorState() : 0;
                    float leftVoltage = leftMotor != null ? leftMotor.getBusVoltage() : 0;
                    
                    // Get ACTUAL velocities from ODrive (measured, not commanded)
                    // Left motor is physically mounted reversed, so negate its actual velocity
                    float leftActual = leftMotor != null ? -leftMotor.getActualVelocity() : 0;
                    float rightActual = rightMotor != null ? rightMotor.getActualVelocity() : 0;
                    
                    // Check for real errors (>1 because 0x01 = ERROR_NONE)
                    boolean hasError = (leftError & 0xFFFE) > 0 || (rightError & 0xFFFE) > 0;
                    
                    // Build error description only if there's a real error
                    String errorDesc = "";
                    if (hasError) {
                        int errorToShow = (leftError & 0xFFFE) > 0 ? leftError : rightError;
                        errorDesc = decodeODriveError(errorToShow);
                    }
                    
                    // Get ODrive config limits from motor
                    float velLimit = leftMotor != null ? leftMotor.getVelLimit() : 2.0f;
                    float currentLimitVal = leftMotor != null ? leftMotor.getCurrentLimit() : 30.0f;
                    float accelLimitVal = leftMotor != null ? leftMotor.getAccelLimit() : 1.0f;
                    float decelLimitVal = leftMotor != null ? leftMotor.getDecelLimit() : 2.0f;
                    
                    // Motor link quality metrics (Jetson ↔ Arduino) - for BOTH motors
                    // Left motor
                    String leftLinkQuality = leftMotor != null ? leftMotor.getLinkQuality() : "DISCONNECTED";
                    double leftTelHz = leftMotor != null ? leftMotor.getTelemetryHz() : 0;
                    long leftTelAge = leftMotor != null ? leftMotor.getTelemetryAge() : -1;
                    double leftDropRate = leftMotor != null ? leftMotor.getTelemetryDropRate() : 0;
                    long leftCmdSent = leftMotor != null ? leftMotor.getCommandsSent() : 0;
                    long leftTelRx = leftMotor != null ? leftMotor.getTelemetryReceived() : 0;
                    double leftHbSuccess = leftMotor != null ? leftMotor.getHeartbeatSuccessRate() : 0;
                    double leftRttMs = leftMotor != null ? leftMotor.getCommandRttMs() : 0;
                    
                    // Right motor
                    String rightLinkQuality = rightMotor != null ? rightMotor.getLinkQuality() : "N/A";
                    double rightRttMs = rightMotor != null ? rightMotor.getCommandRttMs() : 0;
                    double rightTelHz = rightMotor != null ? rightMotor.getTelemetryHz() : 0;
                    long rightTelAge = rightMotor != null ? rightMotor.getTelemetryAge() : -1;
                    double rightDropRate = rightMotor != null ? rightMotor.getTelemetryDropRate() : 0;
                    long rightCmdSent = rightMotor != null ? rightMotor.getCommandsSent() : 0;
                    long rightTelRx = rightMotor != null ? rightMotor.getTelemetryReceived() : 0;
                    double rightHbSuccess = rightMotor != null ? rightMotor.getHeartbeatSuccessRate() : 0;
                    
                    // Get GPS data
                    GpsPosition gpsPos = lastGpsPosition;
                    double gpsLat = gpsPos != null ? gpsPos.getLatitude() : 0;
                    double gpsLon = gpsPos != null ? gpsPos.getLongitude() : 0;
                    double gpsAlt = gpsPos != null ? gpsPos.getAltitude() : 0;
                    float gpsSpeed = gpsPos != null ? gpsPos.getGroundSpeed() : 0;
                    float gpsHeading = gpsPos != null ? gpsPos.getHeadingMotion() : 0;
                    float gpsHAcc = gpsPos != null ? gpsPos.getHorizontalAccuracy() : 999;
                    int gpsFix = gpsPos != null ? gpsPos.getFixType().getNumber() : 0;
                    int gpsSats = gpsPos != null ? gpsPos.getSatellitesUsed() : 0;
                    boolean gpsRtk = gpsPos != null && gpsPos.getRtkConnected();
                    
                    // Build telemetry JSON - includes both commanded and actual velocities
                    String json = String.format(Locale.US,
                        "{\"linear\":%.3f,\"angular\":%.3f," +
                        "\"leftWheel\":%.3f,\"rightWheel\":%.3f," +           // Commanded (setpoint)
                        "\"leftActual\":%.3f,\"rightActual\":%.3f," +         // Actual (measured from ODrive)
                        "\"throttle\":%.2f,\"steering\":%.2f,\"safety\":%s,\"ready\":%s," +
                        "\"leftConnected\":%s,\"rightConnected\":%s," +
                        "\"maxSpeed\":%.2f,\"linearAccel\":%.1f,\"linearDecel\":%.1f," +
                        "\"leftError\":%d,\"rightError\":%d,\"hasError\":%s,\"errorDesc\":\"%s\"," +
                        "\"leftState\":%d,\"rightState\":%d,\"busVoltage\":%.1f," +
                        "\"wheelDiameter\":%.4f,\"wheelBase\":%.4f," +
                        "\"velLimit\":%.2f,\"currentLimit\":%.1f,\"accelLimit\":%.2f,\"decelLimit\":%.2f," +
                        // Left motor link quality (Jetson ↔ Arduino)
                        "\"leftLink\":\"%s\",\"leftTelHz\":%.1f,\"leftTelAge\":%d," +
                        "\"leftDropRate\":%.2f,\"leftCmdSent\":%d,\"leftTelRx\":%d,\"leftHbSuccess\":%.1f,\"leftRttMs\":%.1f," +
                        // Right motor link quality
                        "\"rightLink\":\"%s\",\"rightTelHz\":%.1f,\"rightTelAge\":%d," +
                        "\"rightDropRate\":%.2f,\"rightCmdSent\":%d,\"rightHbSuccess\":%.1f,\"rightRttMs\":%.1f," +
                        // GPS data
                        "\"gpsConnected\":%s,\"gpsLat\":%.8f,\"gpsLon\":%.8f,\"gpsAlt\":%.2f," +
                        "\"gpsSpeed\":%.2f,\"gpsHeading\":%.1f,\"gpsHAcc\":%.2f," +
                        "\"gpsFix\":%d,\"gpsSats\":%d,\"gpsRtk\":%s}\n",
                        currentLinear, currentAngular,
                        leftWheelVel, rightWheelVel,    // Commanded
                        leftActual, rightActual,        // Actual measured
                        inputThrottle, inputSteering, safetyEnabled, motorsReady,
                        leftMotor != null && leftMotor.isConnected(),
                        rightMotor != null && rightMotor.isConnected(),
                        maxLinearSpeed, linearAccel, linearDecel,
                        leftError, rightError, hasError, errorDesc,
                        leftState, rightState, leftVoltage,
                        wheelDiameter, wheelBase,
                        velLimit, currentLimitVal, accelLimitVal, decelLimitVal,
                        // Left motor link quality
                        leftLinkQuality, leftTelHz, leftTelAge,
                        leftDropRate, leftCmdSent, leftTelRx, leftHbSuccess, leftRttMs,
                        // Right motor link quality
                        rightLinkQuality, rightTelHz, rightTelAge,
                        rightDropRate, rightCmdSent, rightHbSuccess, rightRttMs,
                        // GPS data
                        gpsConnected, gpsLat, gpsLon, gpsAlt,
                        gpsSpeed, gpsHeading, gpsHAcc,
                        gpsFix, gpsSats, gpsRtk
                    );
                    byte[] data = json.getBytes(StandardCharsets.UTF_8);
                    
                    // Send to all subscribers
                    var it = telemetryClients.iterator();
                    while (it.hasNext()) {
                        Socket client = it.next();
                        try {
                            client.getOutputStream().write(data);
                            client.getOutputStream().flush();
                        } catch (Exception e) {
                            telemetryClients.remove(client);
                        }
                    }
                    
                    // Log to session file (CSV format for compactness) - only when recording is enabled
                    if (sessionLogger != null && sessionLogger.isEnabled() && !sessionLogger.isPaused()) {
                        sessionLogger.logTelemetryCsv(
                            currentLinear, currentAngular, leftWheelVel, rightWheelVel, leftActual, rightActual,
                            inputThrottle, inputSteering, safetyEnabled, motorsReady,
                            leftMotor != null && leftMotor.isConnected(), rightMotor != null && rightMotor.isConnected(),
                            maxLinearSpeed, linearAccel, linearDecel, leftError, rightError, hasError,
                            leftState, rightState, leftVoltage, wheelDiameter, wheelBase,
                            velLimit, currentLimitVal, accelLimitVal, decelLimitVal,
                            leftLinkQuality, leftTelHz, leftTelAge, leftDropRate, leftCmdSent, leftHbSuccess, leftRttMs,
                            rightLinkQuality, rightTelHz, rightTelAge, rightDropRate, rightCmdSent, rightHbSuccess, rightRttMs
                        );
                    }
                    
                    Thread.sleep(1000 / TELEMETRY_HZ);
                } catch (Exception e) { }
            }
        }, "telemetry-pub");
        t.setDaemon(true);
        t.start();
    }

    // ==================== MOTOR UDP TELEMETRY (PICO -> JETSON) ====================

    static void startMotorUdpTelemetryListener() {
        Thread t = new Thread(() -> {
            System.out.println("📡 Starting motor UDP telemetry listener on port " + MOTOR_UDP_TELEMETRY_PORT + "...");
            try (java.net.DatagramSocket sock = new java.net.DatagramSocket(MOTOR_UDP_TELEMETRY_PORT)) {
                sock.setSoTimeout(500);
                sock.setReceiveBufferSize(1 << 20); // 1MB buffer to avoid drops under burst

                byte[] buf = new byte[512];
                java.net.DatagramPacket packet = new java.net.DatagramPacket(buf, buf.length);

                System.out.println("📡 Motor UDP telemetry listening on port " + MOTOR_UDP_TELEMETRY_PORT);

                long lastDebugLog = 0;
                long packetsReceived = 0;
                
                while (running) {
                    try {
                        sock.receive(packet);
                        String srcIp = packet.getAddress().getHostAddress();
                        packetsReceived++;
                        
                        // Extract node ID from packet to match motor (more reliable than source IP due to NAT)
                        String nodeId = extractNodeIdFromPacket(packet.getData(), packet.getLength());
                        
                        // Debug log every 5 seconds
                        if (System.currentTimeMillis() - lastDebugLog > 5000) {
                            System.out.println("   📡 UDP telem: " + packetsReceived + " packets, last from " + srcIp + 
                                " nodeId=" + nodeId +
                                ", left=" + (leftMotor != null ? leftMotor.nodeId : "null") + 
                                ", right=" + (rightMotor != null ? rightMotor.nodeId : "null"));
                            lastDebugLog = System.currentTimeMillis();
                        }

                        // Match by node ID first (handles NAT), fallback to IP
                        Motor m = null;
                        if (nodeId != null) {
                            if (leftMotor != null && nodeId.equals(leftMotor.nodeId)) m = leftMotor;
                            else if (rightMotor != null && nodeId.equals(rightMotor.nodeId)) m = rightMotor;
                        }
                        // Fallback to IP matching if node ID didn't match
                        if (m == null) {
                            // Debug: log once per source IP to understand matching
                            if (packetsReceived <= 2) {
                                System.out.println("   🔍 UDP match debug: srcIp='" + srcIp + "' leftIp='" + 
                                    (leftMotor != null ? leftMotor.ip : "null") + "' rightIp='" + 
                                    (rightMotor != null ? rightMotor.ip : "null") + "'");
                            }
                            if (leftMotor != null && leftMotor.ip.equals(srcIp)) m = leftMotor;
                            else if (rightMotor != null && rightMotor.ip.equals(srcIp)) m = rightMotor;
                        }
                        if (m == null) {
                            // First packet from unknown node - try to auto-assign
                            if (nodeId != null) {
                                if (leftMotor != null && leftMotor.nodeId == null) {
                                    leftMotor.nodeId = nodeId;
                                    System.out.println("   📡 LEFT: Auto-assigned nodeId=" + nodeId + " from UDP");
                                    m = leftMotor;
                                } else if (rightMotor != null && rightMotor.nodeId == null) {
                                    rightMotor.nodeId = nodeId;
                                    System.out.println("   📡 RIGHT: Auto-assigned nodeId=" + nodeId + " from UDP");
                                    m = rightMotor;
                                }
                            }
                        }
                        if (m == null) continue;  // Still unknown, skip

                        processMotorTelemetryPacket(m, packet.getData(), packet.getLength());
                    } catch (java.net.SocketTimeoutException e) {
                        // normal
                    } catch (Exception e) {
                        if (running) {
                            System.err.println("⚠️ Motor UDP telemetry error: " + e.getMessage());
                        }
                    }
                }
            } catch (Exception e) {
                if (running) {
                    System.out.println("❌ UDP LISTENER FAILED: " + e.getMessage());
                    System.err.println("❌ Failed to start motor UDP telemetry listener: " + e.getMessage());
                    e.printStackTrace();
                }
            }

            System.out.println("🔄 Motor UDP telemetry listener stopped");
        }, "motor-udp-telemetry");
        t.setDaemon(true);
        t.start();
    }

    /** Extract node ID from UDP telemetry packet (e.g., "pico-68F5" from topic "pico-68F5/motor/telemetry") */
    static String extractNodeIdFromPacket(byte[] data, int len) {
        if (len < OneTouchCodec.HEADER_SIZE + 2) return null;
        
        ByteBuffer bb = ByteBuffer.wrap(data, 0, len).order(ByteOrder.BIG_ENDIAN);
        short magic = bb.getShort();
        if (magic != OneTouchCodec.FRAME_MAGIC) return null;
        
        bb.get(); // msgType
        bb.get(); // flags
        int payloadLen = bb.getShort() & 0xFFFF;
        if (bb.remaining() < payloadLen || payloadLen < 2) return null;
        
        int topicLen = bb.get() & 0xFF;
        if (topicLen < 1 || bb.remaining() < topicLen) return null;
        
        byte[] topicBytes = new byte[topicLen];
        bb.get(topicBytes);
        String topic = new String(topicBytes);
        
        // Topic format: "pico-XXXX/motor/telemetry" - extract "pico-XXXX"
        int slashIdx = topic.indexOf('/');
        if (slashIdx > 0) {
            return topic.substring(0, slashIdx);
        }
        return topic;
    }
    
    static void processMotorTelemetryPacket(Motor m, byte[] data, int len) {
        if (len < OneTouchCodec.HEADER_SIZE) return;

        ByteBuffer bb = ByteBuffer.wrap(data, 0, len).order(ByteOrder.BIG_ENDIAN);
        short magic = bb.getShort();
        if (magic != OneTouchCodec.FRAME_MAGIC) return;

        int msgType = bb.get() & 0xFF;
        bb.get(); // flags
        int payloadLen = bb.getShort() & 0xFFFF;
        if (msgType != OneTouchCodec.MessageType.TELEMETRY.value) return;
        if (bb.remaining() < payloadLen) return;

        byte[] payload = new byte[payloadLen];
        bb.get(payload);

        if (payloadLen <= 1) return;
        int topicLen = payload[0] & 0xFF;
        int dataOffset = 1 + topicLen;
        int dataLen = payloadLen - dataOffset;
        if (dataLen < 44) return;

        ByteBuffer pb = ByteBuffer.wrap(payload, dataOffset, dataLen).order(ByteOrder.LITTLE_ENDIAN);
        pb.getLong(); // timestamp (8)
        float actualVelocity = pb.getFloat(); // velocity (4)
        pb.getFloat(); // position (4)
        pb.getFloat(); // torque (4)
        pb.getFloat(); // current (4)
        pb.getFloat(); // temperature (4)
        float busVoltage = pb.getFloat(); // busVoltage (4)
        int errorFlags = pb.getInt(); // errorFlags (4)
        int seq = pb.getInt(); // sequence (4)
        int motorState = pb.get() & 0xFF; // state (1)
        pb.get(); // control_mode (1)
        pb.getShort(); // reserved (2)

        float velLimit = m.velLimit;
        float currentLimit = m.currentLimit;
        float accelLimit = m.accelLimit;
        float decelLimit = m.decelLimit;
        if (dataLen >= 60) {
            velLimit = pb.getFloat();
            currentLimit = pb.getFloat();
            accelLimit = pb.getFloat();
            decelLimit = pb.getFloat();
        }

        // Apply atomically-ish (volatiles)
        m.actualVelocity = actualVelocity;
        m.busVoltage = busVoltage;
        m.errorFlags = errorFlags;
        m.motorState = motorState;
        m.velLimit = velLimit;
        m.currentLimit = currentLimit;
        m.accelLimit = accelLimit;
        m.decelLimit = decelLimit;

        long now = System.currentTimeMillis();
        m.telemetryReceived++;
        m.lastTelemetryTime = now;

        // Command-to-telemetry RTT estimate (only meaningful shortly after a command)
        if (m.lastCommandSendTime > 0) {
            long timeSinceCmd = now - m.lastCommandSendTime;
            if (timeSinceCmd > 0 && timeSinceCmd < 100) {
                m.avgCommandRttMs = m.avgCommandRttMs * 0.8 + timeSinceCmd * 0.2;
            }
            if (timeSinceCmd > 200) {
                m.avgCommandRttMs = 0; // avoid stale RTT when idle
            }
        }

        if (m.lastTelemetrySeq >= 0 && seq > m.lastTelemetrySeq + 1) {
            m.telemetryDropped += (seq - m.lastTelemetrySeq - 1);
        }
        m.lastTelemetrySeq = seq;

        // Hz window
        if (m.telemetryWindowStart == 0) m.telemetryWindowStart = now;
        m.telemetryWindowCount++;
        if (now - m.telemetryWindowStart >= 1000) {
            m.telemetryHz = m.telemetryWindowCount * 1000.0 / (now - m.telemetryWindowStart);
            m.telemetryWindowStart = now;
            m.telemetryWindowCount = 0;
        }
    }
    
    // ==================== DISCOVERY ====================
    
    static List<String> discoverMotors() {
        List<String> motors = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        
        try (DatagramSocket socket = new DatagramSocket(DISCOVERY_PORT)) {
            socket.setSoTimeout(3000);
            byte[] buf = new byte[512];
            
            System.out.println("   Listening for motor controller beacons (3 sec)...");
            long deadline = System.currentTimeMillis() + 3000;
            
            while (System.currentTimeMillis() < deadline) {
                try {
                    DatagramPacket packet = new DatagramPacket(buf, buf.length);
                    socket.receive(packet);
                    
                    String ip = packet.getAddress().getHostAddress();
                    if (seen.contains(ip)) continue;
                    seen.add(ip);
                    
                    // Parse beacon to check service type
                    String data = new String(packet.getData(), 0, packet.getLength(), StandardCharsets.UTF_8);
                    
                    // Check for motor-controller service type
                    // Beacon format varies - check both binary and text formats
                    boolean isMotorController = false;
                    String nodeId = "unknown";
                    
                    // Text beacon format: "ONETOUCH|node-id|service-type|..."
                    if (data.startsWith("ONETOUCH|")) {
                        String[] parts = data.split("\\|");
                        if (parts.length >= 3) {
                            nodeId = parts[1];
                            String serviceType = parts[2];
                            isMotorController = serviceType.equals("motor-controller");
                        }
                    }
                    // Binary beacon - check for "motor-controller" string anywhere
                    else if (data.contains("motor-controller") || data.contains("pico-")) {
                        isMotorController = true;
                        // Try to extract node ID
                        int picoIdx = data.indexOf("pico-");
                        if (picoIdx >= 0) {
                            int end = picoIdx + 9; // "pico-XXXX"
                            if (end <= data.length()) {
                                nodeId = data.substring(picoIdx, Math.min(end, data.length()));
                            }
                        }
                    }
                    
                    if (isMotorController) {
                        motors.add(ip);
                        System.out.println("   ✅ Found motor controller: " + ip + " (" + nodeId + ")");
                    } else {
                        System.out.println("   ⏭️  Ignoring non-motor device: " + ip);
                    }
                    
                } catch (SocketTimeoutException e) {
                    break;
                } catch (Exception e) {
                    // Ignore parse errors, continue discovery
                }
            }
        } catch (Exception e) {
            System.out.println("   Discovery error: " + e.getMessage());
        }
        
        return motors;
    }
    
    // ==================== HELPERS ====================
    
    static float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
    
    /**
     * Decode ODrive S1 error flags into human-readable description.
     * Format: bits 0-15 = axis0.error, bits 16-23 = encoder0.error, bits 24-31 = motor.error
     * 
     * ODrive S1 axis.error bitmask (from firmware odrive_main.h):
     *   0x0001 = ERROR_NONE (not really an error)
     *   0x0002 = OVER_CURRENT
     *   0x0004 = OVER_VOLTAGE  
     *   0x0008 = OVER_TEMP
     *   0x0010 = ENCODER_ERROR (check encoder0.error for details)
     *   0x0020 = MOTOR_DISARMED
     *   0x0040 = MOTOR_FAILED (check motor.error for details)
     *   0x0080 = DC_BUS_OVER_CURRENT
     *   0x0100 = DRIVER_FAULT
     *   0x0200 = ACCELERATION_ERROR
     *   0x0400 = INPUT_OVERSPEED
     *   0x0800 = OVER_TEMP_FET_FILTER
     *   0x1000 = RS485_COMMS_TIMEOUT
     *   0x2000 = RS485_CRC_ERROR
     *   0x4000 = RS485_SPI_FRAME_ERROR
     *   
     * Encoder errors (encoder0.error):
     *   0x04 = ENCODER_INVALID
     *   0x08 = ENCODER_CRC
     *   0x10 = ENCODER_ILLEGAL_HALL_STATE
     *   0x20 = ENCODER_INDEX
     *   0x40 = ENCODER_SPI
     *
     * Motor errors (motor.error):
     *   0x10 = CONTROL_DEADLINE_MISSED
     *   0x400 = CURRENT_SENSE_SATURATION
     */
    static String decodeODriveError(int errorFlags) {
        if (errorFlags == 0 || errorFlags == 1) return "";  // 1 = ERROR_NONE
        
        StringBuilder sb = new StringBuilder();
        int axisErr = errorFlags & 0xFFFF;
        int encErr = (errorFlags >> 16) & 0xFF;
        int motorErr = (errorFlags >> 24) & 0xFF;
        
        // Show raw hex for debugging
        sb.append("[0x").append(Integer.toHexString(axisErr).toUpperCase());
        if (encErr != 0) sb.append(" enc:0x").append(Integer.toHexString(encErr).toUpperCase());
        if (motorErr != 0) sb.append(" mot:0x").append(Integer.toHexString(motorErr).toUpperCase());
        sb.append("] ");
        
        // ODrive S1 axis.error bitmask
        // 0x0001 = ERROR_NONE - skip
        if ((axisErr & 0x0002) != 0) sb.append("OVER_CURRENT ");
        if ((axisErr & 0x0004) != 0) sb.append("OVER_VOLTAGE ");
        if ((axisErr & 0x0008) != 0) sb.append("OVER_TEMP ");
        if ((axisErr & 0x0010) != 0) sb.append("ENCODER_ERROR ");
        if ((axisErr & 0x0020) != 0) sb.append("MOTOR_DISARMED ");
        if ((axisErr & 0x0040) != 0) sb.append("MOTOR_FAILED ");
        if ((axisErr & 0x0080) != 0) sb.append("DC_BUS_OVER_CURRENT ");
        if ((axisErr & 0x0100) != 0) sb.append("DRIVER_FAULT ");
        if ((axisErr & 0x0200) != 0) sb.append("ACCELERATION_ERROR ");
        if ((axisErr & 0x0400) != 0) sb.append("INPUT_OVERSPEED ");
        if ((axisErr & 0x0800) != 0) sb.append("OVER_TEMP_FET ");
        if ((axisErr & 0x1000) != 0) sb.append("RS485_TIMEOUT ");
        if ((axisErr & 0x2000) != 0) sb.append("RS485_CRC ");
        if ((axisErr & 0x4000) != 0) sb.append("RS485_SPI ");
        
        // Encoder errors (encoder0.error) - detail for ENCODER_ERROR
        if ((encErr & 0x04) != 0) sb.append("ENC_INVALID ");
        if ((encErr & 0x08) != 0) sb.append("ENC_CRC ");
        if ((encErr & 0x10) != 0) sb.append("ENC_ILLEGAL_HALL ");
        if ((encErr & 0x20) != 0) sb.append("ENC_INDEX ");
        if ((encErr & 0x40) != 0) sb.append("ENC_SPI ");
        
        // Motor errors (motor.error) - detail for MOTOR_FAILED
        if ((motorErr & 0x10) != 0) sb.append("CONTROL_DEADLINE_MISSED ");
        if ((motorErr & 0x40) != 0) sb.append("CURRENT_SENSE_SAT ");
        
        return sb.toString().trim();
    }
    
    static void stopMotors() {
        System.out.println("🛑 EMERGENCY STOP - Stopping motors...");
        inputThrottle = 0;
        inputSteering = 0;
        currentLinear = 0;
        currentAngular = 0;
        
        // Try multiple times to ensure stop gets through
        for (int attempt = 1; attempt <= 5; attempt++) {
            boolean leftStopped = false, rightStopped = false;
            
            try {
                if (leftMotor != null) {
                    // Try to reconnect if needed (force=true for emergency stop)
                    if (!leftMotor.isConnected()) {
                        System.out.println("   Reconnecting to left motor for emergency stop...");
                        leftMotor.reconnect(true);
                    }
                    if (leftMotor.isConnected()) {
                        leftMotor.setVelocity(0);
                        leftStopped = true;
                    }
                }
            } catch (Exception e) {
                System.err.println("   Left motor stop attempt " + attempt + " failed: " + e.getMessage());
            }
            
            try {
                if (rightMotor != null) {
                    // Try to reconnect if needed (force=true for emergency stop)
                    if (!rightMotor.isConnected()) {
                        System.out.println("   Reconnecting to right motor for emergency stop...");
                        rightMotor.reconnect(true);
                    }
                    if (rightMotor.isConnected()) {
                        rightMotor.setVelocity(0);
                        rightStopped = true;
                    }
                }
            } catch (Exception e) {
                System.err.println("   Right motor stop attempt " + attempt + " failed: " + e.getMessage());
            }
            
            if (leftStopped && rightStopped) {
                System.out.println("   ✅ Both motors stopped on attempt " + attempt);
                break;
            }
            
            // Brief pause between attempts
            try { Thread.sleep(100); } catch (InterruptedException e) { break; }
        }
        
        System.out.println("🛑 Emergency stop sequence complete");
    }
    
    static void cleanup() {
        System.out.println("🧹 Cleaning up...");
        
        // Close telemetry clients
        for (Socket client : telemetryClients) {
            try { client.close(); } catch (Exception e) { }
        }
        telemetryClients.clear();
        
        // Close servers
        try {
            if (commandServer != null) {
                commandServer.close();
                System.out.println("   Command server closed");
            }
        } catch (Exception e) { }
        
        try {
            if (telemetryServer != null) {
                telemetryServer.close();
                System.out.println("   Telemetry server closed");
            }
        } catch (Exception e) { }
        
        // Disconnect motors
        if (leftMotor != null) {
            leftMotor.disconnect();
            System.out.println("   Left motor disconnected");
        }
        if (rightMotor != null) {
            rightMotor.disconnect();
            System.out.println("   Right motor disconnected");
        }
        
        // Disconnect GPS
        if (gps != null) {
            try {
                gps.disconnect();
                System.out.println("   GPS disconnected");
            } catch (Exception e) { }
        }
    }
    
    static void printBanner() {
        System.out.println();
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║           🤖 JETSON ROBOT CONTROLLER 🤖                      ║");
        System.out.println("║                                                              ║");
        System.out.println("║   Differential drive orchestrator with smooth control        ║");
        System.out.println("║   Uses OneTouch binary protocol to motor controllers         ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
    }
    
    static void printReady() {
        System.out.println();
        System.out.println("════════════════════════════════════════════════════════════════");
        System.out.println("  🤖 ROBOT READY");
        System.out.println();
        System.out.println("  Command port:   tcp://0.0.0.0:" + COMMAND_PORT);
        System.out.println("  Telemetry port: tcp://0.0.0.0:" + TELEMETRY_PORT);
        System.out.println();
        System.out.println("  Connect from laptop:");
        System.out.println("    nc <jetson-ip> " + COMMAND_PORT);
        System.out.println("    Then type: DRIVE 0.5 0   (forward at 50%)");
        System.out.println("               DRIVE 0 0.5   (turn right)");
        System.out.println("               STOP");
        System.out.println("════════════════════════════════════════════════════════════════");
    }
    
    static void printUsage() {
        System.out.println("Usage: JetsonRobotController [options]");
        System.out.println();
        System.out.println("Options:");
        System.out.println("  --left, -l <ip>         Left motor IP address");
        System.out.println("  --right, -r <ip>        Right motor IP address");
        System.out.println("  --wheel-diameter, -wd   Wheel diameter in meters (default: 0.2032 = 8\")");
        System.out.println("  --wheel-base, -w <m>    Distance between wheels (meters)");
        System.out.println("  --max-speed, -s <v>     Max linear speed (m/s)");
        System.out.println("  --discover, -d          Just discover motors and exit");
        System.out.println("  --help, -h              Show this help");
        System.out.println();
        System.out.println("Examples:");
        System.out.println("  # Auto-discover motors:");
        System.out.println("  java -jar onetouch.jar com.onetouch.robot.JetsonRobotController");
        System.out.println();
        System.out.println("  # Specify motor IPs:");
        System.out.println("  java -jar onetouch.jar com.onetouch.robot.JetsonRobotController \\");
        System.out.println("    --left 10.0.1.119 --right 10.0.1.120");
    }
    
    // ==================== MOTOR CLASS ====================
    
    static class Motor {
        private final String name;
        private final String ip;
        private volatile String nodeId;  // Learned from UDP telemetry (e.g., "pico-68F5")
        private static final int COMMAND_PORT = 5581;
        private static final int TELEMETRY_PORT = 5580;
        
        private Socket socket;
        private OutputStream out;
        private InputStream in;
        private volatile boolean connected = false;
        
        // Telemetry state from Pico
        private volatile int errorFlags = 0;
        private volatile int motorState = 0;
        private volatile float actualVelocity = 0;
        private volatile float busVoltage = 0;
        private volatile long lastReconnectAttempt = 0;
        private static final long RECONNECT_COOLDOWN_MS = 5000;  // 5 seconds between attempts
        
        // ODrive config limits (from extended telemetry)
        private volatile float velLimit = 2.0f;      // Default fallback
        private volatile float currentLimit = 30.0f;
        private volatile float accelLimit = 1.0f;
        private volatile float decelLimit = 2.0f;
        
        // Disconnect logging flag (to avoid spam)
        private volatile boolean disconnectLogged = false;
        
        // === CONNECTION QUALITY METRICS ===
        // Command tracking
        private volatile long commandsSent = 0;
        private volatile long commandsAcked = 0;
        private volatile double avgCommandRttMs = 0;
        private volatile long lastCommandSendTime = 0;
        
        // Telemetry tracking
        private volatile long telemetryReceived = 0;
        private volatile long lastTelemetryTime = 0;
        private volatile int lastTelemetrySeq = -1;
        private volatile long telemetryDropped = 0;
        private volatile double telemetryHz = 0;
        private volatile long telemetryWindowStart = 0;
        private volatile long telemetryWindowCount = 0;
        // Telemetry is delivered via shared UDP listener; no per-motor telemetry socket.
        
        // Heartbeat tracking
        private volatile long heartbeatsSent = 0;
        private volatile long heartbeatsFailed = 0;
        
        // Consecutive failure tracking (don't disconnect on single glitch)
        private volatile int consecutiveFailures = 0;
        private static final int MAX_CONSECUTIVE_FAILURES = 3;
        
        Motor(String name, String ip) {
            this.name = name;
            this.ip = ip;
        }
        
        int getErrorFlags() { return errorFlags; }
        int getMotorState() { return motorState; }
        float getActualVelocity() { return actualVelocity; }
        float getBusVoltage() { return busVoltage; }
        
        // ODrive config getters
        float getVelLimit() { return velLimit; }
        float getCurrentLimit() { return currentLimit; }
        float getAccelLimit() { return accelLimit; }
        float getDecelLimit() { return decelLimit; }
        
        // Connection quality getters
        double getCommandRttMs() { return avgCommandRttMs; }
        double getTelemetryHz() { return telemetryHz; }
        long getTelemetryAge() { return lastTelemetryTime > 0 ? System.currentTimeMillis() - lastTelemetryTime : -1; }
        double getPacketLoss() {
            if (commandsSent == 0) return 0;
            return 100.0 * (commandsSent - commandsAcked) / commandsSent;
        }
        double getTelemetryDropRate() {
            long total = telemetryReceived + telemetryDropped;
            if (total == 0) return 0;
            return 100.0 * telemetryDropped / total;
        }
        long getCommandsSent() { return commandsSent; }
        long getCommandsAcked() { return commandsAcked; }
        long getTelemetryReceived() { return telemetryReceived; }
        double getHeartbeatSuccessRate() {
            if (heartbeatsSent == 0) return 100;
            return 100.0 * (heartbeatsSent - heartbeatsFailed) / heartbeatsSent;
        }
        
        String getLinkQuality() {
            double loss = getPacketLoss();
            double rtt = avgCommandRttMs;
            long age = getTelemetryAge();
            
            // Check for clear disconnection cases
            if (!connected) return "DISCONNECTED";
            if (age < 0 || age > 2000) return "DISCONNECTED";  // No telemetry or very stale
            if (age > 500) return "POOR";
            
            // Connection seems alive, grade on quality
            if (loss > 10 || rtt > 100 || age > 300) return "POOR";
            if (loss > 2 || rtt > 50 || age > 150) return "FAIR";
            if (loss > 0.5 || rtt > 20 || age > 75) return "GOOD";
            return "EXCELLENT";
        }
        
        boolean connect() {
            try {
                // Close any existing socket first (in case of reconnect)
                if (socket != null) {
                    try { socket.close(); } catch (Exception e) {}
                    socket = null;
                    out = null;
                    in = null;
                }
                
                System.out.println("   🔌 " + name + ": Connecting to " + ip + ":" + COMMAND_PORT + "...");
                
                socket = new Socket();
                socket.connect(new InetSocketAddress(ip, COMMAND_PORT), 1500);  // 1.5s connect timeout (was 5s)
                socket.setSoTimeout(1000);  // 1s timeout for initial connection verification
                socket.setTcpNoDelay(true);  // Disable Nagle for immediate sends
                socket.setKeepAlive(true);
                socket.setSendBufferSize(8192);  // Ensure room for commands
                socket.setReceiveBufferSize(8192);  // Room for responses
                out = socket.getOutputStream();
                in = socket.getInputStream();
                
                // Give Arduino time to process the new connection
                // This is critical - Arduino needs time to:
                // 1. Accept the connection in its loop
                // 2. Clean up any stale connection state
                // 3. Reset its frame reader
                Thread.sleep(500);
                
                // Send PING and wait for response to verify connection works
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.PING, 0)));
                out.flush();
                
                // Read response (with timeout) - response is a CommandResponse frame
                // Just verify we got something back
                byte[] respBuf = new byte[64];
                int respLen = 0;
                long deadline = System.currentTimeMillis() + 1000;
                while (System.currentTimeMillis() < deadline) {
                    if (in.available() > 0) {
                        respLen += in.read(respBuf, respLen, respBuf.length - respLen);
                        if (respLen >= 6) break;  // Got at least header
                    }
                    Thread.sleep(10);
                }
                
                if (respLen < 6) {
                    System.err.println("   ⚠️ " + name + ": No PING response, connection may be stale");
                    socket.close();
                    socket = null;
                    return false;
                }
                
                // Connection verified working
                connected = true;
                socket.setSoTimeout(100);  // Normal timeout for operation
                
                // Reset telemetry tracking for fresh connection
                // This prevents isConnected() from immediately detecting "stale" telemetry
                telemetryReceived = 0;
                lastTelemetryTime = System.currentTimeMillis();  // Prevent immediate stale detection
                lastTelemetrySeq = -1;
                telemetryDropped = 0;
                telemetryHz = 0;
                telemetryWindowStart = 0;
                telemetryWindowCount = 0;
                avgCommandRttMs = 0;
                lastCommandSendTime = 0;
                commandsSent = 0;
                commandsAcked = 0;
                heartbeatsSent = 0;
                heartbeatsFailed = 0;
                consecutiveFailures = 0;
                
                // Start drain thread (reads and discards command responses)
                Thread drain = new Thread(() -> {
                    byte[] buf = new byte[256];
                    while (connected && running) {
                        try {
                            if (in != null && in.available() > 0) {
                                in.read(buf);
                            } else {
                                Thread.sleep(10);
                            }
                        } catch (InterruptedException e) {
                            break;
                        } catch (Exception e) { 
                            if (connected && running) {
                                // Only log if not shutting down
                            }
                        }
                    }
                }, name + "-drain");
                drain.setDaemon(true);
                drain.start();
                // Motor telemetry is received via the shared UDP listener (startMotorUdpTelemetryListener()).
                return true;
            } catch (Exception e) {
                System.err.println("   ❌ " + name + ": Connect failed: " + e.getMessage());
                // Clean up any partial state
                try { if (socket != null) socket.close(); } catch (Exception ex) {}
                socket = null;
                out = null;
                in = null;
                return false;
            }
        }
        
        // Telemetry is received via the shared UDP listener (startMotorUdpTelemetryListener()).

        void disconnect() {
            connected = false;
            // Close command socket
            try { if (socket != null) socket.close(); } catch (Exception e) { }
            socket = null;
            out = null;
            in = null;
        }
        
        boolean isConnected() { 
            // Only check socket connection - NOT telemetry health
            // We should still be able to send commands even if telemetry is stale
            if (!connected || socket == null || socket.isClosed()) return false;
            return true;
        }
        
        /** Check if telemetry is being received (separate from connection status) */
        boolean isTelemetryHealthy() {
            if (!connected) return false;
            long telAge = getTelemetryAge();
            // Healthy if we've received telemetry in the last 3 seconds
            return telemetryReceived > 0 && telAge < 3000;
        }
        
        /** Log telemetry warnings (call periodically, handles its own throttling) */
        void checkTelemetryHealth() {
            if (!connected) return;
            long telAge = getTelemetryAge();
            
            // Log stale telemetry warning (but don't disconnect!)
            if (telemetryReceived > 10 && telAge > 3000 && !disconnectLogged) {
                System.out.println("   ⚠️ " + name + ": Telemetry stale (" + telAge + "ms) - commands still being sent");
                disconnectLogged = true;  // Only log once until it recovers
            }
            
            // Recovery: if telemetry comes back, reset the warning flag
            if (telemetryReceived > 10 && telAge < 1000 && disconnectLogged) {
                System.out.println("   ✅ " + name + ": Telemetry recovered");
                disconnectLogged = false;
            }
        }
        
        /** Attempt to reconnect to the motor (with cooldown) */
        boolean reconnect() {
            return reconnect(false);
        }
        
        /** Attempt to reconnect to the motor (with cooldown), forceReconnect ignores running flag for emergency stop */
        boolean reconnect(boolean forceReconnect) {
            if (!running && !forceReconnect) return false;  // Don't reconnect during shutdown (unless forced)
            
            long now = System.currentTimeMillis();
            if (now - lastReconnectAttempt < RECONNECT_COOLDOWN_MS) {
                return false;  // Too soon, skip (non-blocking)
            }
            lastReconnectAttempt = now;
            
            System.out.println("   🔄 " + name + ": Attempting reconnect...");
            disconnect();
            
            // Brief pause to let old socket close cleanly (reduced from 500ms to 100ms)
            try { Thread.sleep(100); } catch (InterruptedException e) { return false; }
            
            if (!running) return false;
            return connect();
        }
        
        private static final long MIN_VELOCITY_INTERVAL_MS = 33;  // Max ~30Hz velocity commands
        private long lastVelocitySendTime = 0;
        private float lastSentVelocity = 0;
        
        void setVelocity(float velocity) {
            if (!isConnected()) return;
            
            // Rate limit velocity commands to prevent overwhelming the Arduino
            // Exception: always send if velocity changed significantly or going to zero
            long now = System.currentTimeMillis();
            boolean significantChange = Math.abs(velocity - lastSentVelocity) > 0.05f;
            boolean stopping = Math.abs(velocity) < 0.01f && Math.abs(lastSentVelocity) >= 0.01f;
            
            if (!significantChange && !stopping && (now - lastVelocitySendTime) < MIN_VELOCITY_INTERVAL_MS) {
                return;  // Skip - too soon and velocity hasn't changed much
            }
            
            try {
                commandsSent++;
                lastCommandSendTime = now;
                lastVelocitySendTime = now;
                lastSentVelocity = velocity;
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.SET_VELOCITY, velocity)));
                out.flush();
                commandsAcked++;
                consecutiveFailures = 0;
            } catch (Exception e) { 
                consecutiveFailures++;
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    System.err.println("   ⚠️ " + name + ": setVelocity failed " + consecutiveFailures + "x: " + e.getMessage());
                    connected = false;
                }
            }
        }
        
        void sendHeartbeat() {
            if (!isConnected()) return;
            try {
                heartbeatsSent++;
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.HEARTBEAT, 0)));
                out.flush();
                consecutiveFailures = 0;  // Reset on success
            } catch (Exception e) { 
                // Heartbeat failed - count consecutive failures
                heartbeatsFailed++;
                consecutiveFailures++;
                if (consecutiveFailures >= MAX_CONSECUTIVE_FAILURES) {
                    System.err.println("   ⚠️ " + name + ": heartbeat failed " + consecutiveFailures + "x: " + e.getMessage());
                    connected = false;
                    disconnectLogged = false;  // Allow re-logging on reconnect failure
                }
            }
        }
        
        void enableSafety() {
            if (!isConnected()) {
                System.err.println("   ⚠️ " + name + ": Cannot enable safety - not connected!");
                return;
            }
            try {
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.ENABLE_SAFETY, 0)));
                out.flush();
            } catch (Exception e) {
                System.err.println("   ⚠️ " + name + ": Failed to enable safety: " + e.getMessage());
            }
        }
        
        void disableSafety() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.DISABLE_SAFETY, 0)));
                out.flush();
            } catch (Exception e) { }
        }
        
        void clearError() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.CLEAR_ERROR, 0)));
                out.flush();
                errorFlags = 0;  // Clear local state
            } catch (Exception e) { }
        }
    }
    
    // ==================== SESSION LOGGER ====================
    
    /**
     * Logs telemetry and events to timestamped files for later playback/analysis.
     * Creates a new log file for each session in the logs/ directory.
     */
    static class SessionLogger {
        private PrintWriter telemetryLog;
        private PrintWriter eventLog;
        private final String sessionId;
        private final long startTime;
        private volatile boolean enabled = false;  // Start disabled by default
        private volatile boolean paused = false;
        
        SessionLogger() {
            this.startTime = System.currentTimeMillis();
            this.sessionId = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss"));
            // Don't initialize files until start() is called
        }

        void start() {
            if (enabled) return;  // Already started

            try {
                // Create logs directory
                Path logDir = Paths.get("logs");
                Files.createDirectories(logDir);
                
                // Create telemetry log (delta-encoded JSONL - only logs changes)
                Path telemetryPath = logDir.resolve("telemetry_" + sessionId + ".djsonl");
                telemetryLog = new PrintWriter(new BufferedWriter(new FileWriter(telemetryPath.toFile())));
                
                // Write header with schema version
                telemetryLog.println("{\"_schema\":\"delta-v1\",\"_fields\":[" +
                    "\"t\",\"linear\",\"angular\",\"leftWheel\",\"rightWheel\",\"leftActual\",\"rightActual\"," +
                    "\"throttle\",\"steering\",\"safety\",\"ready\",\"leftConn\",\"rightConn\"," +
                    "\"maxSpeed\",\"linAccel\",\"linDecel\",\"leftErr\",\"rightErr\",\"hasErr\"," +
                    "\"leftState\",\"rightState\",\"busV\",\"wheelDia\",\"wheelBase\"," +
                    "\"velLim\",\"curLim\",\"accLim\",\"decLim\"," +
                    "\"leftLink\",\"leftTelHz\",\"leftTelAge\",\"leftDropRate\",\"leftCmdSent\",\"leftHbSucc\",\"leftRtt\"," +
                    "\"rightLink\",\"rightTelHz\",\"rightTelAge\",\"rightDropRate\",\"rightCmdSent\",\"rightHbSucc\",\"rightRtt\"]}");
                
                // Create event log (key presses, commands, errors)
                Path eventPath = logDir.resolve("events_" + sessionId + ".jsonl");
                eventLog = new PrintWriter(new BufferedWriter(new FileWriter(eventPath.toFile())));
                
                // Write session header
                String header = String.format("{\"type\":\"session_start\",\"timestamp\":%d,\"sessionId\":\"%s\"}", 
                    startTime, sessionId);
                telemetryLog.println(header);
                eventLog.println(header);
                telemetryLog.flush();
                eventLog.flush();
                
                enabled = true;
                paused = false;
                System.out.println("📝 Session logging started: " + sessionId);
                System.out.println("   Telemetry: " + telemetryPath);
                System.out.println("   Events: " + eventPath);
            } catch (Exception e) {
                System.err.println("⚠️ Failed to initialize session logger: " + e.getMessage());
                enabled = false;
            }
        }

        void stop() {
            if (!enabled) return;

            enabled = false;
            paused = false;

            try {
                if (telemetryLog != null && eventLog != null) {
                    String footer = String.format("{\"type\":\"session_end\",\"timestamp\":%d,\"duration\":%d}",
                        System.currentTimeMillis(), System.currentTimeMillis() - startTime);
                    telemetryLog.println(footer);
                    eventLog.println(footer);
                    telemetryLog.flush();
                    eventLog.flush();
                }
            } catch (Exception e) { }

            close();
            System.out.println("🛑 Session logging stopped");
        }

        void pause() {
            paused = true;
            System.out.println("⏸️ Session logging paused");
        }

        void resume() {
            paused = false;
            System.out.println("▶️ Session logging resumed");
        }

        boolean isEnabled() {
            return enabled;
        }

        boolean isPaused() {
            return paused;
        }
        
        // Previous values for delta encoding
        private Map<String, Object> lastValues = new HashMap<>();
        private long lastLogTime = 0;
        private static final long FORCE_LOG_INTERVAL_MS = 5000; // Force full log every 5s
        
        // Thresholds for float comparison (avoid logging noise)
        private static final float VELOCITY_THRESHOLD = 0.001f;
        private static final float THROTTLE_THRESHOLD = 0.01f;
        private static final float VOLTAGE_THRESHOLD = 0.1f;
        private static final double HZ_THRESHOLD = 0.5;
        private static final double RTT_THRESHOLD = 1.0;
        private static final long IDLE_LOG_INTERVAL_MS = 10000; // Log at most once every 10 seconds when idle
        private long lastIdleLogTime = 0;
        
        void logTelemetryCsv(
            float linear, float angular, float leftWheel, float rightWheel, float leftActual, float rightActual,
            float throttle, float steering, boolean safety, boolean ready,
            boolean leftConn, boolean rightConn,
            float maxSpeed, float linAccel, float linDecel, int leftErr, int rightErr, boolean hasErr,
            int leftState, int rightState, float busV, float wheelDia, float wheelBase,
            float velLim, float curLim, float accLim, float decLim,
            String leftLink, double leftTelHz, long leftTelAge, double leftDropRate, long leftCmdSent, double leftHbSucc, double leftRtt,
            String rightLink, double rightTelHz, long rightTelAge, double rightDropRate, long rightCmdSent, double rightHbSucc, double rightRtt
        ) {
            if (!enabled || paused || telemetryLog == null) return;
            try {
                long elapsed = System.currentTimeMillis() - startTime;
                boolean forceFullLog = (elapsed - lastLogTime) >= FORCE_LOG_INTERVAL_MS || lastValues.isEmpty();

                // Check if robot is idle (no throttle/steering, low velocities)
                boolean isIdle = Math.abs(throttle) < 0.05f && Math.abs(steering) < 0.05f &&
                                Math.abs(linear) < 0.01f && Math.abs(angular) < 0.01f &&
                                Math.abs(leftWheel) < 0.01f && Math.abs(rightWheel) < 0.01f;

                // If idle and no significant changes, only log every 10 seconds
                if (isIdle && !forceFullLog && (elapsed - lastIdleLogTime) < IDLE_LOG_INTERVAL_MS) {
                    return;
                }
                
                StringBuilder sb = new StringBuilder();
                sb.append("{\"t\":").append(elapsed);
                
                // Helper to add changed values
                int changes = 0;
                changes += addIfChanged(sb, "linear", linear, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "angular", angular, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "leftWheel", leftWheel, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "rightWheel", rightWheel, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "leftActual", leftActual, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "rightActual", rightActual, VELOCITY_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "throttle", throttle, THROTTLE_THRESHOLD, forceFullLog);
                changes += addIfChanged(sb, "steering", steering, THROTTLE_THRESHOLD, forceFullLog);
                changes += addIfChangedBool(sb, "safety", safety, forceFullLog);
                changes += addIfChangedBool(sb, "ready", ready, forceFullLog);
                changes += addIfChangedBool(sb, "leftConn", leftConn, forceFullLog);
                changes += addIfChangedBool(sb, "rightConn", rightConn, forceFullLog);
                changes += addIfChanged(sb, "maxSpeed", maxSpeed, 0.01f, forceFullLog);
                changes += addIfChanged(sb, "linAccel", linAccel, 0.1f, forceFullLog);
                changes += addIfChanged(sb, "linDecel", linDecel, 0.1f, forceFullLog);
                changes += addIfChangedInt(sb, "leftErr", leftErr, forceFullLog);
                changes += addIfChangedInt(sb, "rightErr", rightErr, forceFullLog);
                changes += addIfChangedBool(sb, "hasErr", hasErr, forceFullLog);
                changes += addIfChangedInt(sb, "leftState", leftState, forceFullLog);
                changes += addIfChangedInt(sb, "rightState", rightState, forceFullLog);
                changes += addIfChanged(sb, "busV", busV, VOLTAGE_THRESHOLD, forceFullLog);
                // Config rarely changes - only log on force
                if (forceFullLog) {
                    changes += addIfChanged(sb, "wheelDia", wheelDia, 0.0001f, true);
                    changes += addIfChanged(sb, "wheelBase", wheelBase, 0.0001f, true);
                    changes += addIfChanged(sb, "velLim", velLim, 0.01f, true);
                    changes += addIfChanged(sb, "curLim", curLim, 0.1f, true);
                    changes += addIfChanged(sb, "accLim", accLim, 0.01f, true);
                    changes += addIfChanged(sb, "decLim", decLim, 0.01f, true);
                }
                changes += addIfChangedStr(sb, "leftLink", leftLink, forceFullLog);
                changes += addIfChangedDouble(sb, "leftTelHz", leftTelHz, HZ_THRESHOLD, forceFullLog);
                changes += addIfChangedLong(sb, "leftTelAge", leftTelAge, 100, forceFullLog);
                changes += addIfChangedDouble(sb, "leftDropRate", leftDropRate, 0.1, forceFullLog);
                changes += addIfChangedLong(sb, "leftCmdSent", leftCmdSent, 10, forceFullLog);
                changes += addIfChangedDouble(sb, "leftHbSucc", leftHbSucc, 1.0, forceFullLog);
                changes += addIfChangedDouble(sb, "leftRtt", leftRtt, RTT_THRESHOLD, forceFullLog);
                changes += addIfChangedStr(sb, "rightLink", rightLink, forceFullLog);
                changes += addIfChangedDouble(sb, "rightTelHz", rightTelHz, HZ_THRESHOLD, forceFullLog);
                changes += addIfChangedLong(sb, "rightTelAge", rightTelAge, 100, forceFullLog);
                changes += addIfChangedDouble(sb, "rightDropRate", rightDropRate, 0.1, forceFullLog);
                changes += addIfChangedLong(sb, "rightCmdSent", rightCmdSent, 10, forceFullLog);
                changes += addIfChangedDouble(sb, "rightHbSucc", rightHbSucc, 1.0, forceFullLog);
                changes += addIfChangedDouble(sb, "rightRtt", rightRtt, RTT_THRESHOLD, forceFullLog);
                
                sb.append("}");
                
                // Only write if something changed (or forced)
                if (changes > 0 || forceFullLog) {
                    telemetryLog.println(sb.toString());
                    lastLogTime = elapsed;
                    lastIdleLogTime = elapsed;  // Update idle log time whenever we log
                }
                
                // Flush periodically
                if (elapsed % 500 < 50) telemetryLog.flush();
            } catch (Exception e) { /* ignore logging errors */ }
        }
        
        private int addIfChanged(StringBuilder sb, String key, float val, float threshold, boolean force) {
            Float last = (Float) lastValues.get(key);
            if (force || last == null || Math.abs(val - last) > threshold) {
                sb.append(",\"").append(key).append("\":").append(String.format(Locale.US, "%.3f", val));
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        private int addIfChangedDouble(StringBuilder sb, String key, double val, double threshold, boolean force) {
            Double last = (Double) lastValues.get(key);
            if (force || last == null || Math.abs(val - last) > threshold) {
                sb.append(",\"").append(key).append("\":").append(String.format(Locale.US, "%.1f", val));
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        private int addIfChangedInt(StringBuilder sb, String key, int val, boolean force) {
            Integer last = (Integer) lastValues.get(key);
            if (force || last == null || val != last) {
                sb.append(",\"").append(key).append("\":").append(val);
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        private int addIfChangedLong(StringBuilder sb, String key, long val, long threshold, boolean force) {
            Long last = (Long) lastValues.get(key);
            if (force || last == null || Math.abs(val - last) > threshold) {
                sb.append(",\"").append(key).append("\":").append(val);
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        private int addIfChangedBool(StringBuilder sb, String key, boolean val, boolean force) {
            Boolean last = (Boolean) lastValues.get(key);
            if (force || last == null || val != last) {
                sb.append(",\"").append(key).append("\":").append(val);
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        private int addIfChangedStr(StringBuilder sb, String key, String val, boolean force) {
            String last = (String) lastValues.get(key);
            if (force || last == null || !val.equals(last)) {
                sb.append(",\"").append(key).append("\":\"").append(val).append("\"");
                lastValues.put(key, val);
                return 1;
            }
            return 0;
        }
        
        void logEvent(String eventType, String details) {
            if (!enabled || eventLog == null) return;
            try {
                long elapsed = System.currentTimeMillis() - startTime;
                String json = String.format("{\"t\":%d,\"type\":\"%s\",\"details\":\"%s\"}", 
                    elapsed, eventType, details.replace("\"", "\\\""));
                eventLog.println(json);
                eventLog.flush();
            } catch (Exception e) { /* ignore logging errors */ }
        }
        
        // Track last logged command to avoid spam
        private float lastLoggedThrottle = 0;
        private float lastLoggedSteering = 0;
        private long lastCommandLogTime = 0;
        
        void logCommand(String command, float throttle, float steering) {
            if (!enabled || eventLog == null) return;
            
            // Only log if command changed significantly or it's been a while
            boolean throttleChanged = Math.abs(throttle - lastLoggedThrottle) > 0.05f;
            boolean steeringChanged = Math.abs(steering - lastLoggedSteering) > 0.05f;
            boolean isStop = "STOP".equals(command);
            long now = System.currentTimeMillis();
            boolean timeElapsed = (now - lastCommandLogTime) > 1000; // At most 1 Hz when holding steady
            
            if (!throttleChanged && !steeringChanged && !isStop && !timeElapsed) {
                return; // Skip logging - no significant change
            }
            
            lastLoggedThrottle = throttle;
            lastLoggedSteering = steering;
            lastCommandLogTime = now;
            
            try {
                long elapsed = now - startTime;
                String json = String.format(Locale.US, "{\"t\":%d,\"type\":\"command\",\"cmd\":\"%s\",\"throttle\":%.3f,\"steering\":%.3f}", 
                    elapsed, command, throttle, steering);
                eventLog.println(json);
            } catch (Exception e) { /* ignore logging errors */ }
        }
        
        void close() {
            if (telemetryLog != null) {
                try {
                    String footer = String.format("{\"type\":\"session_end\",\"timestamp\":%d,\"duration\":%d}", 
                        System.currentTimeMillis(), System.currentTimeMillis() - startTime);
                    telemetryLog.println(footer);
                    eventLog.println(footer);
                    telemetryLog.close();
                    eventLog.close();
                    System.out.println("📝 Session logs saved");
                } catch (Exception e) { }
            }
        }
    }
    
    private static SessionLogger sessionLogger;
    
    // === Coverage Mode Methods ===
    
    private static GpsBoundary parseBoundaryJson(String json) {
        // Parse JSON format: {"points":[[lat1,lon1],[lat2,lon2],...]}
        java.util.List<double[]> points = new java.util.ArrayList<>();
        
        // Extract points array
        int start = json.indexOf("[[");
        int end = json.lastIndexOf("]]");
        if (start < 0 || end < 0) {
            throw new IllegalArgumentException("No points array found");
        }
        
        String pointsStr = json.substring(start + 1, end + 1);
        // Split by ],[
        String[] pointPairs = pointsStr.split("\\],\\[");
        
        for (String pair : pointPairs) {
            pair = pair.replaceAll("[\\[\\]]", "").trim();
            String[] coords = pair.split(",");
            if (coords.length >= 2) {
                double lat = Double.parseDouble(coords[0].trim());
                double lon = Double.parseDouble(coords[1].trim());
                points.add(new double[]{lat, lon});
            }
        }
        
        if (points.size() < 3) {
            throw new IllegalArgumentException("Need at least 3 points");
        }
        
        return GpsBoundary.polygon(points);
    }
    
    private static void startCoverageMode(float speed) {
        if (currentBoundary == null) {
            System.out.println("❌ Cannot start coverage: no boundary set!");
            return;
        }
        if (gps == null) {
            System.out.println("❌ Cannot start coverage: GPS not connected!");
            return;
        }
        
        coverageSpeed = Math.max(0.1f, Math.min(1.0f, speed));
        coverageRunning = true;
        
        // Create coverage mode with callbacks
        coverageMode = new RandomCoverageMode(currentBoundary);
        coverageMode.setDriveSpeed(coverageSpeed);
        coverageMode.setTurnSpeed(1.0);        // Full speed turning (was 0.4 - too slow)
        coverageMode.setBoundaryMargin(0.5);   // Smaller margin for small boundaries (was 2.0m)
        
        // Set GPS supplier - returns [lat, lon]
        coverageMode.setGpsSupplier(() -> {
            if (lastGpsPosition != null) {
                return new double[]{lastGpsPosition.getLatitude(), lastGpsPosition.getLongitude()};
            }
            return null;
        });
        
        // Set drive command callback - updates input throttle/steering
        coverageMode.setDriveCommand((throttle, steering) -> {
            if (coverageRunning) {
                inputThrottle = throttle;
                inputSteering = steering;
                lastCommandTime = System.currentTimeMillis();  // Keep watchdog happy
            }
        });
        
        // Callback when boundary is hit
        coverageMode.onBoundaryHit(() -> {
            System.out.println("📍 Coverage: boundary approached, turning...");
        });
        
        // Start the coverage mode
        coverageMode.start();
        System.out.println("🤖 Coverage mode started at " + (coverageSpeed * 100) + "% speed");
    }
    
    private static void stopCoverageMode() {
        coverageRunning = false;
        if (coverageMode != null) {
            coverageMode.stop();
            coverageMode = null;
        }
        // Stop the robot
        inputThrottle = 0;
        inputSteering = 0;
        System.out.println("🛑 Coverage mode stopped by command");
    }
}

