package com.onetouch.pico;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.TopicRegistry;
import com.onetouch.discovery.Discovery;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * ZeroMQ Bridge for Pico telemetry.
 * 
 * <p>Auto-discovers Pico nodes on the network and republishes their telemetry
 * to the ZeroMQ network, making it visible to the Dashboard and other services.
 * 
 * <p>Architecture:
 * <pre>
 * ┌─────────────┐  UDP beacon   ┌─────────────┐  ZeroMQ    ┌─────────────┐
 * │    Pico     │ ─────────────►│  PicoBridge │ ──────────►│  Dashboard  │
 * │   (node)    │◄─────────────►│   (this)    │            │ Subscribers │
 * └─────────────┘  TCP telemetry└─────────────┘            └─────────────┘
 * </pre>
 * 
 * <p>Run with: deploy.bat bridge
 */
public class PicoBridge {
    
    private static final Logger log = LoggerFactory.getLogger(PicoBridge.class);
    
    private final OneTouchContext ctx;
    private final Discovery discovery;
    private final Publisher publisher;
    private final TopicRegistry topics;
    private final PicoDiscovery picoDiscovery;
    
    private final Map<String, PicoConnection> connections = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    
    // Stats
    private final AtomicLong messagesReceived = new AtomicLong(0);
    private final AtomicLong messagesPublished = new AtomicLong(0);
    
    public PicoBridge(int telemetryPort) throws IOException {
        this.ctx = OneTouchContext.create();
        
        // Register topics we'll publish
        this.topics = new TopicRegistry("pico-bridge");
        topics.register("motor/telemetry", "proto:MotorTelemetry,rate:20");
        topics.register("system/heartbeat", "proto:Heartbeat,rate:1");
        
        // Create ZMQ publisher
        this.publisher = ctx.publisher("")
            .highWaterMark(1000)
            .bind("tcp://*:" + telemetryPort);
        
        // Setup ZRE discovery so Dashboard can find us
        this.discovery = Discovery.create(ctx, "pico-bridge")
            .header("service", "pico-bridge")
            .header("version", "1.0.0")
            .header("telemetry-port", String.valueOf(telemetryPort))
            .header("topics", topics.toHeaderValue());
        
        // Setup Pico discovery
        this.picoDiscovery = new PicoDiscovery()
            .onDiscovered(this::onPicoDiscovered)
            .onLost(this::onPicoLost);
    }
    
    public void start() throws IOException {
        running.set(true);
        
        // Start ZRE discovery
        discovery.start();
        
        // Start Pico discovery
        picoDiscovery.start();
        
        log.info("");
        log.info("╔═══════════════════════════════════════════════════════════════╗");
        log.info("║                    OneTouch Pico Bridge                       ║");
        log.info("╠═══════════════════════════════════════════════════════════════╣");
        log.info("║  ZMQ Publish: tcp://*:5591                                    ║");
        log.info("║  Topics: motor/telemetry, system/heartbeat                    ║");
        log.info("╠═══════════════════════════════════════════════════════════════╣");
        log.info("║  Auto-discovering Pico nodes via UDP multicast...             ║");
        log.info("╚═══════════════════════════════════════════════════════════════╝");
        log.info("");
        
        // Stats printer
        executor.submit(this::statsLoop);
    }
    
    private void onPicoDiscovered(PicoDiscovery.PicoNode node) {
        log.info("🔌 Connecting to Pico: {} at tcp://{}:{}", node.nodeId, node.address, node.port);
        executor.submit(() -> connectToPico(node));
    }
    
    private void onPicoLost(PicoDiscovery.PicoNode node) {
        PicoConnection conn = connections.remove(node.nodeId);
        if (conn != null) {
            conn.close();
            log.info("📴 Pico disconnected: {}", node.nodeId);
        }
    }
    
