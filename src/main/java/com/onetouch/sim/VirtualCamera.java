package com.onetouch.sim;

import com.jme3.app.Application;
import com.jme3.app.SimpleApplication;
import com.jme3.post.SceneProcessor;
import com.jme3.profile.AppProfiler;
import com.jme3.renderer.Camera;
import com.jme3.renderer.RenderManager;
import com.jme3.renderer.ViewPort;
import com.jme3.renderer.queue.RenderQueue;
import com.jme3.texture.FrameBuffer;
import com.jme3.texture.Image;
import com.jme3.util.BufferUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Virtual camera that captures frames from jMonkeyEngine to byte arrays.
 * Uses offscreen rendering to capture at specified resolution without affecting display.
 */
public class VirtualCamera implements SceneProcessor {
    
    private static final Logger log = LoggerFactory.getLogger(VirtualCamera.class);
    
    private final String cameraId;
    private final int width;
    private final int height;
    private final int targetFps;
    
    private SimpleApplication app;
    private RenderManager renderManager;
    private ViewPort viewPort;
    private FrameBuffer frameBuffer;
    private ByteBuffer cpuBuffer;
    
    private final AtomicBoolean initialized = new AtomicBoolean(false);
    private final AtomicBoolean captureRequested = new AtomicBoolean(false);
    private final AtomicInteger frameNumber = new AtomicInteger(0);
    private final AtomicLong lastCaptureTime = new AtomicLong(0);
    
    // Frame queue for async processing
    private final BlockingQueue<CapturedFrame> frameQueue;
    
    private long minFrameIntervalNanos;
    
    /**
     * Creates a virtual camera.
     * 
     * @param cameraId Unique identifier for this camera
     * @param width Capture resolution width
     * @param height Capture resolution height
     * @param targetFps Target capture framerate (e.g., 15 for AI processing)
     */
    public VirtualCamera(String cameraId, int width, int height, int targetFps) {
        this.cameraId = cameraId;
        this.width = width;
        this.height = height;
        this.targetFps = targetFps;
        this.minFrameIntervalNanos = 1_000_000_000L / targetFps;
        this.frameQueue = new ArrayBlockingQueue<>(3); // Small buffer, drop old frames
    }
    
    /**
     * Attaches this camera to the application, copying view from main camera.
     */
    public void attachToApp(SimpleApplication app) {
        this.app = app;
        
        // Create offscreen viewport
        Camera cam = app.getCamera().clone();
        cam.resize(width, height, true);
        
        // Create framebuffer for offscreen rendering
        frameBuffer = new FrameBuffer(width, height, 1);
        frameBuffer.setDepthBuffer(Image.Format.Depth);
        frameBuffer.setColorBuffer(Image.Format.RGBA8);
        
        // Create viewport that renders to our framebuffer
        viewPort = app.getRenderManager().createPreView("VirtualCam-" + cameraId, cam);
        viewPort.setClearFlags(true, true, true);
        viewPort.setOutputFrameBuffer(frameBuffer);
        viewPort.attachScene(app.getRootNode());
        viewPort.addProcessor(this);
        
        // Allocate CPU buffer for readback
        cpuBuffer = BufferUtils.createByteBuffer(width * height * 4);
        
        log.info("VirtualCamera [{}] attached: {}x{} @ {} fps", cameraId, width, height, targetFps);
    }
    
    /**
     * Updates the camera position/orientation to match a target.
     */
    public void setTransform(com.jme3.math.Vector3f position, com.jme3.math.Quaternion rotation) {
        if (viewPort != null) {
            Camera cam = viewPort.getCamera();
            cam.setLocation(position);
            cam.setRotation(rotation);
        }
    }
    
    /**
     * Sets camera to look at a target from current position.
     */
    public void lookAt(com.jme3.math.Vector3f target, com.jme3.math.Vector3f up) {
        if (viewPort != null) {
            viewPort.getCamera().lookAt(target, up);
        }
    }
    
    /**
     * Requests a frame capture on next render.
     */
    public void requestCapture() {
        captureRequested.set(true);
    }
    
    /**
     * Enables continuous capture at target FPS.
     */
    public void startContinuousCapture() {
        captureRequested.set(true);
    }
    
    /**
     * Gets the latest captured frame (non-blocking).
     * @return CapturedFrame or null if none available
     */
    public CapturedFrame pollFrame() {
        return frameQueue.poll();
    }
    
    /**
     * Gets the latest captured frame (blocking with timeout).
     */
    public CapturedFrame pollFrame(long timeoutMs) throws InterruptedException {
        return frameQueue.poll(timeoutMs, TimeUnit.MILLISECONDS);
    }
    
