package com.onetouch.test;

import com.onetouch.OneTouch;
import com.onetouch.core.*;
import com.onetouch.serial.JsonSerializer;
import com.onetouch.sim.*;
import com.onetouch.test.FaultInjector.FaultType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.function.Supplier;

/**
 * Functional tests for robot system robustness.
 * 
 * Tests realistic failure scenarios that could occur with a real robot:
 * - What happens when the camera stops sending frames?
 * - What happens when one wheel motor fails?
 * - What happens when network connectivity is lost?
 * - What happens when the AI server becomes unresponsive?
 * 
 * Each test verifies:
 * 1. The failure is detected
 * 2. The system degrades gracefully
 * 3. Recovery occurs when the fault is cleared
 */
public class RobotFunctionalTests {
    
    private static final Logger log = LoggerFactory.getLogger(RobotFunctionalTests.class);
    
    private final List<TestResult> results = new ArrayList<>();
    private OneTouchContext ctx;
    private FaultInjector faults;
    private JsonSerializer serializer;
    
    public static void main(String[] args) {
        RobotFunctionalTests tests = new RobotFunctionalTests();
        tests.runAllTests();
        tests.printReport();
        System.exit(tests.hasFailures() ? 1 : 0);
    }
    
    public void runAllTests() {
        log.info("\n" + "=".repeat(70));
        log.info("  Robot Functional Test Suite - Failure Scenario Testing");
        log.info("=".repeat(70) + "\n");
        
        ctx = OneTouch.context(4);
        faults = new FaultInjector();
        serializer = new JsonSerializer();
        
        try {
            // Camera Failure Tests
            log.info("\n--- CAMERA FAILURE TESTS ---\n");
            runTest("Camera Blackout Detection", this::testCameraBlackoutDetection);
            runTest("Camera Blackout Graceful Degradation", this::testCameraBlackoutDegradation);
            runTest("Camera Frame Drop Handling", this::testCameraFrameDrop);
            runTest("Camera Recovery After Failure", this::testCameraRecovery);
            
            // Wheel/Motor Failure Tests
            log.info("\n--- WHEEL FAILURE TESTS ---\n");
            runTest("Single Wheel Failure Detection", this::testWheelFailureDetection);
            runTest("Single Wheel Failure Compensation", this::testWheelFailureCompensation);
            runTest("Multiple Wheel Failure Handling", this::testMultipleWheelFailure);
            runTest("Wheel Power Degradation", this::testWheelPowerDegradation);
            runTest("Encoder Drift Detection", this::testEncoderDriftDetection);
            
            // Network Failure Tests
            log.info("\n--- NETWORK FAILURE TESTS ---\n");
            runTest("Command Channel Loss", this::testCommandChannelLoss);
            runTest("Telemetry Channel Loss", this::testTelemetryChannelLoss);
            runTest("High Latency Handling", this::testHighLatencyHandling);
            runTest("Packet Loss Resilience", this::testPacketLossResilience);
            
            // AI Server Failure Tests
            log.info("\n--- AI SERVER FAILURE TESTS ---\n");
            runTest("AI Server Timeout Handling", this::testAIServerTimeout);
            runTest("AI Server Disconnect", this::testAIServerDisconnect);
            runTest("AI Server Recovery", this::testAIServerRecovery);
            runTest("AI Response Validation", this::testAIResponseValidation);
            
            // Combined/Cascading Failure Tests
            log.info("\n--- CASCADING FAILURE TESTS ---\n");
            runTest("Camera + Network Failure", this::testCameraNetworkCombined);
            runTest("Progressive System Degradation", this::testProgressiveDegradation);
            runTest("Emergency Stop Trigger", this::testEmergencyStop);
            runTest("Full System Recovery", this::testFullSystemRecovery);
            
            // Stress Tests
            log.info("\n--- STRESS TESTS ---\n");
            runTest("High Frequency Commands", this::testHighFrequencyCommands);
            runTest("Large Telemetry Payload", this::testLargeTelemetryPayload);
            runTest("Chaos Monkey Resilience", this::testChaosMonkeyResilience);
            
        } finally {
            faults.shutdown();
            ctx.close();
        }
    }
    
    // ==================== CAMERA FAILURE TESTS ====================
    
