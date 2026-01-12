package com.onetouch.core;

import org.zeromq.SocketType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.function.Function;

/**
 * Request-Reply server (responder) node.
 * 
 * <p>Handles incoming requests and sends responses.
 * Designed for use with virtual threads.
 * 
 * <p>Usage:
 * <pre>{@code
 * var server = ctx.responder()
 *     .bind("tcp://*:5557");
 * 
 * // Simple handler
 * server.onRequest(request -> {
 *     return processAndRespond(request);
 * });
 * 
 * // Or string-based
 * server.onStringRequest(cmd -> {
 *     return switch(cmd) {
 *         case "status" -> "OK";
 *         case "version" -> "1.0.0";
 *         default -> "UNKNOWN";
 *     };
 * });
 * }</pre>
 */
public final class Responder extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Responder.class);
    
    private volatile Thread serverThread;
    
    Responder(OneTouchContext context) {
        super(context);
    }
    
    /**
     * Binds to an endpoint to accept requests.
     */
    public Responder bind(String endpoint) {
        ensureOpen();
        createSocket();
        socket.bind(endpoint);
        log.info("Responder [{}] bound to {}", id, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.REP);
        }
    }
    
    /**
     * Blocking receive-respond cycle.
     * Call in a loop or use onRequest for automatic handling.
     */
    public byte[] receive() {
        ensureOpen();
        if (socket == null) {
            throw new IllegalStateException("Responder not bound");
        }
        return socket.recv();
    }
    
    /**
     * Sends a response (must be called after receive).
     */
    public boolean respond(byte[] data) {
        ensureOpen();
        return socket.send(data);
    }
    
    /**
     * Sends a string response.
     */
    public boolean respond(String data) {
        return respond(data.getBytes(StandardCharsets.UTF_8));
    }
    
    /**
     * Starts a request handler in a virtual thread.
     * The function receives request data and returns response data.
     */
    public Responder onRequest(Function<byte[], byte[]> handler) {
        ensureOpen();
        if (serverThread != null) {
            throw new IllegalStateException("Handler already started");
        }
        
        serverThread = Thread.ofVirtual()
            .name("rep-" + id)
            .start(() -> {
                log.info("Responder [{}] handler started", id);
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        byte[] request = receive();
                        if (request != null) {
                            byte[] response = handler.apply(request);
                            respond(response);
                        }
                    } catch (Exception e) {
                        if (!closed) {
                            log.error("Error in responder [{}]: {}", id, e.getMessage());
                            // Try to send error response
                            try {
                                respond(("ERROR: " + e.getMessage()).getBytes(StandardCharsets.UTF_8));
                            } catch (Exception ignored) {}
                        }
                    }
                }
                log.info("Responder [{}] handler stopped", id);
            });
        
        return this;
    }
    
    /**
     * String-based request handler.
     */
    public Responder onStringRequest(Function<String, String> handler) {
        return onRequest(data -> {
            String request = new String(data, StandardCharsets.UTF_8);
            String response = handler.apply(request);
            return response.getBytes(StandardCharsets.UTF_8);
        });
    }
    
    @Override
    public void close() {
        if (serverThread != null) {
            serverThread.interrupt();
        }
        super.close();
    }
}

