package com.onetouch.reliable;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Requester;
import com.onetouch.core.Responder;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Function;

/**
 * Reliable command channel using request-reply pattern.
 * 
 * Unlike PUB/SUB which is fire-and-forget, this channel:
 * - Guarantees delivery acknowledgment
 * - Detects command failures immediately
 * - Supports sequence numbering for duplicate detection
 * - Integrates with CommunicationMonitor for health tracking
 * 
 * Use this for CRITICAL commands (drive, stop, safety) where
 * message loss is unacceptable.
 */
public class ReliableCommandChannel {
    
    private static final Logger log = LoggerFactory.getLogger(ReliableCommandChannel.class);
    
    // Response codes
    public static final String ACK = "ACK";
    public static final String NACK = "NACK";
    public static final String ERROR = "ERROR";
    public static final String DUPLICATE = "DUP";
    
    /**
     * Server side - receives commands and acknowledges.
     */
    public static class Server implements AutoCloseable {
        private final Responder responder;
        private final CommunicationMonitor.ChannelHealth health;
        private final AtomicLong lastSeqNum = new AtomicLong(-1);
        private final Set<Long> processedSeqs = ConcurrentHashMap.newKeySet();
        private final int seqHistorySize = 1000;
        
        private Function<Command, CommandResult> handler;
        
        public Server(OneTouchContext ctx, String endpoint, CommunicationMonitor monitor) {
            this.responder = ctx.responder().bind(endpoint);
            this.health = monitor != null ? 
                monitor.registerChannel(CommunicationMonitor.ChannelConfig.forCommands("cmd_server")) : null;
        }
        
        /**
         * Set the command handler.
         */
        public Server onCommand(Function<Command, CommandResult> handler) {
            this.handler = handler;
            
            responder.onRequest(data -> {
                long startNanos = System.nanoTime();
                try {
                    Command cmd = Command.deserialize(data);
                    
                    // Check for duplicate
                    if (processedSeqs.contains(cmd.sequenceNum())) {
                        log.debug("Duplicate command detected: seq={}", cmd.sequenceNum());
                        return (DUPLICATE + ":" + cmd.sequenceNum()).getBytes(StandardCharsets.UTF_8);
                    }
                    
                    // Process command
                    CommandResult result;
                    if (handler != null) {
                        result = handler.apply(cmd);
                    } else {
                        result = new CommandResult(true, "No handler", null);
                    }
                    
                    // Track sequence
                    processedSeqs.add(cmd.sequenceNum());
                    lastSeqNum.set(cmd.sequenceNum());
                    
                    // Prune old sequences
                    if (processedSeqs.size() > seqHistorySize) {
                        long cutoff = cmd.sequenceNum() - seqHistorySize / 2;
                        processedSeqs.removeIf(seq -> seq < cutoff);
                    }
                    
                    // Record health
                    if (health != null) {
                        health.recordMessageWithLatency(System.nanoTime() - startNanos);
                    }
                    
                    String response = result.success() ? 
                        ACK + ":" + cmd.sequenceNum() + ":" + (result.message() != null ? result.message() : "") :
                        NACK + ":" + cmd.sequenceNum() + ":" + (result.message() != null ? result.message() : "");
                    
                    return response.getBytes(StandardCharsets.UTF_8);
                    
                } catch (Exception e) {
                    log.error("Error processing command", e);
                    if (health != null) health.recordError();
                    return (ERROR + ":" + e.getMessage()).getBytes(StandardCharsets.UTF_8);
                }
            });
            
            return this;
        }
        
        @Override
        public void close() {
            responder.close();
        }
    }
    
    /**
     * Client side - sends commands and waits for acknowledgment.
     */
    public static class Client implements AutoCloseable {
        private final OneTouchContext ctx;
        private final String endpoint;
        private final CommunicationMonitor.ChannelHealth health;
        private Requester requester;
        
        private final AtomicLong sequenceNum = new AtomicLong(0);
        private final int timeoutMs;
        private final int maxRetries;
        
        // Statistics
        private final AtomicLong successCount = new AtomicLong(0);
        private final AtomicLong failureCount = new AtomicLong(0);
        private final AtomicLong retryCount = new AtomicLong(0);
        
        public Client(OneTouchContext ctx, String endpoint, int timeoutMs, int maxRetries, CommunicationMonitor monitor) {
            this.ctx = ctx;
            this.endpoint = endpoint;
            this.timeoutMs = timeoutMs;
            this.maxRetries = maxRetries;
            this.health = monitor != null ? 
                monitor.registerChannel(CommunicationMonitor.ChannelConfig.forCommands("cmd_client")) : null;
            
            connect();
        }
        
        private void connect() {
            if (requester != null) {
                try { requester.close(); } catch (Exception e) {}
            }
            requester = ctx.requester()
                .timeout(timeoutMs)
                .noRetry() // We handle retries ourselves
                .connect(endpoint);
        }
        
        /**
         * Send a command and wait for acknowledgment.
         * Returns true if command was acknowledged.
         */
        public SendResult send(String commandType, byte[] payload) {
            long seq = sequenceNum.incrementAndGet();
            Command cmd = new Command(seq, commandType, payload, System.currentTimeMillis());
            
            return sendWithRetry(cmd, 0);
        }
        
        /**
         * Send a string command.
         */
        public SendResult send(String commandType, String payload) {
            return send(commandType, payload.getBytes(StandardCharsets.UTF_8));
        }
        