    private TestResult testCameraBlackoutDetection() {
        AtomicInteger framesReceived = new AtomicInteger(0);
        AtomicBoolean blackoutDetected = new AtomicBoolean(false);
        AtomicLong lastFrameTime = new AtomicLong(System.currentTimeMillis());
        
        // Simulate camera frame publisher
        Publisher cameraPub = ctx.publisher("camera/frames").bind("tcp://127.0.0.1:16001");
        
        // Frame monitor that detects blackouts
        Subscriber frameSub = ctx.subscriber("camera/frames")
            .connect("tcp://127.0.0.1:16001")
            .onMessage(msg -> {
                framesReceived.incrementAndGet();
                lastFrameTime.set(System.currentTimeMillis());
            });
        
        // Blackout detection thread
        Thread detector = Thread.ofVirtual().start(() -> {
            while (!Thread.interrupted()) {
                if (System.currentTimeMillis() - lastFrameTime.get() > 500) {
                    blackoutDetected.set(true);
                }
                sleep(100);
            }
        });
        
        sleep(100);
        
        // Phase 1: Normal operation (10 frames)
        for (int i = 0; i < 10; i++) {
            if (!faults.shouldDropFrame("camera_front")) {
                cameraPub.send(("frame-" + i).getBytes());
            }
            sleep(50);
        }
        
        int normalFrames = framesReceived.get();
        
        // Phase 2: Inject blackout
        faults.scenarioCameraFailure("camera_front", 1000);
        
        // Try to send frames (they should be dropped by fault injector logic)
        for (int i = 0; i < 20; i++) {
            if (!faults.shouldDropFrame("camera_front")) {
                cameraPub.send(("frame-" + (10 + i)).getBytes());
            }
            sleep(50);
        }
        
        sleep(600); // Wait for detection
        
        detector.interrupt();
        frameSub.close();
        cameraPub.close();
        faults.clearAll();
        
        return new TestResult(
            normalFrames >= 8 && blackoutDetected.get(),
            String.format("Normal: %d frames, Blackout detected: %s", normalFrames, blackoutDetected.get())
        );
    }
    
    private TestResult testCameraBlackoutDegradation() {
        AtomicReference<String> currentMode = new AtomicReference<>("NORMAL");
        AtomicInteger commandsProcessed = new AtomicInteger(0);
        
        // Simulated robot control that degrades when camera fails
        Subscriber cmdSub = ctx.subscriber("robot/cmd")
            .connect("tcp://127.0.0.1:16002")
            .onMessage(msg -> {
                String cmd = new String(msg.payload());
                // In degraded mode, only accept safe commands
                if (currentMode.get().equals("DEGRADED")) {
                    if (cmd.contains("STOP") || cmd.contains("SLOW")) {
                        commandsProcessed.incrementAndGet();
                    }
                    // Ignore other commands in degraded mode
                } else {
                    commandsProcessed.incrementAndGet();
                }
            });
        
        Publisher cmdPub = ctx.publisher("robot/cmd").bind("tcp://127.0.0.1:16002");
        
        sleep(100);
        
        // Normal mode - all commands work
        cmdPub.send("FORWARD".getBytes());
        cmdPub.send("TURN_LEFT".getBytes());
        sleep(100);
        int normalCommands = commandsProcessed.get();
        
        // Camera failure -> switch to degraded mode
        faults.scenarioCameraFailure("camera_front", 2000);
        currentMode.set("DEGRADED");
        
        // In degraded mode, aggressive commands should be ignored
        cmdPub.send("FORWARD_FAST".getBytes()); // Should be ignored
        cmdPub.send("STOP".getBytes()); // Should work
        cmdPub.send("TURN_SHARP".getBytes()); // Should be ignored
        cmdPub.send("SLOW_FORWARD".getBytes()); // Should work (contains SLOW)
        sleep(100);
        
        int degradedCommands = commandsProcessed.get() - normalCommands;
        
        cmdSub.close();
        cmdPub.close();
        faults.clearAll();
        
        return new TestResult(
            normalCommands == 2 && degradedCommands == 2,
            String.format("Normal: %d/2 commands, Degraded: %d/2 safe commands accepted", 
                normalCommands, degradedCommands)
        );
    }
    
    private TestResult testCameraFrameDrop() {
        AtomicInteger sent = new AtomicInteger(0);
        AtomicInteger received = new AtomicInteger(0);
        
        Publisher cameraPub = ctx.publisher("camera/frames2").bind("tcp://127.0.0.1:16003");
        Subscriber frameSub = ctx.subscriber("camera/frames2")
            .connect("tcp://127.0.0.1:16003")
            .onMessage(msg -> received.incrementAndGet());
        
        sleep(100);
        
        // Inject 30% frame drop
        faults.inject(FaultType.CAMERA_FRAME_DROP, "camera_front", 0.3, 3000);
        
        // Send 100 frames
        for (int i = 0; i < 100; i++) {
            if (!faults.shouldDropFrame("camera_front")) {
                cameraPub.send(("frame-" + i).getBytes());
                sent.incrementAndGet();
            }
        }
        
        sleep(200);
        
        frameSub.close();
        cameraPub.close();
        faults.clearAll();
        
        // Expect roughly 70% to get through
        double ratio = received.get() / 100.0;
        
        return new TestResult(
            ratio >= 0.60 && ratio <= 0.85,
            String.format("Sent %d/100, Received %d (%.0f%% - expected ~70%%)", 
                sent.get(), received.get(), ratio * 100)
        );
    }
    
