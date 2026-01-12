package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.function.BiConsumer;

/**
 * Router socket wrapper for advanced message routing.
 * 
 * <p>ROUTER sockets track the identity of connected peers and can send
 * messages to a specific peer by prepending their identity.
 * 
 * <p>Characteristics:
 * <ul>
 *   <li>Identity-aware: Prepends peer identity to incoming messages</li>
 *   <li>Explicit routing: Prepend peer identity to send back to them</li>
 *   <li>Non-blocking: Drops messages to unknown identities</li>
 * </ul>
 */
public final class Router extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Router.class);
    
    private int sendHWM = 1000;
    private int receiveHWM = 1000;
    private volatile Thread listenerThread;
    
    public Router(OneTouchContext context) {
        super(context);
    }
    
    public Router highWaterMarks(int send, int receive) {
        this.sendHWM = send;
        this.receiveHWM = receive;
        return this;
    }
    
    public Router bind(String endpoint) {
        ensureOpen();
        createSocket();
        socket.bind(endpoint);
        log.info("Router [{}] bound to {}", id, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.ROUTER);
            socket.setSndHWM(sendHWM);
            socket.setRcvHWM(receiveHWM);
            socket.setRouterMandatory(true); // Fail if peer unknown
        }
    }
    
    /**
     * Receives a message with its peer identity.
     */
    public RouterMessage receive() {
        ensureOpen();
        if (socket == null) throw new IllegalStateException("Router not bound");
        
        byte[] identity = socket.recv();
        if (identity == null) return null;
        
        // Router adds an empty delimiter frame for REQ peers
        byte[] delimiter = null;
        if (socket.hasReceiveMore()) {
            byte[] next = socket.recv();
            if (next.length == 0) {
                // It was a delimiter, next is payload
                delimiter = next;
            } else {
                // Not a delimiter, it's the payload
                return new RouterMessage(new String(identity, StandardCharsets.UTF_8), next);
            }
        }
        
        byte[] payload = socket.recv();
        return new RouterMessage(new String(identity, StandardCharsets.UTF_8), payload);
    }
    
    /**
     * Sends a message to a specific peer identity.
     */
    public boolean send(String identity, byte[] data) {
        ensureOpen();
        if (socket == null) throw new IllegalStateException("Router not bound");
        
        socket.sendMore(identity.getBytes(StandardCharsets.UTF_8));
        return socket.send(data);
    }
    
    /**
     * Starts a listener in a virtual thread.
     */
    public Router onMessage(BiConsumer<String, byte[]> handler) {
        ensureOpen();
        if (listenerThread != null) throw new IllegalStateException("Listener already started");
        
        listenerThread = Thread.ofVirtual()
            .name("router-" + id + "-listener")
            .start(() -> {
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        RouterMessage msg = receive();
                        if (msg != null) {
                            handler.accept(msg.identity(), msg.payload());
                        }
                    } catch (Exception e) {
                        if (!closed) log.error("Error in Router listener: {}", e.getMessage());
                    }
                }
            });
        return this;
    }
    
    @Override
    public void close() {
        if (listenerThread != null) listenerThread.interrupt();
        super.close();
    }
    
    /**
     * Message received by a Router including source identity.
     */
    public record RouterMessage(String identity, byte[] payload) {}
}



