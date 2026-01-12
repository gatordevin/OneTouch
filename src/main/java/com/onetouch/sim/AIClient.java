package com.onetouch.sim;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Requester;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Client for sending camera frames to a Python AI server and receiving detections.
 * Uses request-reply pattern for synchronous inference.
 * 
 * Handles server unavailability gracefully with exponential backoff.
 */
public class AIClient implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(AIClient.class);
    
    private final OneTouchContext ctx;
    private final Requester requester;
    private final Gson gson;
    private final ExecutorService asyncExecutor;
    private final String serverEndpoint;
    
    // Metrics
    private final AtomicLong requestCount = new AtomicLong(0);
    private final AtomicLong totalLatencyMs = new AtomicLong(0);
    private final AtomicLong consecutiveFailures = new AtomicLong(0);
    private final AtomicLong lastFailureLogTime = new AtomicLong(0);
    private volatile double lastInferenceMs = 0;
    private volatile boolean serverAvailable = true;
    
    // Backoff configuration
    private static final long MIN_BACKOFF_MS = 1000;
    private static final long MAX_BACKOFF_MS = 30000;
    private static final long FAILURE_LOG_INTERVAL_MS = 10000; // Log failures every 10s max
    private volatile long nextRetryTime = 0;
    
    /**
     * Creates an AI client connected to the specified server.
     * 
     * @param ctx OneTouch context for messaging
     * @param serverEndpoint Server address (e.g., "tcp://localhost:5570")
     */
    public AIClient(OneTouchContext ctx, String serverEndpoint) {
        this.ctx = ctx;
        this.serverEndpoint = serverEndpoint;
        this.requester = ctx.requester()
            .timeout(2000)   // 2 second timeout for AI inference
            .retries(0)      // No retries - handle manually with backoff
            .connect(serverEndpoint);
        
        this.gson = new GsonBuilder().create();
        this.asyncExecutor = Executors.newVirtualThreadPerTaskExecutor();
        
        log.info("AIClient connected to {}", serverEndpoint);
    }
    
    /**
     * Sends a frame for AI processing and waits for response.
     * Implements exponential backoff when server is unavailable.
     * 
     * @param frame The captured frame
     * @return Detection result or empty if failed
     */
    public Optional<AIResponse> processFrame(VirtualCamera.CapturedFrame frame) {
        // Check if we should skip due to backoff
        long now = System.currentTimeMillis();
        if (now < nextRetryTime) {
            return Optional.empty(); // Still in backoff period
        }
        
        long start = now;
        
        // Build request with JPEG-encoded image
        byte[] jpeg = frame.toJpeg(0.85f);
        
        AIRequest request = new AIRequest(
            frame.cameraId(),
            frame.frameNumber(),
            frame.timestampMs(),
            frame.width(),
            frame.height(),
            "jpeg",
            Base64.getEncoder().encodeToString(jpeg)
        );
        
        String jsonRequest = gson.toJson(request);
        
        Optional<byte[]> response = requester.request(jsonRequest.getBytes(StandardCharsets.UTF_8));
        
        if (response.isEmpty()) {
            handleFailure();
            return Optional.empty();
        }
        
        try {
            String jsonResponse = new String(response.get(), StandardCharsets.UTF_8);
            AIResponse aiResponse = gson.fromJson(jsonResponse, AIResponse.class);
            
            // Success - reset failure tracking
            handleSuccess();
            
            long latency = System.currentTimeMillis() - start;
            requestCount.incrementAndGet();
            totalLatencyMs.addAndGet(latency);
            lastInferenceMs = aiResponse.inferenceTimeMs();
            
            log.debug("AI response: {} detections in {}ms (total latency: {}ms)", 
                aiResponse.detections().size(), aiResponse.inferenceTimeMs(), latency);
            
            return Optional.of(aiResponse);
        } catch (Exception e) {
            handleFailure();
            // Only log parse errors (not connection failures) at warn level
            log.debug("Failed to parse AI response: {}", e.getMessage());
            return Optional.empty();
        }
    }
    
    /**
     * Handle successful response - reset backoff.
     */
    private void handleSuccess() {
        if (!serverAvailable) {
            log.info("AI server connection restored after {} failures", consecutiveFailures.get());
        }
        serverAvailable = true;
        consecutiveFailures.set(0);
        nextRetryTime = 0;
    }
    
    /**
     * Handle failure - apply exponential backoff.
     */
    private void handleFailure() {
        long failures = consecutiveFailures.incrementAndGet();
        serverAvailable = false;
        
        // Calculate backoff with exponential increase
        long backoffMs = Math.min(MIN_BACKOFF_MS * (1L << Math.min(failures - 1, 10)), MAX_BACKOFF_MS);
        nextRetryTime = System.currentTimeMillis() + backoffMs;
        
        // Rate-limit log messages
        long now = System.currentTimeMillis();
        if (now - lastFailureLogTime.get() > FAILURE_LOG_INTERVAL_MS) {
            lastFailureLogTime.set(now);
            log.warn("AI server unavailable (failures: {}, backoff: {}ms, next retry: {}s)", 
                failures, backoffMs, backoffMs / 1000);
        }
    }
    
    /**
     * Async version - processes frame in background.
     */
    public CompletableFuture<Optional<AIResponse>> processFrameAsync(VirtualCamera.CapturedFrame frame) {
        return CompletableFuture.supplyAsync(() -> processFrame(frame), asyncExecutor);
    }
    
    /**
     * Gets average round-trip latency in milliseconds.
     */
    public double getAverageLatencyMs() {
        long count = requestCount.get();
        return count > 0 ? (double) totalLatencyMs.get() / count : 0;
    }
    
    /**
     * Gets the last inference time reported by the server.
     */
    public double getLastInferenceMs() {
        return lastInferenceMs;
    }
    
    /**
     * Gets total request count.
     */
    public long getRequestCount() {
        return requestCount.get();
    }
    
    /**
     * Checks if the server is currently available.
     */
    public boolean isServerAvailable() {
        return serverAvailable;
    }
    
    /**
     * Gets consecutive failure count.
     */
    public long getConsecutiveFailures() {
        return consecutiveFailures.get();
    }
    
    /**
     * Gets time until next retry attempt (0 if ready).
     */
    public long getTimeUntilRetryMs() {
        return Math.max(0, nextRetryTime - System.currentTimeMillis());
    }
    
    /**
     * Gets the server endpoint this client is connected to.
     */
    public String getServerEndpoint() {
        return serverEndpoint;
    }
    
    @Override
    public void close() {
        requester.close();
        asyncExecutor.shutdown();
        log.info("AIClient closed. Total requests: {}, Avg latency: {:.1f}ms", 
            requestCount.get(), getAverageLatencyMs());
    }
    
    // ============ Request/Response Records ============
    
    /**
     * Request sent to AI server.
     */
    public record AIRequest(
        String cameraId,
        int frameNumber,
        long timestampMs,
        int width,
        int height,
        String encoding,      // "jpeg", "png", "raw"
        String imageBase64    // Base64-encoded image data
    ) {}
    
    /**
     * Response from AI server.
     */
    public record AIResponse(
        String cameraId,
        int frameNumber,
        long timestampMs,
        List<Detection> detections,
        double inferenceTimeMs,
        String modelName
    ) {}
    
    /**
     * A single detection result.
     */
    public record Detection(
        String label,
        double confidence,
        double x,           // Bounding box (normalized 0-1)
        double y,
        double width,
        double height,
        int classId
    ) {
        /**
         * Converts normalized coordinates to pixel coordinates.
         */
        public int[] toPixelCoords(int imageWidth, int imageHeight) {
            return new int[] {
                (int)(x * imageWidth),
                (int)(y * imageHeight),
                (int)(width * imageWidth),
                (int)(height * imageHeight)
            };
        }
    }
}