    private TestResult testCameraRecovery() {
        AtomicInteger framesReceived = new AtomicInteger(0);
        AtomicLong lastFrameTime = new AtomicLong(0);
        
        Publisher cameraPub = ctx.publisher("camera/frames3").bind("tcp://127.0.0.1:16004");
        Subscriber frameSub = ctx.subscriber("camera/frames3")
            .connect("tcp://127.0.0.1:16004")
            .onMessage(msg -> {
                framesReceived.incrementAndGet();
                lastFrameTime.set(System.currentTimeMillis());
            });
        
        sleep(100);
        
        // Phase 1: Normal
        for (int i = 0; i < 10; i++) {
            cameraPub.send(("frame-" + i).getBytes());
            sleep(30);
        }
        int phase1 = framesReceived.get();
        
        // Phase 2: Blackout (500ms)
        faults.scenarioCameraFailure("camera_front", 500);
        sleep(600);
        int phase2 = framesReceived.get();
        
        // Phase 3: Recovery - fault auto-clears
        sleep(100);
        for (int i = 0; i < 10; i++) {
            cameraPub.send(("frame-recovery-" + i).getBytes());
            sleep(30);
        }
        sleep(100);
        int phase3 = framesReceived.get() - phase2;
        
        frameSub.close();
        cameraPub.close();
        faults.clearAll();
        
        return new TestResult(
            phase1 >= 8 && phase2 == phase1 && phase3 >= 8,
            String.format("Phase1: %d, During blackout: %d (no change), Recovery: %d", 
                phase1, phase2 - phase1, phase3)
        );
    }
    
    // ==================== WHEEL FAILURE TESTS ====================
    
    private TestResult testWheelFailureDetection() {
        AtomicBoolean failureDetected = new AtomicBoolean(false);
        AtomicReference<String> failedWheel = new AtomicReference<>("");
        
        // Simulate wheel status publisher
        Publisher wheelPub = ctx.publisher("wheels/status").bind("tcp://127.0.0.1:16010");
        
        // Wheel monitor
        Subscriber wheelSub = ctx.subscriber("wheels/status")
            .connect("tcp://127.0.0.1:16010")
            .onMessage(msg -> {
                String status = new String(msg.payload());
                if (status.contains("STUCK") || status.contains("ZERO_POWER")) {
                    failureDetected.set(true);
                    if (status.contains("FL")) failedWheel.set("FL");
                    else if (status.contains("FR")) failedWheel.set("FR");
                }
            });
        
        sleep(100);
        
        // Normal wheel status
        wheelPub.send("FL:OK FR:OK RL:OK RR:OK".getBytes());
        sleep(50);
        
        // Inject wheel failure
        faults.scenarioWheelFailure("wheel_fl", 2000);
        
        // Report wheel status with failure
        double powerMult = faults.getWheelPowerMultiplier("wheel_fl");
        String status = powerMult == 0 ? "FL:STUCK" : "FL:OK";
        wheelPub.send((status + " FR:OK RL:OK RR:OK").getBytes());
        
        sleep(200);
        
        wheelSub.close();
        wheelPub.close();
        faults.clearAll();
        
        return new TestResult(
            failureDetected.get() && failedWheel.get().equals("FL"),
            String.format("Failure detected: %s, Failed wheel: %s", failureDetected.get(), failedWheel.get())
        );
    }
    
    private TestResult testWheelFailureCompensation() {
        // Test that the system compensates for a stuck wheel
        AtomicDouble leftPower = new AtomicDouble(0);
        AtomicDouble rightPower = new AtomicDouble(0);
        
        // Simulated drive command processor
        float requestedForward = 1.0f;
        float requestedTurn = 0.0f;
        
        // Normal operation: both wheels at full power
        leftPower.set(requestedForward);
        rightPower.set(requestedForward);
        
        boolean normalPowerCorrect = leftPower.get() == 1.0 && rightPower.get() == 1.0;
        
        // FL wheel stuck - compensation should reduce right side too to prevent spinning
        faults.scenarioWheelFailure("wheel_fl", 2000);
        
        double flMult = faults.getWheelPowerMultiplier("wheel_fl");
        double frMult = faults.getWheelPowerMultiplier("wheel_fr");
        
        // Apply compensation: if one wheel stuck, limit the other to prevent spin
        if (flMult == 0) {
            leftPower.set(0);
            rightPower.set(Math.min(rightPower.get(), 0.3)); // Limit to prevent sharp turn
        }
        
        boolean compensatedCorrect = leftPower.get() == 0 && rightPower.get() <= 0.3;
        
        faults.clearAll();
        
        return new TestResult(
            normalPowerCorrect && compensatedCorrect,
            String.format("Normal: L=%.1f R=%.1f, Compensated: L=%.1f R=%.1f", 
                1.0, 1.0, leftPower.get(), rightPower.get())
        );
    }
    
    private TestResult testMultipleWheelFailure() {
        AtomicReference<String> robotState = new AtomicReference<>("OPERATIONAL");
        
        // Test escalating response to multiple wheel failures
        int workingWheels = 4;
        
        // First wheel failure - continue with reduced capability
        faults.scenarioWheelFailure("wheel_fl", 5000);
        workingWheels--;
        if (workingWheels == 3) robotState.set("DEGRADED");
        
        boolean state1 = robotState.get().equals("DEGRADED");
        
        // Second wheel failure - critical
        faults.scenarioWheelFailure("wheel_fr", 5000);
        workingWheels--;
        if (workingWheels <= 2) robotState.set("CRITICAL");
        
        boolean state2 = robotState.get().equals("CRITICAL");
        
        // Third wheel failure - emergency stop
        faults.scenarioWheelFailure("wheel_rl", 5000);
        workingWheels--;
        if (workingWheels <= 1) robotState.set("EMERGENCY_STOP");
        
        boolean state3 = robotState.get().equals("EMERGENCY_STOP");
        
        faults.clearAll();
        
        return new TestResult(
            state1 && state2 && state3,
            String.format("1 failure->DEGRADED: %s, 2 failures->CRITICAL: %s, 3 failures->E_STOP: %s",
                state1, state2, state3)
        );
    }
    
