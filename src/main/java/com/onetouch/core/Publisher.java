package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * Publisher node for broadcasting messages to subscribers.
 * 
 * <p>PUB-SUB pattern characteristics:
 * <ul>
 *   <li>One-to-many: Single publisher, multiple subscribers</li>
 *   <li>Lossy: Messages are dropped if no subscribers or HWM is reached</li>
 *   <li>No feedback: Publisher doesn't know if messages are received</li>
 *   <li>Topic filtering: Subscribers can filter by topic prefix</li>
 * </ul>
 * 
 * <p>Use for: Sensor telemetry, state distribution, event broadcasting
 * 
 * <p>Usage:
 * <pre>{@code
 * var pub = ctx.publisher("sensors")
 *     .highWaterMark(1000)
 *     .bind("tcp://*:5555");
 * 
 * pub.send("temperature", sensorData);
 * }</pre>
 */
public final class Publisher extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Publisher.class);
    
    private final String defaultTopic;
    private int highWaterMark = 1000;
    private int sendTimeout = -1; // -1 = block, 0 = immediate
    
    Publisher(OneTouchContext context, String defaultTopic) {
        super(context);
        this.defaultTopic = defaultTopic;
    }
    
    /**
     * Sets the high-water mark (max queued messages before dropping).
     * Default: 1000 messages.
     */
    public Publisher highWaterMark(int hwm) {
        this.highWaterMark = hwm;
        return this;
    }
    
    /**
     * Sets send timeout in milliseconds.
     * -1 = block forever, 0 = return immediately, >0 = timeout
     */
    public Publisher sendTimeout(int timeoutMs) {
        this.sendTimeout = timeoutMs;
        return this;
    }
    
    /**
     * Binds to an endpoint (server mode).
     * Typical: "tcp://*:5555" or "ipc:///tmp/sensors"
     */
    public Publisher bind(String endpoint) {
        ensureOpen();
        createSocket();
        socket.bind(endpoint);
        log.info("Publisher [{}] bound to {}", id, endpoint);
        return this;
    }
    
    /**
     * Connects to an endpoint (client mode, for XPUB/XSUB proxies).
     */
    public Publisher connect(String endpoint) {
        ensureOpen();
        createSocket();
        socket.connect(endpoint);
        log.info("Publisher [{}] connected to {}", id, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.PUB);
            socket.setSndHWM(highWaterMark);
            socket.setSendTimeOut(sendTimeout);
        }
    }
    
    /**
     * Publishes a message with the default topic.
     */
    public boolean send(byte[] data) {
        return send(defaultTopic, data);
    }
    
    /**
     * Publishes a message with a specific topic.
     */
    public boolean send(String topic, byte[] data) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Publisher not bound or connected");
        }
        
        // ZMQ PUB sends topic as first frame for filtering
        byte[] topicBytes = topic.getBytes(StandardCharsets.UTF_8);
        socket.sendMore(topicBytes);
        return socket.send(data);
    }
    
    /**
     * Publishes a string message.
     */
    public boolean send(String topic, String data) {
        return send(topic, data.getBytes(StandardCharsets.UTF_8));
    }
    
    /**
     * Publishes a Message object.
     */
    public boolean send(Message message) {
        return send(message.topic(), message.payload());
    }
    
    /**
     * Publishes with the default topic.
     */
    public boolean send(String data) {
        return send(defaultTopic, data);
    }
}

