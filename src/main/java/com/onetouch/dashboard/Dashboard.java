package com.onetouch.dashboard;

import java.io.*;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;

import com.google.protobuf.InvalidProtocolBufferException;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Subscriber;
import com.onetouch.core.TopicRegistry;
import com.onetouch.discovery.Discovery;
import com.onetouch.discovery.Peer;
import com.onetouch.proto.DriveTelemetry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Web-based dashboard for monitoring OneTouch robots.
 * 
 * <p>Run this on your laptop, then open http://localhost:8080 in your browser.
 * 
 * <p>Features:
 * <ul>
 *   <li>Auto-discovers robots on the network</li>
 *   <li>Shows live telemetry for each robot</li>
 *   <li>Displays connection status and endpoints</li>
 * </ul>
 */
public class Dashboard {
    
    private static final Logger log = LoggerFactory.getLogger(Dashboard.class);
    
    private final int port;
    private final OneTouchContext ctx;
    private final Discovery discovery;
    private final HttpServer server;
    
    // Track robots and their telemetry
    private final Map<String, RobotInfo> robots = new ConcurrentHashMap<>();
    private final Map<String, Subscriber> telemetrySubscribers = new ConcurrentHashMap<>();
    
    public Dashboard(int port) throws IOException {
        this.port = port;
        this.ctx = OneTouchContext.create();
        
        // Setup discovery
        this.discovery = Discovery.create(ctx, "dashboard-" + System.currentTimeMillis())
            .header("service", "dashboard")
            .onPeerEnter(this::onRobotDiscovered)
            .onPeerExit(this::onRobotLost)
            .onPeerUpdate(this::onRobotUpdated);
        
        // Setup HTTP server
        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        server.createContext("/", this::serveIndex);
        server.createContext("/3d", this::serve3DViewer);
        server.createContext("/api/robots", this::serveRobots);
        server.createContext("/api/robot/", this::serveRobotDetail);
        server.createContext("/api/positions", this::servePositions);
        server.setExecutor(Executors.newFixedThreadPool(4));
    }
    
    public void start() {
        discovery.start();
        server.start();
        
        log.info("");
        log.info("╔═══════════════════════════════════════════════════════════════╗");
        log.info("║           OneTouch Dashboard                                  ║");
        log.info("╠═══════════════════════════════════════════════════════════════╣");
        log.info("║  Open in browser: http://localhost:{}                       ║", port);
        log.info("╚═══════════════════════════════════════════════════════════════╝");
        log.info("");
    }
    
    public void stop() {
        server.stop(0);
        discovery.stop();
        for (var sub : telemetrySubscribers.values()) {
            // Subscribers auto-close with context
        }
        ctx.close();
    }
    
    // ==================== DISCOVERY HANDLERS ====================
    
    private void onRobotDiscovered(Peer peer) {
        String service = peer.getHeader("service");
        
        // Accept multiple service types
        String icon;
        String serviceType;
        if ("drive-robot".equals(service)) {
            icon = "🤖";
            serviceType = "robot";
        } else if ("gps".equals(service)) {
            icon = "📍";
            serviceType = "gps";
        } else if ("slam".equals(service)) {
            icon = "🎯";
            serviceType = "slam";
        } else {
            return; // Unknown service, skip
        }
        
        log.info("{} Discovered {}: {} at {}", icon, serviceType, peer.name(), peer.address());
        
        RobotInfo info = new RobotInfo();
        info.id = peer.id();
        info.name = peer.name();
        info.address = peer.address();
        info.serviceType = serviceType;
        info.telemetryPort = parsePort(peer.getHeader("telemetry-port"), 5580);
        info.commandPort = parsePort(peer.getHeader("command-port"), 5581);
        info.statusPort = parsePort(peer.getHeader("status-port"), 5582);
        info.mockMode = "true".equals(peer.getHeader("mock-mode"));
        info.version = peer.getHeader("version");
        info.device = peer.getHeader("device");
        info.discoveredAt = System.currentTimeMillis();
        info.lastSeen = System.currentTimeMillis();
        info.online = true;
        
        // Parse topics from discovery header
        String topicsHeader = peer.getHeader("topics");
        if (topicsHeader != null && !topicsHeader.isEmpty()) {
            info.topics = TopicRegistry.fromHeaderValue(peer.name(), topicsHeader);
        }
        
        robots.put(peer.id(), info);
        
        // Don't auto-subscribe - telemetry is loaded on-demand when user clicks
    }
    
    private void onRobotLost(Peer peer) {
        log.info("📴 Robot offline: {}", peer.name());
        RobotInfo info = robots.get(peer.id());
        if (info != null) {
            info.online = false;
        }
    }
    
    private void onRobotUpdated(Peer peer) {
        RobotInfo info = robots.get(peer.id());
        if (info != null) {
            info.lastSeen = System.currentTimeMillis();
            info.online = true;
        }
    }
    
