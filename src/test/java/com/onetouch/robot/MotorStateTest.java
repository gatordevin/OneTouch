package com.onetouch.robot;

import com.onetouch.proto.DriveState;
import com.onetouch.proto.DriveTelemetry;
import org.junit.jupiter.api.*;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for motor state detection, stall detection, and error handling.
 * 
 * <p>These tests can run without hardware - they test the logic and detection algorithms.
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Motor State Detection Tests")
public class MotorStateTest {
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  STALL DETECTION TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    /**
     * Simple stall detector for testing.
     * Detects when commanded velocity differs from actual velocity for too long.
     */
    static class StallDetector {
        private final double velocityThreshold;
        private final Duration stallDuration;
        private Instant stallStart = null;
        private boolean isStalled = false;
        
        public StallDetector(double velocityThreshold, Duration stallDuration) {
            this.velocityThreshold = velocityThreshold;
            this.stallDuration = stallDuration;
        }
        
        public boolean update(double commandedVel, double actualVel) {
            double error = Math.abs(commandedVel - actualVel);
            boolean velocityMismatch = error > velocityThreshold && Math.abs(commandedVel) > 0.01;
            
            if (velocityMismatch) {
                if (stallStart == null) {
                    stallStart = Instant.now();
                } else if (Duration.between(stallStart, Instant.now()).compareTo(stallDuration) > 0) {
                    isStalled = true;
                }
            } else {
                stallStart = null;
                isStalled = false;
            }
            
            return isStalled;
        }
        
        public boolean isStalled() { return isStalled; }
        public void reset() { stallStart = null; isStalled = false; }
    }
    
    @Test
    @Order(1)
    @DisplayName("Detect motor stall when velocity doesn't match command")
    void testStallDetection() throws Exception {
        StallDetector detector = new StallDetector(0.1, Duration.ofMillis(500));
        
        // Normal operation - no stall
        for (int i = 0; i < 10; i++) {
            assertFalse(detector.update(1.0, 0.95), "Should not detect stall with small error");
            Thread.sleep(50);
        }
        
        // Motor stalled - velocity stays at 0 despite command
        detector.reset();
        for (int i = 0; i < 5; i++) {
            detector.update(1.0, 0.0);
            Thread.sleep(50);
        }
        assertFalse(detector.isStalled(), "Should not detect stall yet (too early)");
        
        // Wait for stall duration
        for (int i = 0; i < 15; i++) {
            detector.update(1.0, 0.0);
            Thread.sleep(50);
        }
        assertTrue(detector.isStalled(), "Should detect stall after duration");
        
        System.out.println("✓ Stall detection working correctly");
    }
    
    @Test
    @Order(2)
    @DisplayName("Clear stall when motor recovers")
    void testStallRecovery() throws Exception {
        StallDetector detector = new StallDetector(0.1, Duration.ofMillis(200));
        
        // Create stall condition
        for (int i = 0; i < 10; i++) {
            detector.update(1.0, 0.0);
            Thread.sleep(50);
        }
        assertTrue(detector.isStalled(), "Should be stalled");
        
        // Motor recovers
        detector.update(1.0, 0.95);
        assertFalse(detector.isStalled(), "Should clear stall when motor recovers");
        
        System.out.println("✓ Stall recovery detection working");
    }
    
