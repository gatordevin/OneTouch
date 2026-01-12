package com.onetouch;

import com.onetouch.core.*;
import com.onetouch.reliable.*;
import com.onetouch.serial.*;

/**
 * OneTouch - High-Performance Java Messaging Library
 * 
 * <p>A lightweight, efficient messaging framework using ZeroMQ with
 * hybrid Push-Pull/Pub-Sub patterns. Designed for real-time systems,
 * robotics, and microservices.
 * 
 * <h2>Quick Start</h2>
 * <pre>{@code
 * // Create context (manages all connections)
 * try (var ctx = OneTouch.context()) {
 *     
 *     // Publisher - broadcast sensor data
 *     var pub = ctx.publisher("sensors")
 *         .bind("tcp://*:5555");
 *     
 *     // Subscriber - receive data in virtual thread
 *     ctx.subscriber("sensors")
 *         .connect("tcp://localhost:5555")
 *         .onMessage(msg -> System.out.println(msg.payloadAsString()));
 *     
 *     // Task pusher - distribute work
 *     var pusher = ctx.pusher("tasks")
 *         .bind("tcp://*:5556");
 *     
 *     // Worker - process tasks
 *     ctx.puller("tasks")
 *         .connect("tcp://localhost:5556")
 *         .onStringTask(task -> process(task));
 *     
 *     // Publish some data
 *     pub.send("temperature", "23.5");
 *     pusher.send("process-image:1234");
 * }
 * }</pre>
 * 
 * <h2>Patterns</h2>
 * <ul>
 *   <li><b>Pub-Sub</b>: One-to-many broadcast. Lossy, latest-is-best.
 *       Use for telemetry, state distribution.</li>
 *   <li><b>Push-Pull</b>: Load-balanced task distribution. Reliable queuing.
 *       Use for commands, work queues.</li>
 *   <li><b>Request-Reply</b>: Synchronous RPC with timeout/retry.
 *       Use for queries, configuration.</li>
 * </ul>
 * 
 * <h2>Features</h2>
 * <ul>
 *   <li>Virtual threads (Project Loom) for massive concurrency</li>
 *   <li>Brokerless architecture (microsecond latency)</li>
 *   <li>Automatic reconnection and retry</li>
 *   <li>Heartbeat monitoring (Paranoid Pirate pattern)</li>
 *   <li>Idempotency guard for exactly-once processing</li>
 *   <li>Binary serialization support</li>
 * </ul>
 */
public final class OneTouch {
    
    private OneTouch() {} // Utility class
    
    /**
     * Creates a new messaging context with default settings.
     */
    public static OneTouchContext context() {
        return OneTouchContext.create();
    }
    
    /**
     * Creates a context with specified I/O threads.
     * More I/O threads improve throughput for high message volumes.
     */
    public static OneTouchContext context(int ioThreads) {
        return OneTouchContext.create(ioThreads);
    }
    
    /**
     * Creates a JSON serializer for simple objects.
     */
    public static JsonSerializer jsonSerializer() {
        return new JsonSerializer();
    }
    
    /**
     * Creates a binary serializer for primitives.
     */
    public static BinarySerializer binarySerializer() {
        return new BinarySerializer();
    }
    
    /**
     * Creates an idempotency guard.
     * 
     * @param maxEntries Maximum message IDs to track
     */
    public static IdempotencyGuard idempotencyGuard(int maxEntries) {
        return new IdempotencyGuard(maxEntries);
    }
    
    /**
     * Creates a heartbeat sender.
     */
    public static Heartbeat.HeartbeatSender heartbeatSender(OneTouchContext ctx, String nodeId) {
        return Heartbeat.sender(ctx, nodeId);
    }
    
    /**
     * Creates a heartbeat monitor.
     */
    public static Heartbeat.HeartbeatMonitor heartbeatMonitor(OneTouchContext ctx) {
        return Heartbeat.monitor(ctx);
    }
    
    /**
     * Creates a reliable worker with idempotency and heartbeating.
     */
    public static ReliableWorker reliableWorker(OneTouchContext ctx, String workerId) {
        return ReliableWorker.create(ctx, workerId);
    }
    
    /**
     * Generates a new unique message ID.
     */
    public static String newId() {
        return IdempotencyGuard.newId();
    }
    
    /**
     * Generates a shorter unique ID.
     */
    public static String newShortId() {
        return IdempotencyGuard.newShortId();
    }
    
    // ============ Convenience Builders ============
    
    /**
     * Fluent builder for creating a complete pub-sub setup.
     */
    public static class PubSubBuilder {
        private final OneTouchContext ctx;
        private String topic;
        private String publishEndpoint;
        private String[] subscribeEndpoints;
        private int hwm = 1000;
        
        public PubSubBuilder(OneTouchContext ctx) {
            this.ctx = ctx;
        }
        
        public PubSubBuilder topic(String topic) {
            this.topic = topic;
            return this;
        }
        
        public PubSubBuilder publishAt(String endpoint) {
            this.publishEndpoint = endpoint;
            return this;
        }
        
        public PubSubBuilder subscribeFrom(String... endpoints) {
            this.subscribeEndpoints = endpoints;
            return this;
        }
        
        public PubSubBuilder highWaterMark(int hwm) {
            this.hwm = hwm;
            return this;
        }
        
        public Publisher buildPublisher() {
            return ctx.publisher(topic)
                .highWaterMark(hwm)
                .bind(publishEndpoint);
        }
        
        public Subscriber buildSubscriber() {
            return ctx.subscriber(topic)
                .highWaterMark(hwm)
                .connect(subscribeEndpoints);
        }
    }
    
    /**
     * Starts a pub-sub builder.
     */
    public static PubSubBuilder pubsub(OneTouchContext ctx) {
        return new PubSubBuilder(ctx);
    }
    
    /**
     * Fluent builder for creating a complete push-pull pipeline.
     */
    public static class PipelineBuilder {
        private final OneTouchContext ctx;
        private String pipeline;
        private String pushEndpoint;
        private String pullEndpoint;
        private int hwm = 1000;
        
        public PipelineBuilder(OneTouchContext ctx) {
            this.ctx = ctx;
        }
        
        public PipelineBuilder name(String pipeline) {
            this.pipeline = pipeline;
            return this;
        }
        
        public PipelineBuilder pushAt(String endpoint) {
            this.pushEndpoint = endpoint;
            return this;
        }
        
        public PipelineBuilder pullFrom(String endpoint) {
            this.pullEndpoint = endpoint;
            return this;
        }
        
        public PipelineBuilder highWaterMark(int hwm) {
            this.hwm = hwm;
            return this;
        }
        
        public Pusher buildPusher() {
            return ctx.pusher(pipeline)
                .highWaterMark(hwm)
                .bind(pushEndpoint);
        }
        
        public Puller buildPuller() {
            return ctx.puller(pipeline)
                .highWaterMark(hwm)
                .connect(pullEndpoint);
        }
    }
    
    /**
     * Starts a pipeline builder.
     */
    public static PipelineBuilder pipeline(OneTouchContext ctx) {
        return new PipelineBuilder(ctx);
    }
}

