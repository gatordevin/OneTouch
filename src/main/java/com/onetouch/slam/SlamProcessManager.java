package com.onetouch.slam;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Manages the Python SLAM process lifecycle.
 * 
 * <p>This class starts, monitors, and stops the Python SLAM publisher process.
 * It handles automatic restarts on failure and proper cleanup on shutdown.
 * 
 * <p>Usage:
 * <pre>{@code
 * var slam = SlamProcessManager.builder()
 *     .robotId("farmbot-1")
 *     .port(5591)
 *     .venvPath("/home/farmspace/slam/PyCuVSLAM/.venv")
 *     .build();
 * 
 * slam.start();
 * // ... 
 * slam.stop();
 * }</pre>
 */
public class SlamProcessManager implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(SlamProcessManager.class);
    
    private final String robotId;
    private final int port;
    private final String venvPath;
    private final String scriptPath;
    private final boolean mockMode;
    private final int maxRestarts;
    
    private Process process;
    private Thread monitorThread;
    private Thread outputThread;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private int restartCount = 0;
    
    private SlamProcessManager(Builder builder) {
        this.robotId = builder.robotId;
        this.port = builder.port;
        this.venvPath = builder.venvPath;
        this.scriptPath = builder.scriptPath;
        this.mockMode = builder.mockMode;
        this.maxRestarts = builder.maxRestarts;
    }
    
    public static Builder builder() {
        return new Builder();
    }
    
    /**
     * Start the SLAM process.
     */
    public void start() throws IOException {
        if (running.get()) {
            log.warn("SLAM process already running");
            return;
        }
        
        log.info("Starting SLAM process manager...");
        log.info("  Robot ID: {}", robotId);
        log.info("  Port: {}", port);
        log.info("  Venv: {}", venvPath);
        log.info("  Script: {}", scriptPath);
        log.info("  Mode: {}", mockMode ? "MOCK" : "LIVE");
        
        running.set(true);
        startProcess();
        
        // Monitor thread for auto-restart
        monitorThread = new Thread(this::monitorLoop, "slam-monitor");
        monitorThread.setDaemon(true);
        monitorThread.start();
        
        log.info("✓ SLAM process manager started");
    }
    
    private void startProcess() throws IOException {
        // Build command
        List<String> command = new ArrayList<>();
        
        // Use venv Python if specified
        String pythonPath;
        if (venvPath != null && !venvPath.isEmpty()) {
            pythonPath = venvPath + "/bin/python3";
            if (!Files.exists(Path.of(pythonPath))) {
                throw new IOException("Python not found at: " + pythonPath);
            }
        } else {
            pythonPath = "python3";
        }
        
        command.add(pythonPath);
        command.add(scriptPath);
        command.add("--robot-id");
        command.add(robotId);
        command.add("--port");
        command.add(String.valueOf(port));
        
        if (mockMode) {
            command.add("--mock");
        }
        
        log.info("Starting: {}", String.join(" ", command));
        
        ProcessBuilder pb = new ProcessBuilder(command);
        pb.redirectErrorStream(true);
        
        // Set working directory to script directory
        File scriptFile = new File(scriptPath);
        if (scriptFile.getParentFile() != null) {
            pb.directory(scriptFile.getParentFile());
        }
        
        // Environment setup for CUDA
        pb.environment().put("CUDA_VISIBLE_DEVICES", "0");
        
        process = pb.start();
        
        // Output forwarding thread
        outputThread = new Thread(() -> {
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(process.getInputStream()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    log.info("[SLAM] {}", line);
                }
            } catch (IOException e) {
                if (running.get()) {
                    log.warn("SLAM output stream error: {}", e.getMessage());
                }
            }
        }, "slam-output");
        outputThread.setDaemon(true);
        outputThread.start();
    }
    
    private void monitorLoop() {
        while (running.get()) {
            try {
                if (process != null) {
                    boolean exited = process.waitFor(5, TimeUnit.SECONDS);
                    
                    if (exited && running.get()) {
                        int exitCode = process.exitValue();
                        log.warn("SLAM process exited with code {}", exitCode);
                        
                        if (restartCount < maxRestarts) {
                            restartCount++;
                            log.info("Restarting SLAM process (attempt {}/{})", restartCount, maxRestarts);
                            Thread.sleep(2000);  // Wait before restart
                            startProcess();
                        } else {
                            log.error("SLAM process exceeded max restarts ({})", maxRestarts);
                            running.set(false);
                        }
                    }
                } else {
                    Thread.sleep(1000);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException e) {
                log.error("Failed to restart SLAM process: {}", e.getMessage());
            }
        }
    }
    
    /**
     * Stop the SLAM process.
     */
    public void stop() {
        if (!running.getAndSet(false)) {
            return;
        }
        
        log.info("Stopping SLAM process...");
        
        if (process != null && process.isAlive()) {
            // Try graceful shutdown first
            process.destroy();
            
            try {
                if (!process.waitFor(5, TimeUnit.SECONDS)) {
                    log.warn("SLAM process did not stop gracefully, forcing...");
                    process.destroyForcibly();
                    process.waitFor(2, TimeUnit.SECONDS);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                process.destroyForcibly();
            }
        }
        
        if (monitorThread != null) {
            monitorThread.interrupt();
        }
        
        log.info("SLAM process stopped");
    }
    
    /**
     * Check if the SLAM process is running.
     */
    public boolean isRunning() {
        return running.get() && process != null && process.isAlive();
    }
    
    /**
     * Get the restart count.
     */
    public int getRestartCount() {
        return restartCount;
    }
    
    @Override
    public void close() {
        stop();
    }
    
    // ========================================================================
    // Builder
    // ========================================================================
    
    public static class Builder {
        private String robotId = "robot";
        private int port = 5591;
        private String venvPath = "";
        private String scriptPath = "/opt/onetouch/python/slam_publisher.py";
        private boolean mockMode = false;
        private int maxRestarts = 5;
        
        public Builder robotId(String robotId) {
            this.robotId = robotId;
            return this;
        }
        
        public Builder port(int port) {
            this.port = port;
            return this;
        }
        
        /**
         * Path to Python virtual environment (e.g., /home/user/slam/.venv)
         */
        public Builder venvPath(String venvPath) {
            this.venvPath = venvPath;
            return this;
        }
        
        /**
         * Path to slam_publisher.py script
         */
        public Builder scriptPath(String scriptPath) {
            this.scriptPath = scriptPath;
            return this;
        }
        
        /**
         * Run in mock mode (no hardware required)
         */
        public Builder mockMode(boolean mock) {
            this.mockMode = mock;
            return this;
        }
        
        /**
         * Maximum restart attempts on failure
         */
        public Builder maxRestarts(int max) {
            this.maxRestarts = max;
            return this;
        }
        
        public SlamProcessManager build() {
            return new SlamProcessManager(this);
        }
    }
}