        /**
         * Send a command with no payload.
         */
        public SendResult send(String commandType) {
            return send(commandType, new byte[0]);
        }
        
        private SendResult sendWithRetry(Command cmd, int attempt) {
            long startNanos = System.nanoTime();
            
            try {
                byte[] requestData = cmd.serialize();
                Optional<byte[]> response = requester.request(requestData);
                
                if (response.isEmpty()) {
                    // Timeout - retry or fail
                    if (health != null) health.recordError();
                    
                    if (attempt < maxRetries) {
                        retryCount.incrementAndGet();
                        log.debug("Command timeout, retrying (attempt {}/{})", attempt + 1, maxRetries);
                        reconnect();
                        return sendWithRetry(cmd, attempt + 1);
                    }
                    
                    failureCount.incrementAndGet();
                    return new SendResult(false, cmd.sequenceNum(), "Timeout after " + maxRetries + " retries", null);
                }
                
                // Parse response
                String responseStr = new String(response.get(), StandardCharsets.UTF_8);
                String[] parts = responseStr.split(":", 3);
                String status = parts[0];
                
                // Record health
                if (health != null) {
                    health.recordMessageWithLatency(System.nanoTime() - startNanos);
                }
                
                switch (status) {
                    case ACK -> {
                        successCount.incrementAndGet();
                        return new SendResult(true, cmd.sequenceNum(), 
                            parts.length > 2 ? parts[2] : null, responseStr);
                    }
                    case NACK -> {
                        failureCount.incrementAndGet();
                        return new SendResult(false, cmd.sequenceNum(),
                            parts.length > 2 ? parts[2] : "Command rejected", responseStr);
                    }
                    case DUPLICATE -> {
                        // Duplicate is actually a success - command was already processed
                        successCount.incrementAndGet();
                        return new SendResult(true, cmd.sequenceNum(), "Duplicate (already processed)", responseStr);
                    }
                    case ERROR -> {
                        failureCount.incrementAndGet();
                        return new SendResult(false, cmd.sequenceNum(),
                            parts.length > 1 ? parts[1] : "Server error", responseStr);
                    }
                    default -> {
                        failureCount.incrementAndGet();
                        return new SendResult(false, cmd.sequenceNum(), "Unknown response: " + status, responseStr);
                    }
                }
                
            } catch (Exception e) {
                if (health != null) health.recordError();
                
                if (attempt < maxRetries) {
                    retryCount.incrementAndGet();
                    log.debug("Command error, retrying (attempt {}/{}): {}", attempt + 1, maxRetries, e.getMessage());
                    reconnect();
                    return sendWithRetry(cmd, attempt + 1);
                }
                
                failureCount.incrementAndGet();
                return new SendResult(false, cmd.sequenceNum(), "Error: " + e.getMessage(), null);
            }
        }
        
        private void reconnect() {
            try {
                Thread.sleep(10); // Brief pause before reconnect
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            connect();
        }
        
        public long getSuccessCount() { return successCount.get(); }
        public long getFailureCount() { return failureCount.get(); }
        public long getRetryCount() { return retryCount.get(); }
        
        public double getSuccessRate() {
            long total = successCount.get() + failureCount.get();
            return total > 0 ? successCount.get() / (double) total : 1.0;
        }
        
        @Override
        public void close() {
            if (requester != null) {
                requester.close();
            }
        }
    }
    
    /**
     * A command message.
     */
    public record Command(
        long sequenceNum,
        String commandType,
        byte[] payload,
        long timestampMs
    ) {
        public byte[] serialize() {
            // Simple format: seq|type|timestamp|payload
            String header = sequenceNum + "|" + commandType + "|" + timestampMs + "|";
            byte[] headerBytes = header.getBytes(StandardCharsets.UTF_8);
            byte[] result = new byte[headerBytes.length + payload.length];
            System.arraycopy(headerBytes, 0, result, 0, headerBytes.length);
            System.arraycopy(payload, 0, result, headerBytes.length, payload.length);
            return result;
        }
        
        public static Command deserialize(byte[] data) {
            String str = new String(data, StandardCharsets.UTF_8);
            int firstPipe = str.indexOf('|');
            int secondPipe = str.indexOf('|', firstPipe + 1);
            int thirdPipe = str.indexOf('|', secondPipe + 1);
            
            long seq = Long.parseLong(str.substring(0, firstPipe));
            String type = str.substring(firstPipe + 1, secondPipe);
            long ts = Long.parseLong(str.substring(secondPipe + 1, thirdPipe));
            byte[] payload = str.substring(thirdPipe + 1).getBytes(StandardCharsets.UTF_8);
            
            return new Command(seq, type, payload, ts);
        }
        
        public String payloadAsString() {
            return new String(payload, StandardCharsets.UTF_8);
        }
    }
    
    /**
     * Result of processing a command on the server.
     */
    public record CommandResult(
        boolean success,
        String message,
        Object data
    ) {
        public static CommandResult ok() { return new CommandResult(true, null, null); }
        public static CommandResult ok(String message) { return new CommandResult(true, message, null); }
        public static CommandResult fail(String message) { return new CommandResult(false, message, null); }
    }
    
    /**
     * Result of sending a command from the client.
     */
    public record SendResult(
        boolean acknowledged,
        long sequenceNum,
        String message,
        String rawResponse
    ) {}
}