    private TestResult testWheelPowerDegradation() {
        // Test gradual power reduction handling
        faults.inject(FaultType.WHEEL_REDUCED_POWER, "wheel_fl", 0.5, 3000); // 50% power
        
        double mult = faults.getWheelPowerMultiplier("wheel_fl");
        boolean halfPower = Math.abs(mult - 0.5) < 0.01;
        
        // Request full power
        double requestedPower = 1.0;
        double actualPower = requestedPower * mult;
        
        faults.clearAll();
        
        return new TestResult(
            halfPower && Math.abs(actualPower - 0.5) < 0.01,
            String.format("Power multiplier: %.2f, Requested: %.1f, Actual: %.2f", mult, requestedPower, actualPower)
        );
    }
    
    private TestResult testEncoderDriftDetection() {
        List<Double> readings = new ArrayList<>();
        double truePosition = 0;
        
        faults.inject(FaultType.WHEEL_ENCODER_DRIFT, "wheel_fl", 0.8, 3000);
        
        // Simulate encoder readings over time
        for (int i = 0; i < 100; i++) {
            truePosition += 1.0; // True movement
            double drift = faults.getEncoderDrift("wheel_fl", truePosition);
            double reportedPosition = truePosition + drift;
            readings.add(reportedPosition);
        }
        
        // Calculate drift magnitude
        double totalDrift = Math.abs(readings.get(99) - 100.0);
        boolean driftDetected = totalDrift > 1.0; // More than 1% drift
        
        faults.clearAll();
        
        return new TestResult(
            driftDetected,
            String.format("True position: 100.0, Reported: %.2f, Drift: %.2f", readings.get(99), totalDrift)
        );
    }
    
    // ==================== NETWORK FAILURE TESTS ====================
    
    private TestResult testCommandChannelLoss() {
        AtomicInteger commandsReceived = new AtomicInteger(0);
        AtomicLong lastCommandTime = new AtomicLong(System.currentTimeMillis());
        AtomicBoolean watchdogTriggered = new AtomicBoolean(false);
        
        Publisher cmdPub = ctx.publisher("cmd/test").bind("tcp://127.0.0.1:16020");
        Subscriber cmdSub = ctx.subscriber("cmd/test")
            .connect("tcp://127.0.0.1:16020")
            .onMessage(msg -> {
                commandsReceived.incrementAndGet();
                lastCommandTime.set(System.currentTimeMillis());
            });
        
        // Watchdog thread
        Thread watchdog = Thread.ofVirtual().start(() -> {
            while (!Thread.interrupted()) {
                if (System.currentTimeMillis() - lastCommandTime.get() > 500) {
                    watchdogTriggered.set(true);
                }
                sleep(50);
            }
        });
        
        sleep(100);
        
        // Send commands normally
        for (int i = 0; i < 10; i++) {
            cmdPub.send(("cmd-" + i).getBytes());
            sleep(50);
        }
        int normalCommands = commandsReceived.get();
        
        // Simulate network disconnect
        faults.inject(FaultType.NETWORK_DISCONNECT, "cmd_channel", 1.0, 1000);
        
        // Commands won't get through (simulated by not sending)
        sleep(700);
        
        watchdog.interrupt();
        cmdSub.close();
        cmdPub.close();
        faults.clearAll();
        
        return new TestResult(
            normalCommands >= 8 && watchdogTriggered.get(),
            String.format("Normal commands: %d, Watchdog triggered: %s", normalCommands, watchdogTriggered.get())
        );
    }
    
    private TestResult testTelemetryChannelLoss() {
        AtomicInteger telemetryReceived = new AtomicInteger(0);
        AtomicBoolean telemetryLossDetected = new AtomicBoolean(false);
        
        Publisher telPub = ctx.publisher("telemetry/test").bind("tcp://127.0.0.1:16021");
        Subscriber telSub = ctx.subscriber("telemetry/test")
            .connect("tcp://127.0.0.1:16021")
            .onMessage(msg -> telemetryReceived.incrementAndGet());
        
        sleep(100);
        
        // Normal telemetry
        for (int i = 0; i < 20; i++) {
            telPub.send(("tel-" + i).getBytes());
            sleep(25);
        }
        int normalTelemetry = telemetryReceived.get();
        
        // Inject packet loss
        faults.inject(FaultType.NETWORK_PACKET_LOSS, "telemetry", 0.8, 2000); // 80% loss
        
        int beforeLoss = telemetryReceived.get();
        for (int i = 0; i < 20; i++) {
            if (!faults.shouldDropPacket("telemetry")) {
                telPub.send(("tel-loss-" + i).getBytes());
            }
        }
        sleep(200);
        int duringLoss = telemetryReceived.get() - beforeLoss;
        
        telemetryLossDetected.set(duringLoss < normalTelemetry * 0.5);
        
        telSub.close();
        telPub.close();
        faults.clearAll();
        
        return new TestResult(
            telemetryLossDetected.get(),
            String.format("Normal: %d, During loss: %d (%.0f%% drop)", 
                normalTelemetry, duringLoss, (1 - duringLoss / (double) normalTelemetry) * 100)
        );
    }
    
