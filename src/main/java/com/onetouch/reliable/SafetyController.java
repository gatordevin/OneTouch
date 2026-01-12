package com.onetouch.reliable;

import com.onetouch.reliable.CommunicationMonitor.ChannelHealth;
import com.onetouch.reliable.CommunicationMonitor.HealthState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Consumer;

/**
 * Safety controller for robot systems.
 * 
 * Monitors system health and triggers appropriate safety responses:
 * - NOMINAL: Full operation
 * - DEGRADED: Reduced capabilities (slower speeds, limited commands)
 * - SAFE_STOP: Controlled stop, maintain position
 * - EMERGENCY_STOP: Immediate halt, cut power to motors
 * 
 * Integrates with CommunicationMonitor to react to channel failures.
 */
public class SafetyController implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(SafetyController.class);
    
    /**
     * Robot safety states from least to most restrictive.
     */
    public enum SafetyState {
        NOMINAL,        // Full operation allowed
        DEGRADED,       // Reduced capabilities
        SAFE_STOP,      // Controlled stop, hold position
        EMERGENCY_STOP  // Immediate halt
    }
    
    /**
     * Reason for the current safety state.
     */
    public record SafetyReason(
        SafetyState state,
        String source,          // What triggered the state (channel name, sensor, etc.)
        String description,     // Human-readable description
        long timestamp
    ) {}
    
    /**
     * Listener for safety state changes.
     */
    public interface SafetyListener {
        void onSafetyStateChanged(SafetyState oldState, SafetyState newState, SafetyReason reason);
    }
    
    /**
     * Action to execute for each safety state.
     */
    public interface SafetyAction {
        void execute(SafetyState state, SafetyReason reason);
    }
    
    private final CommunicationMonitor commMonitor;
    private final List<SafetyListener> listeners = new CopyOnWriteArrayList<>();
    private final Map<SafetyState, SafetyAction> stateActions = new EnumMap<>(SafetyState.class);
    
    private volatile SafetyState currentState = SafetyState.NOMINAL;
    private volatile SafetyReason currentReason;
    private final AtomicLong lastStateChangeTime = new AtomicLong(System.currentTimeMillis());
    
    // Watchdog for command channel
    private final ScheduledExecutorService watchdog;
    private final AtomicLong lastCommandTime = new AtomicLong(System.currentTimeMillis());
    private long commandWatchdogTimeoutMs = 200; // 200ms without commands = problem
    
    // Speed limits per state
    private final Map<SafetyState, Double> speedLimits = new EnumMap<>(SafetyState.class);
    
    // State history for diagnostics
    private final Deque<SafetyReason> stateHistory = new ConcurrentLinkedDeque<>();
    private static final int MAX_HISTORY = 100;
    
    public SafetyController(CommunicationMonitor commMonitor) {
        this.commMonitor = commMonitor;
        this.watchdog = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "safety-watchdog");
            t.setDaemon(true);
            t.setPriority(Thread.MAX_PRIORITY); // High priority for safety
            return t;
        });
        
        // Default speed limits
        speedLimits.put(SafetyState.NOMINAL, 1.0);
        speedLimits.put(SafetyState.DEGRADED, 0.5);
        speedLimits.put(SafetyState.SAFE_STOP, 0.0);
        speedLimits.put(SafetyState.EMERGENCY_STOP, 0.0);
        
        // Default reason
        currentReason = new SafetyReason(SafetyState.NOMINAL, "init", "System initialized", System.currentTimeMillis());
        
        // Register with communication monitor
        if (commMonitor != null) {
            commMonitor.addListener(this::onChannelHealthChanged);
        }
    }
    
    /**
     * Start the safety watchdog.
     */
    public void start() {
        // Command watchdog - checks if we've received commands recently
        watchdog.scheduleAtFixedRate(this::checkWatchdog, 50, 50, TimeUnit.MILLISECONDS);
        log.info("Safety controller started (command timeout: {}ms)", commandWatchdogTimeoutMs);
    }
    
    /**
     * Register a callback for a specific safety state.
     */
    public void onState(SafetyState state, SafetyAction action) {
        stateActions.put(state, action);
    }
    
    /**
     * Add a state change listener.
     */
    public void addListener(SafetyListener listener) {
        listeners.add(listener);
    }
    
    /**
     * Set the command watchdog timeout.
     */
    public void setCommandWatchdogTimeout(long timeoutMs) {
        this.commandWatchdogTimeoutMs = timeoutMs;
    }
    
    /**
     * Set speed limit for a safety state.
     */
    public void setSpeedLimit(SafetyState state, double limit) {
        speedLimits.put(state, Math.max(0, Math.min(1, limit)));
    }
    
    /**
     * Call this when a command is received to reset the watchdog.
     */
    public void commandReceived() {
        lastCommandTime.set(System.currentTimeMillis());
        
        // If we were in safe stop due to command timeout, try to recover
        if (currentState == SafetyState.SAFE_STOP && 
            currentReason != null && 
            currentReason.source().equals("command_watchdog")) {
            tryRecover();
        }
    }
    
    /**
     * Get the current maximum allowed speed (0.0 to 1.0).
     */
    public double getMaxSpeed() {
        return speedLimits.getOrDefault(currentState, 0.0);
    }
    
    /**
     * Apply speed limiting to a requested speed.
     */
    public double limitSpeed(double requestedSpeed) {
        double limit = getMaxSpeed();
        return Math.signum(requestedSpeed) * Math.min(Math.abs(requestedSpeed), limit);
    }
    
    /**
     * Check if a command type is allowed in current state.
     */
    public boolean isCommandAllowed(String commandType) {
        return switch (currentState) {
            case NOMINAL -> true;
            case DEGRADED -> !commandType.contains("FAST") && !commandType.contains("AUTONOMOUS");
            case SAFE_STOP -> commandType.equals("STOP") || commandType.equals("RELEASE") || commandType.equals("STATUS");
            case EMERGENCY_STOP -> commandType.equals("RESET") || commandType.equals("STATUS");
        };
    }
    
    /**
     * Manually trigger a safety state (e.g., from user input or external system).
     */
    public void triggerState(SafetyState state, String source, String description) {
        transitionTo(state, new SafetyReason(state, source, description, System.currentTimeMillis()));
    }
    
    /**
     * Request emergency stop.
     */
    public void emergencyStop(String reason) {
        triggerState(SafetyState.EMERGENCY_STOP, "manual", reason);
    }
    
    /**
     * Request safe stop.
     */
    public void safeStop(String reason) {
        triggerState(SafetyState.SAFE_STOP, "manual", reason);
    }
    
    /**
     * Try to recover from a degraded or stopped state.
     * Only succeeds if conditions are met.
     */
    public boolean tryRecover() {
        if (currentState == SafetyState.EMERGENCY_STOP) {
            log.warn("Cannot auto-recover from EMERGENCY_STOP - manual reset required");
            return false;
        }
        
        // Check if communication is healthy
        if (commMonitor != null && !commMonitor.allCriticalHealthy()) {
            log.debug("Cannot recover - critical channels not healthy");
            return false;
        }
        
        // Check watchdog
        long timeSinceCommand = System.currentTimeMillis() - lastCommandTime.get();
        if (timeSinceCommand > commandWatchdogTimeoutMs) {
            log.debug("Cannot recover - command watchdog not satisfied");
            return false;
        }
        
        // All checks passed - recover
        transitionTo(SafetyState.NOMINAL, new SafetyReason(
            SafetyState.NOMINAL, "recovery", "System recovered", System.currentTimeMillis()));
        return true;
    }
    
    /**
     * Reset from emergency stop (requires explicit call).
     */
    public boolean reset() {
        if (currentState != SafetyState.EMERGENCY_STOP) {
            return tryRecover();
        }
        
        // For E-STOP, require all channels healthy
        if (commMonitor != null && commMonitor.anyDisconnected()) {
            log.warn("Cannot reset - some channels still disconnected");
            return false;
        }
        
        transitionTo(SafetyState.NOMINAL, new SafetyReason(
            SafetyState.NOMINAL, "manual_reset", "Manual reset from E-STOP", System.currentTimeMillis()));
        return true;
    }
    
    /**
     * Get current safety state.
     */
    public SafetyState getCurrentState() {
        return currentState;
    }
    
    /**
     * Get reason for current state.
     */
    public SafetyReason getCurrentReason() {
        return currentReason;
    }
    
    /**
     * Get state history for diagnostics.
     */
    public List<SafetyReason> getStateHistory() {
        return new ArrayList<>(stateHistory);
    }
    
    /**
     * Get time in current state (ms).
     */
    public long getTimeInCurrentState() {
        return System.currentTimeMillis() - lastStateChangeTime.get();
    }
    
    // ==================== Internal Methods ====================
    
    private void checkWatchdog() {
        long timeSinceCommand = System.currentTimeMillis() - lastCommandTime.get();
        
        if (timeSinceCommand > commandWatchdogTimeoutMs) {
            if (currentState == SafetyState.NOMINAL || currentState == SafetyState.DEGRADED) {
                transitionTo(SafetyState.SAFE_STOP, new SafetyReason(
                    SafetyState.SAFE_STOP,
                    "command_watchdog",
                    String.format("No commands for %dms (timeout: %dms)", timeSinceCommand, commandWatchdogTimeoutMs),
                    System.currentTimeMillis()
                ));
            }
        }
    }
    
    private void onChannelHealthChanged(String channelId, HealthState oldState, HealthState newState, ChannelHealth health) {
        boolean critical = health.getConfig().critical();
        
        switch (newState) {
            case DISCONNECTED -> {
                if (critical) {
                    transitionTo(SafetyState.EMERGENCY_STOP, new SafetyReason(
                        SafetyState.EMERGENCY_STOP,
                        channelId,
                        "Critical channel disconnected",
                        System.currentTimeMillis()
                    ));
                } else {
                    // Non-critical channel - just degrade
                    if (currentState == SafetyState.NOMINAL) {
                        transitionTo(SafetyState.DEGRADED, new SafetyReason(
                            SafetyState.DEGRADED,
                            channelId,
                            "Channel disconnected",
                            System.currentTimeMillis()
                        ));
                    }
                }
            }
            case UNHEALTHY -> {
                if (critical && currentState == SafetyState.NOMINAL) {
                    transitionTo(SafetyState.DEGRADED, new SafetyReason(
                        SafetyState.DEGRADED,
                        channelId,
                        "Critical channel unhealthy",
                        System.currentTimeMillis()
                    ));
                }
            }
            case HEALTHY -> {
                // Try to recover if all critical channels are now healthy
                if (currentState == SafetyState.DEGRADED || currentState == SafetyState.SAFE_STOP) {
                    tryRecover();
                }
            }
            default -> {}
        }
    }
    
    private void transitionTo(SafetyState newState, SafetyReason reason) {
        SafetyState oldState = currentState;
        
        // Only transition to more restrictive states automatically
        // (or allow recovery to less restrictive)
        if (newState.ordinal() < oldState.ordinal() && !reason.source().contains("recovery") && !reason.source().contains("reset")) {
            log.debug("Ignoring transition to less restrictive state {} from {} (source: {})", 
                newState, oldState, reason.source());
            return;
        }
        
        // Prevent duplicate transitions
        if (newState == oldState) return;
        
        currentState = newState;
        currentReason = reason;
        lastStateChangeTime.set(System.currentTimeMillis());
        
        // Add to history
        stateHistory.addFirst(reason);
        while (stateHistory.size() > MAX_HISTORY) {
            stateHistory.removeLast();
        }
        
        // Log the transition
        String logLevel = switch (newState) {
            case NOMINAL -> "INFO";
            case DEGRADED -> "WARN";
            case SAFE_STOP -> "ERROR";
            case EMERGENCY_STOP -> "CRITICAL";
        };
        
        log.warn("⚠️ SAFETY STATE: {} -> {} (source: {}, reason: {})", 
            oldState, newState, reason.source(), reason.description());
        
        // Execute state action
        SafetyAction action = stateActions.get(newState);
        if (action != null) {
            try {
                action.execute(newState, reason);
            } catch (Exception e) {
                log.error("Error executing safety action for state {}", newState, e);
            }
        }
        
        // Notify listeners
        for (SafetyListener listener : listeners) {
            try {
                listener.onSafetyStateChanged(oldState, newState, reason);
            } catch (Exception e) {
                log.error("Error in safety listener", e);
            }
        }
    }
    
    @Override
    public void close() {
        watchdog.shutdown();
        try {
            watchdog.awaitTermination(1, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
    
    /**
     * Get a summary string of current safety state.
     */
    public String getSummary() {
        return String.format("""
            === Safety Status ===
            State: %s
            Speed Limit: %.0f%%
            Time in State: %dms
            Reason: %s (%s)
            """,
            currentState,
            getMaxSpeed() * 100,
            getTimeInCurrentState(),
            currentReason != null ? currentReason.description() : "N/A",
            currentReason != null ? currentReason.source() : "N/A");
    }
}

