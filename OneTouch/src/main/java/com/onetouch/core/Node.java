package com.onetouch.core;

import org.zeromq.ZMQ;
import java.util.UUID;

/**
 * Base class for all messaging nodes.
 * Provides common functionality for socket management and lifecycle.
 */
public abstract class Node implements AutoCloseable {
    
    protected final OneTouchContext context;
    protected final String id;
    protected volatile ZMQ.Socket socket;
    protected volatile boolean closed = false;
    
    protected Node(OneTouchContext context) {
        this.context = context;
        this.id = UUID.randomUUID().toString().substring(0, 8);
    }
    
    public String getId() {
        return id;
    }
    
    protected void ensureOpen() {
        if (closed) {
            throw new IllegalStateException("Node " + id + " has been closed");
        }
    }
    
    @Override
    public void close() {
        if (!closed) {
            closed = true;
            if (socket != null) {
                socket.close();
            }
            context.unregister(this);
        }
    }
}

