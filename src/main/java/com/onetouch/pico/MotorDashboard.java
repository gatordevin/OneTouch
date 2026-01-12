package com.onetouch.pico;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Web-based motor control dashboard for Pico nodes.
 * 
 * <p>Features:
 * <ul>
 *   <li>Auto-discovers Pico motor controllers on the network</li>
 *   <li>Real-time telemetry display (voltage, current, position, velocity)</li>
 *   <li>Motor control (velocity, position, idle, calibrate)</li>
 * </ul>
 * 
 * <p>Run with: deploy.bat motor-dash
 */
public class MotorDashboard {
    
    private static final Logger log = LoggerFactory.getLogger(MotorDashboard.class);
    
    private final int port;
    private final PicoDiscovery discovery;
    private final Map<String, MotorConnection> motors = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean running = new AtomicBoolean(true);
    private HttpServer server;
    
    // Latest telemetry from each motor
    private final Map<String, String> latestTelemetry = new ConcurrentHashMap<>();
    private final Map<String, String> latestHeartbeat = new ConcurrentHashMap<>();
    
    public MotorDashboard(int port) throws IOException {
        this.port = port;
        this.discovery = new PicoDiscovery()
            .onDiscovered(this::onMotorDiscovered)
            .onLost(this::onMotorLost);
    }
    
    public void start() throws IOException {
        discovery.start();
        
        server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::serveIndex);
        server.createContext("/api/motors", this::serveMotors);
        server.createContext("/api/telemetry", this::serveTelemetry);
        server.createContext("/api/command", this::handleCommand);
        server.setExecutor(Executors.newFixedThreadPool(4));
        server.start();
        
