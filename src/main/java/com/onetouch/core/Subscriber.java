package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Subscriber node for receiving published messages.
 * 
 * <p>Designed for use with virtual threads - each subscriber can run
 * in its own lightweight thread without blocking platform threads.
 * 
 * <p>Usage:
 * <pre>{@code
 * var sub = ctx.subscriber("sensors", "events")
 *     .connect("tcp://localhost:5555");
 * 
 * // Blocking receive (use with virtual threads)
 * sub.onMessage(msg -> System.out.println(msg));
 * 
 * // Or poll-based for non-blocking
 * sub.poll(100).ifPresent(msg -> process(msg));
 * }</pre>
 */
public final class Subscriber extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Subscriber.class);
    
    private final String[] topics;
    private int highWaterMark = 1000;
    private int receiveTimeout = -1;
    private volatile Thread listenerThread;
    
    Subscriber(OneTouchContext context, String[] topics) {
        super(context);
        this.topics = topics.length > 0 ? topics : new String[]{""};
    }
    
    /**
     * Sets the high-water mark (max queued messages before dropping).
     */
    public Subscriber highWaterMark(int hwm) {
        this.highWaterMark = hwm;
        return this;
    }
    
    /**
     * Sets receive timeout in milliseconds.
     */
    public Subscriber receiveTimeout(int timeoutMs) {
        this.receiveTimeout = timeoutMs;
        return this;
    }
    
    /**
     * Connects to a publisher endpoint.
     */
    public Subscriber connect(String endpoint) {
        ensureOpen();
        createSocket();
        socket.connect(endpoint);
        log.info("Subscriber [{}] connected to {} for topics {}", id, endpoint, topics);
        return this;
    }
    
    /**
     * Connects to multiple publisher endpoints.
     */
    public Subscriber connect(String... endpoints) {
        ensureOpen();
        createSocket();
        for (String endpoint : endpoints) {
            socket.connect(endpoint);
            log.info("Subscriber [{}] connected to {}", id, endpoint);
        }
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.SUB);
            socket.setRcvHWM(highWaterMark);
            socket.setReceiveTimeOut(receiveTimeout);
            
            // Subscribe to all configured topics
            for (String topic : topics) {
                socket.subscribe(topic.getBytes(StandardCharsets.UTF_8));
            }
        }
    }
    
    /**
     * Blocking receive - returns the next message.
     * Best used with virtual threads for concurrent subscriptions.
     * 
     * @return Message or null if timeout/interrupted
     */
    public Message receive() {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Subscriber not connected");
        }
        
        byte[] topicBytes = socket.recv();
        if (topicBytes == null) return null;
        
        byte[] data = socket.recv();
        if (data == null) return null;
        
        String topic = new String(topicBytes, StandardCharsets.UTF_8);
        return Message.create(topic, data);
    }
    
    /**
     * Non-blocking poll with timeout.
     * 
     * @param timeoutMs Timeout in milliseconds (0 = immediate)
     * @return Optional containing message if available
     */
    public Optional<Message> poll(int timeoutMs) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Subscriber not connected");
        }
        
        // Temporarily set timeout for this poll
        int originalTimeout = receiveTimeout;
        socket.setReceiveTimeOut(timeoutMs);
        
        try {
            byte[] topicBytes = socket.recv(ZMQ.DONTWAIT);
            if (topicBytes == null) return Optional.empty();
            
            byte[] data = socket.recv();
            if (data == null) return Optional.empty();
            
            String topic = new String(topicBytes, StandardCharsets.UTF_8);
            return Optional.of(Message.create(topic, data));
        } finally {
            socket.setReceiveTimeOut(originalTimeout);
        }
    }
    
    /**
     * Starts a listener loop in a virtual thread.
     * The callback is invoked for each received message.
     * 
     * @param handler Callback for each message
     * @return This subscriber for chaining
     */
    public Subscriber onMessage(Consumer<Message> handler) {
        ensureOpen();
        if (listenerThread != null) {
            throw new IllegalStateException("Listener already started");
        }
        
        listenerThread = Thread.ofVirtual()
            .name("sub-" + id)
            .start(() -> {
                log.info("Subscriber [{}] listener started", id);
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        Message msg = receive();
                        if (msg != null) {
                            handler.accept(msg);
                        }
                    } catch (Exception e) {
                        if (!closed) {
                            log.error("Error in subscriber [{}]: {}", id, e.getMessage());
                        }
                    }
                }
                log.info("Subscriber [{}] listener stopped", id);
            });
        
        return this;
    }
    
    /**
     * Starts a listener with error handling.
     */
    public Subscriber onMessage(Consumer<Message> handler, Consumer<Exception> errorHandler) {
        ensureOpen();
        if (listenerThread != null) {
            throw new IllegalStateException("Listener already started");
        }
        
        listenerThread = Thread.ofVirtual()
            .name("sub-" + id)
            .start(() -> {
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        Message msg = receive();
                        if (msg != null) {
                            handler.accept(msg);
                        }
                    } catch (Exception e) {
                        if (!closed) {
                            errorHandler.accept(e);
                        }
                    }
                }
            });
        
        return this;
    }
    
    @Override
    public void close() {
        if (listenerThread != null) {
            listenerThread.interrupt();
        }
        super.close();
    }
}