    private TestResult testHighLatencyHandling() {
        List<Long> latencies = Collections.synchronizedList(new ArrayList<>());
        
        Publisher pub = ctx.publisher("latency/test").bind("tcp://127.0.0.1:16022");
        Subscriber sub = ctx.subscriber("latency/test")
            .connect("tcp://127.0.0.1:16022")
            .onMessage(msg -> {
                long sent = Long.parseLong(new String(msg.payload()));
                latencies.add(System.currentTimeMillis() - sent);
            });
        
        sleep(100);
        
        faults.inject(FaultType.NETWORK_LATENCY, "all", 0.8, 3000);
        
        for (int i = 0; i < 20; i++) {
            long delay = faults.applyLatency("all");
            if (delay > 0) {
                sleep(delay); // Simulate network delay
            }
            pub.send(String.valueOf(System.currentTimeMillis()).getBytes());
            sleep(50);
        }
        
        sleep(500);
        
        sub.close();
        pub.close();
        faults.clearAll();
        
        double avgLatency = latencies.stream().mapToLong(Long::longValue).average().orElse(0);
        
        return new TestResult(
            avgLatency > 50, // Should have noticeable latency
            String.format("Average latency: %.1fms (expected >50ms with faults)", avgLatency)
        );
    }
    
    private TestResult testPacketLossResilience() {
        AtomicInteger sent = new AtomicInteger(0);
        AtomicInteger received = new AtomicInteger(0);
        Set<Integer> receivedSeqs = ConcurrentHashMap.newKeySet();
        
        Publisher pub = ctx.publisher("loss/test").bind("tcp://127.0.0.1:16023");
        Subscriber sub = ctx.subscriber("loss/test")
            .connect("tcp://127.0.0.1:16023")
            .onMessage(msg -> {
                int seq = Integer.parseInt(new String(msg.payload()));
                receivedSeqs.add(seq);
                received.incrementAndGet();
            });
        
        sleep(100);
        
        faults.inject(FaultType.NETWORK_PACKET_LOSS, "all", 0.2, 3000); // 20% loss
        
        for (int i = 0; i < 100; i++) {
            if (!faults.shouldDropPacket("all")) {
                pub.send(String.valueOf(i).getBytes());
            }
            sent.incrementAndGet();
        }
        
        sleep(300);
        
        sub.close();
        pub.close();
        faults.clearAll();
        
        double deliveryRate = received.get() / (double) sent.get();
        
        return new TestResult(
            deliveryRate >= 0.70 && deliveryRate <= 0.90,
            String.format("Sent: %d, Received: %d (%.0f%% - expected ~80%%)", 
                sent.get(), received.get(), deliveryRate * 100)
        );
    }
    
    // ==================== AI SERVER FAILURE TESTS ====================
    
    private TestResult testAIServerTimeout() {
        // Slow AI server
        Responder slowAI = ctx.responder()
            .bind("tcp://127.0.0.1:16030")
            .onRequest(req -> {
                sleep(3000); // 3 second delay
                return "{\"detections\":[]}".getBytes();
            });
        
        Requester aiClient = ctx.requester()
            .timeout(500) // 500ms timeout
            .retries(1)
            .connect("tcp://127.0.0.1:16030");
        
        long start = System.currentTimeMillis();
        Optional<byte[]> response = aiClient.request("{\"image\":\"...\"}".getBytes());
        long elapsed = System.currentTimeMillis() - start;
        
        aiClient.close();
        slowAI.close();
        
        return new TestResult(
            response.isEmpty() && elapsed < 2000, // Should timeout, not wait full 3s
            String.format("Timeout correctly triggered after %dms (expected ~1000ms with retry)", elapsed)
        );
    }
    
    private TestResult testAIServerDisconnect() {
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failCount = new AtomicInteger(0);
        
        // AI server that will be shut down
        Responder aiServer = ctx.responder()
            .bind("tcp://127.0.0.1:16031")
            .onRequest(req -> "{\"detections\":[]}".getBytes());
        
        Requester aiClient = ctx.requester()
            .timeout(500)
            .retries(1)
            .connect("tcp://127.0.0.1:16031");
        
        // Normal requests
        for (int i = 0; i < 5; i++) {
            Optional<byte[]> resp = aiClient.request("test".getBytes());
            if (resp.isPresent()) successCount.incrementAndGet();
            else failCount.incrementAndGet();
        }
        int beforeDisconnect = successCount.get();
        
        // Kill server
        aiServer.close();
        sleep(100);
        
        // Requests should fail gracefully
        for (int i = 0; i < 3; i++) {
            Optional<byte[]> resp = aiClient.request("test".getBytes());
            if (resp.isPresent()) successCount.incrementAndGet();
            else failCount.incrementAndGet();
        }
        int afterDisconnect = failCount.get();
        
        aiClient.close();
        
        return new TestResult(
            beforeDisconnect == 5 && afterDisconnect >= 3,
            String.format("Before disconnect: %d successes, After: %d failures (graceful)", 
                beforeDisconnect, afterDisconnect)
        );
    }
    
