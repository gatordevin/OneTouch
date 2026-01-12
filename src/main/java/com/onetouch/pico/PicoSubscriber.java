package com.onetouch.pico;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Auto-discovering subscriber for Pico telemetry.
 * 
 * <p>Automatically discovers Pico nodes on the network and subscribes
 * to their telemetry - no IP addresses needed!
 * 
 * <p>Run with: deploy.bat pico-sub
 */
public class PicoSubscriber {
    
    private static final Logger log = LoggerFactory.getLogger(PicoSubscriber.class);
    
    private final PicoDiscovery discovery;
    private final Map<String, PicoConnection> connections = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean running = new AtomicBoolean(true);
    
    // Stats
    private final AtomicLong totalMessages = new AtomicLong(0);
    
    public PicoSubscriber() throws IOException {
        this.discovery = new PicoDiscovery()
            .onDiscovered(this::onNodeDiscovered)
            .onLost(this::onNodeLost);
    }
    
    public void start() throws IOException {
        discovery.start();
        
        // Stats printer
        executor.submit(() -> {
            while (running.get()) {
                try {
                    Thread.sleep(10000);
                    printStats();
                } catch (InterruptedException e) {
                    break;
                }
            }
        });
    }
    
    private void onNodeDiscovered(PicoDiscovery.PicoNode node) {
        // Connect to the node's telemetry server
        executor.submit(() -> connectToNode(node));
    }
    
    private void onNodeLost(PicoDiscovery.PicoNode node) {
        PicoConnection conn = connections.remove(node.nodeId);
        if (conn != null) {
            conn.close();
        }
    }
    
    private void connectToNode(PicoDiscovery.PicoNode node) {
        int retryCount = 0;
        final int maxRetries = 3;
        
        while (running.get() && retryCount < maxRetries) {
            try {
                Socket socket = new Socket(node.address, node.port);
                socket.setSoTimeout(10000);  // 10 seconds - heartbeats come every 1s
                socket.setTcpNoDelay(true);
                socket.setKeepAlive(true);
                
                PicoConnection conn = new PicoConnection(node, socket);
                connections.put(node.nodeId, conn);
                
                log.info("✅ Connected to {}", node.nodeId);
                retryCount = 0;  // Reset on successful connection
                
                // Read telemetry in a loop
                try (var in = new DataInputStream(socket.getInputStream())) {
                    while (running.get() && socket.isConnected()) {
                        // Read frame: [2-byte length][payload]
                        int len = in.readUnsignedShort();
                        byte[] data = new byte[len];
                        in.readFully(data);
                        
                        String message = new String(data, StandardCharsets.UTF_8);
                        processMessage(node.nodeId, message);
                        
                        conn.messageCount++;
                        conn.lastMessageTime = System.currentTimeMillis();
                        totalMessages.incrementAndGet();
                    }
                }
            } catch (SocketTimeoutException e) {
                log.warn("⏰ Timeout reading from {} (retry {}/{})", node.nodeId, ++retryCount, maxRetries);
            } catch (IOException e) {
                if (running.get()) {
                    log.warn("❌ Connection lost to {}: {} (retry {}/{})", 
                        node.nodeId, e.getMessage(), ++retryCount, maxRetries);
                }
            } finally {
                connections.remove(node.nodeId);
            }
            
            // Wait before retry
            if (running.get() && retryCount < maxRetries) {
                try {
                    Thread.sleep(2000);
                } catch (InterruptedException e) {
                    break;
                }
            }
        }
        
        if (retryCount >= maxRetries) {
            log.error("❌ Failed to connect to {} after {} retries", node.nodeId, maxRetries);
        }
    }
    
    private void processMessage(String nodeId, String message) {
        // Format: TYPE|topic|payload
        String[] parts = message.split("\\|", 3);
        if (parts.length < 2) return;
        
        String type = parts[0];
        
        switch (type) {
            case "HELLO" -> {
                log.info("👋 Hello from {} (v{})", parts[1], parts.length > 2 ? parts[2] : "?");
            }
            case "PUB" -> {
                if (parts.length >= 3) {
                    String topic = parts[1];
                    String payload = parts[2];
                    handleTelemetry(topic, payload);
                }
            }
        }
    }
    
    private void handleTelemetry(String topic, String payload) {
        if (topic.contains("/motor/telemetry")) {
            printMotorTelemetry(topic, payload);
        } else if (topic.contains("/heartbeat")) {
            printHeartbeat(topic, payload);
        } else {
            System.out.printf("📨 %s%n", topic);
        }
    }
    
