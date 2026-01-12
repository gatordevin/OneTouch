package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/**
 * Request-Reply client node.
 * 
 * <p>Implements the "Lazy Pirate" reliability pattern:
 * <ul>
 *   <li>Sends request and waits for response with timeout</li>
 *   <li>On timeout, reconnects and retries</li>
 *   <li>After max retries, returns failure</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * var client = ctx.requester()
 *     .timeout(2500)
 *     .retries(3)
 *     .connect("tcp://localhost:5557");
 * 
 * var response = client.request("get-status");
 * response.ifPresent(System.out::println);
 * }</pre>
 */
public final class Requester extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Requester.class);
    
    private String endpoint;
    private int timeout = 2500;      // ms
    private int maxRetries = 3;
    private boolean lazyPirate = true;
    
    Requester(OneTouchContext context) {
        super(context);
    }
    
    /**
     * Sets the request timeout in milliseconds.
     */
    public Requester timeout(int timeoutMs) {
        this.timeout = timeoutMs;
        return this;
    }
    
    /**
     * Sets max retry attempts (Lazy Pirate pattern).
     */
    public Requester retries(int maxRetries) {
        this.maxRetries = maxRetries;
        return this;
    }
    
    /**
     * Disables Lazy Pirate pattern (no retries, strict REQ-REP).
     */
    public Requester noRetry() {
        this.lazyPirate = false;
        return this;
    }
    
    /**
     * Connects to a responder endpoint.
     */
    public Requester connect(String endpoint) {
        ensureOpen();
        this.endpoint = endpoint;
        createSocket();
        socket.connect(endpoint);
        log.info("Requester [{}] connected to {}", id, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket != null) {
            socket.close();
        }
        socket = context.getZmqContext().createSocket(SocketType.REQ);
        socket.setReceiveTimeOut(timeout);
        socket.setSendTimeOut(timeout);
    }
    
    private void reconnect() {
        createSocket();
        socket.connect(endpoint);
        log.debug("Requester [{}] reconnected to {}", id, endpoint);
    }
    
    /**
     * Sends a request and waits for response.
     * Implements Lazy Pirate pattern for reliability.
     * 
     * @return Response data or empty if all retries failed
     */
    public Optional<byte[]> request(byte[] data) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Requester not connected");
        }
        
        if (!lazyPirate) {
            // Simple request without retry
            socket.send(data);
            byte[] reply = socket.recv();
            return Optional.ofNullable(reply);
        }
        
        // Lazy Pirate pattern with retries
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            if (attempt > 0) {
                log.warn("Requester [{}] retry {} of {}", id, attempt, maxRetries);
                reconnect();
            }
            
            if (!socket.send(data)) {
                continue;
            }
            
            // Poll for response
            ZMQ.Poller poller = context.getZmqContext().createPoller(1);
            poller.register(socket, ZMQ.Poller.POLLIN);
            
            int rc = poller.poll(timeout);
            poller.close();
            
            if (rc > 0) {
                byte[] reply = socket.recv(ZMQ.DONTWAIT);
                if (reply != null) {
                    return Optional.of(reply);
                }
            }
            
            // Timeout - need to recreate socket to clear state
            log.debug("Requester [{}] timeout, attempt {}", id, attempt + 1);
        }
        
        log.error("Requester [{}] all {} retries failed", id, maxRetries);
        return Optional.empty();
    }
    
    /**
     * Sends a string request.
     */
    public Optional<String> request(String data) {
        return request(data.getBytes(StandardCharsets.UTF_8))
            .map(bytes -> new String(bytes, StandardCharsets.UTF_8));
    }
    
    /**
     * Sends a request with a correlation ID for tracking.
     */
    public Optional<byte[]> requestWithId(String correlationId, byte[] data) {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Requester not connected");
        }
        
        // Send correlation ID as first frame
        socket.sendMore(correlationId.getBytes(StandardCharsets.UTF_8));
        socket.send(data);
        
        // Receive correlation ID and response
        byte[] replyId = socket.recv();
        if (replyId == null) return Optional.empty();
        
        byte[] reply = socket.recv();
        return Optional.ofNullable(reply);
    }
    
    /**
     * Async request using virtual threads.
     */
    public CompletableFuture<Optional<byte[]>> requestAsync(byte[] data) {
        return CompletableFuture.supplyAsync(() -> request(data), 
            java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor());
    }
}