    /**
     * Gets current capture resolution.
     */
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public String getCameraId() { return cameraId; }
    public Camera getCamera() { return viewPort != null ? viewPort.getCamera() : null; }
    
    // ============ SceneProcessor Implementation ============
    
    @Override
    public void initialize(RenderManager rm, ViewPort vp) {
        this.renderManager = rm;
        initialized.set(true);
        log.debug("VirtualCamera [{}] initialized", cameraId);
    }
    
    @Override
    public void reshape(ViewPort vp, int w, int h) {
        // Our offscreen buffer has fixed size, ignore reshape
    }
    
    @Override
    public boolean isInitialized() {
        return initialized.get();
    }
    
    @Override
    public void preFrame(float tpf) {
        // Nothing to do
    }
    
    @Override
    public void postQueue(RenderQueue rq) {
        // Nothing to do
    }
    
    @Override
    public void postFrame(FrameBuffer out) {
        if (!captureRequested.get()) return;
        
        // Rate limiting
        long now = System.nanoTime();
        if (now - lastCaptureTime.get() < minFrameIntervalNanos) {
            return;
        }
        lastCaptureTime.set(now);
        
        // Read pixels from GPU
        renderManager.getRenderer().readFrameBuffer(frameBuffer, cpuBuffer);
        cpuBuffer.rewind();
        
        // Convert to RGB byte array (skip alpha, flip vertically)
        byte[] rgb = new byte[width * height * 3];
        int frameNum = frameNumber.incrementAndGet();
        
        for (int y = 0; y < height; y++) {
            int srcRow = (height - 1 - y) * width * 4;  // Flip Y
            int dstRow = y * width * 3;
            for (int x = 0; x < width; x++) {
                int srcIdx = srcRow + x * 4;
                int dstIdx = dstRow + x * 3;
                rgb[dstIdx] = cpuBuffer.get(srcIdx);         // R
                rgb[dstIdx + 1] = cpuBuffer.get(srcIdx + 1); // G
                rgb[dstIdx + 2] = cpuBuffer.get(srcIdx + 2); // B
            }
        }
        
        CapturedFrame frame = new CapturedFrame(
            cameraId,
            frameNum,
            System.currentTimeMillis(),
            width, height,
            rgb
        );
        
        // Non-blocking add - drop oldest if queue full
        if (!frameQueue.offer(frame)) {
            frameQueue.poll();
            frameQueue.offer(frame);
        }
    }
    
    @Override
    public void cleanup() {
        if (frameBuffer != null) {
            frameBuffer.dispose();
        }
        initialized.set(false);
        log.info("VirtualCamera [{}] cleaned up", cameraId);
    }
    
    @Override
    public void setProfiler(AppProfiler profiler) {
        // Not used
    }
    
    /**
     * Removes this camera from the application.
     */
    public void detach() {
        if (app != null && viewPort != null) {
            app.getRenderManager().removePreView(viewPort);
        }
        cleanup();
    }
    
    // ============ Captured Frame Record ============
    
    /**
     * A captured frame with metadata.
     */
    public record CapturedFrame(
        String cameraId,
        int frameNumber,
        long timestampMs,
        int width,
        int height,
        byte[] rgbData
    ) {
        /**
         * Converts RGB data to JPEG bytes.
         */
        public byte[] toJpeg(float quality) {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                int[] pixels = new int[width * height];
                for (int i = 0; i < pixels.length; i++) {
                    int r = rgbData[i * 3] & 0xFF;
                    int g = rgbData[i * 3 + 1] & 0xFF;
                    int b = rgbData[i * 3 + 2] & 0xFF;
                    pixels[i] = (r << 16) | (g << 8) | b;
                }
                image.setRGB(0, 0, width, height, pixels, 0, width);
                
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(image, "jpg", baos);
                return baos.toByteArray();
            } catch (Exception e) {
                throw new RuntimeException("Failed to encode JPEG", e);
            }
        }
        
        /**
         * Converts RGB data to PNG bytes.
         */
        public byte[] toPng() {
            try {
                BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                int[] pixels = new int[width * height];
                for (int i = 0; i < pixels.length; i++) {
                    int r = rgbData[i * 3] & 0xFF;
                    int g = rgbData[i * 3 + 1] & 0xFF;
                    int b = rgbData[i * 3 + 2] & 0xFF;
                    pixels[i] = (r << 16) | (g << 8) | b;
                }
                image.setRGB(0, 0, width, height, pixels, 0, width);
                
                ByteArrayOutputStream baos = new ByteArrayOutputStream();
                ImageIO.write(image, "png", baos);
                return baos.toByteArray();
            } catch (Exception e) {
                throw new RuntimeException("Failed to encode PNG", e);
            }
        }
    }
}

