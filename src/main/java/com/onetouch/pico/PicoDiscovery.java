package com.onetouch.pico;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.*;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import com.onetouch.pico.OneTouchCodec.*;

/**
 * Discovers Pico nodes on the network via UDP multicast beacons.
 * 
 * <p>Supports both legacy text beacons and new binary OneTouch beacons.
 * 
 * <h2>Legacy Format (v1)</h2>
 * <pre>ONETOUCH|{node_id}|{service}|{ip}|{port}|{topics}|{metadata}</pre>
 * 
 * <h2>Binary Format (v2)</h2>
 * <pre>
 * ┌──────────┬──────────┬──────────┬──────────┬──────────────────┐
 * │  Magic   │   Type   │  Flags   │  Length  │     Payload      │
 * │  0x4F54  │   0x08   │   0x00   │  N bytes │  DiscoveryBeacon │
 * └──────────┴──────────┴──────────┴──────────┴──────────────────┘
 * </pre>
 */
public class PicoDiscovery implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(PicoDiscovery.class);
    
    private static final String MULTICAST_GROUP = "239.0.0.1";
    private static final int DISCOVERY_PORT = 5670;
    private static final int STALE_TIMEOUT_MS = 5000;
    
    private final Map<String, PicoNode> nodes = new ConcurrentHashMap<>();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private final AtomicBoolean running = new AtomicBoolean(false);
    
    private Consumer<PicoNode> onDiscovered;
    private Consumer<PicoNode> onLost;
    private MulticastSocket socket;
    
    public PicoDiscovery onDiscovered(Consumer<PicoNode> callback) {
        this.onDiscovered = callback;
        return this;
    }
    
    public PicoDiscovery onLost(Consumer<PicoNode> callback) {
        this.onLost = callback;
        return this;
    }
    
    public void start() throws IOException {
        if (running.getAndSet(true)) return;
        
        // Join multicast group
        socket = new MulticastSocket(DISCOVERY_PORT);
        socket.setReuseAddress(true);
        socket.setSoTimeout(1000);  // 1 second timeout for clean shutdown
        
        InetAddress group = InetAddress.getByName(MULTICAST_GROUP);
        
        // Try to join on all available interfaces (more robust on Windows)
        boolean joined = false;
        for (var netIf : java.util.Collections.list(NetworkInterface.getNetworkInterfaces())) {
            if (!netIf.isUp() || netIf.isLoopback() || !netIf.supportsMulticast()) continue;
            try {
                socket.joinGroup(new InetSocketAddress(group, DISCOVERY_PORT), netIf);
                log.info("🔍 Joined multicast on interface: {}", netIf.getDisplayName());
                joined = true;
            } catch (IOException e) {
                // Ignore - not all interfaces support multicast
            }
        }
        
        if (!joined) {
            // Fallback to default interface
            socket.joinGroup(new InetSocketAddress(group, DISCOVERY_PORT), null);
            log.info("🔍 Joined multicast on default interface");
        }
        
        log.info("🔍 Pico Discovery listening on {}:{}", MULTICAST_GROUP, DISCOVERY_PORT);
        
        // Beacon listener
        executor.submit(this::listenLoop);
        
        // Stale node checker
        executor.submit(this::staleCheckLoop);
    }
    
    private void listenLoop() {
        byte[] buffer = new byte[1024];
        DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
        
        while (running.get()) {
            try {
                socket.receive(packet);
                processPacket(packet.getData(), packet.getLength(), packet.getAddress());
            } catch (SocketTimeoutException e) {
                // Normal timeout, continue
            } catch (IOException e) {
                if (running.get()) {
                    log.error("Receive error: {}", e.getMessage());
                }
            }
        }
    }
    
    private void processPacket(byte[] data, int length, InetAddress source) {
        if (length < 2) return;
        
        // Check for binary OneTouch frame (magic = 0x4F54 "OT")
        if (data[0] == 0x4F && data[1] == 0x54) {
            processBinaryBeacon(data, length, source);
        } else {
            // Try legacy text format
            String message = new String(data, 0, length, StandardCharsets.UTF_8);
            processTextBeacon(message, source);
        }
    }
    
    private void processBinaryBeacon(byte[] data, int length, InetAddress source) {
        if (length < OneTouchCodec.HEADER_SIZE) return;
        
        // Parse header
        OneTouchCodec.FrameHeader header = new OneTouchCodec.FrameHeader();
        int payloadLen = OneTouchCodec.parseHeader(data, 0, header);
        
        if (payloadLen < 0 || header.type != MessageType.DISCOVERY) return;
        if (length < OneTouchCodec.HEADER_SIZE + payloadLen) return;
        
        // Extract node ID from topic (first byte is length)
        int topicLen = data[OneTouchCodec.HEADER_SIZE] & 0xFF;
        if (topicLen == 0 || topicLen > 32) return;
        
        String nodeId = new String(data, OneTouchCodec.HEADER_SIZE + 1, topicLen, StandardCharsets.UTF_8);
        
        // Parse beacon payload
        int beaconStart = OneTouchCodec.HEADER_SIZE + 1 + topicLen;
        if (length < beaconStart + 24) return;  // Minimum beacon size
        
        ByteBuffer buf = ByteBuffer.wrap(data, beaconStart, length - beaconStart);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        
        int ipInt = buf.getInt();
        int telemetryPort = buf.getShort() & 0xFFFF;
        int commandPort = buf.getShort() & 0xFFFF;
        int capabilities = buf.getInt();
        int sequence = buf.getInt();
        int status = buf.get() & 0xFF;
        boolean odriveConnected = buf.get() != 0;
        int vMajor = buf.get() & 0xFF;
        int vMinor = buf.get() & 0xFF;
        int vPatch = buf.get() & 0xFF;
        
        // Convert IP
        String ip = String.format("%d.%d.%d.%d", 
            (ipInt >> 24) & 0xFF, (ipInt >> 16) & 0xFF,
            (ipInt >> 8) & 0xFF, ipInt & 0xFF);
        
        // Update or create node
        PicoNode node = nodes.get(nodeId);
        boolean isNew = (node == null);
        
        if (isNew) {
            node = new PicoNode();
            node.nodeId = nodeId;
            node.discoveredAt = System.currentTimeMillis();
            nodes.put(nodeId, node);
        }
        
        node.service = "motor-controller";
        node.address = ip;
        node.port = telemetryPort;  // Primary port for backward compat
        node.telemetryPort = telemetryPort;
        node.commandPort = commandPort;
        node.capabilities = capabilities;
        node.odriveConnected = odriveConnected;
        node.version = String.format("%d.%d.%d", vMajor, vMinor, vPatch);
        node.protocolVersion = 2;  // Binary protocol
        node.lastSeen = System.currentTimeMillis();
        
        if (isNew) {
            log.info("📡 Discovered Pico (v2): {} at tcp://{}:{}/{}", 
                nodeId, ip, telemetryPort, commandPort);
            log.info("   └─ Version: {}, ODrive: {}", node.version, odriveConnected);
            
            if (onDiscovered != null) {
                onDiscovered.accept(node);
            }
        }
    }
    
    private void processTextBeacon(String message, InetAddress source) {
        // Format: ONETOUCH|{node_id}|{service}|{ip}|{port}|{topics}|{metadata}
        if (!message.startsWith("ONETOUCH|")) return;
        
        String[] parts = message.split("\\|");
        if (parts.length < 6) return;
        
        String nodeId = parts[1];
        String service = parts[2];
        String ip = parts[3];
        int port = Integer.parseInt(parts[4]);
        String topics = parts[5];
        String metadata = parts.length > 6 ? parts[6] : "";
        
        PicoNode node = nodes.get(nodeId);
        boolean isNew = (node == null);
        
        if (isNew) {
            node = new PicoNode();
            node.nodeId = nodeId;
            node.service = service;
            node.address = ip;
            node.port = port;
            node.telemetryPort = port;
            node.commandPort = port;  // Same port for legacy
            node.topics = topics;
            node.metadata = metadata;
            node.discoveredAt = System.currentTimeMillis();
            node.protocolVersion = 1;  // Text protocol
            nodes.put(nodeId, node);
            
            log.info("📡 Discovered Pico (v1): {} at tcp://{}:{}", nodeId, ip, port);
            log.info("   └─ Topics: {}", topics);
            
            if (onDiscovered != null) {
                onDiscovered.accept(node);
            }
        }
        
        node.lastSeen = System.currentTimeMillis();
    }
    
    private void staleCheckLoop() {
        while (running.get()) {
            try {
                Thread.sleep(1000);
                
                long now = System.currentTimeMillis();
                for (var entry : nodes.entrySet()) {
                    PicoNode node = entry.getValue();
                    if (now - node.lastSeen > STALE_TIMEOUT_MS) {
                        nodes.remove(entry.getKey());
                        log.info("📴 Pico offline: {}", node.nodeId);
                        
                        if (onLost != null) {
                            onLost.accept(node);
                        }
                    }
                }
            } catch (InterruptedException e) {
                break;
            }
        }
    }
    
    public Map<String, PicoNode> getNodes() {
        return new ConcurrentHashMap<>(nodes);
    }
    
    public PicoNode getNode(String nodeId) {
        return nodes.get(nodeId);
    }
    
    @Override
    public void close() {
        running.set(false);
        if (socket != null) {
            socket.close();
        }
        executor.shutdown();
    }
    
    /**
     * Represents a discovered Pico node.
     */
    public static class PicoNode {
        public String nodeId;
        public String service;
        public String address;
        public int port;              // Primary/legacy port
        public int telemetryPort;     // PUB port (v2)
        public int commandPort;       // REQ/REP port (v2)
        public String topics;
        public String metadata;
        public String version;
        public int capabilities;
        public boolean odriveConnected;
        public int protocolVersion;   // 1 = text, 2 = binary
        public long discoveredAt;
        public long lastSeen;
        
        public String getEndpoint() {
            return "tcp://" + address + ":" + port;
        }
        
        public String getTelemetryEndpoint() {
            return "tcp://" + address + ":" + telemetryPort;
        }
        
        public String getCommandEndpoint() {
            return "tcp://" + address + ":" + commandPort;
        }
        
        public boolean isBinaryProtocol() {
            return protocolVersion >= 2;
        }
        
        @Override
        public String toString() {
            return String.format("PicoNode[%s @ %s:%d/%d v%s]", 
                nodeId, address, telemetryPort, commandPort, 
                version != null ? version : "1.x");
        }
    }
}
