package com.onetouch.core;

import org.zeromq.ZContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Central context for the OneTouch messaging system.
 * Manages ZeroMQ context and all active nodes.
 * 
 * <p>Thread-safe and designed for use with virtual threads (Project Loom).
 * 
 * <p>Usage:
 * <pre>{@code
 * try (var ctx = OneTouchContext.create()) {
 *     var publisher = ctx.publisher("sensor-data").bind("tcp://*:5555");
 *     var subscriber = ctx.subscriber("sensor-data").connect("tcp://localhost:5555");
 * }
 * }</pre>
 */
public final class OneTouchContext implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(OneTouchContext.class);
    
    private final ZContext zmqContext;
    private final ConcurrentHashMap<String, Node> nodes;
    private final AtomicBoolean closed;
    private final String instanceId;
    
    private OneTouchContext(int ioThreads) {
        this.zmqContext = new ZContext(ioThreads);
        this.nodes = new ConcurrentHashMap<>();
        this.closed = new AtomicBoolean(false);
        this.instanceId = java.util.UUID.randomUUID().toString().substring(0, 8);
        log.info("OneTouch context [{}] initialized with {} I/O threads", instanceId, ioThreads);
    }
    
    /**
     * Creates a new context with default settings (1 I/O thread).
     */
    public static OneTouchContext create() {
        return new OneTouchContext(1);
    }
    
    /**
     * Creates a new context with specified I/O threads.
     * More I/O threads improve throughput for high message volumes.
     */
    public static OneTouchContext create(int ioThreads) {
        return new OneTouchContext(ioThreads);
    }
    
    /**
     * Creates a Publisher node for broadcasting state/telemetry data.
     * Use PUB-SUB for high-frequency, lossy data where latest-is-best.
     */
    public Publisher publisher(String topic) {
        ensureOpen();
        var pub = new Publisher(this, topic);
        nodes.put("pub:" + topic + ":" + pub.getId(), pub);
        return pub;
    }
    
    /**
     * Creates a Subscriber node for receiving state/telemetry data.
     */
    public Subscriber subscriber(String... topics) {
        ensureOpen();
        var sub = new Subscriber(this, topics);
        nodes.put("sub:" + sub.getId(), sub);
        return sub;
    }
    
    /**
     * Creates a Pusher node for distributing tasks to workers.
     * Use PUSH-PULL for reliable, load-balanced task distribution.
     */
    public Pusher pusher(String pipeline) {
        ensureOpen();
        var pusher = new Pusher(this, pipeline);
        nodes.put("push:" + pipeline + ":" + pusher.getId(), pusher);
        return pusher;
    }
    
    /**
     * Creates a Puller (worker) node for receiving tasks.
     */
    public Puller puller(String pipeline) {
        ensureOpen();
        var puller = new Puller(this, pipeline);
        nodes.put("pull:" + pipeline + ":" + puller.getId(), puller);
        return puller;
    }
    
    /**
     * Creates a Request-Reply client.
     */
    public Requester requester() {
        ensureOpen();
        var req = new Requester(this);
        nodes.put("req:" + req.getId(), req);
        return req;
    }
    
    /**
     * Creates a Request-Reply server (responder).
     */
    public Responder responder() {
        ensureOpen();
        var rep = new Responder(this);
        nodes.put("rep:" + rep.getId(), rep);
        return rep;
    }
    
    ZContext getZmqContext() {
        return zmqContext;
    }
    
    String getInstanceId() {
        return instanceId;
    }
    
    private void ensureOpen() {
        if (closed.get()) {
            throw new IllegalStateException("Context has been closed");
        }
    }
    
    void unregister(Node node) {
        nodes.values().remove(node);
    }
    
    @Override
    public void close() {
        if (closed.compareAndSet(false, true)) {
            log.info("Closing OneTouch context [{}]...", instanceId);
            
            // Close all nodes first
            nodes.values().forEach(node -> {
                try {
                    node.close();
                } catch (Exception e) {
                    log.warn("Error closing node {}: {}", node.getId(), e.getMessage());
                }
            });
            nodes.clear();
            
            // Then close ZMQ context
            zmqContext.close();
            log.info("OneTouch context [{}] closed", instanceId);
        }
    }
}