    @Test
    @Order(3)
    @DisplayName("No false stall detection when stopped")
    void testNoFalseStallWhenStopped() throws Exception {
        StallDetector detector = new StallDetector(0.1, Duration.ofMillis(100));
        
        // Robot is stopped - command and actual both 0
        for (int i = 0; i < 20; i++) {
            assertFalse(detector.update(0.0, 0.0), "Should not detect stall when stopped");
            Thread.sleep(50);
        }
        
        System.out.println("✓ No false stall when robot is stopped");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  ERROR STATE TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    /**
     * Error tracker for motor/drive states.
     */
    static class ErrorTracker {
        public enum ErrorLevel { NONE, WARNING, ERROR, CRITICAL }
        
        private final List<String> errors = new ArrayList<>();
        private final List<String> warnings = new ArrayList<>();
        private ErrorLevel currentLevel = ErrorLevel.NONE;
        
        public ErrorLevel check(DriveTelemetry telemetry) {
            currentLevel = ErrorLevel.NONE;
            
            // Check state
            if (telemetry.getState() == DriveState.DRIVE_ERROR) {
                addError("Drive in ERROR state");
                currentLevel = ErrorLevel.ERROR;
            } else if (telemetry.getState() == DriveState.DRIVE_ESTOP) {
                addWarning("E-STOP active");
                currentLevel = max(currentLevel, ErrorLevel.WARNING);
            }
            
            // Check for excessive velocity
            if (Math.abs(telemetry.getLinearVelocity()) > 5.0) {
                addError("Linear velocity exceeds safe limit: " + telemetry.getLinearVelocity());
                currentLevel = ErrorLevel.CRITICAL;
            }
            if (Math.abs(telemetry.getAngularVelocity()) > 10.0) {
                addError("Angular velocity exceeds safe limit: " + telemetry.getAngularVelocity());
                currentLevel = ErrorLevel.CRITICAL;
            }
            
            // Check for NaN/Infinity
            if (Double.isNaN(telemetry.getX()) || Double.isInfinite(telemetry.getX()) ||
                Double.isNaN(telemetry.getY()) || Double.isInfinite(telemetry.getY())) {
                addError("Invalid position data (NaN or Infinite)");
                currentLevel = ErrorLevel.ERROR;
            }
            
            return currentLevel;
        }
        
        private void addError(String msg) { errors.add(msg); }
        private void addWarning(String msg) { warnings.add(msg); }
        
        public List<String> getErrors() { return new ArrayList<>(errors); }
        public List<String> getWarnings() { return new ArrayList<>(warnings); }
        public ErrorLevel getLevel() { return currentLevel; }
        
        public void clear() { errors.clear(); warnings.clear(); currentLevel = ErrorLevel.NONE; }
        
        private ErrorLevel max(ErrorLevel a, ErrorLevel b) {
            return a.ordinal() > b.ordinal() ? a : b;
        }
    }
    
    @Test
    @Order(10)
    @DisplayName("Detect ERROR drive state")
    void testDetectErrorState() {
        ErrorTracker tracker = new ErrorTracker();
        
        DriveTelemetry errorTelemetry = DriveTelemetry.newBuilder()
            .setState(DriveState.DRIVE_ERROR)
            .setX(0).setY(0).setTheta(0)
            .setLinearVelocity(0).setAngularVelocity(0)
            .build();
        
        ErrorTracker.ErrorLevel level = tracker.check(errorTelemetry);
        
        assertEquals(ErrorTracker.ErrorLevel.ERROR, level);
        assertTrue(tracker.getErrors().stream().anyMatch(e -> e.contains("ERROR state")));
        
        System.out.println("✓ ERROR state detection working");
    }
    
    @Test
    @Order(11)
    @DisplayName("Detect E-STOP state")
    void testDetectEstopState() {
        ErrorTracker tracker = new ErrorTracker();
        
        DriveTelemetry estopTelemetry = DriveTelemetry.newBuilder()
            .setState(DriveState.DRIVE_ESTOP)
            .setX(0).setY(0).setTheta(0)
            .setLinearVelocity(0).setAngularVelocity(0)
            .build();
        
        ErrorTracker.ErrorLevel level = tracker.check(estopTelemetry);
        
        assertEquals(ErrorTracker.ErrorLevel.WARNING, level);
        assertTrue(tracker.getWarnings().stream().anyMatch(w -> w.contains("E-STOP")));
        
        System.out.println("✓ E-STOP detection working");
    }
    
    @Test
    @Order(12)
    @DisplayName("Detect excessive velocity (safety critical)")
    void testDetectExcessiveVelocity() {
        ErrorTracker tracker = new ErrorTracker();
        
        DriveTelemetry dangerousTelemetry = DriveTelemetry.newBuilder()
            .setState(DriveState.DRIVE_RUNNING)
            .setX(0).setY(0).setTheta(0)
            .setLinearVelocity(10.0f)  // Way too fast!
            .setAngularVelocity(0)
            .build();
        
        ErrorTracker.ErrorLevel level = tracker.check(dangerousTelemetry);
        
        assertEquals(ErrorTracker.ErrorLevel.CRITICAL, level);
        assertTrue(tracker.getErrors().stream().anyMatch(e -> e.contains("exceeds safe limit")));
        
        System.out.println("✓ Excessive velocity detection working (CRITICAL)");
    }
    
    @Test
    @Order(13)
    @DisplayName("Detect invalid position data (NaN/Infinity)")
    void testDetectInvalidPosition() {
        ErrorTracker tracker = new ErrorTracker();
        
        DriveTelemetry nanTelemetry = DriveTelemetry.newBuilder()
            .setState(DriveState.DRIVE_RUNNING)
            .setX(Float.NaN)
            .setY(0).setTheta(0)
            .setLinearVelocity(0).setAngularVelocity(0)
            .build();
        
        ErrorTracker.ErrorLevel level = tracker.check(nanTelemetry);
        
        assertEquals(ErrorTracker.ErrorLevel.ERROR, level);
        assertTrue(tracker.getErrors().stream().anyMatch(e -> e.contains("Invalid position")));
        
        System.out.println("✓ Invalid position (NaN) detection working");
    }
    
    @Test
    @Order(14)
    @DisplayName("Normal telemetry has no errors")
    void testNormalTelemetryNoErrors() {
        ErrorTracker tracker = new ErrorTracker();
        
        DriveTelemetry normalTelemetry = DriveTelemetry.newBuilder()
            .setState(DriveState.DRIVE_RUNNING)
            .setX(1.5f).setY(2.3f).setTheta(0.5f)
            .setLinearVelocity(0.5f).setAngularVelocity(0.1f)
            .build();
        
        ErrorTracker.ErrorLevel level = tracker.check(normalTelemetry);
        
        assertEquals(ErrorTracker.ErrorLevel.NONE, level);
        assertTrue(tracker.getErrors().isEmpty());
        assertTrue(tracker.getWarnings().isEmpty());
        
        System.out.println("✓ Normal telemetry passes checks");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  WATCHDOG / TIMEOUT TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    /**
     * Watchdog timer for detecting connection loss.
     */
    static class Watchdog {
        private final long timeoutMs;
        private volatile long lastFeedTime;
        private volatile boolean timedOut = false;
        
        public Watchdog(long timeoutMs) {
            this.timeoutMs = timeoutMs;
            this.lastFeedTime = System.currentTimeMillis();
        }
        
        public void feed() {
            lastFeedTime = System.currentTimeMillis();
            timedOut = false;
        }
        
        public boolean check() {
            long age = System.currentTimeMillis() - lastFeedTime;
            if (age > timeoutMs) {
                timedOut = true;
            }
            return timedOut;
        }
        
        public long getAge() {
            return System.currentTimeMillis() - lastFeedTime;
        }
        
        public boolean isTimedOut() { return timedOut; }
    }
    
    @Test
    @Order(20)
    @DisplayName("Watchdog triggers after timeout")
    void testWatchdogTimeout() throws Exception {
        Watchdog watchdog = new Watchdog(100);
        
        assertFalse(watchdog.check(), "Should not be timed out initially");
        
        Thread.sleep(150);
        
        assertTrue(watchdog.check(), "Should be timed out after delay");
        assertTrue(watchdog.isTimedOut());
        
        System.out.println("✓ Watchdog timeout detection working");
    }
    
    @Test
    @Order(21)
    @DisplayName("Watchdog resets on feed")
    void testWatchdogFeed() throws Exception {
        Watchdog watchdog = new Watchdog(100);
        
        Thread.sleep(50);
        watchdog.feed();
        Thread.sleep(50);
        watchdog.feed();
        Thread.sleep(50);
        
        assertFalse(watchdog.check(), "Should not time out if fed regularly");
        
        System.out.println("✓ Watchdog feed/reset working");
    }
    
    @Test
    @Order(22)
    @DisplayName("Watchdog recovers after timeout and feed")
    void testWatchdogRecovery() throws Exception {
        Watchdog watchdog = new Watchdog(100);
        
        Thread.sleep(150);
        assertTrue(watchdog.check(), "Should be timed out");
        
        watchdog.feed();
        assertFalse(watchdog.isTimedOut(), "Should recover after feed");
        assertFalse(watchdog.check());
        
        System.out.println("✓ Watchdog recovery working");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  STATE MACHINE TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    /**
     * State machine for tracking drive states and transitions.
     */
    static class DriveStateMachine {
        private DriveState currentState = DriveState.DRIVE_IDLE;
        private final List<String> transitions = new ArrayList<>();
        private int transitionCount = 0;
        
        public void update(DriveState newState) {
            if (newState != currentState) {
                transitions.add(currentState + " -> " + newState);
                transitionCount++;
                currentState = newState;
            }
        }
        
        public DriveState getCurrentState() { return currentState; }
        public List<String> getTransitions() { return new ArrayList<>(transitions); }
        public int getTransitionCount() { return transitionCount; }
        
        public boolean isValidTransition(DriveState from, DriveState to) {
            // Define valid transitions
            return switch (from) {
                case DRIVE_IDLE -> to == DriveState.DRIVE_RUNNING || to == DriveState.DRIVE_ESTOP || 
                                   to == DriveState.DRIVE_DEGRADED;
                case DRIVE_RUNNING -> to == DriveState.DRIVE_IDLE || to == DriveState.DRIVE_ESTOP || 
                                      to == DriveState.DRIVE_ERROR || to == DriveState.DRIVE_DEGRADED;
                case DRIVE_DEGRADED -> to == DriveState.DRIVE_RUNNING || to == DriveState.DRIVE_IDLE ||
                                       to == DriveState.DRIVE_ERROR || to == DriveState.DRIVE_ESTOP;
                case DRIVE_ESTOP -> to == DriveState.DRIVE_IDLE; // Must reset to idle
                case DRIVE_ERROR -> to == DriveState.DRIVE_IDLE; // Must reset to idle
                default -> false;
            };
        }
    }
    
    @Test
    @Order(30)
    @DisplayName("Track state transitions")
    void testStateTransitions() {
        DriveStateMachine sm = new DriveStateMachine();
        
        // Initial state is DRIVE_IDLE, so first update to IDLE is not a transition
        sm.update(DriveState.DRIVE_IDLE);    // No transition (same state)
        sm.update(DriveState.DRIVE_RUNNING); // Transition 1: IDLE -> RUNNING
        sm.update(DriveState.DRIVE_RUNNING); // No transition (same state)
        sm.update(DriveState.DRIVE_IDLE);    // Transition 2: RUNNING -> IDLE
        
        assertEquals(2, sm.getTransitionCount());
        assertEquals(DriveState.DRIVE_IDLE, sm.getCurrentState());
        
        System.out.println("✓ State transitions tracked correctly:");
        sm.getTransitions().forEach(t -> System.out.println("  " + t));
    }
    
    @Test
    @Order(31)
    @DisplayName("Validate state transition rules")
    void testValidTransitions() {
        DriveStateMachine sm = new DriveStateMachine();
        
        // Valid transitions
        assertTrue(sm.isValidTransition(DriveState.DRIVE_IDLE, DriveState.DRIVE_RUNNING));
        assertTrue(sm.isValidTransition(DriveState.DRIVE_RUNNING, DriveState.DRIVE_ESTOP));
        assertTrue(sm.isValidTransition(DriveState.DRIVE_ESTOP, DriveState.DRIVE_IDLE));
        
        // Invalid transitions
        assertFalse(sm.isValidTransition(DriveState.DRIVE_IDLE, DriveState.DRIVE_ERROR));
        assertFalse(sm.isValidTransition(DriveState.DRIVE_ESTOP, DriveState.DRIVE_RUNNING));
        
        System.out.println("✓ State transition rules validated");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  TELEMETRY QUALITY TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    /**
     * Telemetry quality analyzer.
     */
    static class TelemetryQuality {
        private long lastTimestamp = -1;
        private long totalPackets = 0;
        private long outOfOrderPackets = 0;
        private final List<Long> latencies = new ArrayList<>();
        private final List<Long> intervals = new ArrayList<>();
        
        public void analyze(DriveTelemetry telem) {
            totalPackets++;
            
            // Check timestamp ordering
            if (lastTimestamp >= 0 && telem.getTimestamp() > 0) {
                if (telem.getTimestamp() < lastTimestamp) {
                    outOfOrderPackets++;
                }
                intervals.add(telem.getTimestamp() - lastTimestamp);
            }
            if (telem.getTimestamp() > 0) {
                lastTimestamp = telem.getTimestamp();
            }
            
            // Check latency
            if (telem.getTimestamp() > 0) {
                long latency = System.currentTimeMillis() - telem.getTimestamp();
                latencies.add(latency);
            }
        }
        
        public double getOutOfOrderRate() {
            return totalPackets > 0 ? (outOfOrderPackets * 100.0 / totalPackets) : 0;
        }
        
        public double getAverageLatency() {
            return latencies.isEmpty() ? 0 : 
                latencies.stream().mapToLong(l -> l).average().orElse(0);
        }
        
        public QualityLevel assess() {
            double outOfOrderRate = getOutOfOrderRate();
            double avgLatency = getAverageLatency();
            
            if (outOfOrderRate > 10 || avgLatency > 200) return QualityLevel.POOR;
            if (outOfOrderRate > 2 || avgLatency > 50) return QualityLevel.FAIR;
            if (outOfOrderRate > 0.5 || avgLatency > 20) return QualityLevel.GOOD;
            return QualityLevel.EXCELLENT;
        }
        
        public enum QualityLevel { EXCELLENT, GOOD, FAIR, POOR }
    }
    
    @Test
    @Order(40)
    @DisplayName("Detect out-of-order packets")
    void testOutOfOrderDetection() {
        TelemetryQuality quality = new TelemetryQuality();
        long baseTime = System.currentTimeMillis();
        
        // Simulate packets with out-of-order timestamps
        for (long offset : new long[]{0, 10, 20, 15, 30, 40, 35, 50}) {  // Some out of order
            quality.analyze(DriveTelemetry.newBuilder()
                .setTimestamp(baseTime + offset)
                .setState(DriveState.DRIVE_RUNNING)
                .build());
        }
        
        assertTrue(quality.getOutOfOrderRate() > 0, "Should detect out-of-order packets");
        System.out.println("✓ Out-of-order detection working");
        System.out.println("  Out of order rate: " + String.format("%.1f", quality.getOutOfOrderRate()) + "%");
    }
    
    @Test
    @Order(41)
    @DisplayName("Assess telemetry quality")
    void testQualityAssessment() {
        TelemetryQuality quality = new TelemetryQuality();
        long baseTime = System.currentTimeMillis();
        
        // Perfect packets - sequential timestamps
        for (int i = 1; i <= 100; i++) {
            quality.analyze(DriveTelemetry.newBuilder()
                .setTimestamp(baseTime + i * 20)  // 20ms apart
                .setState(DriveState.DRIVE_RUNNING)
                .build());
        }
        
        assertEquals(TelemetryQuality.QualityLevel.EXCELLENT, quality.assess());
        System.out.println("✓ Quality assessment: " + quality.assess());
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  SUMMARY
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(100)
    @DisplayName("Motor State Test Summary")
    void testSummary() {
        System.out.println();
        System.out.println("╔═══════════════════════════════════════════════════════════════╗");
        System.out.println("║          MOTOR STATE TESTS COMPLETE                           ║");
        System.out.println("╠═══════════════════════════════════════════════════════════════╣");
        System.out.println("║  ✓ Stall Detection                                            ║");
        System.out.println("║  ✓ Error State Detection                                      ║");
        System.out.println("║  ✓ Safety Limit Checks                                        ║");
        System.out.println("║  ✓ Watchdog Timeout                                           ║");
        System.out.println("║  ✓ State Machine Transitions                                  ║");
        System.out.println("║  ✓ Telemetry Quality Analysis                                 ║");
        System.out.println("╚═══════════════════════════════════════════════════════════════╝");
    }
}