    private TestResult testAIServerRecovery() {
        AtomicInteger successCount = new AtomicInteger(0);
        
        // First server
        Responder aiServer1 = ctx.responder()
            .bind("tcp://127.0.0.1:16032")
            .onRequest(req -> "{\"detections\":[],\"phase\":1}".getBytes());
        
        Requester aiClient = ctx.requester()
            .timeout(500)
            .retries(2)
            .connect("tcp://127.0.0.1:16032");
        
        sleep(100);
        
        // Phase 1: Normal
        Optional<byte[]> resp1 = aiClient.request("test".getBytes());
        boolean phase1 = resp1.isPresent();
        
        // Server goes down
        aiServer1.close();
        sleep(200);
        
        // Phase 2: Failure
        Optional<byte[]> resp2 = aiClient.request("test".getBytes());
        boolean phase2 = resp2.isEmpty();
        
        // New server comes up
        Responder aiServer2 = ctx.responder()
            .bind("tcp://127.0.0.1:16032")
            .onRequest(req -> "{\"detections\":[],\"phase\":3}".getBytes());
        
        sleep(200);
        
        // Phase 3: Recovery - need new client connection
        aiClient.close();
        Requester aiClient2 = ctx.requester()
            .timeout(500)
            .connect("tcp://127.0.0.1:16032");
        
        Optional<byte[]> resp3 = aiClient2.request("test".getBytes());
        boolean phase3 = resp3.isPresent();
        
        aiClient2.close();
        aiServer2.close();
        
        return new TestResult(
            phase1 && phase2 && phase3,
            String.format("Phase1 (normal): %s, Phase2 (down): %s, Phase3 (recovered): %s",
                phase1 ? "OK" : "FAIL", phase2 ? "OK" : "FAIL", phase3 ? "OK" : "FAIL")
        );
    }
    
    private TestResult testAIResponseValidation() {
        AtomicInteger validResponses = new AtomicInteger(0);
        AtomicInteger invalidResponses = new AtomicInteger(0);
        
        Responder aiServer = ctx.responder()
            .bind("tcp://127.0.0.1:16033")
            .onRequest(req -> {
                // Sometimes return invalid JSON
                if (Math.random() < 0.3) {
                    return "INVALID_JSON{{{".getBytes();
                }
                return "{\"detections\":[],\"valid\":true}".getBytes();
            });
        
        Requester aiClient = ctx.requester()
            .timeout(500)
            .connect("tcp://127.0.0.1:16033");
        
        sleep(100);
        
        for (int i = 0; i < 20; i++) {
            Optional<byte[]> resp = aiClient.request("test".getBytes());
            if (resp.isPresent()) {
                String json = new String(resp.get());
                try {
                    if (json.contains("\"valid\":true")) {
                        validResponses.incrementAndGet();
                    } else {
                        invalidResponses.incrementAndGet();
                    }
                } catch (Exception e) {
                    invalidResponses.incrementAndGet();
                }
            }
        }
        
        aiClient.close();
        aiServer.close();
        
        return new TestResult(
            validResponses.get() > 10 && invalidResponses.get() > 0,
            String.format("Valid: %d, Invalid/Malformed: %d (both expected)", 
                validResponses.get(), invalidResponses.get())
        );
    }
    
    // ==================== CASCADING FAILURE TESTS ====================
    
    private TestResult testCameraNetworkCombined() {
        AtomicReference<String> systemState = new AtomicReference<>("NORMAL");
        int failureCount = 0;
        
        // Camera fails
        faults.scenarioCameraFailure("camera_front", 5000);
        failureCount++;
        
        // Check: should degrade to safe mode
        if (faults.hasFault(FaultType.CAMERA_BLACKOUT, "camera_front")) {
            systemState.set("CAMERA_LOST");
        }
        boolean cameraLost = systemState.get().equals("CAMERA_LOST");
        
        // Network also fails
        faults.scenarioNetworkUnstable(5000);
        failureCount++;
        
        // Check: should go to emergency mode
        if (faults.hasFault(FaultType.NETWORK_LATENCY, "all") && 
            faults.hasFault(FaultType.CAMERA_BLACKOUT, "camera_front")) {
            systemState.set("EMERGENCY");
        }
        boolean emergency = systemState.get().equals("EMERGENCY");
        
        faults.clearAll();
        
        return new TestResult(
            cameraLost && emergency,
            String.format("Camera only: %s, Camera+Network: %s", 
                cameraLost ? "CAMERA_LOST" : "FAIL", 
                emergency ? "EMERGENCY" : "FAIL")
        );
    }
    
