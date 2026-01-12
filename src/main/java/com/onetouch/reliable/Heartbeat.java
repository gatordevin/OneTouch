package com.onetouch.reliable;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Subscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Heartbeat monitor for detecting node health.
 * 
 * <p>Implements the "Paranoid Pirate" liveness detection pattern:
 * <ul>
 *   <li>Nodes send periodic heartbeat signals</li>
 *   <li>Monitor tracks last heartbeat time per node</li>
 *   <li>Nodes missing heartbeats are marked as dead</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * // Create a heartbeat sender
 * var heartbeat = Heartbeat.sender(ctx, "node-1")
 *     .interval(1000)
 *     .bind("tcp://*:5600");
 * heartbeat.start();
 * 
 * // Create a heartbeat monitor
 * var monitor = Heartbeat.monitor(ctx)
 *     .timeout(3000)
 *     .onNodeDead(nodeId -> handleDeadNode(nodeId))
 *     .connect("tcp://localhost:5600");
 * monitor.start();
 * }</pre>
 */
public class Heartbeat {
    
    private static final Logger log = LoggerFactory.getLogger(Heartbeat.class);
    private static final String HEARTBEAT_TOPIC = "__heartbeat__";
    
    /**
     * Creates a heartbeat sender.
     */
    public static HeartbeatSender sender(OneTouchContext ctx, String nodeId) {
        return new HeartbeatSender(ctx, nodeId);
    }
    
    /**
     * Creates a heartbeat monitor.
     */
    public static HeartbeatMonitor monitor(OneTouchContext ctx) {
        return new HeartbeatMonitor(ctx);
    }
    
    /**
     * Heartbeat sender - broadcasts liveness signals.
     */
    public static class HeartbeatSender {
        private final OneTouchContext ctx;
        private final String nodeId;
        private int intervalMs = 1000;
        private Publisher publisher;
        private final AtomicBoolean running = new AtomicBoolean(false);
        private Thread heartbeatThread;
        
        HeartbeatSender(OneTouchContext ctx, String nodeId) {
            this.ctx = ctx;
            this.nodeId = nodeId;
        }
        
        /**
         * Sets heartbeat interval in milliseconds.
         */
        public HeartbeatSender interval(int ms) {
            this.intervalMs = ms;
            return this;
        }
        
        /**
         * Binds to an endpoint for broadcasting heartbeats.
         */
        public HeartbeatSender bind(String endpoint) {
            publisher = ctx.publisher(HEARTBEAT_TOPIC).bind(endpoint);
            return this;
        }
        
        /**
         * Connects to an endpoint (for use with proxy).
         */
        public HeartbeatSender connect(String endpoint) {
            publisher = ctx.publisher(HEARTBEAT_TOPIC).connect(endpoint);
            return this;
        }
        
        /**
         * Starts sending heartbeats in a virtual thread.
         */
        public HeartbeatSender start() {
            if (running.compareAndSet(false, true)) {
                heartbeatThread = Thread.ofVirtual()
                    .name("heartbeat-" + nodeId)
                    .start(this::heartbeatLoop);
                log.info("Heartbeat sender started for node '{}'", nodeId);
            }
            return this;
        }
        
        private void heartbeatLoop() {
            long startTime = System.currentTimeMillis();
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    long uptime = System.currentTimeMillis() - startTime;
                    byte[] payload = encodeHeartbeat(nodeId, uptime);
                    publisher.send(HEARTBEAT_TOPIC, payload);
                    Thread.sleep(intervalMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (Exception e) {
                    log.error("Heartbeat send error: {}", e.getMessage());
                }
            }
        }
        
        /**
         * Stops sending heartbeats.
         */
        public void stop() {
            running.set(false);
            if (heartbeatThread != null) {
                heartbeatThread.interrupt();
            }
            if (publisher != null) {
                publisher.close();
            }
        }
        
        private byte[] encodeHeartbeat(String nodeId, long uptime) {
            byte[] idBytes = nodeId.getBytes(StandardCharsets.UTF_8);
            ByteBuffer buf = ByteBuffer.allocate(4 + idBytes.length + 8);
            buf.putInt(idBytes.length);
            buf.put(idBytes);
            buf.putLong(uptime);
            return buf.array();
        }
    }
    
