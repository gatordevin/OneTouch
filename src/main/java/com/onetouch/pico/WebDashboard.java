package com.onetouch.pico;

import com.onetouch.pico.OneTouchCodec.*;
import com.sun.net.httpserver.*;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Web-based dashboard for controlling motors with keyboard.
 * 
 * Features smooth acceleration/deceleration and arcade-style mixing.
 * 
 * Run:
 *   gradlew run -PmainClass=com.onetouch.pico.WebDashboard --args="10.0.1.119"
 *   
 * Then open: http://localhost:8080
 */
public class WebDashboard {
    
    private static final int WEB_PORT = 8080;
    private static final int COMMAND_PORT = 5581;
    private static final int TELEMETRY_PORT = 5580;
    
    // Motor connections
    private static Motor leftMotor;
    private static Motor rightMotor;
    
    // ==================== SMOOTH CONTROL ====================
    
    // Input state (from keyboard) - values from -1 to +1
    private static volatile float inputThrottle = 0;  // Forward/backward
    private static volatile float inputSteering = 0;  // Left/right turn
    
    // Current actual velocities (smoothed)
    private static volatile float currentLeft = 0;
    private static volatile float currentRight = 0;
    
    // Control parameters
    private static volatile float maxSpeed = 1.5f;      // turns/sec at full throttle
    private static volatile float acceleration = 3.0f;  // turns/sec² - how fast to speed up
    private static volatile float deceleration = 5.0f;  // turns/sec² - how fast to slow down (braking)
    private static volatile float turnRatio = 0.7f;     // How much turning reduces inside wheel
    
    private static volatile boolean running = true;
    private static volatile boolean safetyEnabled = true;
    
