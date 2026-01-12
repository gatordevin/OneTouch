package com.onetouch.core;

import org.zeromq.SocketType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * Pusher node for distributing tasks to workers.
 * 
 * <p>PUSH-PULL pattern characteristics:
 * <ul>
 *   <li>Load-balanced: Messages round-robin across connected workers</li>
 *   <li>Reliable: Messages queue until a worker is available</li>
 *   <li>No loss: Unlike PUB-SUB, messages are not dropped</li>
 *   <li>Back-pressure: When HWM is reached, send blocks or fails</li>
 * </ul>
 * 
 * <p>Use for: Task distribution, command pipelines, work queues
 * 
 * <p>Usage:
 * <pre>{@code
 * var pusher = ctx.pusher("motor-commands")
 *     .highWaterMark(100)
 *     .bind("tcp://*:5556");
 * 
 * pusher.send(commandData);
 * }</pre>
 */
public final class Pusher extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Pusher.class);
    
    private final String pipeline;
    private int highWaterMark = 1000;
    private int sendTimeout = -1;
    
    Pusher(OneTouchContext context, String pipeline) {
        super(context);
        this.pipeline = pipeline;
    }
    
    /**
     * Sets the high-water mark (max queued messages).
     * When reached, send() will block until space is available.
     */
    public Pusher highWaterMark(int hwm) {
        this.highWaterMark = hwm;
        return this;
    }
    
    /**
     * Sets send timeout in milliseconds.
     * -1 = block forever, 0 = return immediately, >0 = timeout
     */
    public Pusher sendTimeout(int timeoutMs) {
        this.sendTimeout = timeoutMs;
        return this;
    }
    
    /**
     * Binds to an endpoint (server mode - typical for pushers).
     */
    public Pusher bind(String endpoint) {
        ensureOpen();
        createSocket();
        socket.bind(endpoint);
        log.info("Pusher [{}] for pipeline '{}' bound to {}", id, pipeline, endpoint);
        return this;
    }
    
    /**
     * Connects to an endpoint (for connecting to a broker/proxy).
     */
    public Pusher connect(String endpoint) {
        ensureOpen();
        createSocket();
        socket.connect(endpoint);
        log.info("Pusher [{}] for pipeline '{}' connected to {}", id, pipeline, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.PUSH);
            socket.setSndHWM(highWaterMark);
            socket.setSendTimeOut(sendTimeout);
        }
    }
    
    /**
     * Sends a task to the next available worker.
     * Blocks if all workers are busy and HWM is reached.
     * 
     * @return true if sent successfully
     */
    public boolean send(byte[] data) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Pusher not bound or connected");
        }
        return socket.send(data);
    }
    
    /**
     * Sends a string task.
     */
    public boolean send(String data) {
        return send(data.getBytes(StandardCharsets.UTF_8));
    }
    
    /**
     * Sends a Message object.
     */
    public boolean send(Message message) {
        return send(message.payload());
    }
    
    /**
     * Sends with a task ID prefix for tracking.
     */
    public boolean sendWithId(String taskId, byte[] data) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Pusher not bound or connected");
        }
        socket.sendMore(taskId.getBytes(StandardCharsets.UTF_8));
        return socket.send(data);
    }
    
    public String getPipeline() {
        return pipeline;
    }
}