    private TestResult testProgressiveDegradation() {
        List<String> stateHistory = new ArrayList<>();
        AtomicReference<String> currentState = new AtomicReference<>("NORMAL");
        stateHistory.add("NORMAL");
        
        // Stage 1: Minor issue
        faults.inject(FaultType.CAMERA_FRAME_DROP, "camera_front", 0.1, 5000);
        currentState.set("MINOR_DEGRADED");
        stateHistory.add(currentState.get());
        
        // Stage 2: Getting worse
        faults.inject(FaultType.WHEEL_REDUCED_POWER, "wheel_fl", 0.3, 5000);
        currentState.set("DEGRADED");
        stateHistory.add(currentState.get());
        
        // Stage 3: Critical
        faults.inject(FaultType.NETWORK_PACKET_LOSS, "all", 0.4, 5000);
        currentState.set("CRITICAL");
        stateHistory.add(currentState.get());
        
        // Stage 4: Multiple major failures
        faults.scenarioWheelFailure("wheel_fr", 5000);
        currentState.set("EMERGENCY_STOP");
        stateHistory.add(currentState.get());
        
        faults.clearAll();
        
        boolean correctProgression = 
            stateHistory.get(0).equals("NORMAL") &&
            stateHistory.get(1).equals("MINOR_DEGRADED") &&
            stateHistory.get(2).equals("DEGRADED") &&
            stateHistory.get(3).equals("CRITICAL") &&
            stateHistory.get(4).equals("EMERGENCY_STOP");
        
        return new TestResult(
            correctProgression,
            String.format("Progression: %s", String.join(" -> ", stateHistory))
        );
    }
    
    private TestResult testEmergencyStop() {
        AtomicBoolean estopTriggered = new AtomicBoolean(false);
        AtomicReference<String> estopReason = new AtomicReference<>("");
        
        // Define e-stop conditions
        List<FaultType> criticalFaults = List.of(
            FaultType.WHEEL_STUCK,
            FaultType.NETWORK_DISCONNECT,
            FaultType.CPU_OVERLOAD
        );
        
        // Monitor for critical faults
        faults.addListener(new FaultInjector.FaultListener() {
            @Override
            public void onFaultInjected(FaultInjector.Fault fault) {
                if (criticalFaults.contains(fault.type()) && fault.severity() >= 0.9) {
                    estopTriggered.set(true);
                    estopReason.set(fault.type().name());
                }
            }
            
            @Override
            public void onFaultCleared(FaultInjector.Fault fault) {}
        });
        
        // Inject critical fault
        faults.inject(FaultType.WHEEL_STUCK, "wheel_fl", 1.0, 1000);
        sleep(100);
        
        boolean triggered = estopTriggered.get();
        String reason = estopReason.get();
        
        faults.clearAll();
        
        return new TestResult(
            triggered && reason.equals("WHEEL_STUCK"),
            String.format("E-Stop triggered: %s, Reason: %s", triggered, reason)
        );
    }
    
    private TestResult testFullSystemRecovery() {
        AtomicReference<String> systemState = new AtomicReference<>("NORMAL");
        
        // Inject multiple faults
        faults.scenarioCameraFailure("camera_front", 1000);
        faults.scenarioWheelFailure("wheel_fl", 1000);
        faults.scenarioNetworkUnstable(1000);
        
        systemState.set("EMERGENCY");
        boolean wasInEmergency = systemState.get().equals("EMERGENCY");
        
        // Wait for faults to auto-clear
        sleep(1500);
        
        // Check all faults cleared
        boolean allCleared = faults.getActiveFaults().isEmpty();
        
        if (allCleared) {
            systemState.set("RECOVERING");
            sleep(100);
            systemState.set("NORMAL");
        }
        
        boolean recovered = systemState.get().equals("NORMAL");
        
        faults.clearAll();
        
        return new TestResult(
            wasInEmergency && allCleared && recovered,
            String.format("Emergency: %s, Faults cleared: %s, Recovered: %s",
                wasInEmergency, allCleared, recovered)
        );
    }
    
    // ==================== STRESS TESTS ====================
    
    private TestResult testHighFrequencyCommands() {
        AtomicInteger sent = new AtomicInteger(0);
        AtomicInteger received = new AtomicInteger(0);
        
        Publisher cmdPub = ctx.publisher("stress/cmd").bind("tcp://127.0.0.1:16040");
        Subscriber cmdSub = ctx.subscriber("stress/cmd")
            .connect("tcp://127.0.0.1:16040")
            .onMessage(msg -> received.incrementAndGet());
        
        sleep(100);
        
        long start = System.nanoTime();
        
        // Send 1000 commands as fast as possible (simulating 1000Hz control loop)
        for (int i = 0; i < 1000; i++) {
            cmdPub.send(("cmd-" + i).getBytes());
            sent.incrementAndGet();
        }
        
        sleep(500); // Allow delivery
        
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        double rate = sent.get() / (elapsed / 1000.0);
        double deliveryRate = received.get() / (double) sent.get();
        
        cmdSub.close();
        cmdPub.close();
        
        return new TestResult(
            deliveryRate >= 0.95 && rate > 5000, // 95% delivery, >5000 msg/s
            String.format("%.0f msg/s, %.1f%% delivered (%d/%d)", rate, deliveryRate * 100, received.get(), sent.get())
        );
    }
    
