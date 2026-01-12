package com.onetouch.pico;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.pico.OneTouchCodec.*;

/**
 * High-performance motor controller client using OneTouch binary protocol.
 * 
 * <h2>Architecture (Dual-Port)</h2>
 * <pre>
 * ┌─────────────────────────────────────────────────────────────┐
 * │                    MotorController                          │
 * │  ┌─────────────────┐      ┌─────────────────┐              │
 * │  │ Telemetry Port  │      │  Command Port   │              │
 * │  │  (TCP:5580)     │      │  (TCP:5581)     │              │
 * │  │   SUB/Receive   │      │   REQ/REP       │              │
 * │  └─────────────────┘      └─────────────────┘              │
 * │          │                         │                        │
 * │          ▼                         ▼                        │
 * │  ┌─────────────────┐      ┌─────────────────┐              │
 * │  │ MotorTelemetry  │      │ CommandResponse │              │
 * │  │    Heartbeat    │      │                 │              │
 * │  │   SafetyEvent   │      │                 │              │
 * │  └─────────────────┘      └─────────────────┘              │
 * └─────────────────────────────────────────────────────────────┘
 * </pre>
 * 
 * <h2>Safety Features</h2>
 * <ul>
 *   <li>Binary heartbeat commands for minimal latency</li>
 *   <li>Idempotent commands with unique IDs</li>
 *   <li>ODrive watchdog integration</li>
 *   <li>Auto-reconnection with safety re-enable</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var motor = MotorController.connect("pico-motor-1")
 *     .enableSafety()
 *     .go();
 * 
 * motor.setVelocity(1.0f);
 * motor.coast();
 * motor.close();
 * }</pre>
 */
