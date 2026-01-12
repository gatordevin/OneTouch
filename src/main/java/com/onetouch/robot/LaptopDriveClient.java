package com.onetouch.robot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Iterator;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

/**
 * Laptop client with web UI that connects to JetsonRobotController.
 *
 * This runs on your laptop and provides a web dashboard for driving the robot.
 * It connects to the Jetson's command/telemetry ports.
 *
 * Run:
 *   gradlew run -PmainClass=com.onetouch.robot.LaptopDriveClient --args="<jetson-ip>"
 *
 * Then open: http://localhost:8080
 */
public class LaptopDriveClient {

    private static final int WEB_PORT = 8080;
    private static final int JETSON_CMD_PORT = 5590;
    private static final int JETSON_TEL_PORT = 5591;

    private static String jetsonIp;
    private static Socket cmdSocket;
    private static PrintWriter cmdOut;
    private static BufferedReader cmdIn;
    private static final Object cmdLock = new Object();  // Lock for command/response pairs

    private static volatile boolean running = true;
    private static volatile String lastTelemetry = "{}";
    private static volatile float throttle = 0;
    private static volatile float steering = 0;

    // Connection health tracking
    private static volatile long lastTelemetryTime = 0;
    private static volatile long lastCommandAckTime = 0;
    private static volatile long commandsSent = 0;
    private static volatile long commandsAcked = 0;
    private static volatile long telemetryReceived = 0;
    private static volatile double avgLatencyMs = 0;
    private static volatile boolean cmdConnected = false;
    private static volatile boolean telConnected = false;

    // For update rate calculation
    private static volatile long telemetryCountWindow = 0;
    private static volatile long lastTelemetryCountTime = 0;
    private static volatile double telemetryHz = 0;

    // Current boundary (stored locally, sent to Jetson)
    private static volatile String currentBoundaryJson = null;

    // SSE clients for telemetry streaming
    private static final Set<HttpExchange> sseClients = ConcurrentHashMap.newKeySet();