    // SSE clients
    private static final List<HttpExchange> sseClients = new CopyOnWriteArrayList<>();
    
    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.out.println("Usage: WebDashboard <motor1-ip> [motor2-ip]");
            System.out.println("  One motor:  WebDashboard 10.0.1.119");
            System.out.println("  Two motors: WebDashboard 10.0.1.119 10.0.1.120");
            return;
        }
        
        String motor1Ip = args[0];
        String motor2Ip = args.length > 1 ? args[1] : null;
        
        System.out.println();
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║           🌐 ONETOUCH WEB DASHBOARD 🌐                        ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        
        // Connect to motors
        System.out.println("🔌 Connecting to motor(s)...");
        
        leftMotor = new Motor("LEFT", motor1Ip);
        if (!leftMotor.connect()) {
            System.out.println("❌ Failed to connect to motor at " + motor1Ip);
            return;
        }
        System.out.println("✅ Left motor connected: " + motor1Ip);
        
        if (motor2Ip != null) {
            rightMotor = new Motor("RIGHT", motor2Ip);
            if (rightMotor.connect()) {
                System.out.println("✅ Right motor connected: " + motor2Ip);
            } else {
                System.out.println("⚠️ Right motor failed, single motor mode");
                rightMotor = null;
            }
        }
        
        // Enable safety
        if (leftMotor != null) leftMotor.enableSafety();
        if (rightMotor != null) rightMotor.enableSafety();
        
        // Start background threads
        startHeartbeatThread();
        startControlThread();
        startTelemetryBroadcast();
        
        // Start web server
        HttpServer server = HttpServer.create(new InetSocketAddress(WEB_PORT), 0);
        server.createContext("/", WebDashboard::handleRoot);
        server.createContext("/api/command", WebDashboard::handleCommand);
        server.createContext("/api/telemetry", WebDashboard::handleTelemetrySSE);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();
        
        System.out.println();
        System.out.println("🌐 Dashboard running at: http://localhost:" + WEB_PORT);
        System.out.println("   Open this URL in your browser!");
        System.out.println();
        System.out.println("Press Ctrl+C to stop...");
        
        // Open browser automatically
        try {
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                Runtime.getRuntime().exec("cmd /c start http://localhost:" + WEB_PORT);
            }
        } catch (Exception e) {
            // Ignore - user can open manually
        }
        
        // Keep running
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            running = false;
            stopAllMotors();
            if (leftMotor != null) leftMotor.disconnect();
            if (rightMotor != null) rightMotor.disconnect();
            server.stop(0);
        }));
        
        Thread.currentThread().join();
    }
    
    // ==================== HTTP Handlers ====================
    
    static void handleRoot(HttpExchange exchange) throws IOException {
        String html = generateDashboardHTML();
        byte[] response = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    static void handleCommand(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            exchange.close();
            return;
        }
        
        // Read command
        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        processCommand(body);
        
        // Response
        String response = "{\"ok\":true}";
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, response.length());
        exchange.getResponseBody().write(response.getBytes());
        exchange.close();
    }
    
    static void handleTelemetrySSE(HttpExchange exchange) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
        exchange.getResponseHeaders().set("Cache-Control", "no-cache");
        exchange.getResponseHeaders().set("Connection", "keep-alive");
        exchange.getResponseHeaders().set("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, 0);
        
        sseClients.add(exchange);
    }
    
    static void processCommand(String body) {
        try {
            // Parse simple JSON manually
            String cmd = extractJson(body, "cmd");
            
            // Parse continuous input values if provided
            String throttleStr = extractJson(body, "throttle");
            String steeringStr = extractJson(body, "steering");
            
            if (!throttleStr.isEmpty() && !steeringStr.isEmpty()) {
                // Continuous arcade input from joystick/smooth control
                inputThrottle = Float.parseFloat(throttleStr);
                inputSteering = Float.parseFloat(steeringStr);
                return;
            }
            
            // Discrete keyboard commands
            switch (cmd) {
                // Arcade-style inputs (throttle + steering)
                case "forward" -> inputThrottle = 1.0f;
                case "backward" -> inputThrottle = -1.0f;
                case "left" -> inputSteering = -1.0f;
                case "right" -> inputSteering = 1.0f;
                case "stop" -> { inputThrottle = 0; inputSteering = 0; }
                case "releaseThrottle" -> inputThrottle = 0;
                case "releaseSteering" -> inputSteering = 0;
                
                // Direct motor control (tank-style)
                case "leftFwd" -> inputThrottle = 0.5f;  // Just move forward slowly
                case "leftBack" -> inputThrottle = -0.5f;
                case "rightFwd" -> inputThrottle = 0.5f;
                case "rightBack" -> inputThrottle = -0.5f;
                
                // Settings
                case "speedUp" -> maxSpeed = Math.min(3.0f, maxSpeed + 0.25f);
                case "speedDown" -> maxSpeed = Math.max(0.25f, maxSpeed - 0.25f);
                case "accelUp" -> acceleration = Math.min(10.0f, acceleration + 0.5f);
                case "accelDown" -> acceleration = Math.max(0.5f, acceleration - 0.5f);
                
                default -> {
                    // Handle slider commands like "speedSet:1.5"
                    if (cmd.startsWith("speedSet:")) {
                        maxSpeed = Float.parseFloat(cmd.substring(9));
                    } else if (cmd.startsWith("accelSet:")) {
                        acceleration = Float.parseFloat(cmd.substring(9));
                    } else if (cmd.startsWith("decelSet:")) {
                        deceleration = Float.parseFloat(cmd.substring(9));
                    }
                }
                
                case "toggleSafety" -> {
                    safetyEnabled = !safetyEnabled;
                    if (safetyEnabled) {
                        if (leftMotor != null) leftMotor.enableSafety();
                        if (rightMotor != null) rightMotor.enableSafety();
                    } else {
                        if (leftMotor != null) leftMotor.disableSafety();
                        if (rightMotor != null) rightMotor.disableSafety();
                    }
                }
                
                case "estop" -> {
                    inputThrottle = 0;
                    inputSteering = 0;
                    currentLeft = 0;
                    currentRight = 0;
                    if (leftMotor != null) leftMotor.estop();
                    if (rightMotor != null) rightMotor.estop();
                }
            }
            
        } catch (Exception e) {
            System.out.println("Command error: " + e.getMessage());
        }
    }
    
    static String extractJson(String json, String key) {
        int idx = json.indexOf("\"" + key + "\"");
        if (idx < 0) return "";
        int start = json.indexOf("\"", idx + key.length() + 2) + 1;
        int end = json.indexOf("\"", start);
        return json.substring(start, end);
    }
    
    // ==================== Background Threads ====================
    
    static void startHeartbeatThread() {
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    if (safetyEnabled) {
                        // Send heartbeats to keep safety watchdog happy
                        if (leftMotor != null && leftMotor.isConnected()) {
                            leftMotor.sendHeartbeat();
                        }
                        if (rightMotor != null && rightMotor.isConnected()) {
                            rightMotor.sendHeartbeat();
                        }
                    }
                    Thread.sleep(100);  // 10Hz heartbeat
                } catch (Exception e) { /* ignore */ }
            }
        }, "heartbeat");
        t.setDaemon(true);
        t.start();
    }
    
    static void startControlThread() {
        Thread t = new Thread(() -> {
            final float dt = 0.02f;  // 50Hz control loop = 20ms
            float lastLeft = 0, lastRight = 0;
            
            while (running) {
                try {
                    // ==================== ARCADE MIXING ====================
                    // Convert throttle + steering to left/right wheel velocities
                    
                    float throttle = inputThrottle;
                    float steering = inputSteering;
                    
                    // Arcade drive mixing
                    float targetLeft = (throttle + steering) * maxSpeed;
                    float targetRight = (throttle - steering) * maxSpeed;
                    
                    // Clamp to max speed
                    targetLeft = Math.max(-maxSpeed, Math.min(maxSpeed, targetLeft));
                    targetRight = Math.max(-maxSpeed, Math.min(maxSpeed, targetRight));
                    
                    // ==================== SMOOTH RAMPING ====================
                    // Apply acceleration/deceleration limits
                    
                    currentLeft = smoothRamp(currentLeft, targetLeft, dt);
                    currentRight = smoothRamp(currentRight, targetRight, dt);
                    
                    // Dead zone - stop completely if very slow
                    if (Math.abs(currentLeft) < 0.02f && Math.abs(targetLeft) < 0.01f) currentLeft = 0;
                    if (Math.abs(currentRight) < 0.02f && Math.abs(targetRight) < 0.01f) currentRight = 0;
                    
                    // ==================== SEND TO MOTORS ====================
                    // Only send if changed significantly (reduces command spam)
                    
                    boolean shouldSend = Math.abs(currentLeft - lastLeft) > 0.02f || 
                                         Math.abs(currentRight - lastRight) > 0.02f;
                    
                    if (shouldSend) {
                        if (leftMotor != null && leftMotor.isConnected()) {
                            leftMotor.setVelocityFast(currentLeft);
                        }
                        if (rightMotor != null && rightMotor.isConnected()) {
                            rightMotor.setVelocityFast(currentRight);
                        }
                        
                        lastLeft = currentLeft;
                        lastRight = currentRight;
                    }
                    
                    Thread.sleep(20);  // 50Hz control loop
                    
                } catch (Exception e) { 
                    e.printStackTrace();
                }
            }
        }, "control");
        t.setDaemon(true);
        t.start();
    }
    
    /**
     * Smoothly ramp current value toward target with acceleration limits.
     */
    static float smoothRamp(float current, float target, float dt) {
        float diff = target - current;
        
        if (Math.abs(diff) < 0.001f) {
            return target;
        }
        
        // Determine if we're accelerating or decelerating
        float rate;
        if (Math.abs(target) > Math.abs(current) || Math.signum(target) != Math.signum(current)) {
            // Accelerating or changing direction - use acceleration rate
            rate = acceleration;
        } else {
            // Decelerating (coasting down) - use deceleration rate
            rate = deceleration;
        }
        
        // If target is zero (stopping), always use deceleration
        if (Math.abs(target) < 0.01f) {
            rate = deceleration;
        }
        
        float maxChange = rate * dt;
        
        if (diff > maxChange) {
            return current + maxChange;
        } else if (diff < -maxChange) {
            return current - maxChange;
        } else {
            return target;
        }
    }
    
    static void startTelemetryBroadcast() {
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    // Build telemetry JSON with all the smooth control state
                    String json = String.format(Locale.US,
                        "{\"leftVel\":%.3f,\"rightVel\":%.3f,\"maxSpeed\":%.2f," +
                        "\"throttle\":%.2f,\"steering\":%.2f," +
                        "\"accel\":%.1f,\"decel\":%.1f," +
                        "\"safety\":%s,\"leftConnected\":%s,\"rightConnected\":%s}",
                        currentLeft, currentRight, maxSpeed,
                        inputThrottle, inputSteering,
                        acceleration, deceleration,
                        safetyEnabled,
                        leftMotor != null && leftMotor.isConnected(),
                        rightMotor != null && rightMotor.isConnected()
                    );
                    
                    // Send to all SSE clients
                    String sseData = "data: " + json + "\n\n";
                    byte[] bytes = sseData.getBytes(StandardCharsets.UTF_8);
                    
                    Iterator<HttpExchange> it = sseClients.iterator();
                    while (it.hasNext()) {
                        HttpExchange client = it.next();
                        try {
                            client.getResponseBody().write(bytes);
                            client.getResponseBody().flush();
                        } catch (Exception e) {
                            sseClients.remove(client);
                        }
                    }
                    
                    Thread.sleep(50);  // 20Hz update for smoother display
                } catch (Exception e) { /* ignore */ }
            }
        }, "telemetry-broadcast");
        t.setDaemon(true);
        t.start();
    }
    
    static void stopAllMotors() {
        inputThrottle = 0;
        inputSteering = 0;
        if (leftMotor != null) leftMotor.setVelocity(0);
        if (rightMotor != null) rightMotor.setVelocity(0);
    }
    
    // ==================== HTML Dashboard ====================
    
    static String generateDashboardHTML() {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>OneTouch Motor Control</title>
    <style>
        @import url('https://fonts.googleapis.com/css2?family=JetBrains+Mono:wght@400;700&family=Outfit:wght@400;600;700&display=swap');
        
        * { margin: 0; padding: 0; box-sizing: border-box; }
        
        :root {
            --bg: #0d0d12;
            --card: #14141c;
            --card-hover: #1c1c28;
            --accent: #22d97b;
            --accent-glow: rgba(34, 217, 123, 0.3);
            --danger: #f43f5e;
            --warning: #f59e0b;
            --text: #e4e4eb;
            --text-dim: #6b6b80;
            --border: #2a2a3a;
        }
        
        body {
            font-family: 'Outfit', sans-serif;
            background: var(--bg);
            color: var(--text);
            min-height: 100vh;
            overflow-x: hidden;
        }
        
        .container {
            max-width: 1400px;
            margin: 0 auto;
            padding: 20px;
            display: grid;
            grid-template-columns: 1fr 380px;
            gap: 24px;
            min-height: 100vh;
        }
        
        /* Header */
        header {
            grid-column: 1 / -1;
            display: flex;
            justify-content: space-between;
            align-items: center;
            padding-bottom: 20px;
            border-bottom: 1px solid var(--border);
        }
        
        h1 {
            font-size: 1.8rem;
            font-weight: 700;
            background: linear-gradient(135deg, var(--accent) 0%, #1aa35a 100%);
            -webkit-background-clip: text;
            -webkit-text-fill-color: transparent;
        }
        
        .focus-badge {
            padding: 8px 20px;
            border-radius: 100px;
            font-size: 0.85rem;
            font-weight: 600;
            transition: all 0.2s;
        }
        .focus-badge.active { background: var(--accent); color: var(--bg); }
        .focus-badge.inactive { background: var(--danger); color: white; animation: pulse 1s infinite; }
        @keyframes pulse { 50% { opacity: 0.6; } }
        
        /* Cards */
        .card {
            background: var(--card);
            border: 1px solid var(--border);
            border-radius: 16px;
            padding: 24px;
        }
        
        .card-title {
            font-size: 0.75rem;
            text-transform: uppercase;
            letter-spacing: 2px;
            color: var(--text-dim);
            margin-bottom: 20px;
        }
        
        /* Main control area */
        .main-area { display: flex; flex-direction: column; gap: 20px; }
        
        /* Velocity Display - Big gauges */
        .velocity-display {
            display: grid;
            grid-template-columns: 1fr 1fr;
            gap: 30px;
            padding: 30px;
        }
        
        .motor-gauge {
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 15px;
        }
        
        .gauge-ring {
            position: relative;
            width: 180px;
            height: 180px;
        }
        
        .gauge-ring svg {
            transform: rotate(-90deg);
            width: 100%;
            height: 100%;
        }
        
        .gauge-bg {
            fill: none;
            stroke: var(--card-hover);
            stroke-width: 12;
        }
        
        .gauge-fill {
            fill: none;
            stroke: var(--accent);
            stroke-width: 12;
            stroke-linecap: round;
            transition: stroke-dashoffset 0.1s ease, stroke 0.1s ease;
        }
        
        .gauge-fill.negative { stroke: var(--danger); }
        
        .gauge-center {
            position: absolute;
            top: 50%;
            left: 50%;
            transform: translate(-50%, -50%);
            text-align: center;
        }
        
        .gauge-value {
            font-family: 'JetBrains Mono', monospace;
            font-size: 2.5rem;
            font-weight: 700;
            color: var(--accent);
            line-height: 1;
        }
        
        .gauge-value.negative { color: var(--danger); }
        
        .gauge-unit {
            font-size: 0.8rem;
            color: var(--text-dim);
            margin-top: 5px;
        }
        
        .gauge-label {
            font-size: 1rem;
            font-weight: 600;
            color: var(--text);
        }
        
        /* Input visualization */
        .input-visual {
            display: flex;
            justify-content: center;
            gap: 40px;
            padding: 20px;
        }
        
        .input-axis {
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 8px;
        }
        
        .axis-label {
            font-size: 0.75rem;
            color: var(--text-dim);
            text-transform: uppercase;
            letter-spacing: 1px;
        }
        
        .axis-bar {
            width: 60px;
            height: 120px;
            background: var(--card-hover);
            border-radius: 8px;
            position: relative;
            overflow: hidden;
        }
        
        .axis-fill {
            position: absolute;
            left: 0;
            right: 0;
            background: var(--accent);
            transition: all 0.05s ease;
        }
        
        .axis-fill.negative { background: var(--danger); }
        
        .axis-center {
            position: absolute;
            left: 0;
            right: 0;
            top: 50%;
            height: 2px;
            background: var(--border);
        }
        
        /* Keyboard */
        .keyboard {
            display: flex;
            flex-direction: column;
            align-items: center;
            gap: 8px;
        }
        
        .key-row { display: flex; gap: 8px; }
        
        .key {
            width: 70px;
            height: 70px;
            background: var(--card-hover);
            border: 2px solid var(--border);
            border-radius: 12px;
            display: flex;
            flex-direction: column;
            align-items: center;
            justify-content: center;
            font-family: 'JetBrains Mono', monospace;
            font-weight: 700;
            font-size: 1.4rem;
            cursor: pointer;
            transition: all 0.08s ease;
            user-select: none;
        }
        
        .key:hover { background: var(--border); transform: translateY(-2px); }
        
        .key.active {
            background: var(--accent);
            color: var(--bg);
            border-color: var(--accent);
            transform: scale(0.95);
            box-shadow: 0 0 30px var(--accent-glow);
        }
        
        .key-hint {
            font-size: 0.6rem;
            color: var(--text-dim);
            font-weight: 400;
            margin-top: 2px;
        }
        
        .key.active .key-hint { color: var(--bg); opacity: 0.7; }
        
        .key.space { width: 200px; }
        
        /* Sidebar */
        .sidebar { display: flex; flex-direction: column; gap: 16px; }
        
        /* Settings sliders */
        .setting-row {
            display: flex;
            justify-content: space-between;
            align-items: center;
            margin-bottom: 16px;
        }
        
        .setting-label { color: var(--text-dim); font-size: 0.9rem; }
        
        .setting-value {
            font-family: 'JetBrains Mono', monospace;
            font-weight: 600;
            color: var(--accent);
        }
        
        .setting-slider {
            width: 100%;
            height: 8px;
            background: var(--card-hover);
            border-radius: 4px;
            appearance: none;
            cursor: pointer;
        }
        
        .setting-slider::-webkit-slider-thumb {
            appearance: none;
            width: 20px;
            height: 20px;
            background: var(--accent);
            border-radius: 50%;
            cursor: pointer;
            box-shadow: 0 0 10px var(--accent-glow);
        }
        
        /* Status */
        .status-grid {
            display: grid;
            gap: 12px;
        }
        
        .status-item {
            display: flex;
            justify-content: space-between;
            padding: 12px 16px;
            background: var(--card-hover);
            border-radius: 10px;
        }
        
        .status-label { color: var(--text-dim); }
        .status-value { font-family: 'JetBrains Mono', monospace; font-weight: 600; }
        .status-value.on { color: var(--accent); }
        .status-value.off { color: var(--danger); }
        .status-value.na { color: var(--warning); }
        
        /* Buttons */
        .btn {
            width: 100%;
            padding: 16px;
            border: none;
            border-radius: 12px;
            font-family: 'Outfit', sans-serif;
            font-size: 1rem;
            font-weight: 700;
            cursor: pointer;
            transition: all 0.15s ease;
            text-transform: uppercase;
            letter-spacing: 1px;
        }
        
        .btn:hover { transform: translateY(-2px); }
        .btn:active { transform: scale(0.98); }
        
        .btn-estop {
            background: linear-gradient(135deg, #f43f5e 0%, #dc2626 100%);
            color: white;
            font-size: 1.2rem;
            padding: 24px;
        }
        
        .btn-estop:hover { box-shadow: 0 0 40px rgba(244, 63, 94, 0.4); }
        
        .btn-secondary {
            background: var(--card-hover);
            color: var(--text);
            border: 1px solid var(--border);
        }
        
        /* Instructions */
        .instructions {
            text-align: center;
            color: var(--text-dim);
            font-size: 0.85rem;
            padding: 16px;
            background: var(--card-hover);
            border-radius: 10px;
        }
        
        kbd {
            background: var(--card);
            padding: 3px 8px;
            border-radius: 6px;
            border: 1px solid var(--border);
            font-family: 'JetBrains Mono', monospace;
            font-size: 0.8rem;
        }
    </style>
</head>
<body>
    <div class="container">
        <header>
            <h1>🎮 OneTouch Tank Drive</h1>
            <div class="focus-badge inactive" id="focusBadge">CLICK TO ENABLE</div>
        </header>
        
        <div class="main-area">
            <div class="card velocity-display">
                <div class="motor-gauge">
                    <div class="gauge-ring">
                        <svg viewBox="0 0 100 100">
                            <circle class="gauge-bg" cx="50" cy="50" r="42"/>
                            <circle class="gauge-fill" id="leftGauge" cx="50" cy="50" r="42" 
                                stroke-dasharray="264" stroke-dashoffset="264"/>
                        </svg>
                        <div class="gauge-center">
                            <div class="gauge-value" id="leftVel">0.00</div>
                            <div class="gauge-unit">t/s</div>
                        </div>
                    </div>
                    <div class="gauge-label">Left Motor</div>
                </div>
                <div class="motor-gauge">
                    <div class="gauge-ring">
                        <svg viewBox="0 0 100 100">
                            <circle class="gauge-bg" cx="50" cy="50" r="42"/>
                            <circle class="gauge-fill" id="rightGauge" cx="50" cy="50" r="42"
                                stroke-dasharray="264" stroke-dashoffset="264"/>
                        </svg>
                        <div class="gauge-center">
                            <div class="gauge-value" id="rightVel">0.00</div>
                            <div class="gauge-unit">t/s</div>
                        </div>
                    </div>
                    <div class="gauge-label">Right Motor</div>
                </div>
            </div>
            
            <div class="card">
                <div class="card-title">Input</div>
                <div class="input-visual">
                    <div class="input-axis">
                        <div class="axis-label">Throttle</div>
                        <div class="axis-bar">
                            <div class="axis-center"></div>
                            <div class="axis-fill" id="throttleBar"></div>
                        </div>
                    </div>
                    <div class="input-axis">
                        <div class="axis-label">Steering</div>
                        <div class="axis-bar" style="transform: rotate(-90deg);">
                            <div class="axis-center"></div>
                            <div class="axis-fill" id="steeringBar"></div>
                        </div>
                    </div>
                </div>
            </div>
            
            <div class="card">
                <div class="card-title">Keyboard</div>
                <div class="keyboard">
                    <div class="key-row">
                        <div class="key" data-key="w" data-throttle="1" data-steering="0">W<span class="key-hint">FWD</span></div>
                    </div>
                    <div class="key-row">
                        <div class="key" data-key="a" data-throttle="0" data-steering="-1">A<span class="key-hint">LEFT</span></div>
                        <div class="key" data-key="s" data-throttle="-1" data-steering="0">S<span class="key-hint">BACK</span></div>
                        <div class="key" data-key="d" data-throttle="0" data-steering="1">D<span class="key-hint">RIGHT</span></div>
                    </div>
                    <div class="key-row">
                        <div class="key space" data-key=" " data-throttle="0" data-steering="0">SPACE<span class="key-hint">STOP</span></div>
                    </div>
                </div>
            </div>
            
            <div class="instructions">
                Hold <kbd>W</kbd><kbd>A</kbd><kbd>S</kbd><kbd>D</kbd> to drive with smooth acceleration • 
                Combine keys for turns while moving • <kbd>SPACE</kbd> to brake
            </div>
        </div>
        
        <div class="sidebar">
            <div class="card">
                <div class="card-title">Max Speed</div>
                <div class="setting-row">
                    <span class="setting-label">Speed</span>
                    <span class="setting-value"><span id="maxSpeedVal">1.50</span> t/s</span>
                </div>
                <input type="range" class="setting-slider" id="maxSpeedSlider" 
                    min="0.25" max="3" step="0.25" value="1.5">
            </div>
            
            <div class="card">
                <div class="card-title">Acceleration</div>
                <div class="setting-row">
                    <span class="setting-label">Accel</span>
                    <span class="setting-value"><span id="accelVal">3.0</span> t/s²</span>
                </div>
                <input type="range" class="setting-slider" id="accelSlider"
                    min="0.5" max="10" step="0.5" value="3">
                <div class="setting-row" style="margin-top: 16px;">
                    <span class="setting-label">Decel (brake)</span>
                    <span class="setting-value"><span id="decelVal">5.0</span> t/s²</span>
                </div>
                <input type="range" class="setting-slider" id="decelSlider"
                    min="1" max="15" step="0.5" value="5">
            </div>
            
            <div class="card">
                <div class="card-title">Status</div>
                <div class="status-grid">
                    <div class="status-item">
                        <span class="status-label">Left Motor</span>
                        <span class="status-value" id="leftStatus">--</span>
                    </div>
                    <div class="status-item">
                        <span class="status-label">Right Motor</span>
                        <span class="status-value" id="rightStatus">--</span>
                    </div>
                    <div class="status-item">
                        <span class="status-label">Safety</span>
                        <span class="status-value" id="safetyStatus">--</span>
                    </div>
                </div>
            </div>
            
            <button class="btn btn-estop" onclick="sendCmd('estop')">⚠️ EMERGENCY STOP</button>
            <button class="btn btn-secondary" onclick="sendCmd('toggleSafety')">🛡️ Toggle Safety</button>
        </div>
    </div>
    
    <script>
        // Input state
        let inputThrottle = 0;
        let inputSteering = 0;
        const keysDown = new Set();
        
        // Smooth input accumulation
        function updateInputFromKeys() {
            let t = 0, s = 0;
            
            if (keysDown.has('w')) t += 1;
            if (keysDown.has('s')) t -= 1;
            if (keysDown.has('a')) s -= 1;
            if (keysDown.has('d')) s += 1;
            
            inputThrottle = t;
            inputSteering = s;
        }
        
        // Send input to server
        async function sendInput() {
            try {
                await fetch('/api/command', {
                    method: 'POST',
                    headers: {'Content-Type': 'application/json'},
                    body: JSON.stringify({
                        throttle: inputThrottle.toString(),
                        steering: inputSteering.toString()
                    })
                });
            } catch (e) {}
        }
        
        async function sendCmd(cmd) {
            try {
                await fetch('/api/command', {
                    method: 'POST',
                    headers: {'Content-Type': 'application/json'},
                    body: JSON.stringify({cmd: cmd})
                });
            } catch (e) {}
        }
        
        // Keyboard handling
        document.addEventListener('keydown', (e) => {
            if (e.repeat) return;
            const key = e.key.toLowerCase();
            
            keysDown.add(key);
            updateInputFromKeys();
            sendInput();
            
            // Visual
            const keyEl = document.querySelector(`[data-key="${key}"]`);
            if (keyEl) keyEl.classList.add('active');
            
            // Settings
            if (key === '=' || key === '+') document.getElementById('maxSpeedSlider').stepUp();
            if (key === '-') document.getElementById('maxSpeedSlider').stepDown();
            
            e.preventDefault();
        });
        
        document.addEventListener('keyup', (e) => {
            const key = e.key.toLowerCase();
            
            keysDown.delete(key);
            updateInputFromKeys();
            sendInput();
            
            const keyEl = document.querySelector(`[data-key="${key}"]`);
            if (keyEl) keyEl.classList.remove('active');
        });
        
        // Sliders
        document.getElementById('maxSpeedSlider').addEventListener('input', (e) => {
            document.getElementById('maxSpeedVal').textContent = parseFloat(e.target.value).toFixed(2);
            sendCmd('speedSet:' + e.target.value);
        });
        
        document.getElementById('accelSlider').addEventListener('input', (e) => {
            document.getElementById('accelVal').textContent = parseFloat(e.target.value).toFixed(1);
            sendCmd('accelSet:' + e.target.value);
        });
        
        document.getElementById('decelSlider').addEventListener('input', (e) => {
            document.getElementById('decelVal').textContent = parseFloat(e.target.value).toFixed(1);
            sendCmd('decelSet:' + e.target.value);
        });
        
        // Focus handling
        const focusBadge = document.getElementById('focusBadge');
        
        window.addEventListener('focus', () => {
            focusBadge.textContent = 'KEYBOARD ACTIVE';
            focusBadge.className = 'focus-badge active';
        });
        
        window.addEventListener('blur', () => {
            focusBadge.textContent = 'CLICK TO ENABLE';
            focusBadge.className = 'focus-badge inactive';
            keysDown.clear();
            inputThrottle = 0;
            inputSteering = 0;
            sendInput();
        });
        
        document.addEventListener('click', () => window.focus());
        
        // Telemetry SSE
        const evtSource = new EventSource('/api/telemetry');
        evtSource.onmessage = (event) => {
            const d = JSON.parse(event.data);
            
            // Gauges
            const maxOffset = 264;
            const leftPct = Math.abs(d.leftVel) / d.maxSpeed;
            const rightPct = Math.abs(d.rightVel) / d.maxSpeed;
            
            document.getElementById('leftGauge').style.strokeDashoffset = maxOffset * (1 - Math.min(1, leftPct));
            document.getElementById('rightGauge').style.strokeDashoffset = maxOffset * (1 - Math.min(1, rightPct));
            
            document.getElementById('leftGauge').className = 'gauge-fill' + (d.leftVel < 0 ? ' negative' : '');
            document.getElementById('rightGauge').className = 'gauge-fill' + (d.rightVel < 0 ? ' negative' : '');
            
            const leftVelEl = document.getElementById('leftVel');
            const rightVelEl = document.getElementById('rightVel');
            leftVelEl.textContent = d.leftVel.toFixed(2);
            rightVelEl.textContent = d.rightVel.toFixed(2);
            leftVelEl.className = 'gauge-value' + (d.leftVel < 0 ? ' negative' : '');
            rightVelEl.className = 'gauge-value' + (d.rightVel < 0 ? ' negative' : '');
            
            // Input bars
            const throttleBar = document.getElementById('throttleBar');
            const steeringBar = document.getElementById('steeringBar');
            
            if (d.throttle >= 0) {
                throttleBar.style.top = (50 - d.throttle * 50) + '%';
                throttleBar.style.bottom = '50%';
                throttleBar.className = 'axis-fill';
            } else {
                throttleBar.style.top = '50%';
                throttleBar.style.bottom = (50 + d.throttle * 50) + '%';
                throttleBar.className = 'axis-fill negative';
            }
            
            if (d.steering >= 0) {
                steeringBar.style.top = (50 - d.steering * 50) + '%';
                steeringBar.style.bottom = '50%';
                steeringBar.className = 'axis-fill';
            } else {
                steeringBar.style.top = '50%';
                steeringBar.style.bottom = (50 + d.steering * 50) + '%';
                steeringBar.className = 'axis-fill negative';
            }
            
            // Settings
            document.getElementById('maxSpeedVal').textContent = d.maxSpeed.toFixed(2);
            document.getElementById('accelVal').textContent = d.accel.toFixed(1);
            document.getElementById('decelVal').textContent = d.decel.toFixed(1);
            
            // Status
            document.getElementById('leftStatus').textContent = d.leftConnected ? 'CONNECTED' : 'OFFLINE';
            document.getElementById('leftStatus').className = 'status-value ' + (d.leftConnected ? 'on' : 'off');
            
            document.getElementById('rightStatus').textContent = d.rightConnected ? 'CONNECTED' : 'N/A';
            document.getElementById('rightStatus').className = 'status-value ' + (d.rightConnected ? 'on' : 'na');
            
            document.getElementById('safetyStatus').textContent = d.safety ? 'ENABLED' : 'DISABLED';
            document.getElementById('safetyStatus').className = 'status-value ' + (d.safety ? 'on' : 'off');
        };
        
        window.focus();
    </script>
</body>
</html>
""";
    }
    
    // ==================== Motor Class ====================
    
    static class Motor {
        private final String name;
        private final String ip;
        
        private Socket socket;
        private OutputStream out;
        private InputStream in;
        private volatile boolean connected = false;
        
        Motor(String name, String ip) {
            this.name = name;
            this.ip = ip;
        }
        
        boolean connect() {
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(ip, COMMAND_PORT), 5000);
                socket.setSoTimeout(100);  // Short timeout for non-blocking reads
                socket.setTcpNoDelay(true);  // Disable Nagle's algorithm for low latency
                out = socket.getOutputStream();
                in = socket.getInputStream();
                connected = true;
                Thread.sleep(100);
                while (in.available() > 0) in.read();
                
                // Start response drain thread
                Thread drainThread = new Thread(() -> {
                    byte[] buf = new byte[256];
                    while (connected && running) {
                        try {
                            if (in.available() > 0) {
                                in.read(buf);  // Just discard responses
                            } else {
                                Thread.sleep(10);
                            }
                        } catch (Exception e) {
                            // Ignore timeout exceptions
                        }
                    }
                }, name + "-drain");
                drainThread.setDaemon(true);
                drainThread.start();
                
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        
        void disconnect() {
            connected = false;
            try { if (socket != null) socket.close(); } catch (Exception e) {}
        }
        
        boolean isConnected() { return connected && socket != null && socket.isConnected(); }
        
        void setVelocity(float velocity) {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.SET_VELOCITY, velocity)));
                out.flush();
                // Drain any pending responses in background
                while (in.available() > 0) in.read();
            } catch (Exception e) { connected = false; }
        }
        
        // Fast velocity set - no blocking, just fire and forget
        void setVelocityFast(float velocity) {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.SET_VELOCITY, velocity)));
                out.flush();
            } catch (Exception e) { connected = false; }
        }
        
        void sendHeartbeat() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.HEARTBEAT, 0)));
                out.flush();
                while (in.available() > 0) in.read();
            } catch (Exception e) {}
        }
        
        void enableSafety() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.ENABLE_SAFETY, 0)));
                out.flush();
                Thread.sleep(50);
                while (in.available() > 0) in.read();
            } catch (Exception e) {}
        }
        
        void disableSafety() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.DISABLE_SAFETY, 0)));
                out.flush();
                Thread.sleep(50);
                while (in.available() > 0) in.read();
            } catch (Exception e) {}
        }
        
        void estop() {
            if (!isConnected()) return;
            try {
                out.write(OneTouchCodec.encodeCommand(MotorCommand.create(CommandType.ESTOP, 0)));
                out.flush();
                Thread.sleep(50);
                while (in.available() > 0) in.read();
            } catch (Exception e) {}
        }
    }
}