    private void connectToPico(PicoDiscovery.PicoNode node) {
        try {
            Socket socket = new Socket(node.address, node.port);
            socket.setSoTimeout(5000);
            socket.setTcpNoDelay(true);
            
            PicoConnection conn = new PicoConnection(node, socket);
            connections.put(node.nodeId, conn);
            
            log.info("✅ Connected to {} - republishing to ZMQ", node.nodeId);
            
            try (var in = new DataInputStream(socket.getInputStream())) {
                while (running.get() && socket.isConnected()) {
                    // Read frame
                    int len = in.readUnsignedShort();
                    byte[] data = new byte[len];
                    in.readFully(data);
                    
                    String message = new String(data, StandardCharsets.UTF_8);
                    processAndRepublish(node.nodeId, message);
                    
                    conn.messageCount++;
                    messagesReceived.incrementAndGet();
                }
            }
        } catch (SocketTimeoutException e) {
            log.warn("⏰ Timeout reading from {}", node.nodeId);
        } catch (IOException e) {
            if (running.get()) {
                log.warn("❌ Connection error with {}: {}", node.nodeId, e.getMessage());
            }
        } finally {
            connections.remove(node.nodeId);
        }
    }
    
    private void processAndRepublish(String nodeId, String message) {
        // Format: TYPE|topic|payload
        String[] parts = message.split("\\|", 3);
        if (parts.length < 3) return;
        
        String type = parts[0];
        if (!"PUB".equals(type)) return;
        
        String topic = parts[1];
        String payload = parts[2];
        
        // Republish to ZeroMQ
        publisher.send(topic, payload.getBytes(StandardCharsets.UTF_8));
        messagesPublished.incrementAndGet();
    }
    
    private void statsLoop() {
        while (running.get()) {
            try {
                Thread.sleep(10000);
                
                log.info("📊 Stats: {} Picos, {} msgs received, {} published to ZMQ",
                    connections.size(), messagesReceived.get(), messagesPublished.get());
                
                for (var conn : connections.values()) {
                    log.info("   └─ {}: {} msgs", conn.node.nodeId, conn.messageCount);
                }
                
            } catch (InterruptedException e) {
                break;
            }
        }
    }
    
    public void stop() {
        running.set(false);
        
        for (var conn : connections.values()) {
            conn.close();
        }
        connections.clear();
        
        picoDiscovery.close();
        executor.shutdown();
        discovery.stop();
        ctx.close();
        
        log.info("Pico Bridge stopped");
    }
    
    static class PicoConnection {
        final PicoDiscovery.PicoNode node;
        final Socket socket;
        long messageCount = 0;
        
        PicoConnection(PicoDiscovery.PicoNode node, Socket socket) {
            this.node = node;
            this.socket = socket;
        }
        
        void close() {
            try { socket.close(); } catch (IOException ignored) {}
        }
    }
    
    // ==================== Main ====================
    
    public static void main(String[] args) {
        int telemetryPort = 5591;
        
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--port", "-p" -> {
                    if (i + 1 < args.length) telemetryPort = Integer.parseInt(args[++i]);
                }
                case "--help", "-h" -> {
                    System.out.println("""
                        OneTouch Pico Bridge
                        
                        Auto-discovers Pico nodes and republishes their telemetry
                        to the ZeroMQ network for Dashboard and other services.
                        
                        Usage: deploy.bat bridge [options]
                        
                        Options:
                          --port, -p <port>   ZMQ publish port (default: 5591)
                          --help, -h          Show this help
                        
                        The bridge will:
                          1. Listen for Pico discovery beacons (UDP multicast)
                          2. Auto-connect to discovered Picos
                          3. Republish telemetry to ZeroMQ
                          4. Advertise itself via ZRE for Dashboard discovery
                        """);
                    return;
                }
            }
        }
        
        try {
            PicoBridge bridge = new PicoBridge(telemetryPort);
            bridge.start();
            
            Runtime.getRuntime().addShutdownHook(new Thread(bridge::stop));
            
            Thread.currentThread().join();
            
        } catch (Exception e) {
            log.error("Bridge failed", e);
            System.exit(1);
        }
    }
}