    public static void main(String[] args) throws Exception {
        if (args.length < 1) {
            System.err.println("Usage: LaptopDriveClient <jetson-ip>");
            System.err.println("Example: LaptopDriveClient 192.168.1.100");
            System.exit(1);
        }

        jetsonIp = args[0];
        System.out.println("🤖 Robot Drive Client");
        System.out.println("   Jetson IP: " + jetsonIp);

        // Connect to Jetson
        connectToJetson();

        startCommandSender();
        startTelemetryReader();

        // Start web server
        HttpServer server = HttpServer.create(new InetSocketAddress(WEB_PORT), 0);
        server.createContext("/", LaptopDriveClient::handleRoot);
        server.createContext("/api/drive", LaptopDriveClient::handleDrive);
        server.createContext("/api/config", LaptopDriveClient::handleConfig);
        server.createContext("/api/telemetry", LaptopDriveClient::handleTelemetrySSE);
        server.createContext("/api/boundary", LaptopDriveClient::handleBoundary);
        server.createContext("/api/coverage/start", LaptopDriveClient::handleCoverageStart);
        server.createContext("/api/coverage/stop", LaptopDriveClient::handleCoverageStop);
        server.createContext("/api/recording/start", LaptopDriveClient::handleRecordingStart);
        server.createContext("/api/recording/stop", LaptopDriveClient::handleRecordingStop);
        server.createContext("/api/recording/pause", LaptopDriveClient::handleRecordingPause);
        server.createContext("/api/recording/resume", LaptopDriveClient::handleRecordingResume);
        server.createContext("/api/recording/status", LaptopDriveClient::handleRecordingStatus);
        server.createContext("/static/", LaptopDriveClient::handleStaticFiles);
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        System.out.println();
        System.out.println("🌐 Dashboard at: http://localhost:" + WEB_PORT);
        System.out.println("   Open in your browser!");

        // Open browser
        try {
            if (System.getProperty("os.name").toLowerCase().contains("win")) {
                Runtime.getRuntime().exec("cmd /c start http://localhost:" + WEB_PORT);
            }
        } catch (Exception e) { }

        // Shutdown hook
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            System.out.println("\n🛑 Shutting down...");
            running = false;
            try {
                if (cmdSocket != null) cmdSocket.close();
            } catch (Exception e) { }
        }));

        // Keep running
        while (running) {
            Thread.sleep(1000);
        }
    }

    static void connectToJetson() throws Exception {
        System.out.println("🔌 Connecting to Jetson at " + jetsonIp + "...");

        // Connect command socket
        cmdSocket = new Socket(jetsonIp, JETSON_CMD_PORT);
        cmdOut = new PrintWriter(cmdSocket.getOutputStream(), true);
        cmdIn = new BufferedReader(new InputStreamReader(cmdSocket.getInputStream()));

        cmdConnected = true;
        System.out.println("✅ Command connection established");

        // Test connection
        cmdOut.println("STATUS");
        String response = cmdIn.readLine();
        if (response != null) {
            System.out.println("✅ Jetson responded: " + response);
        }
    }

    static void startCommandSender() {
        Thread t = new Thread(() -> {
            while (running) {
                try {
                    // Send drive command
                    synchronized (cmdOut) {
                        cmdOut.printf("DRIVE %.3f %.3f%n", throttle, steering);
                        commandsSent++;
                    }

                    Thread.sleep(50); // 20Hz command rate
                } catch (Exception e) {
                    System.err.println("Command sender error: " + e.getMessage());
                    cmdConnected = false;
                    try {
                        Thread.sleep(1000);
                    } catch (InterruptedException ie) { }
                }
            }
        }, "command-sender");
        t.setDaemon(true);
        t.start();
    }

    static void startTelemetryReader() {
        Thread t = new Thread(() -> {
            try {
                Socket telSocket = new Socket(jetsonIp, JETSON_TEL_PORT);
                telSocket.setSoTimeout(5000);
                BufferedReader telIn = new BufferedReader(new InputStreamReader(telSocket.getInputStream()));
                telConnected = true;
                System.out.println("✅ Telemetry connection established");

                while (running) {
                    try {
                        String line = telIn.readLine();
                        if (line != null && line.startsWith("{")) {
                            lastTelemetry = line;
                            lastTelemetryTime = System.currentTimeMillis();
                            telemetryReceived++;
                            telemetryCountWindow++;

                            // Calculate update rate
                            long now = System.currentTimeMillis();
                            if (now - lastTelemetryCountTime >= 1000) {
                                telemetryHz = telemetryCountWindow * 1000.0 / (now - lastTelemetryCountTime);
                                telemetryCountWindow = 0;
                                lastTelemetryCountTime = now;
                            }

                            // Push to SSE clients
                            String sseData = "data: " + line + "\n\n";
                            byte[] sseBytes = sseData.getBytes(StandardCharsets.UTF_8);
                            
                            Iterator<HttpExchange> it = sseClients.iterator();
                            while (it.hasNext()) {
                                HttpExchange client = it.next();
                                try {
                                    client.getResponseBody().write(sseBytes);
                                    client.getResponseBody().flush();
                                } catch (Exception e) {
                                    it.remove();
                                }
                            }
                        }
                    } catch (java.net.SocketTimeoutException e) {
                        // Timeout is OK, just continue
                    }
                }
            } catch (Exception e) {
                System.err.println("Telemetry reader error: " + e.getMessage());
                telConnected = false;
            }
        }, "telemetry-reader");
        t.setDaemon(true);
        t.start();
    }

    static void handleRoot(HttpExchange ex) throws IOException {
        // Serve the HTML file from resources
        try (InputStream is = LaptopDriveClient.class.getClassLoader().getResourceAsStream("index.html")) {
            if (is == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }

            byte[] data = is.readAllBytes();
            ex.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            ex.sendResponseHeaders(200, data.length);
            ex.getResponseBody().write(data);
        } catch (IOException e) {
            ex.sendResponseHeaders(500, -1);
        }
        ex.close();
    }

    static void handleDrive(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        // Parse throttle/steering from JSON and update state
        throttle = extractFloat(body, "throttle");
        steering = extractFloat(body, "steering");

        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, 2);
        ex.getResponseBody().write("{}".getBytes());
        ex.close();
    }

    static void handleConfig(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);

        // Parse config command
        String param = extractString(body, "param");
        float value = extractFloat(body, "value");

        // Send CONFIG command to Jetson
        String response;
        synchronized (cmdOut) {
            cmdOut.printf("CONFIG %s %.2f%n", param.toUpperCase(), value);
            try {
                Thread.sleep(50);
                if (cmdIn.ready()) {
                    response = "{\"ok\":true,\"response\":\"" + cmdIn.readLine() + "\"}";
                } else {
                    response = "{\"ok\":true}";
                }
            } catch (Exception e) {
                response = "{\"ok\":false}";
            }
        }

        ex.getResponseHeaders().set("Content-Type", "application/json");
        ex.sendResponseHeaders(200, response.length());
        ex.getResponseBody().write(response.getBytes());
        ex.close();
    }

    static void handleTelemetrySSE(HttpExchange ex) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "text/event-stream");
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("Connection", "keep-alive");
        ex.sendResponseHeaders(200, 0);
        sseClients.add(ex);
    }

    static void handleBoundary(HttpExchange ex) throws IOException {
        String method = ex.getRequestMethod();

        if ("POST".equals(method)) {
            String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            currentBoundaryJson = body;

            synchronized (cmdOut) {
                cmdOut.println("BOUNDARY " + body.replace("\n", " ").replace("\r", ""));
            }

            System.out.println("📍 Boundary set: " + body.substring(0, Math.min(100, body.length())) + "...");
            sendResponse(ex, 200, "{\"ok\":true}");

        } else if ("DELETE".equals(method)) {
            currentBoundaryJson = null;
            synchronized (cmdOut) {
                cmdOut.println("BOUNDARY CLEAR");
            }
            System.out.println("📍 Boundary cleared");
            sendResponse(ex, 200, "{\"ok\":true}");

        } else if ("GET".equals(method)) {
            String resp = currentBoundaryJson != null ? currentBoundaryJson : "{}";
            sendResponse(ex, 200, resp);

        } else {
            ex.sendResponseHeaders(405, -1);
            ex.close();
        }
    }

    static void handleCoverageStart(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        String body = new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        float speed = extractFloat(body, "speed");
        if (speed <= 0) speed = 0.4f;

        String response;
        synchronized (cmdLock) {
            try {
                // Drain any pending responses from DRIVE commands
                while (cmdIn.ready()) {
                    cmdIn.readLine();
                }
                
                // Send our command
                cmdOut.printf("COVERAGE START %.2f%n", speed);
                cmdOut.flush();
                
                // Wait for response with timeout
                long start = System.currentTimeMillis();
                while (!cmdIn.ready() && System.currentTimeMillis() - start < 500) {
                    Thread.sleep(10);
                }
                
                if (cmdIn.ready()) {
                    response = cmdIn.readLine();
                } else {
                    response = "NO_RESPONSE";
                }
            } catch (Exception e) {
                response = "ERROR: " + e.getMessage();
            }
        }

        if (response != null && response.startsWith("OK")) {
            System.out.println("🤖 Coverage started at " + (speed * 100) + "% speed");
            sendResponse(ex, 200, "{\"ok\":true,\"speed\":" + speed + "}");
        } else {
            System.out.println("❌ Coverage failed: " + response);
            sendResponse(ex, 400, "{\"ok\":false,\"error\":\"" + response + "\"}");
        }
    }

    static void handleCoverageStop(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("COVERAGE STOP");
        }

        synchronized (cmdOut) {
            cmdOut.println("STOP");
        }

        System.out.println("🛑 Coverage stopped");
        sendResponse(ex, 200, "{\"ok\":true}");
    }

    static void handleRecordingStart(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("RECORDING START");
        }

        System.out.println("📝 Recording started by dashboard");
        sendResponse(ex, 200, "{\"ok\":true,\"status\":\"started\"}");
    }

    static void handleRecordingStop(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("RECORDING STOP");
        }

        System.out.println("🛑 Recording stopped by dashboard");
        sendResponse(ex, 200, "{\"ok\":true,\"status\":\"stopped\"}");
    }

    static void handleRecordingPause(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("RECORDING PAUSE");
        }

        System.out.println("⏸️ Recording paused by dashboard");
        sendResponse(ex, 200, "{\"ok\":true,\"status\":\"paused\"}");
    }

    static void handleRecordingResume(HttpExchange ex) throws IOException {
        if (!"POST".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("RECORDING RESUME");
        }

        System.out.println("▶️ Recording resumed by dashboard");
        sendResponse(ex, 200, "{\"ok\":true,\"status\":\"resumed\"}");
    }

    static void handleRecordingStatus(HttpExchange ex) throws IOException {
        if (!"GET".equals(ex.getRequestMethod())) {
            ex.sendResponseHeaders(405, -1);
            ex.close();
            return;
        }

        synchronized (cmdOut) {
            cmdOut.println("RECORDING STATUS");
            try {
                Thread.sleep(100);
                if (cmdIn.ready()) {
                    String response = cmdIn.readLine();
                    if (response != null && response.startsWith("RECORDING STATUS=")) {
                        String[] parts = response.split(" ");
                        boolean enabled = parts.length >= 1 && parts[0].contains("ON");
                        boolean paused = parts.length >= 2 && parts[1].contains("YES");

                        String status = "stopped";
                        if (enabled) {
                            status = paused ? "paused" : "recording";
                        }

                        sendResponse(ex, 200, String.format("{\"enabled\":%s,\"paused\":%s,\"status\":\"%s\"}",
                            enabled, paused, status));
                        return;
                    }
                }
            } catch (Exception e) { }
        }

        sendResponse(ex, 200, "{\"enabled\":false,\"paused\":false,\"status\":\"stopped\"}");
    }

    static void handleStaticFiles(HttpExchange ex) throws IOException {
        String path = ex.getRequestURI().getPath();
        if (!path.startsWith("/static/")) {
            ex.sendResponseHeaders(404, -1);
            ex.close();
            return;
        }

        String resourcePath = path.substring(8);

        try (InputStream is = LaptopDriveClient.class.getClassLoader().getResourceAsStream("static/" + resourcePath)) {
            if (is == null) {
                ex.sendResponseHeaders(404, -1);
                ex.close();
                return;
            }

            byte[] data = is.readAllBytes();

            String contentType = "application/octet-stream";
            if (resourcePath.endsWith(".js")) {
                contentType = "application/javascript";
            } else if (resourcePath.endsWith(".css")) {
                contentType = "text/css";
            } else if (resourcePath.endsWith(".png")) {
                contentType = "image/png";
            } else if (resourcePath.endsWith(".jpg") || resourcePath.endsWith(".jpeg")) {
                contentType = "image/jpeg";
            }

            ex.getResponseHeaders().set("Content-Type", contentType);
            ex.sendResponseHeaders(200, data.length);
            ex.getResponseBody().write(data);
        } catch (IOException e) {
            ex.sendResponseHeaders(500, -1);
        }
        ex.close();
    }

    static String extractString(String json, String key) {
        try {
            int idx = json.indexOf("\"" + key + "\"");
            if (idx < 0) return "";
            int start = json.indexOf("\"", json.indexOf(":", idx) + 1) + 1;
            int end = json.indexOf("\"", start);
            return json.substring(start, end);
        } catch (Exception e) {
            return "";
        }
    }

    static float extractFloat(String json, String key) {
        try {
            int idx = json.indexOf("\"" + key + "\"");
            if (idx < 0) return 0;
            int start = json.indexOf(":", idx) + 1;
            int end = json.indexOf(",", start);
            if (end < 0) end = json.indexOf("}", start);
            return Float.parseFloat(json.substring(start, end).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    static void sendResponse(HttpExchange ex, int code, String body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", "application/json");
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.sendResponseHeaders(code, bytes.length);
        ex.getResponseBody().write(bytes);
        ex.close();
    }
}
