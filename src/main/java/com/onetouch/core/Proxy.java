package com.onetouch.core;

import org.zeromq.ZMQ;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * High-performance ZeroMQ Proxy for PUB-SUB or PUSH-PULL topologies.
 * 
 * <p>A proxy acts as a bridge between a frontend and a backend socket.
 * It is commonly used to:
 * <ul>
 *   <li>Create a central PUB-SUB hub (XPUB/XSUB)</li>
 *   <li>Create a load-balanced task distributor (ROUTER/DEALER)</li>
 *   <li>Tap into message streams for monitoring (Capture socket)</li>
 * </ul>
 */
public final class Proxy implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(Proxy.class);
    
    private final OneTouchContext context;
    private final ZMQ.Socket frontend;
    private final ZMQ.Socket backend;
    private ZMQ.Socket capture;
    
    private final AtomicBoolean running = new AtomicBoolean(false);
    private Thread proxyThread;
    
    private Proxy(OneTouchContext context, ZMQ.Socket frontend, ZMQ.Socket backend) {
        this.context = context;
        this.frontend = frontend;
        this.backend = backend;
    }
    
    /**
     * Creates a PUB-SUB proxy (XPUB to XSUB).
     */
    public static Proxy pubSub(OneTouchContext context) {
        ZMQ.Socket frontend = context.getZmqContext().createSocket(org.zeromq.SocketType.XPUB);
        ZMQ.Socket backend = context.getZmqContext().createSocket(org.zeromq.SocketType.XSUB);
        return new Proxy(context, frontend, backend);
    }
    
    /**
     * Creates a PUSH-PULL proxy (ROUTER to DEALER).
     */
    public static Proxy pushPull(OneTouchContext context) {
        ZMQ.Socket frontend = context.getZmqContext().createSocket(org.zeromq.SocketType.ROUTER);
        ZMQ.Socket backend = context.getZmqContext().createSocket(org.zeromq.SocketType.DEALER);
        return new Proxy(context, frontend, backend);
    }
    
    public Proxy frontendBind(String endpoint) {
        frontend.bind(endpoint);
        log.info("Proxy frontend bound to {}", endpoint);
        return this;
    }
    
    public Proxy backendBind(String endpoint) {
        backend.bind(endpoint);
        log.info("Proxy backend bound to {}", endpoint);
        return this;
    }
    
    public Proxy captureConnect(String endpoint) {
        if (capture == null) {
            capture = context.getZmqContext().createSocket(org.zeromq.SocketType.PUB);
        }
        capture.connect(endpoint);
        log.info("Proxy capture connected to {}", endpoint);
        return this;
    }
    
    /**
     * Starts the proxy in a background virtual thread.
     */
    public void startAsync() {
        if (running.compareAndSet(false, true)) {
            proxyThread = Thread.ofVirtual()
                .name("zmq-proxy")
                .start(() -> {
                    log.info("Proxy starting...");
                    ZMQ.proxy(frontend, backend, capture);
                    log.info("Proxy stopped.");
                });
        }
    }
    
    /**
     * Starts the proxy in the current thread (blocking).
     */
    public void start() {
        if (running.compareAndSet(false, true)) {
            log.info("Proxy starting (blocking)...");
            ZMQ.proxy(frontend, backend, capture);
        }
    }
    
    public void stop() {
        if (running.compareAndSet(true, false)) {
            if (proxyThread != null) {
                proxyThread.interrupt();
            }
            // ZMQ.proxy will exit when sockets are closed or context is closed
            frontend.close();
            backend.close();
            if (capture != null) capture.close();
        }
    }
    
    @Override
    public void close() {
        stop();
    }
}