        log.info("");
        log.info("╔═══════════════════════════════════════════════════════════════╗");
        log.info("║              OneTouch Motor Dashboard                         ║");
        log.info("╠═══════════════════════════════════════════════════════════════╣");
        log.info("║  Open in browser: http://localhost:{}                       ║", port);
        log.info("╚═══════════════════════════════════════════════════════════════╝");
        log.info("");
    }
    
    private void onMotorDiscovered(PicoDiscovery.PicoNode node) {
        log.info("🔌 Motor discovered: {} at {}:{}", node.nodeId, node.address, node.port);
        executor.submit(() -> connectToMotor(node));
    }
    
    private void onMotorLost(PicoDiscovery.PicoNode node) {
        MotorConnection conn = motors.remove(node.nodeId);
        if (conn != null) {
            conn.close();
            log.info("📴 Motor lost: {}", node.nodeId);
        }
    }
    
    private void connectToMotor(PicoDiscovery.PicoNode node) {
        try {
            Socket socket = new Socket(node.address, node.port);
            socket.setSoTimeout(10000);
            socket.setTcpNoDelay(true);
            
            MotorConnection conn = new MotorConnection(node, socket);
            motors.put(node.nodeId, conn);
            
            log.info("✅ Connected to motor: {}", node.nodeId);
            
            // Read telemetry
            try (var in = new DataInputStream(socket.getInputStream())) {
                while (running.get() && socket.isConnected()) {
                    int len = in.readUnsignedShort();
                    byte[] data = new byte[len];
                    in.readFully(data);
                    
                    String message = new String(data, StandardCharsets.UTF_8);
                    processMessage(node.nodeId, message);
                }
            }
        } catch (IOException e) {
            if (running.get()) {
                log.warn("❌ Connection error with {}: {}", node.nodeId, e.getMessage());
            }
        } finally {
            motors.remove(node.nodeId);
        }
    }
    
    private void processMessage(String nodeId, String message) {
        String[] parts = message.split("\\|", 3);
        if (parts.length < 2) return;
        
        String type = parts[0];
        
        switch (type) {
            case "PUB" -> {
                if (parts.length >= 3) {
                    String topic = parts[1];
                    String payload = parts[2];
                    if (topic.contains("/motor/telemetry")) {
                        latestTelemetry.put(nodeId, payload);
                    } else if (topic.contains("/heartbeat")) {
                        latestHeartbeat.put(nodeId, payload);
                    }
                }
            }
            case "RSP" -> {
                // Command response - could log or handle
                log.debug("Response from {}: {}", nodeId, parts.length > 1 ? parts[1] : "");
            }
        }
    }
    
    public String sendCommand(String nodeId, String command, String args) throws IOException {
        MotorConnection conn = motors.get(nodeId);
        if (conn == null) {
            throw new IOException("Motor not connected: " + nodeId);
        }
        
        String msg = "CMD|" + command + "|" + args;
        byte[] data = msg.getBytes(StandardCharsets.UTF_8);
        byte[] header = new byte[] { (byte)(data.length >> 8), (byte)(data.length & 0xFF) };
        
        synchronized (conn) {
            conn.socket.getOutputStream().write(header);
            conn.socket.getOutputStream().write(data);
            conn.socket.getOutputStream().flush();
        }
        
        log.info("📤 Sent to {}: {} {}", nodeId, command, args);
        return "OK";
    }
    
    // ==================== HTTP Handlers ====================
    
    private void serveIndex(HttpExchange ex) throws IOException {
        String html = getIndexHtml();
        byte[] response = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(200, response.length);
        ex.getResponseBody().write(response);
        ex.close();
    }
    
    private void serveMotors(HttpExchange ex) throws IOException {
        StringBuilder json = new StringBuilder("[");
        boolean first = true;
        for (var entry : motors.entrySet()) {
            if (!first) json.append(",");
            first = false;
            var node = entry.getValue().node;
            json.append(String.format(
                "{\"id\":\"%s\",\"address\":\"%s\",\"port\":%d,\"connected\":true}",
                node.nodeId, node.address, node.port
            ));
        }
        json.append("]");
        
        sendJson(ex, json.toString());
    }
    
    private void serveTelemetry(HttpExchange ex) throws IOException {
        String query = ex.getRequestURI().getQuery();
        String nodeId = query != null && query.startsWith("id=") ? query.substring(3) : null;
        
        if (nodeId == null || !motors.containsKey(nodeId)) {
            sendJson(ex, "{}");
            return;
        }
        
        String telemetry = latestTelemetry.getOrDefault(nodeId, "{}");
        String heartbeat = latestHeartbeat.getOrDefault(nodeId, "{}");
        
        // Merge telemetry and heartbeat
        String combined = telemetry.substring(0, telemetry.length() - 1);
        if (!heartbeat.equals("{}")) {
            // Add heartbeat fields
            if (combined.length() > 1) combined += ",";
            combined += "\"uptime_ms\":" + extractValue(heartbeat, "uptime_ms");
            combined += ",\"free_heap\":" + extractValue(heartbeat, "free_heap");
            combined += ",\"odrive_connected\":" + extractValue(heartbeat, "odrive_connected");
        }
        combined += "}";
        
        sendJson(ex, combined);
    }
    
    private void handleCommand(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, 0);
            ex.close();
            return;
        }
        
        // Read POST body
        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        
        // Parse: nodeId=xxx&command=xxx&args=xxx
        String nodeId = null, command = null, args = "";
        for (String param : body.split("&")) {
            String[] kv = param.split("=", 2);
            if (kv.length == 2) {
                switch (kv[0]) {
                    case "nodeId" -> nodeId = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                    case "command" -> command = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                    case "args" -> args = URLDecoder.decode(kv[1], StandardCharsets.UTF_8);
                }
            }
        }
        
        if (nodeId == null || command == null) {
            sendJson(ex, "{\"error\":\"Missing nodeId or command\"}");
            return;
        }
        
        try {
            String result = sendCommand(nodeId, command, args);
            sendJson(ex, "{\"result\":\"" + result + "\"}");
        } catch (IOException e) {
            sendJson(ex, "{\"error\":\"" + e.getMessage() + "\"}");
        }
    }
    
    private void sendJson(HttpExchange ex, String json) throws IOException {
        byte[] response = json.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "application/json");
        ex.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        ex.sendResponseHeaders(200, response.length);
        ex.getResponseBody().write(response);
        ex.close();
    }
    
    private String extractValue(String json, String key) {
        int idx = json.indexOf("\"" + key + "\":");
        if (idx < 0) return "null";
        int start = idx + key.length() + 3;
        int end = json.indexOf(",", start);
        if (end < 0) end = json.indexOf("}", start);
        return json.substring(start, end).trim();
    }
    
    public void stop() {
        running.set(false);
        if (server != null) server.stop(0);
        discovery.close();
        for (var conn : motors.values()) {
            conn.close();
        }
        executor.shutdown();
    }
    
    static class MotorConnection {
        final PicoDiscovery.PicoNode node;
        final Socket socket;
        
        MotorConnection(PicoDiscovery.PicoNode node, Socket socket) {
            this.node = node;
            this.socket = socket;
        }
        
        void close() {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
    
    // ==================== HTML Dashboard ====================
    
    private String getIndexHtml() {
        return """
<!DOCTYPE html>
<html>
<head>
    <title>OneTouch Motor Control</title>
    <meta charset="utf-8">
    <meta name="viewport" content="width=device-width, initial-scale=1">
    <link href="https://fonts.googleapis.com/css2?family=Space+Grotesk:wght@400;600;700&family=JetBrains+Mono:wght@400;600&display=swap" rel="stylesheet">
    <style>
        :root {
            --bg-dark: #0a0a12;
            --bg-card: #12121f;
            --bg-input: #1a1a2e;
            --border: #2a2a4a;
            --text: #e8e8f0;
            --text-dim: #8888aa;
            --accent: #00e5a0;
            --accent-glow: rgba(0, 229, 160, 0.3);
            --voltage: #f5a623;
            --current: #ff5f6d;
            --velocity: #4fc3f7;
            --position: #ab47bc;
            --temp: #ff7043;
            --error: #ff4757;
            --success: #00e5a0;
            --warning: #ffa502;
        }
        
        * { box-sizing: border-box; margin: 0; padding: 0; }
        
        body {
            font-family: 'Space Grotesk', sans-serif;
            background: var(--bg-dark);
            background-image: 
                radial-gradient(ellipse at top, #1a1a3a 0%, transparent 50%),
                radial-gradient(ellipse at bottom, #0a1a2a 0%, transparent 50%);
            color: var(--text);
            min-height: 100vh;
            padding: 24px;
        }
        
        .header {
            text-align: center;
            margin-bottom: 32px;
        }
        .header h1 {
            font-size: 2.2em;
            font-weight: 700;
            background: linear-gradient(135deg, var(--accent), #4fc3f7);
            -webkit-background-clip: text;
            -webkit-text-fill-color: transparent;
            margin-bottom: 8px;
        }
        .header p {
            color: var(--text-dim);
            font-size: 0.95em;
        }
        
        .container { max-width: 1100px; margin: 0 auto; }
        
        .discovering {
            text-align: center;
            padding: 80px 20px;
        }
        .discovering .pulse {
            width: 60px; height: 60px;
            border: 3px solid var(--border);
            border-top-color: var(--accent);
            border-radius: 50%;
            animation: spin 1s linear infinite;
            margin: 0 auto 24px;
        }
        @keyframes spin { to { transform: rotate(360deg); } }
        .discovering h2 { color: var(--text-dim); font-weight: 400; }
        
        /* Motor Card */
        .motor-card {
            background: var(--bg-card);
            border: 1px solid var(--border);
            border-radius: 16px;
            padding: 28px;
            margin-bottom: 24px;
            box-shadow: 0 8px 32px rgba(0,0,0,0.4);
        }
        
        .motor-header {
            display: flex;
            justify-content: space-between;
            align-items: center;
            margin-bottom: 24px;
        }
        .motor-id {
            font-family: 'JetBrains Mono', monospace;
            font-size: 1.3em;
            font-weight: 600;
            color: var(--accent);
        }
        .motor-ip {
            font-size: 0.85em;
            color: var(--text-dim);
            margin-left: 12px;
        }
        
        .state-badge {
            padding: 6px 16px;
            border-radius: 20px;
            font-size: 0.8em;
            font-weight: 600;
            font-family: 'JetBrains Mono', monospace;
            text-transform: uppercase;
            letter-spacing: 0.5px;
        }
        .state-idle { background: #2a2a4a; color: #888; }
        .state-running { background: rgba(0,229,160,0.2); color: var(--accent); border: 1px solid var(--accent); }
        .state-hold { background: rgba(245,166,35,0.2); color: var(--warning); border: 1px solid var(--warning); }
        .state-calibrating { background: rgba(255,165,2,0.2); color: var(--warning); border: 1px solid var(--warning); }
        .state-error { background: rgba(255,71,87,0.2); color: var(--error); border: 1px solid var(--error); }
        
        /* Telemetry Grid */
        .telemetry {
            display: grid;
            grid-template-columns: repeat(5, 1fr);
            gap: 16px;
            margin-bottom: 28px;
        }
        @media (max-width: 900px) { .telemetry { grid-template-columns: repeat(3, 1fr); } }
        @media (max-width: 600px) { .telemetry { grid-template-columns: repeat(2, 1fr); } }
        
        .metric {
            background: rgba(0,0,0,0.3);
            border-radius: 12px;
            padding: 18px 16px;
            text-align: center;
            border: 1px solid transparent;
            transition: border-color 0.3s;
        }
        .metric:hover { border-color: var(--border); }
        .metric-label {
            font-size: 0.7em;
            text-transform: uppercase;
            letter-spacing: 1px;
            color: var(--text-dim);
            margin-bottom: 8px;
        }
        .metric-value {
            font-family: 'JetBrains Mono', monospace;
            font-size: 1.8em;
            font-weight: 600;
            line-height: 1;
        }
        .metric-unit {
            font-size: 0.6em;
            color: var(--text-dim);
            margin-top: 4px;
        }
        .metric.voltage .metric-value { color: var(--voltage); }
        .metric.current .metric-value { color: var(--current); }
        .metric.velocity .metric-value { color: var(--velocity); }
        .metric.position .metric-value { color: var(--position); }
        .metric.temp .metric-value { color: var(--temp); }
        
        /* Control Panel */
        .controls {
            background: rgba(0,0,0,0.2);
            border-radius: 12px;
            padding: 24px;
            margin-bottom: 20px;
        }
        .controls h3 {
            font-size: 0.85em;
            text-transform: uppercase;
            letter-spacing: 1px;
            color: var(--text-dim);
            margin-bottom: 18px;
        }
        
        /* Velocity Slider */
        .velocity-control {
            margin-bottom: 24px;
        }
        .velocity-display {
            display: flex;
            align-items: baseline;
            justify-content: center;
            margin-bottom: 16px;
        }
        .velocity-display .value {
            font-family: 'JetBrains Mono', monospace;
            font-size: 3em;
            font-weight: 700;
            color: var(--velocity);
        }
        .velocity-display .unit {
            font-size: 1.2em;
            color: var(--text-dim);
            margin-left: 8px;
        }
        
        .slider-container {
            position: relative;
            padding: 0 10px;
        }
        input[type="range"] {
            width: 100%;
            height: 12px;
            border-radius: 6px;
            background: var(--bg-input);
            -webkit-appearance: none;
            cursor: pointer;
        }
        input[type="range"]::-webkit-slider-thumb {
            -webkit-appearance: none;
            width: 28px;
            height: 28px;
            border-radius: 50%;
            background: var(--velocity);
            box-shadow: 0 0 20px rgba(79, 195, 247, 0.5);
            cursor: grab;
            transition: transform 0.2s;
        }
        input[type="range"]::-webkit-slider-thumb:hover {
            transform: scale(1.15);
        }
        .slider-labels {
            display: flex;
            justify-content: space-between;
            font-size: 0.75em;
            color: var(--text-dim);
            margin-top: 8px;
        }
        
        /* Action Buttons */
        .actions {
            display: flex;
            flex-wrap: wrap;
            gap: 12px;
            margin-top: 20px;
        }
        
        button {
            font-family: 'Space Grotesk', sans-serif;
            font-weight: 600;
            font-size: 0.9em;
            padding: 12px 24px;
            border: none;
            border-radius: 8px;
            cursor: pointer;
            transition: all 0.2s;
            display: flex;
            align-items: center;
            gap: 8px;
        }
        button:hover { transform: translateY(-2px); }
        button:active { transform: translateY(0); }
        
        .btn-stop {
            background: linear-gradient(135deg, #ff4757, #ff3838);
            color: white;
            flex: 1;
            justify-content: center;
            font-size: 1.1em;
            padding: 16px;
        }
        .btn-stop:hover { box-shadow: 0 4px 20px rgba(255,71,87,0.4); }
        
        .btn-enable {
            background: linear-gradient(135deg, var(--accent), #00c896);
            color: #0a0a12;
            flex: 1;
            justify-content: center;
            font-size: 1.1em;
            padding: 16px;
        }
        .btn-enable:hover { box-shadow: 0 4px 20px var(--accent-glow); }
        
        .btn-hold {
            background: linear-gradient(135deg, #f5a623, #e09000);
            color: #0a0a12;
            flex: 1;
            justify-content: center;
            font-size: 1.1em;
            padding: 16px;
        }
        .btn-hold:hover { box-shadow: 0 4px 20px rgba(245, 166, 35, 0.4); }
        
        .mode-hint {
            margin-top: 12px;
            padding: 10px 14px;
            background: rgba(0,0,0,0.2);
            border-radius: 6px;
            font-size: 0.8em;
            color: var(--text-dim);
            text-align: center;
        }
        .hint-coast { color: var(--text-dim); }
        .hint-hold { color: var(--warning); }
        .hint-run { color: var(--accent); }
        
        .btn-secondary {
            background: var(--bg-input);
            color: var(--text);
            border: 1px solid var(--border);
        }
        .btn-secondary:hover { background: #252540; }
        
        .btn-warning {
            background: rgba(255,165,2,0.2);
            color: var(--warning);
            border: 1px solid var(--warning);
        }
        
        .btn-danger {
            background: rgba(255,71,87,0.15);
            color: var(--error);
            border: 1px solid transparent;
        }
        .btn-danger:hover { border-color: var(--error); }
        
        /* Quick presets */
        .presets {
            display: flex;
            gap: 8px;
            margin-top: 16px;
            flex-wrap: wrap;
        }
        .preset-btn {
            padding: 8px 16px;
            font-size: 0.8em;
            background: var(--bg-input);
            border: 1px solid var(--border);
            color: var(--text-dim);
            border-radius: 6px;
        }
        .preset-btn:hover {
            color: var(--velocity);
            border-color: var(--velocity);
        }
        
        /* Log */
        .log-panel {
            background: rgba(0,0,0,0.3);
            border-radius: 8px;
            padding: 16px;
            max-height: 120px;
            overflow-y: auto;
            font-family: 'JetBrains Mono', monospace;
            font-size: 0.8em;
        }
        .log-entry {
            padding: 4px 0;
            border-bottom: 1px solid rgba(255,255,255,0.05);
        }
        .log-entry:last-child { border-bottom: none; }
        .log-time { color: var(--text-dim); }
        .log-ok { color: var(--success); }
        .log-err { color: var(--error); }
        
        /* Error display */
        .error-banner {
            background: rgba(255,71,87,0.15);
            border: 1px solid var(--error);
            border-radius: 8px;
            padding: 12px 16px;
            margin-bottom: 20px;
            display: none;
            align-items: center;
            gap: 12px;
        }
        .error-banner.visible { display: flex; }
        .error-banner .icon { font-size: 1.5em; }
        .error-banner .message { flex: 1; }
        .error-banner button {
            padding: 8px 16px;
            font-size: 0.85em;
        }
    </style>
</head>
<body>
    <div class="container">
        <div class="header">
            <h1>⚡ Motor Control</h1>
            <p>OneTouch Dashboard • Real-time motor telemetry & control</p>
        </div>
        
        <div id="motors">
            <div class="discovering">
                <div class="pulse"></div>
                <h2>Discovering motors on network...</h2>
            </div>
        </div>
    </div>
    
    <script>
        const motors = {};
        let activeVelocity = {};
        
        async function fetchMotors() {
            try {
                const res = await fetch('/api/motors');
                const list = await res.json();
                
                let changed = false;
                for (const m of list) {
                    if (!motors[m.id]) {
                        motors[m.id] = { ...m, telemetry: {}, targetVel: 0 };
                        activeVelocity[m.id] = 0;
                        changed = true;
                    }
                }
                for (const id in motors) {
                    if (!list.find(m => m.id === id)) {
                        delete motors[id];
                        changed = true;
                    }
                }
                if (changed) renderMotors();
            } catch (e) {
                console.error('Fetch error:', e);
            }
        }
        
        async function fetchTelemetry(nodeId) {
            try {
                const res = await fetch(`/api/telemetry?id=${nodeId}`);
                const data = await res.json();
                if (motors[nodeId]) {
                    motors[nodeId].telemetry = data;
                    updateTelemetry(nodeId);
                }
            } catch (e) {}
        }
        
        async function sendCommand(nodeId, command, args = '') {
            addLog(nodeId, `→ ${command} ${args}`, 'pending');
            try {
                const res = await fetch('/api/command', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
                    body: `nodeId=${encodeURIComponent(nodeId)}&command=${encodeURIComponent(command)}&args=${encodeURIComponent(args)}`
                });
                const result = await res.json();
                addLog(nodeId, `✓ ${result.result || result.error}`, result.error ? 'err' : 'ok');
            } catch (e) {
                addLog(nodeId, `✗ ${e.message}`, 'err');
            }
        }
        
        function setVelocity(nodeId, vel) {
            activeVelocity[nodeId] = vel;
            const display = document.getElementById(`vel-display-${nodeId}`);
            if (display) display.textContent = vel.toFixed(1);
        }
        
        function applyVelocity(nodeId) {
            const vel = activeVelocity[nodeId] || 0;
            sendCommand(nodeId, 'setvelocity', vel.toString());
        }
        
        function stopMotor(nodeId) {
            setVelocity(nodeId, 0);
            const slider = document.getElementById(`vel-slider-${nodeId}`);
            if (slider) slider.value = 0;
            sendCommand(nodeId, 'idle');
        }
        
        function enableMotor(nodeId) {
            applyVelocity(nodeId);
        }
        
        function renderMotors() {
            const container = document.getElementById('motors');
            const ids = Object.keys(motors);
            
            if (ids.length === 0) {
                container.innerHTML = `
                    <div class="discovering">
                        <div class="pulse"></div>
                        <h2>Discovering motors on network...</h2>
                    </div>`;
                return;
            }
            
            container.innerHTML = ids.map(id => {
                const m = motors[id];
                const t = m.telemetry;
                const state = t.state || 1;
                const hasError = (t.error_flags || 0) !== 0;
                
                let stateClass = 'state-idle';
                let stateName = 'IDLE';
                if (state === 8 || state === 7) { stateClass = 'state-running'; stateName = 'RUNNING'; }
                else if (state >= 3 && state <= 6) { stateClass = 'state-calibrating'; stateName = 'CALIBRATING'; }
                if (hasError) { stateClass = 'state-error'; stateName = 'ERROR'; }
                
                return `
                <div class="motor-card">
                    <div class="motor-header">
                        <div>
                            <span class="motor-id">${id}</span>
                            <span class="motor-ip">${m.address}:${m.port}</span>
                        </div>
                        <span class="state-badge ${stateClass}" id="state-${id}">${stateName}</span>
                    </div>
                    
                    <div class="error-banner ${hasError ? 'visible' : ''}" id="error-${id}">
                        <span class="icon">⚠️</span>
                        <span class="message">Error detected (code: ${t.error_flags || 0})</span>
                        <button class="btn-secondary" onclick="sendCommand('${id}', 'clearerrors')">Clear</button>
                    </div>
                    
                    <div class="telemetry">
                        <div class="metric voltage">
                            <div class="metric-label">Bus Voltage</div>
                            <div class="metric-value" id="voltage-${id}">--</div>
                            <div class="metric-unit">V</div>
                        </div>
                        <div class="metric current">
                            <div class="metric-label">Current</div>
                            <div class="metric-value" id="current-${id}">--</div>
                            <div class="metric-unit">A</div>
                        </div>
                        <div class="metric velocity">
                            <div class="metric-label">Velocity</div>
                            <div class="metric-value" id="velocity-${id}">--</div>
                            <div class="metric-unit">turn/s</div>
                        </div>
                        <div class="metric position">
                            <div class="metric-label">Position</div>
                            <div class="metric-value" id="position-${id}">--</div>
                            <div class="metric-unit">turns</div>
                        </div>
                        <div class="metric temp">
                            <div class="metric-label">FET Temp</div>
                            <div class="metric-value" id="temp-${id}">--</div>
                            <div class="metric-unit">°C</div>
                        </div>
                    </div>
                    
                    <div class="controls">
                        <h3>Velocity Control</h3>
                        
                        <div class="velocity-control">
                            <div class="velocity-display">
                                <span class="value" id="vel-display-${id}">0.0</span>
                                <span class="unit">turn/s</span>
                            </div>
                            
                            <div class="slider-container">
                                <input type="range" 
                                    id="vel-slider-${id}" 
                                    min="-2" max="2" step="0.1" value="0"
                                    oninput="setVelocity('${id}', parseFloat(this.value))"
                                    onchange="applyVelocity('${id}')"
                                >
                                <div class="slider-labels">
                                    <span>-2.0</span>
                                    <span>0</span>
                                    <span>+2.0</span>
                                </div>
                            </div>
                            
                            <div class="presets">
                                <button class="preset-btn" onclick="document.getElementById('vel-slider-${id}').value=-1; setVelocity('${id}',-1); applyVelocity('${id}')">-1.0</button>
                                <button class="preset-btn" onclick="document.getElementById('vel-slider-${id}').value=-0.5; setVelocity('${id}',-0.5); applyVelocity('${id}')">-0.5</button>
                                <button class="preset-btn" onclick="document.getElementById('vel-slider-${id}').value=0; setVelocity('${id}',0); applyVelocity('${id}')">STOP</button>
                                <button class="preset-btn" onclick="document.getElementById('vel-slider-${id}').value=0.5; setVelocity('${id}',0.5); applyVelocity('${id}')">+0.5</button>
                                <button class="preset-btn" onclick="document.getElementById('vel-slider-${id}').value=1; setVelocity('${id}',1); applyVelocity('${id}')">+1.0</button>
                            </div>
                        </div>
                        
                        <div class="actions">
                            <button class="btn-stop" onclick="stopMotor('${id}')" title="Disengage motor - spins freely">
                                ⏹ COAST
                            </button>
                            <button class="btn-hold" onclick="sendCommand('${id}', 'hold')" title="Hold position - resists movement">
                                🔒 HOLD
                            </button>
                            <button class="btn-enable" onclick="enableMotor('${id}')" title="Run at slider velocity">
                                ▶ RUN
                            </button>
                        </div>
                        
                        <div class="mode-hint" id="hint-${id}">
                            <span class="hint-coast">COAST: Motor disengaged, spins freely by hand</span>
                            <span class="hint-hold" style="display:none">HOLD: Motor engaged, actively resists movement</span>
                            <span class="hint-run" style="display:none">RUNNING: Motor spinning at set velocity</span>
                        </div>
                        
                        <div class="actions" style="margin-top: 12px;">
                            <button class="btn-warning" onclick="if(confirm('Start calibration? Motor will move!')) sendCommand('${id}', 'calibrate')">⚡ Calibrate</button>
                            <button class="btn-danger" onclick="sendCommand('${id}', 'clearerrors')">🗑 Clear Errors</button>
                        </div>
                    </div>
                    
                    <div class="log-panel" id="log-${id}"></div>
                </div>
            `}).join('');
        }
        
        function updateTelemetry(nodeId) {
            const t = motors[nodeId].telemetry;
            const el = (id) => document.getElementById(id);
            
            if (el(`voltage-${nodeId}`)) el(`voltage-${nodeId}`).textContent = (t.bus_voltage || 0).toFixed(1);
            if (el(`current-${nodeId}`)) el(`current-${nodeId}`).textContent = (t.current || 0).toFixed(2);
            if (el(`velocity-${nodeId}`)) el(`velocity-${nodeId}`).textContent = (t.velocity || 0).toFixed(2);
            if (el(`position-${nodeId}`)) el(`position-${nodeId}`).textContent = (t.position || 0).toFixed(1);
            if (el(`temp-${nodeId}`)) el(`temp-${nodeId}`).textContent = (t.temperature || 0).toFixed(0);
            
            // Update state badge
            const state = t.state || 1;
            const vel = Math.abs(t.velocity || 0);
            const hasError = (t.error_flags || 0) !== 0;
            const stateEl = el(`state-${nodeId}`);
            const errorEl = el(`error-${nodeId}`);
            const hintEl = el(`hint-${nodeId}`);
            
            if (stateEl) {
                let stateClass = 'state-idle';
                let stateName = 'COAST';
                if (state === 8 || state === 7) {
                    if (vel > 0.01) {
                        stateClass = 'state-running'; stateName = 'RUNNING';
                    } else {
                        stateClass = 'state-hold'; stateName = 'HOLD';
                    }
                }
                else if (state >= 3 && state <= 6) { stateClass = 'state-calibrating'; stateName = 'CALIBRATING'; }
                if (hasError) { stateClass = 'state-error'; stateName = 'ERROR'; }
                
                stateEl.className = `state-badge ${stateClass}`;
                stateEl.textContent = stateName;
                
                // Update hint
                if (hintEl) {
                    const hints = hintEl.querySelectorAll('span');
                    hints.forEach(h => h.style.display = 'none');
                    if (state === 1) hintEl.querySelector('.hint-coast').style.display = '';
                    else if (state === 8 && vel <= 0.01) hintEl.querySelector('.hint-hold').style.display = '';
                    else if (state === 8) hintEl.querySelector('.hint-run').style.display = '';
                }
            }
            
            if (errorEl) {
                errorEl.classList.toggle('visible', hasError);
                if (hasError) {
                    errorEl.querySelector('.message').textContent = `Error detected (code: ${t.error_flags})`;
                }
            }
        }
        
        function addLog(nodeId, message, type = '') {
            const log = document.getElementById(`log-${nodeId}`);
            if (!log) return;
            const time = new Date().toLocaleTimeString();
            const cls = type === 'ok' ? 'log-ok' : type === 'err' ? 'log-err' : '';
            log.innerHTML = `<div class="log-entry"><span class="log-time">[${time}]</span> <span class="${cls}">${message}</span></div>` + log.innerHTML;
            while (log.children.length > 20) log.lastChild.remove();
        }
        
        // Initialize
        fetchMotors();
        setInterval(fetchMotors, 2000);
        setInterval(() => {
            for (const id in motors) fetchTelemetry(id);
        }, 100);
    </script>
</body>
</html>
""";
    }
    
    // ==================== Main ====================
    
    public static void main(String[] args) {
        int port = 8081;
        
        for (int i = 0; i < args.length; i++) {
            if ((args[i].equals("--port") || args[i].equals("-p")) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            }
            if (args[i].equals("--help") || args[i].equals("-h")) {
                System.out.println("""
                    OneTouch Motor Dashboard
                    
                    Web-based dashboard for controlling Pico motor nodes.
                    
                    Usage: deploy.bat motor-dash [options]
                    
                    Options:
                      --port, -p <port>   HTTP port (default: 8081)
                      --help, -h          Show this help
                    
                    Prerequisites:
                      - Pico running OneTouchBridge firmware
                      - Motor connected to ODrive
                    """);
                return;
            }
        }
        
        try {
            MotorDashboard dashboard = new MotorDashboard(port);
            dashboard.start();
            
            Runtime.getRuntime().addShutdownHook(new Thread(dashboard::stop));
            
            Thread.currentThread().join();
            
        } catch (Exception e) {
            log.error("Dashboard failed", e);
            System.exit(1);
        }
    }
}