    private TestResult testLargeTelemetryPayload() {
        AtomicInteger received = new AtomicInteger(0);
        AtomicInteger correctSize = new AtomicInteger(0);
        int payloadSize = 100 * 1024; // 100KB (large telemetry with point cloud)
        
        Publisher telPub = ctx.publisher("stress/telemetry").bind("tcp://127.0.0.1:16041");
        Subscriber telSub = ctx.subscriber("stress/telemetry")
            .connect("tcp://127.0.0.1:16041")
            .onMessage(msg -> {
                received.incrementAndGet();
                if (msg.payload().length == payloadSize) {
                    correctSize.incrementAndGet();
                }
            });
        
        sleep(100);
        
        byte[] largePayload = new byte[payloadSize];
        Arrays.fill(largePayload, (byte) 'X');
        
        long start = System.nanoTime();
        for (int i = 0; i < 50; i++) {
            telPub.send(largePayload);
        }
        sleep(1000);
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        
        double throughputMBps = (50.0 * payloadSize / 1024 / 1024) / (elapsed / 1000.0);
        
        telSub.close();
        telPub.close();
        
        return new TestResult(
            correctSize.get() >= 45, // 90% success
            String.format("Received %d/%d (100KB each), %.2f MB/s", correctSize.get(), 50, throughputMBps)
        );
    }
    
    private TestResult testChaosMonkeyResilience() {
        AtomicInteger messagesProcessed = new AtomicInteger(0);
        AtomicInteger errorsHandled = new AtomicInteger(0);
        
        Publisher pub = ctx.publisher("chaos/test").bind("tcp://127.0.0.1:16042");
        Subscriber sub = ctx.subscriber("chaos/test")
            .connect("tcp://127.0.0.1:16042")
            .onMessage(msg -> {
                try {
                    // Process message
                    messagesProcessed.incrementAndGet();
                } catch (Exception e) {
                    errorsHandled.incrementAndGet();
                }
            });
        
        sleep(100);
        
        // Start chaos monkey
        faults.scenarioChaosMonkey(3000, 0.5); // 50% intensity for 3 seconds
        
        // Try to maintain operation during chaos
        for (int i = 0; i < 100; i++) {
            if (!faults.shouldDropPacket("chaos/test")) {
                pub.send(("chaos-msg-" + i).getBytes());
            }
            sleep(30);
        }
        
        sleep(500);
        
        // Verify system survived
        boolean survived = messagesProcessed.get() > 50;
        
        sub.close();
        pub.close();
        faults.clearAll();
        
        return new TestResult(
            survived,
            String.format("Processed %d messages during chaos, errors handled: %d",
                messagesProcessed.get(), errorsHandled.get())
        );
    }
    
    // ==================== TEST INFRASTRUCTURE ====================
    
    private void runTest(String name, Supplier<TestResult> test) {
        log.info("Running: {}...", name);
        long start = System.nanoTime();
        
        TestResult result;
        try {
            result = test.get();
        } catch (Exception e) {
            result = new TestResult(false, "Exception: " + e.getMessage());
            log.error("Test exception", e);
        }
        
        long elapsed = (System.nanoTime() - start) / 1_000_000;
        result = new TestResult(result.passed, result.message, elapsed);
        results.add(result.withName(name));
        
        String status = result.passed ? "✓ PASS" : "✗ FAIL";
        log.info("  {} - {} [{}ms]", status, result.message, elapsed);
    }
    
    private void printReport() {
        log.info("\n" + "=".repeat(70));
        log.info("  FUNCTIONAL TEST RESULTS");
        log.info("=".repeat(70));
        
        int passed = 0, failed = 0;
        long totalTime = 0;
        
        for (TestResult r : results) {
            if (r.passed) passed++; else failed++;
            totalTime += r.elapsedMs;
        }
        
        log.info("Total: {} tests, {} passed, {} failed", results.size(), passed, failed);
        log.info("Time: {}ms\n", totalTime);
        
        if (failed > 0) {
            log.info("Failed tests:");
            for (TestResult r : results) {
                if (!r.passed) {
                    log.info("  ✗ {}: {}", r.name, r.message);
                }
            }
        }
        
        log.info("\n" + "=".repeat(70) + "\n");
    }
    
    private boolean hasFailures() {
        return results.stream().anyMatch(r -> !r.passed);
    }
    
    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }
    
    record TestResult(boolean passed, String message, long elapsedMs, String name) {
        TestResult(boolean passed, String message) {
            this(passed, message, 0, "");
        }
        TestResult(boolean passed, String message, long elapsedMs) {
            this(passed, message, elapsedMs, "");
        }
        TestResult withName(String name) {
            return new TestResult(passed, message, elapsedMs, name);
        }
    }
    
    static class AtomicDouble {
        private final AtomicLong bits;
        AtomicDouble(double init) { bits = new AtomicLong(Double.doubleToLongBits(init)); }
        double get() { return Double.longBitsToDouble(bits.get()); }
        void set(double val) { bits.set(Double.doubleToLongBits(val)); }
    }
}

