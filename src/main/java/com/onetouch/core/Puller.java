package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Puller (worker) node for receiving tasks from a pipeline.
 * 
 * <p>Workers receive tasks in fair-queue fashion - each task goes
 * to exactly one worker. Perfect for parallel processing.
 * 
 * <p>Usage:
 * <pre>{@code
 * var worker = ctx.puller("motor-commands")
 *     .connect("tcp://localhost:5556");
 * 
 * // Simple blocking loop (virtual thread friendly)
 * worker.onTask(data -> {
 *     processCommand(data);
 * });
 * 
 * // Or manual polling
 * while (running) {
 *     worker.poll(100).ifPresent(this::process);
 * }
 * }</pre>
 */
public final class Puller extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Puller.class);
    
    private final String pipeline;
    private int highWaterMark = 1000;
    private int receiveTimeout = -1;
    private volatile Thread workerThread;
    
    Puller(OneTouchContext context, String pipeline) {
        super(context);
        this.pipeline = pipeline;
    }
    
    /**
     * Sets the high-water mark for queued incoming tasks.
     */
    public Puller highWaterMark(int hwm) {
        this.highWaterMark = hwm;
        return this;
    }
    
    /**
     * Sets receive timeout in milliseconds.
     */
    public Puller receiveTimeout(int timeoutMs) {
        this.receiveTimeout = timeoutMs;
        return this;
    }
    
    /**
     * Connects to a pusher endpoint.
     */
    public Puller connect(String endpoint) {
        ensureOpen();
        createSocket();
        socket.connect(endpoint);
        log.info("Puller [{}] for pipeline '{}' connected to {}", id, pipeline, endpoint);
        return this;
    }
    
    /**
     * Binds to an endpoint (for workers that accept push connections).
     */
    public Puller bind(String endpoint) {
        ensureOpen();
        createSocket();
        socket.bind(endpoint);
        log.info("Puller [{}] for pipeline '{}' bound to {}", id, pipeline, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.PULL);
            socket.setRcvHWM(highWaterMark);
            socket.setReceiveTimeOut(receiveTimeout);
        }
    }
    
    /**
     * Blocking receive - waits for the next task.
     * 
     * @return Task data or null if timeout/interrupted
     */
    public byte[] receive() {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Puller not connected");
        }
        return socket.recv();
    }
    
    /**
     * Blocking receive as string.
     */
    public String receiveString() {
        byte[] data = receive();
        return data != null ? new String(data, StandardCharsets.UTF_8) : null;
    }
    
    /**
     * Non-blocking poll with timeout.
     */
    public Optional<byte[]> poll(int timeoutMs) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Puller not connected");
        }
        
        int originalTimeout = receiveTimeout;
        socket.setReceiveTimeOut(timeoutMs);
        
        try {
            byte[] data = socket.recv(ZMQ.DONTWAIT);
            return Optional.ofNullable(data);
        } finally {
            socket.setReceiveTimeOut(originalTimeout);
        }
    }
    
    /**
     * Starts a worker loop in a virtual thread.
     * Each task is passed to the handler.
     */
    public Puller onTask(Consumer<byte[]> handler) {
        ensureOpen();
        if (workerThread != null) {
            throw new IllegalStateException("Worker already started");
        }
        
        workerThread = Thread.ofVirtual()
            .name("pull-" + id)
            .start(() -> {
                log.info("Puller [{}] worker started for pipeline '{}'", id, pipeline);
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        byte[] data = receive();
                        if (data != null) {
                            handler.accept(data);
                        }
                    } catch (Exception e) {
                        if (!closed) {
                            log.error("Error in puller [{}]: {}", id, e.getMessage());
                        }
                    }
                }
                log.info("Puller [{}] worker stopped", id);
            });
        
        return this;
    }
    
    /**
     * Starts a worker with string tasks.
     */
    public Puller onStringTask(Consumer<String> handler) {
        return onTask(data -> handler.accept(new String(data, StandardCharsets.UTF_8)));
    }
    
    /**
     * Starts multiple worker threads for parallel processing.
     */
    public Puller onTaskParallel(int workerCount, Consumer<byte[]> handler) {
        ensureOpen();
        
        for (int i = 0; i < workerCount; i++) {
            int workerId = i;
            Thread.ofVirtual()
                .name("pull-" + id + "-" + workerId)
                .start(() -> {
                    log.info("Puller [{}] parallel worker {} started", id, workerId);
                    while (!closed && !Thread.currentThread().isInterrupted()) {
                        try {
                            byte[] data = receive();
                            if (data != null) {
                                handler.accept(data);
                            }
                        } catch (Exception e) {
                            if (!closed) {
                                log.error("Error in puller [{}] worker {}: {}", id, workerId, e.getMessage());
                            }
                        }
                    }
                });
        }
        
        return this;
    }
    
    public String getPipeline() {
        return pipeline;
    }
    
    @Override
    public void close() {
        if (workerThread != null) {
            workerThread.interrupt();
        }
        super.close();
    }
}