public class MotorController implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(MotorController.class);
    
    // Default ports (OneTouch spec)
    public static final int DEFAULT_TELEMETRY_PORT = 5582;  // UDP telemetry
    public static final int DEFAULT_COMMAND_PORT = 5581;     // TCP commands
    
    // Connection
    private final String nodeId;
    private volatile String address;
    private volatile int telemetryPort;
    private volatile int commandPort;
    
    // Sockets (dual-port architecture)
    private DatagramSocket telemetrySocket;  // UDP for telemetry (never blocks)
    private Socket commandSocket;             // TCP for commands
    private InputStream commandIn;
    private OutputStream commandOut;
    
    // Frame readers - reset before each connection attempt
    private OneTouchCodec.FrameReader telemetryReader = new OneTouchCodec.FrameReader();
    private OneTouchCodec.FrameReader commandReader = new OneTouchCodec.FrameReader();
    
    // State
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean telemetryConnected = new AtomicBoolean(false);
    private final AtomicBoolean commandConnected = new AtomicBoolean(false);
    private final AtomicBoolean reconnecting = new AtomicBoolean(false);  // Prevent multiple reconnects
    private final AtomicBoolean safetyEnabled = new AtomicBoolean(false);
    private final AtomicBoolean motorAllowed = new AtomicBoolean(false);
    private final AtomicReference<MotorTelemetry> latestTelemetry = new AtomicReference<>();
    private final AtomicReference<Heartbeat> latestHeartbeat = new AtomicReference<>();
    private final AtomicLong lastHeartbeatSent = new AtomicLong(0);
    private final AtomicLong lastResponseReceived = new AtomicLong(0);
    
    // Threading
    private final ScheduledExecutorService scheduler;
    private final ExecutorService executor;
    private ScheduledFuture<?> heartbeatTask;
    private Future<?> telemetryReceiverTask;
    
    // Configuration
    private int heartbeatIntervalMs = 100;  // 10 Hz heartbeat
    private int connectionTimeoutMs = 5000;
    private int responseTimeoutMs = 1000;
    private int reconnectDelayMs = 1000;
    private boolean autoReconnect = true;
    
    // Callbacks
    private Consumer<MotorTelemetry> onTelemetry;
    private Consumer<Heartbeat> onHeartbeat;
    private Consumer<SafetyEvent> onSafetyEvent;
    private Consumer<String> onSafetyTriggered;
    private Runnable onConnected;
    private Runnable onDisconnected;
    
    // Discovery
    private final PicoDiscovery discovery;
    
    private MotorController(String nodeId) {
        this.nodeId = nodeId;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "motor-heartbeat-" + nodeId);
            t.setDaemon(true);
            t.setPriority(Thread.MAX_PRIORITY - 1);
            return t;
        });
        this.executor = Executors.newVirtualThreadPerTaskExecutor();
        this.discovery = new PicoDiscovery();
    }
    
    // ==================== BUILDER API ====================
    
    /**
     * Connect to a motor controller by node ID (auto-discovered).
     */
    public static Builder connect(String nodeId) {
        return new Builder(nodeId);
    }
    
    /**
     * Connect to a motor controller by IP address.
     */
    public static Builder connectDirect(String address, int port) {
        return new Builder(null).address(address).telemetryPort(port).commandPort(port + 1);
    }
    
    // ==================== MOTOR CONTROL API ====================
    
    /**
     * Set motor velocity in turns/second.
     */
    public void setVelocity(float velocity) throws MotorException {
        checkCommandConnected();
        if (safetyEnabled.get() && !motorAllowed.get()) {
            throw new MotorException("Motor not allowed - safety triggered");
        }
        
        var cmd = MotorCommand.create(CommandType.SET_VELOCITY, velocity);
        var response = sendCommand(cmd);
        
        if (!response.success()) {
            throw new MotorException("Velocity command failed: " + response.errorCode());
        }
    }
    
    /**
     * Set motor position in turns.
     */
    public void setPosition(float position) throws MotorException {
        checkCommandConnected();
        if (safetyEnabled.get() && !motorAllowed.get()) {
            throw new MotorException("Motor not allowed - safety triggered");
        }
        
        var cmd = MotorCommand.create(CommandType.SET_POSITION, position);
        var response = sendCommand(cmd);
        
        if (!response.success()) {
            throw new MotorException("Position command failed: " + response.errorCode());
        }
    }
    
    /**
     * Coast - disengage motor, allow free spinning.
     */
    public void coast() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.STOP, 0);
        sendCommand(cmd);
    }
    
    /**
     * Hold - actively hold current position.
     */
    public void hold() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.HOLD, 0);
        sendCommand(cmd);
    }
    
    /**
     * Idle - same as coast.
     */
    public void idle() throws MotorException {
        coast();
    }
    
    /**
     * Stop motor (coast mode).
     */
    public void stop() {
        try {
            coast();
        } catch (MotorException e) {
            log.warn("Failed to stop motor: {}", e.getMessage());
        }
    }
    
    /**
     * Clear ODrive errors.
     */
    public void clearErrors() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.CLEAR_ERROR, 0);
        sendCommand(cmd);
    }
    
    /**
     * Run motor calibration (motor will move!).
     */
    public void calibrate() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.CALIBRATE, 0);
        sendCommand(cmd);
    }
    
    /**
     * Get current motor state.
     */
    public MotorTelemetry getState() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.GET_STATE, 0);
        sendCommand(cmd);
        return latestTelemetry.get();
    }
    
    /**
     * Ping the motor controller.
     * @return Response time in milliseconds
     */
    public float ping() throws MotorException {
        checkCommandConnected();
        long start = System.nanoTime();
        var cmd = MotorCommand.create(CommandType.PING, 0);
        sendCommand(cmd);
        return (System.nanoTime() - start) / 1_000_000f;
    }
    
    // ==================== SAFETY API ====================
    
    /**
     * Enable safety system on the Pico.
     */
    public void enableSafetySystem() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.ENABLE_SAFETY, 0);
        var response = sendCommand(cmd);
        safetyEnabled.set(true);
        log.info("⚡ Safety enabled (timeout: {}ms)", (int) response.resultValue());
    }
    
    /**
     * Disable safety system (for testing only!).
     */
    public void disableSafetySystem() throws MotorException {
        checkCommandConnected();
        var cmd = MotorCommand.create(CommandType.DISABLE_SAFETY, 0);
        sendCommand(cmd);
        safetyEnabled.set(false);
        log.warn("⚠️ Safety DISABLED - USE CAUTION");
    }
    
    // ==================== STATUS ====================
    
    public boolean isConnected() {
        return telemetryConnected.get() && commandConnected.get();
    }
    
    public boolean isTelemetryConnected() {
        return telemetryConnected.get();
    }
    
    public boolean isCommandConnected() {
        return commandConnected.get();
    }
    
    public boolean isSafetyEnabled() {
        return safetyEnabled.get();
    }
    
    public boolean isMotorAllowed() {
        return motorAllowed.get();
    }
    
    public MotorTelemetry getTelemetry() {
        return latestTelemetry.get();
    }
    
    public Heartbeat getHeartbeat() {
        return latestHeartbeat.get();
    }
    
    public String getNodeId() {
        return nodeId;
    }
    
    // ==================== CALLBACKS ====================
    
    public MotorController onTelemetry(Consumer<MotorTelemetry> callback) {
        this.onTelemetry = callback;
        return this;
    }
    
    public MotorController onHeartbeat(Consumer<Heartbeat> callback) {
        this.onHeartbeat = callback;
        return this;
    }
    
    public MotorController onSafetyEvent(Consumer<SafetyEvent> callback) {
        this.onSafetyEvent = callback;
        return this;
    }
    
    public MotorController onSafetyTriggered(Consumer<String> callback) {
        this.onSafetyTriggered = callback;
        return this;
    }
    
    public MotorController onConnected(Runnable callback) {
        this.onConnected = callback;
        return this;
    }
    
    public MotorController onDisconnected(Runnable callback) {
        this.onDisconnected = callback;
        return this;
    }
    
    // ==================== LIFECYCLE ====================
    
    private MotorController start() {
        if (!running.compareAndSet(false, true)) {
            return this;
        }
        
        log.info("🔌 Starting motor controller for {}", nodeId);
        
        if (address == null) {
            startDiscovery();
        } else {
            executor.submit(this::connectToMotor);
        }
        
        return this;
    }
    
    private void startDiscovery() {
        discovery.onDiscovered(node -> {
            if (node.nodeId.equals(nodeId)) {
                log.info("📡 Discovered {}: {}:{}/{}", nodeId, node.address, 
                    node.port, node.port + 1);
                this.address = node.address;
                this.telemetryPort = node.port;
                this.commandPort = node.port + 1;
                executor.submit(this::connectToMotor);
            }
        });
        
        discovery.onLost(node -> {
            if (node.nodeId.equals(nodeId) && isConnected()) {
                handleDisconnect("Discovery lost node");
            }
        });
        
        try {
            discovery.start();
        } catch (IOException e) {
            log.error("Failed to start discovery", e);
        }
    }
    
    private void connectToMotor() {
        // Prevent multiple concurrent connection attempts
        if (!reconnecting.compareAndSet(false, true)) {
            log.debug("Connection attempt already in progress for {}", nodeId);
            return;
        }
        
        try {
        while (running.get() && !isConnected()) {
            try {
                    log.info("🔌 Connecting to {} at {}:{}/{}...", nodeId, address, telemetryPort, commandPort);
                
                    // CRITICAL: Reset frame readers before new connection to clear any stale partial frames
                    telemetryReader = new OneTouchCodec.FrameReader();
                    commandReader = new OneTouchCodec.FrameReader();
                    log.debug("Frame readers reset for fresh connection");
                    
                    // Close any stale sockets first
                    closeQuietly(telemetrySocket);
                    closeQuietly(commandSocket);
                    
                    // Bind UDP telemetry socket (Arduino sends to us after command connection)
                    telemetrySocket = new DatagramSocket(telemetryPort);
                telemetrySocket.setSoTimeout(100);  // Non-blocking reads
                telemetryConnected.set(true);
                    log.debug("UDP telemetry socket bound to port {}", telemetryPort);
                
                // Connect command socket (REQ/REP)
                commandSocket = new Socket();
                commandSocket.connect(new InetSocketAddress(address, commandPort), connectionTimeoutMs);
                commandSocket.setSoTimeout(responseTimeoutMs);
                commandSocket.setTcpNoDelay(true);
                    commandSocket.setKeepAlive(true);  // Enable TCP keepalive
                commandIn = commandSocket.getInputStream();
                commandOut = commandSocket.getOutputStream();
                commandConnected.set(true);
                    log.debug("Command socket connected");
                
                lastResponseReceived.set(System.currentTimeMillis());
                
                log.info("✅ Connected to {} (telemetry:{}, command:{})", 
                    nodeId, telemetryPort, commandPort);
                
                // Start heartbeat
                startHeartbeat();
                
                // Start telemetry receiver
                telemetryReceiverTask = executor.submit(this::telemetryReceiveLoop);
                
                // Enable safety if requested
                if (safetyEnabled.get()) {
                    try {
                        Thread.sleep(100);  // Small delay to let Pico stabilize
                        enableSafetySystem();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        log.debug("Interrupted during safety enable");
                    } catch (MotorException e) {
                        log.error("Failed to enable safety on reconnect: {}", e.getMessage());
                    }
                }
                
                // Callback
                if (onConnected != null) {
                    try { onConnected.run(); } catch (Exception ignored) {}
                }
                
            } catch (IOException e) {
                telemetryConnected.set(false);
                commandConnected.set(false);
                    closeQuietly(telemetrySocket);
                    closeQuietly(commandSocket);
                    log.warn("Connection failed to {}: {} - retrying in {}ms", nodeId, e.getMessage(), reconnectDelayMs);
                try {
                    Thread.sleep(reconnectDelayMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            }
        } finally {
            reconnecting.set(false);
        }
    }
    
    private void startHeartbeat() {
        // Cancel any existing heartbeat task first
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
        }
        
        log.debug("Starting heartbeat task at {}ms interval", heartbeatIntervalMs);
        heartbeatTask = scheduler.scheduleAtFixedRate(() -> {
            if (!commandConnected.get()) {
                log.debug("Heartbeat skipped - not connected");
                return;
            }
            
            try {
                // Send heartbeat command (binary)
                var cmd = MotorCommand.create(CommandType.HEARTBEAT, 0);
                sendCommandInternal(cmd);
                lastHeartbeatSent.set(System.currentTimeMillis());
            } catch (Exception e) {
                log.warn("Heartbeat failed to {}: {}", nodeId, e.getMessage());
                // Heartbeat failures often indicate connection problems
                if (e.getMessage() != null && 
                    (e.getMessage().contains("timeout") || e.getMessage().contains("Connection"))) {
                    handleDisconnect("Heartbeat: " + e.getMessage());
                }
            }
        }, 0, heartbeatIntervalMs, TimeUnit.MILLISECONDS);
    }
    
    private void telemetryReceiveLoop() {
        log.debug("UDP telemetry receive loop started for {}", nodeId);
        long lastDataReceived = System.currentTimeMillis();
        long noDataWarningThreshold = 5000;  // Warn if no data for 5 seconds
        byte[] buffer = new byte[512];  // UDP packet buffer
        
        while (running.get() && telemetryConnected.get()) {
            try {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                telemetrySocket.receive(packet);  // Blocks until packet or timeout
                lastDataReceived = System.currentTimeMillis();
                
                // Feed packet data to frame reader
                for (int i = 0; i < packet.getLength(); i++) {
                    if (telemetryReader.feed(buffer[i])) {
                            processTelemetryFrame();
                            telemetryReader.reset();
                        }
                    }
                
            } catch (SocketTimeoutException e) {
                // Normal timeout - check for stale connection
                long noDataTime = System.currentTimeMillis() - lastDataReceived;
                if (noDataTime > noDataWarningThreshold) {
                    log.warn("No UDP telemetry from {} for {}ms", nodeId, noDataTime);
                    lastDataReceived = System.currentTimeMillis();  // Reset to avoid spam
                }
            } catch (IOException e) {
                if (running.get() && telemetryConnected.get()) {
                    log.debug("Telemetry UDP exception: {}", e.getMessage());
                    // UDP is connectionless - don't disconnect, just log
                }
            }
        }
        log.debug("UDP telemetry receive loop ended for {}", nodeId);
    }
    
    private void processTelemetryFrame() {
        var decoded = telemetryReader.decode();
        if (decoded == null) return;
        
        lastResponseReceived.set(System.currentTimeMillis());
        
        switch (decoded.type()) {
            case TELEMETRY -> {
                if (decoded.message() instanceof MotorTelemetry telem) {
                    latestTelemetry.set(telem);
                    if (onTelemetry != null) {
                        try { onTelemetry.accept(telem); } catch (Exception ignored) {}
                    }
                }
            }
            case HEARTBEAT -> {
                if (decoded.message() instanceof Heartbeat hb) {
                    latestHeartbeat.set(hb);
                    motorAllowed.set(hb.motorAllowed());
                    safetyEnabled.set(hb.safetyEnabled());
                    if (onHeartbeat != null) {
                        try { onHeartbeat.accept(hb); } catch (Exception ignored) {}
                    }
                }
            }
            case EVENT -> {
                if (decoded.message() instanceof SafetyEvent event) {
                    log.warn("⚠️ Safety event: {} (motor stopped: {})", 
                        event.eventTypeName(), event.motorStopped());
                    motorAllowed.set(false);
                    if (onSafetyEvent != null) {
                        try { onSafetyEvent.accept(event); } catch (Exception ignored) {}
                    }
                    if (onSafetyTriggered != null) {
                        try { onSafetyTriggered.accept(event.eventTypeName()); } catch (Exception ignored) {}
                    }
                }
            }
            default -> {
                // Ignore other message types
            }
        }
    }
    
    private CommandResponse sendCommand(MotorCommand cmd) throws MotorException {
        checkCommandConnected();
        return sendCommandInternal(cmd);
    }
    
    private synchronized CommandResponse sendCommandInternal(MotorCommand cmd) throws MotorException {
        try {
            // Encode and send
            byte[] frame = OneTouchCodec.encodeCommand(cmd);
            commandOut.write(frame);
            commandOut.flush();
            
            // Wait for response
            commandReader.reset();
            long deadline = System.currentTimeMillis() + responseTimeoutMs;
            
            while (System.currentTimeMillis() < deadline) {
                if (commandIn.available() > 0) {
                    int b = commandIn.read();
                    if (b < 0) break;
                    
                    if (commandReader.feed((byte) b)) {
                        var decoded = commandReader.decode();
                        if (decoded != null && decoded.message() instanceof CommandResponse resp) {
                            lastResponseReceived.set(System.currentTimeMillis());
                            return resp;
                        }
                        commandReader.reset();
                    }
                } else {
                    Thread.sleep(1);
                }
            }
            
            throw new MotorException("Command timeout");
            
        } catch (IOException e) {
            handleDisconnect(e.getMessage());
            throw new MotorException("Command failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new MotorException("Interrupted");
        }
    }
    
    private void handleDisconnect(String reason) {
        boolean wasTelemetryConnected = telemetryConnected.compareAndSet(true, false);
        boolean wasCommandConnected = commandConnected.compareAndSet(true, false);
        
        // Only proceed if we actually disconnected something
        if (!wasTelemetryConnected && !wasCommandConnected) {
            log.debug("handleDisconnect called but already disconnected: {}", reason);
            return;
        }
        
        log.warn("📴 Disconnected from {}: {}", nodeId, reason);
        motorAllowed.set(false);
        
        // Stop heartbeat
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
            heartbeatTask = null;
        }
        
        // Stop telemetry receiver  
        if (telemetryReceiverTask != null) {
            telemetryReceiverTask.cancel(true);
            telemetryReceiverTask = null;
        }
        
        // Close sockets
        closeQuietly(telemetrySocket);
        closeQuietly(commandSocket);
        telemetrySocket = null;
        commandSocket = null;
        
        // Callback
        if (onDisconnected != null) {
            try { onDisconnected.run(); } catch (Exception ignored) {}
        }
        
        // Auto-reconnect (only one attempt at a time due to reconnecting flag)
        if (autoReconnect && running.get() && !reconnecting.get()) {
            log.info("🔄 Scheduling reconnect to {} in {}ms", nodeId, reconnectDelayMs);
            executor.submit(() -> {
                try {
                    Thread.sleep(reconnectDelayMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
                if (running.get() && !isConnected()) {
                    connectToMotor();
                }
            });
        }
    }
    
    private void checkCommandConnected() throws MotorException {
        if (!commandConnected.get()) {
            throw new MotorException("Not connected to motor " + nodeId);
        }
    }
    
    private static void closeQuietly(Socket socket) {
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {}
    }
    
    private static void closeQuietly(DatagramSocket socket) {
        if (socket != null) socket.close();
    }
    
    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            log.debug("Motor controller {} already closed", nodeId);
            return;
        }
        
        log.info("🛑 Closing motor controller {}", nodeId);
        
        // Mark as disconnected first to stop reconnect attempts
        telemetryConnected.set(false);
        commandConnected.set(false);
        
        // Stop motor
        try {
            if (commandSocket != null && commandOut != null) {
                var cmd = MotorCommand.create(CommandType.STOP, 0);
                byte[] frame = OneTouchCodec.encodeCommand(cmd);
                commandOut.write(frame);
                commandOut.flush();
                log.debug("Sent stop command on close");
            }
        } catch (Exception e) {
            log.debug("Could not send stop command on close: {}", e.getMessage());
        }
        
        // Stop heartbeat
        if (heartbeatTask != null) {
            heartbeatTask.cancel(true);
            heartbeatTask = null;
        }
        
        // Stop receiver
        if (telemetryReceiverTask != null) {
            telemetryReceiverTask.cancel(true);
            telemetryReceiverTask = null;
        }
        
        // Close sockets
        closeQuietly(telemetrySocket);
        closeQuietly(commandSocket);
        telemetrySocket = null;
        commandSocket = null;
        
        // Shutdown executors
        scheduler.shutdown();
        executor.shutdown();
        try {
            if (!scheduler.awaitTermination(1, TimeUnit.SECONDS)) {
                scheduler.shutdownNow();
            }
        } catch (InterruptedException e) {
            scheduler.shutdownNow();
        }
        
        // Close discovery
        discovery.close();
        
        log.info("👋 Motor controller {} closed", nodeId);
    }
    
    // ==================== EXCEPTION ====================
    
    public static class MotorException extends Exception {
        public MotorException(String message) {
            super(message);
        }
        
        public MotorException(String message, Throwable cause) {
            super(message, cause);
        }
    }
    
    // ==================== COMPATIBILITY ALIAS ====================
    // For backward compatibility with code using MotorController.MotorTelemetry
    
    /**
     * @deprecated Use {@link OneTouchCodec.MotorTelemetry} directly
     */
    @Deprecated
    public static MotorTelemetry toTelemetry(OneTouchCodec.MotorTelemetry t) {
        return t;
    }
    
    // ==================== BUILDER ====================
    
    public static class Builder {
        private final String nodeId;
        private String address;
        private int telemetryPort = DEFAULT_TELEMETRY_PORT;
        private int commandPort = DEFAULT_COMMAND_PORT;
        private int heartbeatIntervalMs = 100;
        private boolean enableSafety = false;
        private boolean autoReconnect = true;
        
        Builder(String nodeId) {
            this.nodeId = nodeId;
        }
        
        /** Direct connection address (bypasses discovery). */
        public Builder address(String address) {
            this.address = address;
            return this;
        }
        
        /** Telemetry port (default: 5580). */
        public Builder telemetryPort(int port) {
            this.telemetryPort = port;
            return this;
        }
        
        /** Command port (default: 5581). */
        public Builder commandPort(int port) {
            this.commandPort = port;
            return this;
        }
        
        /** Heartbeat interval in milliseconds (default: 100ms = 10Hz). */
        public Builder heartbeatInterval(int ms) {
            this.heartbeatIntervalMs = ms;
            return this;
        }
        
        /** Enable safety system on connect. */
        public Builder enableSafety() {
            this.enableSafety = true;
            return this;
        }
        
        /** Disable auto-reconnect. */
        public Builder noAutoReconnect() {
            this.autoReconnect = false;
            return this;
        }
        
        /** Build and start the controller. */
        public MotorController go() {
            MotorController controller = new MotorController(nodeId != null ? nodeId : "motor");
            controller.address = this.address;
            controller.telemetryPort = this.telemetryPort;
            controller.commandPort = this.commandPort;
            controller.heartbeatIntervalMs = this.heartbeatIntervalMs;
            controller.safetyEnabled.set(this.enableSafety);
            controller.autoReconnect = this.autoReconnect;
            return controller.start();
        }
    }
}
