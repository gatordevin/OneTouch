#line 1 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\Stats.h"
/*
 * Stats.h - Running statistics for OneTouch motor controller
 * Tracks timing, commands, errors for diagnostics
 */

#ifndef ONETOUCH_STATS_H
#define ONETOUCH_STATS_H

#include <Arduino.h>

// ==================== RUNNING STATS ====================

struct RunningStats {
    // Timing
    unsigned long loopCount = 0;
    unsigned long maxLoopTimeUs = 0;
    unsigned long totalLoopTimeUs = 0;
    unsigned long slowLoopCount = 0;       // loops > 10ms
    unsigned long verySlowLoopCount = 0;   // loops > 50ms
    
    // Commands
    unsigned long commandsReceived = 0;
    unsigned long commandsExecuted = 0;
    unsigned long commandsDropped = 0;     // velocity commands skipped due to backlog
    unsigned long commandErrors = 0;
    unsigned long heartbeatsReceived = 0;
    
    // Network
    unsigned long udpTelemetrySent = 0;
    unsigned long tcpBytesReceived = 0;
    unsigned long tcpBytesSent = 0;
    unsigned long socketDisconnects = 0;
    unsigned long socketReconnects = 0;
    
    // ODrive
    unsigned long odriveQueriesSent = 0;
    unsigned long odriveQueriesTimeout = 0;
    unsigned long odriveWritesSent = 0;
    unsigned long odriveWritesTimeout = 0;
    unsigned long motorEngages = 0;
    unsigned long motorEngageFails = 0;
    unsigned long emergencyStops = 0;
    
    // Peak subsystem times PER LOOP (ms, reset each stats print)
    unsigned long peakOtaMs = 0;
    unsigned long peakSafetyMs = 0;
    unsigned long peakCommandMs = 0;
    unsigned long peakOdriveMs = 0;
    unsigned long peakNetworkMs = 0;
    unsigned long peakTelemetryMs = 0;
    
    // Current loop subsystem times (for tracking peaks)
    unsigned long curOdriveMs = 0;
    unsigned long curCommandMs = 0;
    
    void resetPeriodic() {
        peakOtaMs = 0;
        peakSafetyMs = 0;
        peakCommandMs = 0;
        peakOdriveMs = 0;
        peakNetworkMs = 0;
        peakTelemetryMs = 0;
    }
    
    void trackOdriveTime(unsigned long ms) {
        curOdriveMs += ms;
    }
    
    void trackCommandTime(unsigned long ms) {
        curCommandMs += ms;
    }
    
    void endLoop() {
        // Update peaks from this loop's values
        if (curOdriveMs > peakOdriveMs) peakOdriveMs = curOdriveMs;
        if (curCommandMs > peakCommandMs) peakCommandMs = curCommandMs;
        // Reset for next loop
        curOdriveMs = 0;
        curCommandMs = 0;
    }
};

// ==================== ODRIVE STATE MACHINES ====================

// State machine for non-blocking ODrive operations
enum class ODriveOpState : uint8_t {
    IDLE = 0,
    
    // Enable watchdog sequence
    WD_ENABLE_CLEAR_ERRORS,
    WD_ENABLE_WAIT_CLEAR,
    WD_ENABLE_SET_TIMEOUT,
    WD_ENABLE_WAIT_TIMEOUT,
    WD_ENABLE_FEED1,
    WD_ENABLE_WAIT_FEED1,
    WD_ENABLE_SET_ENABLE,
    WD_ENABLE_WAIT_ENABLE,
    WD_ENABLE_FEED2,
    WD_ENABLE_DONE,
    
    // Disable watchdog
    WD_DISABLE_SEND,
    WD_DISABLE_WAIT,
    WD_DISABLE_DONE,
    
    // Clear errors sequence
    CLEAR_IDLE,
    CLEAR_WAIT_IDLE,
    CLEAR_AXIS,
    CLEAR_WAIT_AXIS,
    CLEAR_ENCODER,
    CLEAR_WAIT_ENCODER,
    CLEAR_MOTOR,
    CLEAR_WAIT_MOTOR,
    CLEAR_CONTROLLER,
    CLEAR_WAIT_CONTROLLER,
    CLEAR_DONE,
    
    // Motor engage sequence
    ENGAGE_CLEAR,
    ENGAGE_WAIT_CLEAR,
    ENGAGE_REQUEST_STATE,
    ENGAGE_WAIT_STATE,
    ENGAGE_CHECK_STATE,
    ENGAGE_SET_VEL,
    ENGAGE_DONE,
    ENGAGE_FAILED,
};

// ODrive operation context
struct ODriveOpContext {
    ODriveOpState state = ODriveOpState::IDLE;
    unsigned long stateStartMs = 0;
    unsigned long stepDelayMs = 0;    // How long to wait in current step
    
    // For engage operation
    float targetVelocity = 0;
    uint32_t commandId = 0;
    int engageRetries = 0;
    
    // For watchdog enable
    float watchdogTimeoutSec = 0.5f;
    
    // Completion callback info
    bool operationComplete = false;
    bool operationSuccess = false;
    
    void startOperation(ODriveOpState newState) {
        state = newState;
        stateStartMs = millis();
        stepDelayMs = 0;
        operationComplete = false;
        operationSuccess = false;
    }
    
    void advanceTo(ODriveOpState newState, unsigned long delayMs = 0) {
        state = newState;
        stateStartMs = millis();
        stepDelayMs = delayMs;
    }
    
    bool waitComplete(unsigned long now) {
        return (now - stateStartMs) >= stepDelayMs;
    }
    
    void complete(bool success) {
        state = ODriveOpState::IDLE;
        operationComplete = true;
        operationSuccess = success;
    }
};

#endif // ONETOUCH_STATS_H