    private void printMotorTelemetry(String topic, String payload) {
        try {
            double velocity = extractDouble(payload, "velocity");
            double position = extractDouble(payload, "position");
            double current = extractDouble(payload, "current");
            double busVoltage = extractDouble(payload, "bus_voltage");
            double temperature = extractDouble(payload, "temperature");
            int state = extractInt(payload, "state");
            long sequence = extractLong(payload, "sequence");
            
            // Compact single-line output for high-frequency data
            System.out.printf("⚙️  [%s] seq=%d | vel=%+7.3f | pos=%+8.3f | I=%5.2fA | V=%5.1fV | T=%4.1f°C | state=%d%n",
                extractNodeFromTopic(topic), sequence, velocity, position, current, busVoltage, temperature, state);
            
        } catch (Exception e) {
            // Ignore parse errors
        }
    }
    
    private void printHeartbeat(String topic, String payload) {
        try {
            String nodeId = extractString(payload, "node_id");
            long uptimeMs = extractLong(payload, "uptime_ms");
            int status = extractInt(payload, "status");
            long freeHeap = extractLong(payload, "free_heap");
            
            String statusStr = switch (status) {
                case 2 -> "🟢 RUNNING";
                case 3 -> "🟡 DEGRADED";
                case 5 -> "🔴 ERROR";
                default -> "⚪ UNKNOWN";
            };
            
            System.out.printf("💓 [%s] %s | uptime=%ds | heap=%dKB%n",
                nodeId, statusStr, uptimeMs / 1000, freeHeap / 1024);
            
        } catch (Exception e) {
            // Ignore parse errors
        }
    }
    
    private String extractNodeFromTopic(String topic) {
        int slash = topic.indexOf('/');
        return slash > 0 ? topic.substring(0, slash) : topic;
    }
    
    // Simple JSON extractors
    private double extractDouble(String json, String key) {
        int idx = json.indexOf("\"" + key + "\":");
        if (idx < 0) return 0;
        int start = idx + key.length() + 3;
        int end = json.indexOf(",", start);
        if (end < 0) end = json.indexOf("}", start);
        return Double.parseDouble(json.substring(start, end).trim());
    }
    
    private int extractInt(String json, String key) {
        return (int) extractDouble(json, key);
    }
    
    private long extractLong(String json, String key) {
        return (long) extractDouble(json, key);
    }
    
    private String extractString(String json, String key) {
        int idx = json.indexOf("\"" + key + "\":\"");
        if (idx < 0) return "";
        int start = idx + key.length() + 4;
        int end = json.indexOf("\"", start);
        return json.substring(start, end);
    }
    
    private void printStats() {
        System.out.println();
        System.out.println("════════════════ STATS ════════════════");
        System.out.printf("Total messages: %d%n", totalMessages.get());
        System.out.printf("Connected nodes: %d%n", connections.size());
        for (var conn : connections.values()) {
            System.out.printf("  └─ %s: %d msgs%n", conn.node.nodeId, conn.messageCount);
        }
        System.out.println("════════════════════════════════════════");
        System.out.println();
    }
    
    public void stop() {
        running.set(false);
        discovery.close();
        for (var conn : connections.values()) {
            conn.close();
        }
        executor.shutdown();
    }
    
    static class PicoConnection {
        final PicoDiscovery.PicoNode node;
        final Socket socket;
        long messageCount = 0;
        long lastMessageTime = 0;
        
        PicoConnection(PicoDiscovery.PicoNode node, Socket socket) {
            this.node = node;
            this.socket = socket;
        }
        
        void close() {
            try {
                socket.close();
            } catch (IOException ignored) {}
        }
    }
    
    // ==================== Main ====================
    
    public static void main(String[] args) {
        System.out.println();
        System.out.println("╔═══════════════════════════════════════════════════════════════╗");
        System.out.println("║              OneTouch Pico Subscriber                         ║");
        System.out.println("╠═══════════════════════════════════════════════════════════════╣");
        System.out.println("║  Auto-discovering Pico nodes on the network...                ║");
        System.out.println("║  Press Ctrl+C to exit                                         ║");
        System.out.println("╚═══════════════════════════════════════════════════════════════╝");
        System.out.println();
        
        for (String arg : args) {
            if (arg.equals("--help") || arg.equals("-h")) {
                System.out.println("""
                    OneTouch Pico Subscriber
                    
                    Automatically discovers and subscribes to Pico telemetry.
                    No configuration needed!
                    
                    Usage: deploy.bat pico-sub
                    
                    The subscriber will:
                      1. Listen for Pico discovery beacons (UDP multicast)
                      2. Auto-connect to discovered Picos
                      3. Display telemetry in real-time
                    """);
                return;
            }
        }
        
        try {
            PicoSubscriber sub = new PicoSubscriber();
            sub.start();
            
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                sub.printStats();
                sub.stop();
            }));
            
            System.out.println("🔍 Listening for Pico beacons...\n");
            
            Thread.currentThread().join();
            
        } catch (Exception e) {
            log.error("Subscriber failed", e);
            System.exit(1);
        }
    }
}