    private void subscribeToTelemetry(RobotInfo robot) {
        String endpoint = String.format("tcp://%s:%d", robot.address, robot.telemetryPort);
        
        // Subscribe to all topics on this endpoint
        Subscriber sub = ctx.subscriber("")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    String topic = msg.topic();
                    robot.telemetryCount++;
                    robot.lastTelemetryTime = System.currentTimeMillis();
                    robot.bytesReceived += msg.payload().length;
                    
                    // Handle different message types based on topic
                    if (topic.contains("/telemetry") || topic.endsWith("telemetry")) {
                        DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                        robot.lastTelemetry = telem;
                        robot.posX = telem.getX();
                        robot.posY = telem.getY();
                        robot.posZ = 0;
                        robot.heading = telem.getTheta();
                    } else if (topic.contains("/gps/position")) {
                        // GPS position - parse and update
                        var pos = com.onetouch.proto.GpsProtos.GpsPosition.parseFrom(msg.payload());
                        // Convert lat/lon to local meters (simple approximation around origin)
                        // For real use, you'd want proper projection
                        robot.posX = (pos.getLongitude() + 82.16) * 111320 * Math.cos(Math.toRadians(pos.getLatitude()));
                        robot.posY = (pos.getLatitude() - 29.61) * 110540;
                        robot.posZ = pos.getAltitude();
                        robot.heading = Math.toRadians(pos.getHeadingMotion());
                    } else if (topic.contains("/slam/pose")) {
                        // SLAM pose - parse binary format from Python
                        byte[] data = msg.payload();
                        if (data.length > 20) {
                            java.nio.ByteBuffer buf = java.nio.ByteBuffer.wrap(data)
                                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
                            
                            // Skip robot_id
                            int idLen = buf.getShort() & 0xFFFF;
                            buf.position(buf.position() + idLen);
                            
                            // Skip timestamp
                            buf.getLong();
                            
                            // Read position (x, y, z as doubles)
                            robot.posX = buf.getDouble();
                            robot.posY = buf.getDouble();
                            robot.posZ = buf.getDouble();
                            
                            // Read full quaternion (qw, qx, qy, qz)
                            robot.qw = buf.getDouble();
                            robot.qx = buf.getDouble();
                            robot.qy = buf.getDouble();
                            robot.qz = buf.getDouble();
                            
                            // Also compute yaw for 2D display
                            robot.heading = Math.atan2(2.0 * (robot.qw * robot.qz + robot.qx * robot.qy), 
                                                       1.0 - 2.0 * (robot.qy * robot.qy + robot.qz * robot.qz));
                        }
                    }
                } catch (Exception e) {
                    robot.errors++;
                }
            });
        
        telemetrySubscribers.put(robot.id, sub);
        log.info("📡 Subscribed to telemetry: {}", endpoint);
    }
    
    private int parsePort(String value, int defaultValue) {
        if (value == null) return defaultValue;
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
    
    // ==================== HTTP HANDLERS ====================
    
    private void serveIndex(HttpExchange exchange) throws IOException {
        String html = getIndexHtml();
        byte[] response = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    private void serveRobots(HttpExchange exchange) throws IOException {
        StringBuilder json = new StringBuilder();
        json.append("[");
        
        boolean first = true;
        for (RobotInfo robot : robots.values()) {
            if (!first) json.append(",");
            first = false;
            json.append(robot.toJson());
        }
        
        json.append("]");
        
        byte[] response = json.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    private void serveRobotDetail(HttpExchange exchange) throws IOException {
        String path = exchange.getRequestURI().getPath();
        String robotId = path.substring("/api/robot/".length());
        
        RobotInfo robot = robots.get(robotId);
        
        // Subscribe to telemetry on-demand (if not already subscribed)
        if (robot != null && !telemetrySubscribers.containsKey(robotId)) {
            subscribeToTelemetry(robot);
        }
        
        String json = robot != null ? robot.toDetailJson() : "{}";
        
        byte[] response = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    private void serve3DViewer(HttpExchange exchange) throws IOException {
        String html = get3DViewerHtml();
        byte[] response = html.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "text/html; charset=utf-8");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    private void servePositions(HttpExchange exchange) throws IOException {
        StringBuilder json = new StringBuilder();
        json.append("[");
        
        boolean first = true;
        for (RobotInfo robot : robots.values()) {
            if (!first) json.append(",");
            first = false;
            json.append(String.format(
                "{\"id\":\"%s\",\"name\":\"%s\",\"serviceType\":\"%s\"," +
                "\"x\":%.4f,\"y\":%.4f,\"z\":%.4f,\"heading\":%.4f," +
                "\"qw\":%.6f,\"qx\":%.6f,\"qy\":%.6f,\"qz\":%.6f,\"online\":%b}",
                robot.id, robot.name, robot.serviceType != null ? robot.serviceType : "robot",
                robot.posX, robot.posY, robot.posZ, robot.heading,
                robot.qw, robot.qx, robot.qy, robot.qz, robot.online
            ));
        }
        
        json.append("]");
        
        byte[] response = json.toString().getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("Access-Control-Allow-Origin", "*");
        exchange.sendResponseHeaders(200, response.length);
        exchange.getResponseBody().write(response);
        exchange.close();
    }
    
    // ==================== ROBOT INFO ====================
    
    static class RobotInfo {
        String id;
        String name;
        String address;
        String serviceType = "robot";  // robot, gps, slam
        String device;  // e.g., "ZED-F9P", "D435i"
        int telemetryPort;
        int commandPort;
        int statusPort;
        boolean mockMode;
        String version;
        long discoveredAt;
        long lastSeen;
        boolean online;
        
        // Topics registry
        TopicRegistry topics;
        
        // Telemetry
        DriveTelemetry lastTelemetry;
        long lastTelemetryTime;
        long telemetryCount;
        long bytesReceived;
        long errors;
        
        // Position data (for 3D viewer) - updated by any telemetry
        double posX, posY, posZ;
        double heading;  // radians (yaw only, for 2D display)
        // Full 6DOF quaternion
        double qw = 1.0, qx = 0.0, qy = 0.0, qz = 0.0;
        
        String toJson() {
            return String.format(
                "{\"id\":\"%s\",\"name\":\"%s\",\"address\":\"%s\",\"serviceType\":\"%s\",\"device\":\"%s\"," +
                "\"online\":%b,\"mockMode\":%b," +
                "\"telemetryPort\":%d,\"commandPort\":%d,\"statusPort\":%d," +
                "\"telemetryCount\":%d,\"bytesReceived\":%d,\"errors\":%d," +
                "\"x\":%.4f,\"y\":%.4f,\"z\":%.4f,\"theta\":%.4f,\"state\":\"%s\"}",
                id, name, address, serviceType != null ? serviceType : "robot", device != null ? device : "",
                online, mockMode,
                telemetryPort, commandPort, statusPort,
                telemetryCount, bytesReceived, errors,
                posX, posY, posZ, heading,
                lastTelemetry != null ? lastTelemetry.getState().name() : "UNKNOWN"
            );
        }
        
        String toDetailJson() {
            double rate = telemetryCount > 0 && lastTelemetryTime > discoveredAt ?
                telemetryCount * 1000.0 / (lastTelemetryTime - discoveredAt) : 0;
            
            // Build topics JSON (tree structure)
            String topicsJson = topics != null ? topics.toTreeJson() : "{}";
            String topicsList = topics != null ? "\"" + String.join("\",\"", topics.all()) + "\"" : "";
            
            return String.format(
                "{\"id\":\"%s\",\"name\":\"%s\",\"address\":\"%s\",\"serviceType\":\"%s\",\"device\":\"%s\"," +
                "\"online\":%b,\"mockMode\":%b," +
                "\"version\":\"%s\",\"discoveredAt\":%d,\"lastSeen\":%d," +
                "\"endpoints\":{\"telemetry\":\"tcp://%s:%d\",\"command\":\"tcp://%s:%d\",\"status\":\"tcp://%s:%d\"}," +
                "\"topics\":%s,\"topicsList\":[%s]," +
                "\"stats\":{\"telemetryCount\":%d,\"bytesReceived\":%d,\"errors\":%d,\"rate\":%.1f}," +
                "\"position\":{\"x\":%.4f,\"y\":%.4f,\"z\":%.4f,\"heading\":%.4f,\"headingDeg\":%.1f}," +
                "\"telemetry\":{\"x\":%.4f,\"y\":%.4f,\"theta\":%.4f,\"thetaDeg\":%.1f," +
                "\"linearVel\":%.3f,\"angularVel\":%.3f,\"state\":\"%s\"}}",
                id, name, address, serviceType != null ? serviceType : "robot", device != null ? device : "",
                online, mockMode,
                version != null ? version : "unknown", discoveredAt, lastSeen,
                address, telemetryPort, address, commandPort, address, statusPort,
                topicsJson, topicsList,
                telemetryCount, bytesReceived, errors, rate,
                posX, posY, posZ, heading, Math.toDegrees(heading),
                lastTelemetry != null ? lastTelemetry.getX() : posX,
                lastTelemetry != null ? lastTelemetry.getY() : posY,
                lastTelemetry != null ? lastTelemetry.getTheta() : heading,
                lastTelemetry != null ? Math.toDegrees(lastTelemetry.getTheta()) : Math.toDegrees(heading),
                lastTelemetry != null ? lastTelemetry.getLinearVelocity() : 0,
                lastTelemetry != null ? lastTelemetry.getAngularVelocity() : 0,
                lastTelemetry != null ? lastTelemetry.getState().name() : "UNKNOWN"
            );
        }
    }
    
    // ==================== HTML ====================
    
    private String getIndexHtml() {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>OneTouch Dashboard</title>
    <style>
        * { margin: 0; padding: 0; box-sizing: border-box; }
        
        :root {
            --bg-dark: #0a0a0f;
            --bg-card: #12121a;
            --bg-card-hover: #1a1a25;
            --accent: #00d4aa;
            --accent-dim: #00d4aa40;
            --text: #e0e0e0;
            --text-dim: #888;
            --online: #00d4aa;
            --offline: #ff4757;
            --mock: #ffa502;
        }
        
        body {
            font-family: 'Segoe UI', system-ui, sans-serif;
            background: var(--bg-dark);
            color: var(--text);
            min-height: 100vh;
            padding: 2rem;
        }
        
        .header {
            text-align: center;
            margin-bottom: 3rem;
        }
        
        .header h1 {
            font-size: 2.5rem;
            font-weight: 300;
            letter-spacing: 0.5rem;
            color: var(--accent);
            text-transform: uppercase;
            margin-bottom: 0.5rem;
        }
        
        .header p {
            color: var(--text-dim);
            font-size: 0.9rem;
        }
        
        .view-3d-btn {
            display: inline-block;
            margin-top: 1rem;
            padding: 0.8rem 2rem;
            background: linear-gradient(135deg, #00d4aa 0%, #00a896 100%);
            color: #0a0a0f;
            text-decoration: none;
            border-radius: 8px;
            font-weight: 600;
            font-size: 1rem;
            transition: all 0.3s ease;
            box-shadow: 0 4px 15px rgba(0, 212, 170, 0.3);
        }
        
        .view-3d-btn:hover {
            transform: translateY(-2px);
            box-shadow: 0 6px 20px rgba(0, 212, 170, 0.4);
        }
        
        .robots-grid {
            display: grid;
            grid-template-columns: repeat(auto-fill, minmax(320px, 1fr));
            gap: 1.5rem;
            max-width: 1400px;
            margin: 0 auto;
        }
        
        .robot-card {
            background: var(--bg-card);
            border-radius: 12px;
            padding: 1.5rem;
            cursor: pointer;
            transition: all 0.2s ease;
            border: 1px solid transparent;
            position: relative;
            overflow: hidden;
        }
        
        .robot-card:hover {
            background: var(--bg-card-hover);
            border-color: var(--accent-dim);
            transform: translateY(-2px);
        }
        
        .robot-card.selected {
            border-color: var(--accent);
        }
        
        .robot-header {
            display: flex;
            align-items: center;
            gap: 1rem;
            margin-bottom: 1rem;
        }
        
        .status-dot {
            width: 12px;
            height: 12px;
            border-radius: 50%;
            background: var(--offline);
            box-shadow: 0 0 10px var(--offline);
        }
        
        .status-dot.online { background: var(--online); box-shadow: 0 0 10px var(--online); }
        .status-dot.mock { background: var(--mock); box-shadow: 0 0 10px var(--mock); }
        
        .robot-name {
            font-size: 1.3rem;
            font-weight: 500;
        }
        
        .robot-address {
            color: var(--text-dim);
            font-size: 0.85rem;
            font-family: monospace;
        }
        
        .robot-stats {
            display: grid;
            grid-template-columns: repeat(3, 1fr);
            gap: 1rem;
            margin-top: 1rem;
            padding-top: 1rem;
            border-top: 1px solid #ffffff10;
        }
        
        .stat {
            text-align: center;
        }
        
        .stat-value {
            font-size: 1.2rem;
            font-weight: 600;
            color: var(--accent);
        }
        
        .stat-label {
            font-size: 0.7rem;
            color: var(--text-dim);
            text-transform: uppercase;
            letter-spacing: 0.05rem;
        }
        
        .robot-position {
            margin-top: 1rem;
            padding: 0.75rem;
            background: #00000030;
            border-radius: 8px;
            font-family: monospace;
            font-size: 0.85rem;
        }
        
        .detail-panel {
            position: fixed;
            top: 0;
            right: -450px;
            width: 450px;
            height: 100vh;
            background: var(--bg-card);
            border-left: 1px solid var(--accent-dim);
            padding: 2rem;
            transition: right 0.3s ease;
            overflow-y: auto;
            z-index: 1000;
        }
        
        .detail-panel.open { right: 0; }
        
        .detail-close {
            position: absolute;
            top: 1rem;
            right: 1rem;
            background: none;
            border: none;
            color: var(--text-dim);
            font-size: 1.5rem;
            cursor: pointer;
        }
        
        .detail-close:hover { color: var(--text); }
        
        .detail-section {
            margin-bottom: 2rem;
        }
        
        .detail-section h3 {
            color: var(--accent);
            font-size: 0.8rem;
            text-transform: uppercase;
            letter-spacing: 0.1rem;
            margin-bottom: 1rem;
            padding-bottom: 0.5rem;
            border-bottom: 1px solid var(--accent-dim);
        }
        
        .endpoint {
            background: #00000040;
            padding: 0.5rem 0.75rem;
            border-radius: 4px;
            font-family: monospace;
            font-size: 0.8rem;
            margin-bottom: 0.5rem;
            display: flex;
            justify-content: space-between;
        }
        
        .endpoint-label {
            color: var(--text-dim);
        }
        
        .telemetry-grid {
            display: grid;
            grid-template-columns: repeat(2, 1fr);
            gap: 0.75rem;
        }
        
        .telemetry-item {
            background: #00000040;
            padding: 0.75rem;
            border-radius: 6px;
        }
        
        .telemetry-item .label {
            font-size: 0.7rem;
            color: var(--text-dim);
            text-transform: uppercase;
        }
        
        .telemetry-item .value {
            font-size: 1.1rem;
            font-weight: 500;
            font-family: monospace;
        }
        
        /* Topic tree styles */
        .topic-tree {
            font-family: 'Consolas', 'Monaco', monospace;
            font-size: 0.85rem;
        }
        
        .topic-node {
            margin-left: 1rem;
            padding: 0.25rem 0;
        }
        
        .topic-branch {
            color: var(--accent);
            cursor: pointer;
        }
        
        .topic-branch::before {
            content: '▶ ';
            font-size: 0.7rem;
            transition: transform 0.2s;
            display: inline-block;
        }
        
        .topic-branch.open::before {
            transform: rotate(90deg);
        }
        
        .topic-leaf {
            color: var(--text-dim);
            padding: 0.2rem 0.5rem;
            margin: 0.2rem 0;
            background: #00000030;
            border-radius: 4px;
            font-size: 0.8rem;
        }
        
        .topic-leaf::before {
            content: '📡 ';
        }
        
        .topic-children {
            border-left: 1px solid var(--accent-dim);
            margin-left: 0.5rem;
            padding-left: 0.5rem;
        }
        
        .no-robots {
            text-align: center;
            padding: 4rem;
            color: var(--text-dim);
        }
        
        .no-robots .icon {
            font-size: 4rem;
            margin-bottom: 1rem;
        }
        
        .scanning {
            display: inline-block;
            animation: pulse 2s infinite;
        }
        
        @keyframes pulse {
            0%, 100% { opacity: 1; }
            50% { opacity: 0.5; }
        }
        
        .badge {
            display: inline-block;
            padding: 0.2rem 0.5rem;
            border-radius: 4px;
            font-size: 0.7rem;
            text-transform: uppercase;
            font-weight: 600;
        }
        
        .badge.mock {
            background: var(--mock);
            color: #000;
        }
        
        .badge.state {
            background: var(--accent-dim);
            color: var(--accent);
        }
    </style>
</head>
<body>
    <div class="header">
        <h1>OneTouch</h1>
        <p class="scanning">🔍 Scanning network for robots...</p>
        <a href="/3d" class="view-3d-btn">🎯 Open 3D Viewer</a>
    </div>
    
    <div id="robots" class="robots-grid">
        <div class="no-robots">
            <div class="icon">🤖</div>
            <p>No robots discovered yet</p>
            <p style="margin-top: 0.5rem; font-size: 0.8rem;">Make sure robots are running with discovery enabled</p>
        </div>
    </div>
    
    <div id="detail-panel" class="detail-panel">
        <button class="detail-close" onclick="closeDetail()">&times;</button>
        <div id="detail-content"></div>
    </div>
    
    <script>
        let selectedRobot = null;
        let expandedTopics = new Set();  // Track which topic branches are expanded
        
        async function fetchRobots() {
            try {
                const res = await fetch('/api/robots');
                const robots = await res.json();
                renderRobots(robots);
            } catch (e) {
                console.error('Failed to fetch robots:', e);
            }
        }
        
        function renderRobots(robots) {
            const container = document.getElementById('robots');
            
            if (robots.length === 0) {
                container.innerHTML = `
                    <div class="no-robots">
                        <div class="icon">🤖</div>
                        <p>No robots discovered yet</p>
                        <p style="margin-top: 0.5rem; font-size: 0.8rem;">Make sure robots are running with discovery enabled</p>
                    </div>
                `;
                return;
            }
            
            container.innerHTML = robots.map(robot => `
                <div class="robot-card ${selectedRobot === robot.id ? 'selected' : ''}" onclick="selectRobot('${robot.id}')">
                    <div class="robot-header">
                        <div class="status-dot ${robot.online ? (robot.mockMode ? 'mock' : 'online') : ''}"></div>
                        <div>
                            <div class="robot-name">${robot.name}</div>
                            <div class="robot-address">${robot.address}</div>
                        </div>
                        ${robot.mockMode ? '<span class="badge mock">Mock</span>' : ''}
                    </div>
                    
                    <div class="robot-position">
                        📍 (${robot.x.toFixed(2)}, ${robot.y.toFixed(2)}) @ ${robot.theta.toFixed(1)}°
                        <span class="badge state" style="float: right">${robot.state.replace('DRIVE_', '')}</span>
                    </div>
                    
                    <div class="robot-stats">
                        <div class="stat">
                            <div class="stat-value">${formatNumber(robot.telemetryCount)}</div>
                            <div class="stat-label">Messages</div>
                        </div>
                        <div class="stat">
                            <div class="stat-value">${formatBytes(robot.bytesReceived)}</div>
                            <div class="stat-label">Data</div>
                        </div>
                        <div class="stat">
                            <div class="stat-value">${robot.errors}</div>
                            <div class="stat-label">Errors</div>
                        </div>
                    </div>
                </div>
            `).join('');
        }
        
        async function selectRobot(id) {
            selectedRobot = id;
            document.getElementById('detail-panel').classList.add('open');
            
            try {
                const res = await fetch('/api/robot/' + id);
                const robot = await res.json();
                renderDetail(robot);
            } catch (e) {
                console.error('Failed to fetch robot detail:', e);
            }
        }
        
        function closeDetail() {
            selectedRobot = null;
            document.getElementById('detail-panel').classList.remove('open');
            fetchRobots();
        }
        
        function renderDetail(robot) {
            document.getElementById('detail-content').innerHTML = `
                <h2 style="margin-bottom: 0.5rem">${robot.name}</h2>
                <p style="color: var(--text-dim); margin-bottom: 2rem">${robot.address}</p>
                
                <div class="detail-section">
                    <h3>Endpoints</h3>
                    <div class="endpoint">
                        <span class="endpoint-label">Telemetry</span>
                        <span>${robot.endpoints.telemetry}</span>
                    </div>
                    <div class="endpoint">
                        <span class="endpoint-label">Command</span>
                        <span>${robot.endpoints.command}</span>
                    </div>
                    <div class="endpoint">
                        <span class="endpoint-label">Status</span>
                        <span>${robot.endpoints.status}</span>
                    </div>
                </div>
                
                <div class="detail-section">
                    <h3>Telemetry</h3>
                    <div class="telemetry-grid">
                        <div class="telemetry-item">
                            <div class="label">Position X</div>
                            <div class="value">${robot.telemetry.x.toFixed(3)} m</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Position Y</div>
                            <div class="value">${robot.telemetry.y.toFixed(3)} m</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Heading</div>
                            <div class="value">${robot.telemetry.thetaDeg.toFixed(1)}°</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">State</div>
                            <div class="value">${robot.telemetry.state.replace('DRIVE_', '')}</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Linear Vel</div>
                            <div class="value">${robot.telemetry.linearVel.toFixed(2)} m/s</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Angular Vel</div>
                            <div class="value">${robot.telemetry.angularVel.toFixed(2)} rad/s</div>
                        </div>
                    </div>
                </div>
                
                <div class="detail-section">
                    <h3>Statistics</h3>
                    <div class="telemetry-grid">
                        <div class="telemetry-item">
                            <div class="label">Messages</div>
                            <div class="value">${formatNumber(robot.stats.telemetryCount)}</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Rate</div>
                            <div class="value">${robot.stats.rate.toFixed(1)} Hz</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Data</div>
                            <div class="value">${formatBytes(robot.stats.bytesReceived)}</div>
                        </div>
                        <div class="telemetry-item">
                            <div class="label">Errors</div>
                            <div class="value">${robot.stats.errors}</div>
                        </div>
                    </div>
                </div>
                
                <div class="detail-section">
                    <h3>Topics</h3>
                    <div class="topic-tree" id="topic-tree">
                        ${renderTopicTree(robot.topics, robot.name)}
                    </div>
                </div>
                
                <div class="detail-section">
                    <h3>Info</h3>
                    <div class="endpoint">
                        <span class="endpoint-label">Version</span>
                        <span>${robot.version}</span>
                    </div>
                    <div class="endpoint">
                        <span class="endpoint-label">Mode</span>
                        <span>${robot.mockMode ? '🎭 Mock' : '🔧 Production'}</span>
                    </div>
                    <div class="endpoint">
                        <span class="endpoint-label">Online</span>
                        <span>${robot.online ? '🟢 Yes' : '🔴 No'}</span>
                    </div>
                </div>
            `;
        }
        
        function formatNumber(n) {
            if (n >= 1000000) return (n / 1000000).toFixed(1) + 'M';
            if (n >= 1000) return (n / 1000).toFixed(1) + 'K';
            return n.toString();
        }
        
        function formatBytes(bytes) {
            if (bytes >= 1048576) return (bytes / 1048576).toFixed(1) + ' MB';
            if (bytes >= 1024) return (bytes / 1024).toFixed(1) + ' KB';
            return bytes + ' B';
        }
        
        // Render topic tree recursively with stable IDs
        function renderTopicTree(topics, robotName, path = '') {
            if (!topics || Object.keys(topics).length === 0) {
                return '<div style="color: var(--text-dim); font-style: italic;">No topics registered</div>';
            }
            
            let html = '';
            const prefix = robotName + '/';
            
            for (const [key, value] of Object.entries(topics)) {
                const currentPath = path ? path + '/' + key : key;
                
                if (typeof value === 'object') {
                    // Branch node (has children) - use stable ID based on path
                    const isOpen = expandedTopics.has(currentPath);
                    html += `
                        <div class="topic-node">
                            <span class="topic-branch ${isOpen ? 'open' : ''}" 
                                  data-path="${currentPath}"
                                  onclick="toggleTopic(this, '${currentPath}')">${key}</span>
                            <div class="topic-children" style="${isOpen ? 'display:block' : ''}">
                                ${renderTopicTree(value, robotName, currentPath)}
                            </div>
                        </div>
                    `;
                } else {
                    // Leaf node (actual topic)
                    html += `
                        <div class="topic-node">
                            <div class="topic-leaf">${prefix}${value}</div>
                        </div>
                    `;
                }
            }
            
            return html;
        }
        
        function toggleTopic(element, path) {
            element.classList.toggle('open');
            const children = element.nextElementSibling;
            if (element.classList.contains('open')) {
                expandedTopics.add(path);
                children.style.display = 'block';
            } else {
                expandedTopics.delete(path);
                children.style.display = 'none';
            }
        }
        
        // Poll for updates
        setInterval(fetchRobots, 1000);
        setInterval(() => {
            if (selectedRobot) selectRobot(selectedRobot);
        }, 500);
        
        // Initial fetch
        fetchRobots();
    </script>
</body>
</html>
""";
    }
    
    private String get3DViewerHtml() {
        return """
<!DOCTYPE html>
<html lang="en">
<head>
    <meta charset="UTF-8">
    <meta name="viewport" content="width=device-width, initial-scale=1.0">
    <title>OneTouch 3D Viewer</title>
    <script src="https://cdnjs.cloudflare.com/ajax/libs/three.js/r128/three.min.js"></script>
    <style>
        * { margin: 0; padding: 0; box-sizing: border-box; }
        body { 
            font-family: 'JetBrains Mono', 'Fira Code', monospace;
            background: #0a0a0f; 
            color: #e0e0e0; 
            overflow: hidden;
        }
        #container { width: 100vw; height: 100vh; }
        #info {
            position: absolute;
            top: 20px;
            left: 20px;
            background: rgba(10, 10, 20, 0.9);
            padding: 20px;
            border-radius: 12px;
            border: 1px solid #333;
            min-width: 280px;
            z-index: 100;
        }
        #info h1 { 
            font-size: 18px; 
            color: #00ff88; 
            margin-bottom: 15px;
            letter-spacing: 1px;
        }
        .device-list { margin-top: 15px; }
        .device {
            display: flex;
            align-items: center;
            padding: 8px 12px;
            margin: 6px 0;
            background: rgba(40, 40, 60, 0.5);
            border-radius: 8px;
            border-left: 3px solid #666;
            cursor: pointer;
            transition: all 0.2s;
        }
        .device:hover { background: rgba(60, 60, 80, 0.7); }
        .device.robot { border-color: #00ff88; }
        .device.gps { border-color: #ff8800; }
        .device.slam { border-color: #00aaff; }
        .device.selected { background: rgba(80, 80, 120, 0.7); }
        .device-icon { font-size: 20px; margin-right: 10px; }
        .device-name { font-weight: bold; }
        .device-pos { font-size: 11px; color: #888; margin-top: 2px; }
        #legend {
            position: absolute;
            bottom: 20px;
            left: 20px;
            background: rgba(10, 10, 20, 0.9);
            padding: 15px;
            border-radius: 10px;
            border: 1px solid #333;
        }
        .legend-item { display: flex; align-items: center; margin: 5px 0; font-size: 12px; }
        .legend-color { width: 20px; height: 3px; margin-right: 10px; border-radius: 2px; }
        #stats {
            position: absolute;
            top: 20px;
            right: 20px;
            background: rgba(10, 10, 20, 0.9);
            padding: 15px;
            border-radius: 10px;
            border: 1px solid #333;
            font-size: 12px;
        }
        .back-link {
            position: absolute;
            bottom: 20px;
            right: 20px;
            color: #00ff88;
            text-decoration: none;
            padding: 10px 20px;
            background: rgba(0, 255, 136, 0.1);
            border: 1px solid #00ff88;
            border-radius: 8px;
        }
        .back-link:hover { background: rgba(0, 255, 136, 0.2); }
    </style>
</head>
<body>
    <div id="container"></div>
    
    <div id="info">
        <h1>🎯 3D Position Viewer</h1>
        <div>Devices found: <span id="device-count">0</span></div>
        <div class="device-list" id="devices"></div>
    </div>
    
    <div id="legend">
        <div class="legend-item"><div class="legend-color" style="background:#00ff88"></div>Robot</div>
        <div class="legend-item"><div class="legend-color" style="background:#ff8800"></div>GPS</div>
        <div class="legend-item"><div class="legend-color" style="background:#00aaff"></div>SLAM</div>
        <div class="legend-item"><div class="legend-color" style="background:#444"></div>Trail</div>
    </div>
    
    <div id="stats">
        <div>FPS: <span id="fps">0</span></div>
        <div>Points: <span id="trail-count">0</span></div>
    </div>
    
    <a href="/" class="back-link">← Dashboard</a>
    
    <script>
        // Three.js setup
        const scene = new THREE.Scene();
        scene.background = new THREE.Color(0x0a0a0f);
        
        const camera = new THREE.PerspectiveCamera(60, window.innerWidth / window.innerHeight, 0.1, 1000);
        camera.position.set(10, 10, 10);
        camera.lookAt(0, 0, 0);
        
        const renderer = new THREE.WebGLRenderer({ antialias: true });
        renderer.setSize(window.innerWidth, window.innerHeight);
        document.getElementById('container').appendChild(renderer.domElement);
        
        // Grid
        const gridHelper = new THREE.GridHelper(20, 20, 0x333333, 0x222222);
        scene.add(gridHelper);
        
        // Axes
        const axesHelper = new THREE.AxesHelper(5);
        scene.add(axesHelper);
        
        // Axis labels (simple approach using sprites would be better but keeping it simple)
        function createAxisLine(color, start, end) {
            const material = new THREE.LineBasicMaterial({ color });
            const geometry = new THREE.BufferGeometry().setFromPoints([
                new THREE.Vector3(...start),
                new THREE.Vector3(...end)
            ]);
            return new THREE.Line(geometry, material);
        }
        
        // Device objects and trails
        const devices = {};
        const trails = {};
        const MAX_TRAIL_POINTS = 500;
        
        const colors = {
            robot: 0x00ff88,
            gps: 0xff8800,
            slam: 0x00aaff
        };
        
        function createDeviceMesh(type) {
            const color = colors[type] || 0xffffff;
            const group = new THREE.Group();
            
            // RealSense coordinate system (after transform to Three.js):
            // Red (X) = Right
            // Green (Y) = Up (was down in RealSense, flipped)
            // Blue (Z) = Back (camera looks in -Z in Three.js space)
            
            // Main body - cone pointing forward (-Z in Three.js = camera viewing direction)
            const bodyGeometry = new THREE.ConeGeometry(0.2, 0.6, 8);
            const bodyMaterial = new THREE.MeshBasicMaterial({ color });
            const body = new THREE.Mesh(bodyGeometry, bodyMaterial);
            body.rotation.x = Math.PI / 2;  // Point cone in -Z direction (forward)
            group.add(body);
            
            // Ring around body (in XY plane)
            const ringGeometry = new THREE.TorusGeometry(0.3, 0.03, 8, 16);
            const ringMaterial = new THREE.MeshBasicMaterial({ color, transparent: true, opacity: 0.5 });
            const ring = new THREE.Mesh(ringGeometry, ringMaterial);
            // Ring lies flat in XY plane
            group.add(ring);
            
            // === Orientation Axes (matching RealSense after coord transform) ===
            
            // X axis (Right) - RED
            const xGeometry = new THREE.CylinderGeometry(0.025, 0.025, 0.6, 6);
            const xMaterial = new THREE.MeshBasicMaterial({ color: 0xff3333 });
            const xAxis = new THREE.Mesh(xGeometry, xMaterial);
            xAxis.rotation.z = Math.PI / 2;  // Rotate to point along X
            xAxis.position.set(0.3, 0, 0);
            group.add(xAxis);
            // X arrow tip
            const xTip = new THREE.Mesh(new THREE.ConeGeometry(0.06, 0.15, 6), xMaterial);
            xTip.rotation.z = -Math.PI / 2;
            xTip.position.set(0.65, 0, 0);
            group.add(xTip);
            
            // Y axis (Up) - GREEN
            const yGeometry = new THREE.CylinderGeometry(0.025, 0.025, 0.6, 6);
            const yMaterial = new THREE.MeshBasicMaterial({ color: 0x33ff33 });
            const yAxis = new THREE.Mesh(yGeometry, yMaterial);
            // Already points up by default
            yAxis.position.set(0, 0.3, 0);
            group.add(yAxis);
            // Y arrow tip
            const yTip = new THREE.Mesh(new THREE.ConeGeometry(0.06, 0.15, 6), yMaterial);
            yTip.position.set(0, 0.65, 0);
            group.add(yTip);
            
            // Z axis (Back / -Forward) - BLUE (camera looks in -Z)
            const zGeometry = new THREE.CylinderGeometry(0.025, 0.025, 0.6, 6);
            const zMaterial = new THREE.MeshBasicMaterial({ color: 0x3333ff });
            const zAxis = new THREE.Mesh(zGeometry, zMaterial);
            zAxis.rotation.x = Math.PI / 2;  // Rotate to point along Z
            zAxis.position.set(0, 0, 0.3);
            group.add(zAxis);
            // Z arrow tip (pointing +Z which is backward)
            const zTip = new THREE.Mesh(new THREE.ConeGeometry(0.06, 0.15, 6), zMaterial);
            zTip.rotation.x = Math.PI / 2;
            zTip.position.set(0, 0, 0.65);
            group.add(zTip);
            
            // Forward indicator (-Z direction, where camera looks) - CYAN
            const fwdGeometry = new THREE.CylinderGeometry(0.03, 0.03, 0.8, 6);
            const fwdMaterial = new THREE.MeshBasicMaterial({ color: 0x00ffff });
            const fwdAxis = new THREE.Mesh(fwdGeometry, fwdMaterial);
            fwdAxis.rotation.x = Math.PI / 2;
            fwdAxis.position.set(0, 0, -0.4);  // -Z is forward
            group.add(fwdAxis);
            // Forward arrow tip
            const fwdTip = new THREE.Mesh(new THREE.ConeGeometry(0.08, 0.2, 6), fwdMaterial);
            fwdTip.rotation.x = -Math.PI / 2;  // Point in -Z
            fwdTip.position.set(0, 0, -0.9);
            group.add(fwdTip);
            
            return group;
        }
        
        function createTrail(type) {
            const color = colors[type] || 0x444444;
            
            // Create geometry with color attribute for fading
            const geometry = new THREE.BufferGeometry();
            const positions = new Float32Array(MAX_TRAIL_POINTS * 3);
            const colorArray = new Float32Array(MAX_TRAIL_POINTS * 3);
            geometry.setAttribute('position', new THREE.BufferAttribute(positions, 3));
            geometry.setAttribute('color', new THREE.BufferAttribute(colorArray, 3));
            geometry.setDrawRange(0, 0);
            
            const material = new THREE.LineBasicMaterial({ 
                vertexColors: true,
                transparent: true,
                opacity: 0.8
            });
            
            const line = new THREE.Line(geometry, material);
            line.userData.baseColor = new THREE.Color(color);
            return line;
        }
        
        function updateTrailColors(trail, pointCount) {
            const colors = trail.geometry.attributes.color.array;
            const baseColor = trail.userData.baseColor;
            
            for (let i = 0; i < pointCount; i++) {
                // Fade from dim (old) to bright (new)
                const t = pointCount > 1 ? i / (pointCount - 1) : 1;
                const fade = 0.1 + t * 0.9;  // 10% to 100%
                colors[i * 3] = baseColor.r * fade;
                colors[i * 3 + 1] = baseColor.g * fade;
                colors[i * 3 + 2] = baseColor.b * fade;
            }
            trail.geometry.attributes.color.needsUpdate = true;
        }
        
        function updateDevice(data) {
            if (!devices[data.id]) {
                // Create new device
                devices[data.id] = {
                    mesh: createDeviceMesh(data.serviceType),
                    trail: createTrail(data.serviceType),
                    trailPoints: [],
                    data: data
                };
                scene.add(devices[data.id].mesh);
                scene.add(devices[data.id].trail);
            }
            
            const device = devices[data.id];
            device.data = data;
            
            // RealSense/cuVSLAM coordinate system:
            //   X = right, Y = down, Z = forward (camera looking direction)
            // Three.js coordinate system:
            //   X = right, Y = up, Z = back (out of screen)
            // Transform: Three.x = SLAM.x, Three.y = -SLAM.y, Three.z = -SLAM.z
            const threeX = data.x;
            const threeY = -data.y;
            const threeZ = -data.z;
            
            // ALWAYS update position (every frame)
            device.mesh.position.set(threeX, threeY, threeZ);
            
            // ALWAYS update rotation using full quaternion if available
            if (data.qw !== undefined && data.qw !== null && !isNaN(data.qw)) {
                // Transform quaternion from RealSense to Three.js coords
                // RealSense: X=right, Y=down, Z=forward
                // Three.js: X=right, Y=up, Z=back
                // This is a 180° rotation around X axis
                const q = new THREE.Quaternion(data.qx, -data.qy, -data.qz, data.qw);
                q.normalize();
                device.mesh.setRotationFromQuaternion(q);
            } else {
                // Fallback to yaw-only
                device.mesh.rotation.set(0, -data.heading, 0);
            }
            
            // Update trail (only add point if moved enough to avoid clutter)
            const newPoint = new THREE.Vector3(threeX, threeY, threeZ);
            const lastPoint = device.trailPoints[device.trailPoints.length - 1];
            
            if (!lastPoint || newPoint.distanceTo(lastPoint) > 0.01) {  // 1cm threshold for trail
                device.trailPoints.push(newPoint.clone());
                if (device.trailPoints.length > MAX_TRAIL_POINTS) {
                    device.trailPoints.shift();
                }
                
                // Update trail geometry positions
                const positions = device.trail.geometry.attributes.position.array;
                for (let i = 0; i < device.trailPoints.length; i++) {
                    positions[i * 3] = device.trailPoints[i].x;
                    positions[i * 3 + 1] = device.trailPoints[i].y;
                    positions[i * 3 + 2] = device.trailPoints[i].z;
                }
                device.trail.geometry.attributes.position.needsUpdate = true;
                device.trail.geometry.setDrawRange(0, device.trailPoints.length);
                
                // Update fading colors
                updateTrailColors(device.trail, device.trailPoints.length);
            }
        }
        
        function updateDeviceList() {
            const container = document.getElementById('devices');
            container.innerHTML = '';
            document.getElementById('device-count').textContent = Object.keys(devices).length;
            
            let totalTrailPoints = 0;
            for (const id in devices) {
                const d = devices[id];
                totalTrailPoints += d.trailPoints.length;
                
                const div = document.createElement('div');
                div.className = `device ${d.data.serviceType}`;
                div.innerHTML = `
                    <span class="device-icon">${d.data.serviceType === 'robot' ? '🤖' : d.data.serviceType === 'gps' ? '📍' : '🎯'}</span>
                    <div>
                        <div class="device-name">${d.data.name}</div>
                        <div class="device-pos">(${d.data.x.toFixed(2)}, ${d.data.y.toFixed(2)}, ${d.data.z.toFixed(2)})</div>
                    </div>
                `;
                div.onclick = () => focusDevice(id);
                container.appendChild(div);
            }
            document.getElementById('trail-count').textContent = totalTrailPoints;
        }
        
        function focusDevice(id) {
            const device = devices[id];
            if (device) {
                const pos = device.mesh.position;
                camera.position.set(pos.x + 5, pos.y + 5, pos.z + 5);
                camera.lookAt(pos);
            }
        }
        
        // Mouse controls
        let isDragging = false;
        let previousMousePosition = { x: 0, y: 0 };
        
        renderer.domElement.addEventListener('mousedown', e => {
            isDragging = true;
            previousMousePosition = { x: e.clientX, y: e.clientY };
        });
        
        renderer.domElement.addEventListener('mousemove', e => {
            if (!isDragging) return;
            
            const deltaX = e.clientX - previousMousePosition.x;
            const deltaY = e.clientY - previousMousePosition.y;
            
            // Orbit around center
            const spherical = new THREE.Spherical();
            spherical.setFromVector3(camera.position);
            spherical.theta -= deltaX * 0.01;
            spherical.phi -= deltaY * 0.01;
            spherical.phi = Math.max(0.1, Math.min(Math.PI - 0.1, spherical.phi));
            camera.position.setFromSpherical(spherical);
            camera.lookAt(0, 0, 0);
            
            previousMousePosition = { x: e.clientX, y: e.clientY };
        });
        
        renderer.domElement.addEventListener('mouseup', () => isDragging = false);
        renderer.domElement.addEventListener('mouseleave', () => isDragging = false);
        
        renderer.domElement.addEventListener('wheel', e => {
            const factor = e.deltaY > 0 ? 1.1 : 0.9;
            camera.position.multiplyScalar(factor);
        });
        
        // Fetch positions
        async function fetchPositions() {
            try {
                const response = await fetch('/api/positions');
                const data = await response.json();
                data.forEach(updateDevice);
                updateDeviceList();
            } catch (e) {
                console.error('Fetch error:', e);
            }
        }
        
        // Animation loop
        let lastTime = performance.now();
        let frameCount = 0;
        
        function animate() {
            requestAnimationFrame(animate);
            renderer.render(scene, camera);
            
            // FPS counter
            frameCount++;
            const now = performance.now();
            if (now - lastTime >= 1000) {
                document.getElementById('fps').textContent = frameCount;
                frameCount = 0;
                lastTime = now;
            }
        }
        
        // Resize handler
        window.addEventListener('resize', () => {
            camera.aspect = window.innerWidth / window.innerHeight;
            camera.updateProjectionMatrix();
            renderer.setSize(window.innerWidth, window.innerHeight);
        });
        
        // Start
        animate();
        fetchPositions();
        setInterval(fetchPositions, 50); // 20 Hz update for smoother trails
    </script>
</body>
</html>
""";
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        int port = 8080;
        
        for (int i = 0; i < args.length; i++) {
            if ((args[i].equals("--port") || args[i].equals("-p")) && i + 1 < args.length) {
                port = Integer.parseInt(args[++i]);
            }
            if (args[i].equals("--help") || args[i].equals("-h")) {
                System.out.println("""
                    OneTouch Dashboard
                    
                    Usage: run-dashboard.bat [options]
                    
                    Options:
                      --port, -p <port>   HTTP port (default: 8080)
                      --help, -h          Show this help
                    """);
                return;
            }
        }
        
        try {
            Dashboard dashboard = new Dashboard(port);
            dashboard.start();
            
            // Run until interrupted
            Thread.currentThread().join();
        } catch (Exception e) {
            log.error("Dashboard failed", e);
        }
    }
}