    /**
     * Heartbeat monitor - tracks node liveness.
     */
    public static class HeartbeatMonitor {
        private final OneTouchContext ctx;
        private int timeoutMs = 3000;
        private int checkIntervalMs = 1000;
        private Subscriber subscriber;
        private final ConcurrentHashMap<String, Long> lastHeartbeat = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, Long> uptimes = new ConcurrentHashMap<>();
        private final AtomicBoolean running = new AtomicBoolean(false);
        private Consumer<String> onNodeDead;
        private Consumer<String> onNodeAlive;
        
        HeartbeatMonitor(OneTouchContext ctx) {
            this.ctx = ctx;
        }
        
        /**
         * Sets timeout for considering a node dead.
         */
        public HeartbeatMonitor timeout(int ms) {
            this.timeoutMs = ms;
            return this;
        }
        
        /**
         * Sets how often to check for dead nodes.
         */
        public HeartbeatMonitor checkInterval(int ms) {
            this.checkIntervalMs = ms;
            return this;
        }
        
        /**
         * Callback when a node is detected as dead.
         */
        public HeartbeatMonitor onNodeDead(Consumer<String> handler) {
            this.onNodeDead = handler;
            return this;
        }
        
        /**
         * Callback when a new node is detected.
         */
        public HeartbeatMonitor onNodeAlive(Consumer<String> handler) {
            this.onNodeAlive = handler;
            return this;
        }
        
        /**
         * Connects to heartbeat senders.
         */
        public HeartbeatMonitor connect(String... endpoints) {
            subscriber = ctx.subscriber(HEARTBEAT_TOPIC).connect(endpoints);
            return this;
        }
        
        /**
         * Starts monitoring in virtual threads.
         */
        public HeartbeatMonitor start() {
            if (running.compareAndSet(false, true)) {
                // Heartbeat receiver thread
                Thread.ofVirtual()
                    .name("hb-receiver")
                    .start(this::receiveLoop);
                
                // Dead node checker thread
                Thread.ofVirtual()
                    .name("hb-checker")
                    .start(this::checkLoop);
                
                log.info("Heartbeat monitor started");
            }
            return this;
        }
        
        private void receiveLoop() {
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    var msg = subscriber.receive();
                    if (msg != null) {
                        var decoded = decodeHeartbeat(msg.payload());
                        String nodeId = decoded.nodeId;
                        long uptime = decoded.uptime;
                        
                        boolean isNew = !lastHeartbeat.containsKey(nodeId);
                        lastHeartbeat.put(nodeId, System.currentTimeMillis());
                        uptimes.put(nodeId, uptime);
                        
                        if (isNew && onNodeAlive != null) {
                            onNodeAlive.accept(nodeId);
                        }
                    }
                } catch (Exception e) {
                    if (running.get()) {
                        log.error("Heartbeat receive error: {}", e.getMessage());
                    }
                }
            }
        }
        
        private void checkLoop() {
            while (running.get() && !Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(checkIntervalMs);
                    long now = System.currentTimeMillis();
                    
                    lastHeartbeat.forEach((nodeId, lastTime) -> {
                        if (now - lastTime > timeoutMs) {
                            log.warn("Node '{}' appears dead (no heartbeat for {}ms)", 
                                nodeId, now - lastTime);
                            lastHeartbeat.remove(nodeId);
                            uptimes.remove(nodeId);
                            
                            if (onNodeDead != null) {
                                onNodeDead.accept(nodeId);
                            }
                        }
                    });
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        
        /**
         * Checks if a specific node is alive.
         */
        public boolean isAlive(String nodeId) {
            Long lastTime = lastHeartbeat.get(nodeId);
            if (lastTime == null) return false;
            return System.currentTimeMillis() - lastTime < timeoutMs;
        }
        
        /**
         * Gets all alive nodes.
         */
        public java.util.Set<String> getAliveNodes() {
            return new java.util.HashSet<>(lastHeartbeat.keySet());
        }
        
        /**
         * Stops the monitor.
         */
        public void stop() {
            running.set(false);
            if (subscriber != null) {
                subscriber.close();
            }
        }
        
        private HeartbeatData decodeHeartbeat(byte[] data) {
            ByteBuffer buf = ByteBuffer.wrap(data);
            int idLen = buf.getInt();
            byte[] idBytes = new byte[idLen];
            buf.get(idBytes);
            String nodeId = new String(idBytes, StandardCharsets.UTF_8);
            long uptime = buf.getLong();
            return new HeartbeatData(nodeId, uptime);
        }
        
        private record HeartbeatData(String nodeId, long uptime) {}
    }
}

