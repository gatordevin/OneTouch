package com.onetouch.discovery;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.core.OneTouchContext;

/**
 * Zero-configuration peer discovery using UDP beacons.
 * 
 * <p>Implements a simplified ZRE (ZeroMQ Realtime Exchange) protocol
 * for automatic peer discovery on the local network.
 * 
 * <p>Features:
 * <ul>
 *   <li>Automatic peer discovery via UDP broadcast</li>
 *   <li>Peer health monitoring</li>
 *   <li>Group membership</li>
 *   <li>Custom metadata headers</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * var discovery = Discovery.create(ctx, "my-node")
 *     .port(5670)
 *     .beaconInterval(1000)
 *     .headers(Map.of("service", "motor-controller"))
 *     .onPeerEnter(peer -> log.info("Peer joined: {}", peer.name()))
 *     .onPeerExit(peer -> log.info("Peer left: {}", peer.name()))
 *     .start();
 * 
 * // Get current peers
 * Set<Peer> peers = discovery.getPeers();
 * 
 * // Join a group
 * discovery.join("motors");
 * 
 * // Send message to specific peer
 * discovery.whisper(peerId, messageBytes);
 * 
 * // Send message to group
 * discovery.shout("motors", messageBytes);
 * }</pre>
 */
public final class Discovery implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(Discovery.class);
    
    private static final int DEFAULT_PORT = 5670;
    private static final int DEFAULT_BEACON_INTERVAL = 1000;
    private static final int PEER_TIMEOUT_MS = 5000;
    private static final byte[] BEACON_SIGNATURE = "OT01".getBytes(StandardCharsets.UTF_8);
    
    private final OneTouchContext ctx;
    private final String nodeId;
    private final String nodeName;
    
    private int port = DEFAULT_PORT;
    private int beaconInterval = DEFAULT_BEACON_INTERVAL;
    private String broadcastAddress = "255.255.255.255";
    private Map<String, String> headers = new ConcurrentHashMap<>();
    private final Set<String> groups = ConcurrentHashMap.newKeySet();
    
    private final ConcurrentHashMap<String, Peer> peers = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean(false);
    
    private DatagramSocket beaconSocket;
    private Thread beaconSenderThread;
    private Thread beaconReceiverThread;
    private Thread peerMonitorThread;
    
    private Consumer<Peer> onPeerEnter;
    private Consumer<Peer> onPeerExit;
    private Consumer<Peer> onPeerUpdate;
    
    private Discovery(OneTouchContext ctx, String nodeId) {
        this.ctx = ctx;
        this.nodeId = nodeId;
        this.nodeName = nodeId;
    }
    
    /**
     * Creates a new Discovery instance.
     * 
     * @param ctx The OneTouch context
     * @param nodeId Unique identifier for this node
     */
    public static Discovery create(OneTouchContext ctx, String nodeId) {
        return new Discovery(ctx, nodeId);
    }
    
    /**
     * Sets the UDP port for beacons.
     */
    public Discovery port(int port) {
        this.port = port;
        return this;
    }
    
    /**
     * Sets the beacon broadcast address.
     * Default: 255.255.255.255 (broadcast to all)
     */
    public Discovery broadcastAddress(String address) {
        this.broadcastAddress = address;
        return this;
    }
    
    /**
     * Sets the beacon interval in milliseconds.
     */
    public Discovery beaconInterval(int ms) {
        this.beaconInterval = ms;
        return this;
    }
    
    /**
     * Sets custom headers to advertise with beacons.
     */
    public Discovery headers(Map<String, String> headers) {
        this.headers.putAll(headers);
        return this;
    }
    
    /**
     * Sets a single header.
     */
    public Discovery header(String key, String value) {
        this.headers.put(key, value);
        return this;
    }
    
    /**
     * Callback when a new peer is discovered.
     */
    public Discovery onPeerEnter(Consumer<Peer> handler) {
        this.onPeerEnter = handler;
        return this;
    }
    
    /**
     * Callback when a peer leaves (timeout).
     */
    public Discovery onPeerExit(Consumer<Peer> handler) {
        this.onPeerExit = handler;
        return this;
    }
    
    /**
     * Callback when peer headers are updated.
     */
    public Discovery onPeerUpdate(Consumer<Peer> handler) {
        this.onPeerUpdate = handler;
        return this;
    }
    
    /**
     * Starts the discovery system.
     */
    public Discovery start() {
        if (running.compareAndSet(false, true)) {
            try {
                beaconSocket = new DatagramSocket(null);  // Unbound first
                beaconSocket.setReuseAddress(true);       // Allow multiple binds
                beaconSocket.bind(new java.net.InetSocketAddress(port));
                beaconSocket.setBroadcast(true);
                beaconSocket.setSoTimeout(1000);
                
                beaconSenderThread = Thread.ofVirtual()
                    .name("discovery-beacon-sender")
                    .start(this::beaconSenderLoop);
                
                beaconReceiverThread = Thread.ofVirtual()
                    .name("discovery-beacon-receiver")
                    .start(this::beaconReceiverLoop);
                
                peerMonitorThread = Thread.ofVirtual()
                    .name("discovery-peer-monitor")
                    .start(this::peerMonitorLoop);
                
                log.info("Discovery started for node '{}' on port {}", nodeId, port);
                
            } catch (SocketException e) {
                running.set(false);
                throw new RuntimeException("Failed to start discovery", e);
            }
        }
        return this;
    }
    
    /**
     * Stops the discovery system.
     */
    public void stop() {
        if (running.compareAndSet(true, false)) {
            if (beaconSocket != null) {
                beaconSocket.close();
            }
            
            if (beaconSenderThread != null) {
                beaconSenderThread.interrupt();
            }
            if (beaconReceiverThread != null) {
                beaconReceiverThread.interrupt();
            }
            if (peerMonitorThread != null) {
                peerMonitorThread.interrupt();
            }
            
            log.info("Discovery stopped for node '{}'", nodeId);
        }
    }
    
    /**
     * Joins a group for receiving shout messages.
     */
    public void join(String group) {
        groups.add(group);
        log.debug("Joined group: {}", group);
    }
    
    /**
     * Leaves a group.
     */
    public void leave(String group) {
        groups.remove(group);
        log.debug("Left group: {}", group);
    }
    
    /**
     * Returns all currently known peers.
     */
    public Set<Peer> getPeers() {
        return new HashSet<>(peers.values());
    }
    
    /**
     * Gets a specific peer by ID.
     */
    public Optional<Peer> getPeer(String peerId) {
        return Optional.ofNullable(peers.get(peerId));
    }
    
    /**
     * Returns peers in a specific group.
     */
    public Set<Peer> getPeersInGroup(String group) {
        Set<Peer> result = new HashSet<>();
        for (Peer peer : peers.values()) {
            if (peer.isInGroup(group)) {
                result.add(peer);
            }
        }
        return result;
    }
    
    /**
     * Sends a private message to a specific peer.
     * (Note: This uses the messaging layer, peer must be connected)
     */
    public void whisper(String peerId, byte[] data) {
        Peer peer = peers.get(peerId);
        if (peer == null) {
            log.warn("Cannot whisper to unknown peer: {}", peerId);
            return;
        }
        // TODO: Send via DEALER socket to peer's ROUTER
        log.debug("Whisper to {}: {} bytes", peerId, data.length);
    }
    
    /**
     * Sends a message to all peers in a group.
     */
    public void shout(String group, byte[] data) {
        Set<Peer> groupPeers = getPeersInGroup(group);
        for (Peer peer : groupPeers) {
            whisper(peer.id(), data);
        }
        log.debug("Shout to group '{}': {} bytes to {} peers", 
            group, data.length, groupPeers.size());
    }
    
    private void beaconSenderLoop() {
        try {
            InetAddress broadcastAddr = InetAddress.getByName(broadcastAddress);
            
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    byte[] beacon = createBeacon();
                    DatagramPacket packet = new DatagramPacket(
                        beacon, beacon.length, broadcastAddr, port);
                    beaconSocket.send(packet);
                    
                    Thread.sleep(beaconInterval);
                } catch (IOException e) {
                    if (running.get()) {
                        log.error("Failed to send beacon: {}", e.getMessage());
                    }
                }
            }
        } catch (UnknownHostException e) {
            log.error("Invalid broadcast address: {}", broadcastAddress);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    private void beaconReceiverLoop() {
        byte[] buffer = new byte[4096];
        
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                beaconSocket.receive(packet);
                
                processBeacon(packet.getData(), packet.getLength(), 
                    packet.getAddress().getHostAddress());
                
            } catch (SocketTimeoutException e) {
                // Normal timeout, continue
            } catch (IOException e) {
                if (running.get()) {
                    log.error("Failed to receive beacon: {}", e.getMessage());
                }
            }
        }
    }
    
    private void peerMonitorLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                Thread.sleep(1000);
                
                long now = System.currentTimeMillis();
                Iterator<Map.Entry<String, Peer>> it = peers.entrySet().iterator();
                
                while (it.hasNext()) {
                    Map.Entry<String, Peer> entry = it.next();
                    Peer peer = entry.getValue();
                    
                    long lastSeenMs = peer.lastSeen().toEpochMilli();
                    if (now - lastSeenMs > PEER_TIMEOUT_MS) {
                        it.remove();
                        log.info("Peer timed out: {} ({})", peer.name(), peer.id());
                        
                        if (onPeerExit != null) {
                            try {
                                onPeerExit.accept(peer);
                            } catch (Exception e) {
                                log.error("Error in onPeerExit handler", e);
                            }
                        }
                    }
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
    
    private byte[] createBeacon() {
        // Beacon format:
        // [4 bytes: signature "OT01"]
        // [36 bytes: UUID]
        // [2 bytes: port]
        // [2 bytes: header count]
        // [headers: 2-byte key len, key, 2-byte val len, val]...
        // [2 bytes: group count]
        // [groups: 2-byte len, group name]...
        
        ByteBuffer buf = ByteBuffer.allocate(4096);
        
        // Signature
        buf.put(BEACON_SIGNATURE);
        
        // Node ID (as UUID bytes or padded string)
        byte[] idBytes = nodeId.getBytes(StandardCharsets.UTF_8);
        buf.put((byte) idBytes.length);
        buf.put(idBytes);
        
        // Port (for direct connections)
        buf.putShort((short) (port + 1)); // Use port+1 for actual messaging
        
        // Headers
        buf.putShort((short) headers.size());
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            byte[] keyBytes = entry.getKey().getBytes(StandardCharsets.UTF_8);
            byte[] valBytes = entry.getValue().getBytes(StandardCharsets.UTF_8);
            buf.putShort((short) keyBytes.length);
            buf.put(keyBytes);
            buf.putShort((short) valBytes.length);
            buf.put(valBytes);
        }
        
        // Groups
        buf.putShort((short) groups.size());
        for (String group : groups) {
            byte[] groupBytes = group.getBytes(StandardCharsets.UTF_8);
            buf.putShort((short) groupBytes.length);
            buf.put(groupBytes);
        }
        
        byte[] result = new byte[buf.position()];
        buf.flip();
        buf.get(result);
        return result;
    }
    
    private void processBeacon(byte[] data, int length, String senderAddress) {
        if (length < 8) return;
        
        ByteBuffer buf = ByteBuffer.wrap(data, 0, length);
        
        // Check signature
        byte[] sig = new byte[4];
        buf.get(sig);
        if (!Arrays.equals(sig, BEACON_SIGNATURE)) {
            return; // Not our beacon
        }
        
        // Node ID
        int idLen = buf.get() & 0xFF;
        byte[] idBytes = new byte[idLen];
        buf.get(idBytes);
        String peerId = new String(idBytes, StandardCharsets.UTF_8);
        
        // Ignore our own beacons
        if (peerId.equals(nodeId)) {
            return;
        }
        
        // Port
        int peerPort = buf.getShort() & 0xFFFF;
        
        // Headers
        int headerCount = buf.getShort() & 0xFFFF;
        Map<String, String> peerHeaders = new HashMap<>();
        for (int i = 0; i < headerCount; i++) {
            int keyLen = buf.getShort() & 0xFFFF;
            byte[] keyBytes = new byte[keyLen];
            buf.get(keyBytes);
            int valLen = buf.getShort() & 0xFFFF;
            byte[] valBytes = new byte[valLen];
            buf.get(valBytes);
            peerHeaders.put(
                new String(keyBytes, StandardCharsets.UTF_8),
                new String(valBytes, StandardCharsets.UTF_8)
            );
        }
        
        // Groups
        int groupCount = buf.getShort() & 0xFFFF;
        Set<String> peerGroups = new HashSet<>();
        for (int i = 0; i < groupCount; i++) {
            int groupLen = buf.getShort() & 0xFFFF;
            byte[] groupBytes = new byte[groupLen];
            buf.get(groupBytes);
            peerGroups.add(new String(groupBytes, StandardCharsets.UTF_8));
        }
        
        Instant now = Instant.now();
        boolean isNew = !peers.containsKey(peerId);
        
        Peer peer = new Peer(
            peerId,
            peerHeaders.getOrDefault("name", peerId),
            senderAddress,
            peerPort,
            peerHeaders,
            peerGroups,
            isNew ? now : peers.get(peerId).connectedAt(),
            now
        );
        
        peers.put(peerId, peer);
        
        if (isNew) {
            log.info("Discovered peer: {} ({}) at {}:{}", 
                peer.name(), peerId, senderAddress, peerPort);
            
            if (onPeerEnter != null) {
                try {
                    onPeerEnter.accept(peer);
                } catch (Exception e) {
                    log.error("Error in onPeerEnter handler", e);
                }
            }
        } else if (onPeerUpdate != null) {
            try {
                onPeerUpdate.accept(peer);
            } catch (Exception e) {
                log.error("Error in onPeerUpdate handler", e);
            }
        }
    }
    
    @Override
    public void close() {
        stop();
    }
    
    public String getNodeId() {
        return nodeId;
    }
    
    public boolean isRunning() {
        return running.get();
    }
}

