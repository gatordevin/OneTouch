package com.onetouch.reliable;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Puller;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * Reliable worker with idempotency and heartbeating.
 * 
 * <p>Combines PULL socket with:
 * <ul>
 *   <li>Idempotency guard - prevents duplicate processing</li>
 *   <li>Heartbeat sender - signals liveness to monitor</li>
 *   <li>Error handling - graceful degradation</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * var worker = ReliableWorker.create(ctx, "worker-1")
 *     .connectTasks("tcp://localhost:5556")
 *     .connectHeartbeat("tcp://localhost:5600")
 *     .onTask(task -> {
 *         processTask(task);
 *     });
 * 
 * worker.start();
 * }</pre>
 */
public class ReliableWorker {
    
    private static final Logger log = LoggerFactory.getLogger(ReliableWorker.class);
    
    private final OneTouchContext ctx;
    private final String workerId;
    private final IdempotencyGuard idempotencyGuard;
    private Puller puller;
    private Heartbeat.HeartbeatSender heartbeat;
    private Consumer<Task> taskHandler;
    private Consumer<Exception> errorHandler;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private int heartbeatInterval = 1000;
    
    private ReliableWorker(OneTouchContext ctx, String workerId) {
        this.ctx = ctx;
        this.workerId = workerId;
        this.idempotencyGuard = new IdempotencyGuard(10000);
    }
    
    /**
     * Creates a reliable worker.
     */
    public static ReliableWorker create(OneTouchContext ctx, String workerId) {
        return new ReliableWorker(ctx, workerId);
    }
    
    /**
     * Connects to task pipeline.
     */
    public ReliableWorker connectTasks(String endpoint) {
        this.puller = ctx.puller("reliable-worker").connect(endpoint);
        return this;
    }
    
    /**
     * Sets up heartbeat broadcasting.
     */
    public ReliableWorker bindHeartbeat(String endpoint) {
        this.heartbeat = Heartbeat.sender(ctx, workerId)
            .interval(heartbeatInterval)
            .bind(endpoint);
        return this;
    }
    
    /**
     * Connects heartbeat to a proxy/monitor.
     */
    public ReliableWorker connectHeartbeat(String endpoint) {
        this.heartbeat = Heartbeat.sender(ctx, workerId)
            .interval(heartbeatInterval)
            .connect(endpoint);
        return this;
    }
    
    /**
     * Sets heartbeat interval.
     */
    public ReliableWorker heartbeatInterval(int ms) {
        this.heartbeatInterval = ms;
        return this;
    }
    
    /**
     * Sets task handler.
     */
    public ReliableWorker onTask(Consumer<Task> handler) {
        this.taskHandler = handler;
        return this;
    }
    
    /**
     * Sets error handler.
     */
    public ReliableWorker onError(Consumer<Exception> handler) {
        this.errorHandler = handler;
        return this;
    }
    
    /**
     * Starts the worker.
     */
    public ReliableWorker start() {
        if (running.compareAndSet(false, true)) {
            // Start heartbeat
            if (heartbeat != null) {
                heartbeat.start();
            }
            
            // Start task processing
            Thread.ofVirtual()
                .name("reliable-worker-" + workerId)
                .start(this::processLoop);
            
            log.info("Reliable worker '{}' started", workerId);
        }
        return this;
    }
    
    private void processLoop() {
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            try {
                byte[] data = puller.receive();
                if (data == null) continue;
                
                Task task = Task.fromBytes(data);
                
                // Check idempotency
                if (!idempotencyGuard.tryProcess(task.id)) {
                    log.debug("Ignoring duplicate task: {}", task.id);
                    continue;
                }
                
                // Process task
                if (taskHandler != null) {
                    taskHandler.accept(task);
                }
                
            } catch (Exception e) {
                if (running.get()) {
                    log.error("Worker '{}' error: {}", workerId, e.getMessage());
                    if (errorHandler != null) {
                        errorHandler.accept(e);
                    }
                }
            }
        }
    }
    
    /**
     * Stops the worker gracefully.
     */
    public void stop() {
        running.set(false);
        if (heartbeat != null) {
            heartbeat.stop();
        }
        if (puller != null) {
            puller.close();
        }
        log.info("Reliable worker '{}' stopped", workerId);
    }
    
    public String getWorkerId() {
        return workerId;
    }
    
    /**
     * Task wrapper with ID for idempotency.
     */
    public record Task(String id, byte[] payload) {
        
        public String payloadAsString() {
            return new String(payload, StandardCharsets.UTF_8);
        }
        
        public static Task create(byte[] payload) {
            return new Task(IdempotencyGuard.newShortId(), payload);
        }
        
        public static Task create(String payload) {
            return create(payload.getBytes(StandardCharsets.UTF_8));
        }
        
        public byte[] toBytes() {
            byte[] idBytes = id.getBytes(StandardCharsets.UTF_8);
            byte[] result = new byte[4 + idBytes.length + payload.length];
            
            // Length prefix for ID
            result[0] = (byte) (idBytes.length >> 24);
            result[1] = (byte) (idBytes.length >> 16);
            result[2] = (byte) (idBytes.length >> 8);
            result[3] = (byte) idBytes.length;
            
            System.arraycopy(idBytes, 0, result, 4, idBytes.length);
            System.arraycopy(payload, 0, result, 4 + idBytes.length, payload.length);
            
            return result;
        }
        
        public static Task fromBytes(byte[] data) {
            int idLen = ((data[0] & 0xFF) << 24) |
                       ((data[1] & 0xFF) << 16) |
                       ((data[2] & 0xFF) << 8) |
                       (data[3] & 0xFF);
            
            String id = new String(data, 4, idLen, StandardCharsets.UTF_8);
            byte[] payload = new byte[data.length - 4 - idLen];
            System.arraycopy(data, 4 + idLen, payload, 0, payload.length);
            
            return new Task(id, payload);
        }
    }
}

