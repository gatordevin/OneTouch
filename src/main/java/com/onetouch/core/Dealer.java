package com.onetouch.core;

import org.zeromq.SocketType;
import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.function.Consumer;

/**
 * Dealer socket wrapper for asynchronous request-reply.
 * 
 * <p>DEALER sockets are similar to REQ but asynchronous. They can send
 * multiple requests without waiting for replies and can receive replies
 * in any order.
 * 
 * <p>Characteristics:
 * <ul>
 *   <li>Asynchronous: Multiple requests in flight</li>
 *   <li>Load-balanced: Round-robins requests to connected ROUTERs</li>
 *   <li>Identity: Can be assigned a unique identity for routing</li>
 * </ul>
 */
public final class Dealer extends Node {
    
    private static final Logger log = LoggerFactory.getLogger(Dealer.class);
    
    private final String identity;
    private int sendHWM = 1000;
    private int receiveHWM = 1000;
    private volatile Thread listenerThread;
    
    public Dealer(OneTouchContext context, String identity) {
        super(context);
        this.identity = identity;
    }
    
    public Dealer highWaterMarks(int send, int receive) {
        this.sendHWM = send;
        this.receiveHWM = receive;
        return this;
    }
    
    public Dealer connect(String endpoint) {
        ensureOpen();
        createSocket();
        socket.connect(endpoint);
        log.info("Dealer [{}] (id: {}) connected to {}", id, identity, endpoint);
        return this;
    }
    
    private void createSocket() {
        if (socket == null) {
            socket = context.getZmqContext().createSocket(SocketType.DEALER);
            if (identity != null) {
                socket.setIdentity(identity.getBytes(StandardCharsets.UTF_8));
            }
            socket.setSndHWM(sendHWM);
            socket.setRcvHWM(receiveHWM);
        }
    }
    
    /**
     * Sends a message asynchronously.
     */
    public boolean send(byte[] data) {
        ensureOpen();
        if (socket == null) throw new IllegalStateException("Dealer not connected");
        return socket.send(data);
    }
    
    /**
     * Sends a multipart message.
     */
    public boolean sendMultipart(byte[]... parts) {
        ensureOpen();
        if (socket == null) throw new IllegalStateException("Dealer not connected");
        for (int i = 0; i < parts.length - 1; i++) {
            socket.sendMore(parts[i]);
        }
        return socket.send(parts[parts.length - 1]);
    }
    
    /**
     * Blocking receive.
     */
    public byte[] receive() {
        ensureOpen();
        if (socket == null) throw new IllegalStateException("Dealer not connected");
        return socket.recv();
    }
    
    /**
     * Starts a listener in a virtual thread for incoming messages.
     */
    public Dealer onMessage(Consumer<byte[]> handler) {
        ensureOpen();
        if (listenerThread != null) throw new IllegalStateException("Listener already started");
        
        listenerThread = Thread.ofVirtual()
            .name("dealer-" + id + "-listener")
            .start(() -> {
                while (!closed && !Thread.currentThread().isInterrupted()) {
                    try {
                        byte[] data = receive();
                        if (data != null) {
                            handler.accept(data);
                        }
                    } catch (Exception e) {
                        if (!closed) log.error("Error in Dealer listener: {}", e.getMessage());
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
}



