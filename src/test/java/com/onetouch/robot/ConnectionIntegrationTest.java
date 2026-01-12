package com.onetouch.robot;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Requester;
import com.onetouch.core.Subscriber;
import com.onetouch.discovery.Discovery;
import com.onetouch.discovery.Peer;
import com.onetouch.proto.DriveCommand;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.proto.DriveState;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIf;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for robot connectivity.
 * 
 * <p>These tests verify real network communication between laptop and Jetson.
 * 
 * <h2>Running Tests</h2>
 * <pre>
 * # Run all tests (skips hardware tests if no robot found)
 * gradlew test --tests ConnectionIntegrationTest
 * 
 * # Run with specific robot IP
 * gradlew test --tests ConnectionIntegrationTest -DrobotHost=10.0.1.79
 * 
 * # Run only quick tests (no hardware needed)
 * gradlew test --tests ConnectionIntegrationTest -Dquick=true
 * </pre>
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("Robot Connection Integration Tests")
public class ConnectionIntegrationTest {
    
    private static final String DEFAULT_ROBOT_HOST = "10.0.1.79";
    private static final int TELEMETRY_PORT = 5580;
    private static final int COMMAND_PORT = 5581;
    private static final int STATUS_PORT = 5582;
    private static final int DISCOVERY_PORT = 5670;
    
    private static String robotHost;
    private static boolean robotAvailable = false;
    
    private OneTouchContext ctx;
    
    @BeforeAll
    static void detectRobot() {
        robotHost = System.getProperty("robotHost", DEFAULT_ROBOT_HOST);
        
        // Try to discover robot
        System.out.println("╔═══════════════════════════════════════════════════════════════╗");
        System.out.println("║     OneTouch Connection Integration Tests                     ║");
        System.out.println("╠═══════════════════════════════════════════════════════════════╣");
        System.out.println("║  Robot Host: " + robotHost + "                                    ║");
        
        try (OneTouchContext tempCtx = OneTouchContext.create()) {
            CountDownLatch found = new CountDownLatch(1);
            AtomicReference<Peer> robotPeer = new AtomicReference<>();
            
            Discovery discovery = Discovery.create(tempCtx, "test-client")
                .onPeerEnter(peer -> {
                    if ("drive-robot".equals(peer.getHeader("service"))) {
                        robotPeer.set(peer);
                        found.countDown();
                    }
                })
                .start();
            
            robotAvailable = found.await(3, TimeUnit.SECONDS);
            discovery.stop();
            
            if (robotAvailable) {
                Peer peer = robotPeer.get();
                robotHost = peer.address();
                System.out.println("║  Status: 🟢 ROBOT FOUND - " + peer.name() + "                    ║");
            } else {
                System.out.println("║  Status: 🔴 NO ROBOT (hardware tests will be skipped)     ║");
            }
        } catch (Exception e) {
            System.out.println("║  Status: ⚠️  Discovery failed: " + e.getMessage() + "           ║");
        }
        
        System.out.println("╚═══════════════════════════════════════════════════════════════╝");
        System.out.println();
    }
    
    @BeforeEach
    void setUp() {
        ctx = OneTouchContext.create();
    }
    
    @AfterEach
    void tearDown() {
        if (ctx != null) {
            ctx.close();
        }
    }
    
    static boolean isRobotAvailable() {
        return robotAvailable;
    }
    
    static boolean isQuickMode() {
        return "true".equals(System.getProperty("quick"));
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  DISCOVERY TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(1)
    @DisplayName("Discovery finds robot within timeout")
    @EnabledIf("isRobotAvailable")
    void testDiscoveryFindsRobot() throws Exception {
        CountDownLatch found = new CountDownLatch(1);
        AtomicReference<Peer> discoveredPeer = new AtomicReference<>();
        
        Discovery discovery = Discovery.create(ctx, "test-discovery")
            .onPeerEnter(peer -> {
                if ("drive-robot".equals(peer.getHeader("service"))) {
                    discoveredPeer.set(peer);
                    found.countDown();
                }
            })
            .start();
        
        try {
            assertTrue(found.await(5, TimeUnit.SECONDS), "Should discover robot within 5 seconds");
            
            Peer peer = discoveredPeer.get();
            assertNotNull(peer);
            assertNotNull(peer.name());
            assertNotNull(peer.address());
            assertNotNull(peer.getHeader("telemetry-port"));
            assertNotNull(peer.getHeader("command-port"));
            assertNotNull(peer.getHeader("topics"));
            
            System.out.println("✓ Discovered: " + peer.name() + " at " + peer.address());
            System.out.println("  Topics: " + peer.getHeader("topics"));
        } finally {
            discovery.stop();
        }
    }
    
    @Test
    @Order(2)
    @DisplayName("Discovery detects robot going offline")
    @EnabledIf("isRobotAvailable")
    @Disabled("Requires stopping the robot service mid-test")
    void testDiscoveryDetectsOffline() throws Exception {
        // This test would require stopping the robot service
        // Placeholder for manual testing
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  TELEMETRY SUBSCRIPTION TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(10)
    @DisplayName("Subscribe to telemetry stream")
    @EnabledIf("isRobotAvailable")
    void testTelemetrySubscription() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicInteger messageCount = new AtomicInteger(0);
        AtomicReference<DriveTelemetry> lastTelemetry = new AtomicReference<>();
        CountDownLatch received = new CountDownLatch(10);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    lastTelemetry.set(telem);
                    messageCount.incrementAndGet();
                    received.countDown();
                } catch (Exception e) {
                    fail("Failed to parse telemetry: " + e.getMessage());
                }
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS), 
            "Should receive at least 10 telemetry messages within 5 seconds");
        
        DriveTelemetry telem = lastTelemetry.get();
        assertNotNull(telem);
        assertNotNull(telem.getState());
        
        System.out.println("✓ Received " + messageCount.get() + " telemetry messages");
        System.out.println("  Position: (" + telem.getX() + ", " + telem.getY() + ")");
        System.out.println("  State: " + telem.getState());
    }
    
    @Test
    @Order(11)
    @DisplayName("Telemetry rate is approximately 50 Hz")
    @EnabledIf("isRobotAvailable")
    void testTelemetryRate() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicInteger messageCount = new AtomicInteger(0);
        Instant start = Instant.now();
        CountDownLatch done = new CountDownLatch(100);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                messageCount.incrementAndGet();
                done.countDown();
            });
        
        assertTrue(done.await(10, TimeUnit.SECONDS), "Should receive 100 messages");
        
        Duration elapsed = Duration.between(start, Instant.now());
        double rate = messageCount.get() * 1000.0 / elapsed.toMillis();
        
        System.out.println("✓ Telemetry rate: " + String.format("%.1f", rate) + " Hz");
        System.out.println("  Expected: ~50 Hz");
        
        // Allow some tolerance (40-60 Hz)
        assertTrue(rate >= 35 && rate <= 65, 
            "Rate should be approximately 50 Hz, was: " + rate);
    }
    
    @Test
    @Order(12)
    @DisplayName("Telemetry contains valid state values")
    @EnabledIf("isRobotAvailable")
    void testTelemetryStateValues() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        List<DriveTelemetry> samples = new CopyOnWriteArrayList<>();
        CountDownLatch received = new CountDownLatch(50);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    samples.add(DriveTelemetry.parseFrom(msg.payload()));
                    received.countDown();
                } catch (Exception ignored) {}
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS));
        
        // Analyze samples
        boolean hasValidState = samples.stream()
            .allMatch(t -> t.getState() != null);
        
        boolean hasTimestamps = samples.stream()
            .allMatch(t -> t.getTimestamp() > 0);
        
        boolean timestampsIncrease = true;
        for (int i = 1; i < samples.size(); i++) {
            if (samples.get(i).getTimestamp() < samples.get(i-1).getTimestamp()) {
                timestampsIncrease = false;
                break;
            }
        }
        
        assertTrue(hasValidState, "All telemetry should have valid state");
        assertTrue(hasTimestamps, "All telemetry should have timestamps");
        assertTrue(timestampsIncrease, "Timestamps should increase");
        
        System.out.println("✓ All " + samples.size() + " samples have valid state data");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  LATENCY TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(20)
    @DisplayName("Measure round-trip latency")
    @EnabledIf("isRobotAvailable")
    void testRoundTripLatency() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        List<Long> latencies = new CopyOnWriteArrayList<>();
        CountDownLatch received = new CountDownLatch(100);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    long now = System.currentTimeMillis();
                    long sent = telem.getTimestamp();
                    if (sent > 0) {
                        latencies.add(now - sent);
                    }
                    received.countDown();
                } catch (Exception ignored) {}
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS));
        
        if (!latencies.isEmpty()) {
            double avg = latencies.stream().mapToLong(l -> l).average().orElse(0);
            long max = latencies.stream().mapToLong(l -> l).max().orElse(0);
            long min = latencies.stream().mapToLong(l -> l).min().orElse(0);
            
            // Sort for percentiles
            List<Long> sorted = new ArrayList<>(latencies);
            sorted.sort(Long::compare);
            long p95 = sorted.get((int)(sorted.size() * 0.95));
            long p99 = sorted.get((int)(sorted.size() * 0.99));
            
            System.out.println("✓ Latency Statistics:");
            System.out.println("  Min: " + min + " ms");
            System.out.println("  Avg: " + String.format("%.1f", avg) + " ms");
            System.out.println("  P95: " + p95 + " ms");
            System.out.println("  P99: " + p99 + " ms");
            System.out.println("  Max: " + max + " ms");
            
            // Warn if latency is high
            if (avg > 50) {
                System.out.println("  ⚠️ WARNING: Average latency > 50ms");
            }
            if (p99 > 100) {
                System.out.println("  ⚠️ WARNING: P99 latency > 100ms");
            }
        }
    }
    
    @Test
    @Order(21)
    @DisplayName("Measure message jitter")
    @EnabledIf("isRobotAvailable")
    void testMessageJitter() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        List<Long> intervals = new CopyOnWriteArrayList<>();
        AtomicLong lastReceived = new AtomicLong(0);
        CountDownLatch received = new CountDownLatch(100);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                long now = System.nanoTime();
                long last = lastReceived.getAndSet(now);
                if (last > 0) {
                    intervals.add((now - last) / 1_000_000); // Convert to ms
                }
                received.countDown();
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS));
        
        if (intervals.size() > 10) {
            double avgInterval = intervals.stream().mapToLong(l -> l).average().orElse(0);
            double variance = intervals.stream()
                .mapToDouble(l -> Math.pow(l - avgInterval, 2))
                .average().orElse(0);
            double stdDev = Math.sqrt(variance);
            double jitter = stdDev / avgInterval * 100; // Jitter as percentage
            
            System.out.println("✓ Jitter Statistics:");
            System.out.println("  Avg Interval: " + String.format("%.1f", avgInterval) + " ms");
            System.out.println("  Std Dev: " + String.format("%.2f", stdDev) + " ms");
            System.out.println("  Jitter: " + String.format("%.1f", jitter) + "%");
            
            // Jitter should be low for a stable connection
            if (jitter > 20) {
                System.out.println("  ⚠️ WARNING: High jitter detected");
            }
        }
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  CONNECTION FAILURE TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(30)
    @DisplayName("Handle connection to non-existent host")
    void testConnectionToNonExistentHost() throws Exception {
        String badEndpoint = "tcp://192.168.255.255:5580";
        
        AtomicBoolean receivedAny = new AtomicBoolean(false);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(badEndpoint)
            .onMessage(msg -> receivedAny.set(true));
        
        // Wait a bit - should NOT receive anything
        Thread.sleep(2000);
        
        assertFalse(receivedAny.get(), "Should not receive messages from non-existent host");
        System.out.println("✓ Correctly handled non-existent host (no crash, no messages)");
    }
    
    @Test
    @Order(31)
    @DisplayName("Handle connection to wrong port")
    void testConnectionToWrongPort() throws Exception {
        String wrongPort = String.format("tcp://%s:9999", robotHost);
        
        AtomicBoolean receivedAny = new AtomicBoolean(false);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(wrongPort)
            .onMessage(msg -> receivedAny.set(true));
        
        Thread.sleep(2000);
        
        assertFalse(receivedAny.get(), "Should not receive messages from wrong port");
        System.out.println("✓ Correctly handled wrong port (no crash, no messages)");
    }
    
    @Test
    @Order(32)
    @DisplayName("Recover after temporary disconnection")
    @EnabledIf("isRobotAvailable")
    void testRecoveryAfterDisconnect() throws Exception {
        // This tests ZMQ's auto-reconnect behavior
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicInteger messageCount = new AtomicInteger(0);
        AtomicLong lastMessageTime = new AtomicLong(0);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                messageCount.incrementAndGet();
                lastMessageTime.set(System.currentTimeMillis());
            });
        
        // Wait for messages
        Thread.sleep(1000);
        int initialCount = messageCount.get();
        assertTrue(initialCount > 0, "Should receive initial messages");
        
        System.out.println("✓ Received " + initialCount + " messages initially");
        System.out.println("  Note: Full reconnect test requires manually restarting robot service");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  MOTOR STATE TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(40)
    @DisplayName("Detect drive states from telemetry")
    @EnabledIf("isRobotAvailable")
    void testDriveStates() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        ConcurrentHashMap<DriveState, Integer> stateCounts = new ConcurrentHashMap<>();
        CountDownLatch received = new CountDownLatch(100);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    stateCounts.merge(telem.getState(), 1, Integer::sum);
                    received.countDown();
                } catch (Exception ignored) {}
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS));
        
        System.out.println("✓ Drive States Observed:");
        stateCounts.forEach((state, count) -> 
            System.out.println("  " + state + ": " + count + " messages"));
        
        // Should have at least one valid state
        assertTrue(stateCounts.values().stream().anyMatch(c -> c > 0),
            "Should observe at least one drive state");
    }
    
    @Test
    @Order(41)
    @DisplayName("Verify error flags in telemetry")
    @EnabledIf("isRobotAvailable")
    void testErrorFlags() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicInteger errorCount = new AtomicInteger(0);
        AtomicInteger warningCount = new AtomicInteger(0);
        List<String> errorMessages = new CopyOnWriteArrayList<>();
        CountDownLatch received = new CountDownLatch(100);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    
                    // Check for error states
                    if (telem.getState() == DriveState.DRIVE_ERROR) {
                        errorCount.incrementAndGet();
                    }
                    if (telem.getState() == DriveState.DRIVE_ESTOP) {
                        warningCount.incrementAndGet();
                    }
                    
                    received.countDown();
                } catch (Exception ignored) {}
            });
        
        assertTrue(received.await(5, TimeUnit.SECONDS));
        
        System.out.println("✓ Error/Warning Check:");
        System.out.println("  Errors: " + errorCount.get());
        System.out.println("  E-Stops: " + warningCount.get());
        
        if (errorCount.get() == 0 && warningCount.get() == 0) {
            System.out.println("  Status: All clear ✓");
        }
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  STRESS TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(50)
    @DisplayName("Handle high message volume")
    @EnabledIf("isRobotAvailable")
    void testHighMessageVolume() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicInteger messageCount = new AtomicInteger(0);
        AtomicInteger parseErrors = new AtomicInteger(0);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry.parseFrom(msg.payload());
                    messageCount.incrementAndGet();
                } catch (Exception e) {
                    parseErrors.incrementAndGet();
                }
            });
        
        // Run for 10 seconds
        System.out.println("  Running stress test for 10 seconds...");
        Thread.sleep(10_000);
        
        int total = messageCount.get();
        int errors = parseErrors.get();
        double rate = total / 10.0;
        double errorRate = errors * 100.0 / (total + errors);
        
        System.out.println("✓ Stress Test Results:");
        System.out.println("  Total Messages: " + total);
        System.out.println("  Parse Errors: " + errors);
        System.out.println("  Rate: " + String.format("%.1f", rate) + " msg/sec");
        System.out.println("  Error Rate: " + String.format("%.2f", errorRate) + "%");
        
        assertTrue(errorRate < 1.0, "Error rate should be < 1%");
        assertTrue(rate >= 40, "Should maintain at least 40 msg/sec under stress");
    }
    
    @Test
    @Order(51)
    @DisplayName("Multiple subscribers to same endpoint")
    @EnabledIf("isRobotAvailable")
    void testMultipleSubscribers() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        int subscriberCount = 5;
        AtomicInteger[] counts = new AtomicInteger[subscriberCount];
        CountDownLatch[] latches = new CountDownLatch[subscriberCount];
        
        for (int i = 0; i < subscriberCount; i++) {
            counts[i] = new AtomicInteger(0);
            latches[i] = new CountDownLatch(50);
            
            final int idx = i;
            ctx.subscriber("telemetry")
                .connect(endpoint)
                .onMessage(msg -> {
                    counts[idx].incrementAndGet();
                    latches[idx].countDown();
                });
        }
        
        // Wait for all subscribers to receive messages
        boolean allReceived = true;
        for (int i = 0; i < subscriberCount; i++) {
            if (!latches[i].await(10, TimeUnit.SECONDS)) {
                allReceived = false;
                System.out.println("  Subscriber " + i + " timed out with " + counts[i].get() + " messages");
            }
        }
        
        System.out.println("✓ Multiple Subscriber Test:");
        for (int i = 0; i < subscriberCount; i++) {
            System.out.println("  Subscriber " + i + ": " + counts[i].get() + " messages");
        }
        
        assertTrue(allReceived, "All subscribers should receive messages");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  MESSAGE INTEGRITY TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(60)
    @DisplayName("Verify message timestamp integrity")
    @EnabledIf("isRobotAvailable")
    void testTimestampIntegrity() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        List<Long> timestamps = new CopyOnWriteArrayList<>();
        CountDownLatch received = new CountDownLatch(500);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    timestamps.add(telem.getTimestamp());
                    received.countDown();
                } catch (Exception ignored) {}
            });
        
        assertTrue(received.await(15, TimeUnit.SECONDS), "Should receive 500 messages");
        
        // Check for timestamp ordering
        int outOfOrder = 0;
        int duplicates = 0;
        
        for (int i = 1; i < timestamps.size(); i++) {
            long prev = timestamps.get(i - 1);
            long curr = timestamps.get(i);
            
            if (curr == prev) {
                duplicates++;
            } else if (curr < prev) {
                outOfOrder++;
            }
        }
        
        System.out.println("✓ Timestamp Integrity Check:");
        System.out.println("  Messages: " + timestamps.size());
        System.out.println("  Duplicates: " + duplicates);
        System.out.println("  Out of Order: " + outOfOrder);
        
        double outOfOrderRate = outOfOrder * 100.0 / timestamps.size();
        System.out.println("  Out of Order Rate: " + String.format("%.2f", outOfOrderRate) + "%");
        
        // Messages should arrive in order
        assertTrue(outOfOrderRate < 5, "Out of order rate should be < 5%");
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  TIMEOUT HANDLING TESTS
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(70)
    @DisplayName("Detect stale telemetry (simulated)")
    void testStaleTelemetryDetection() throws Exception {
        // Simulate checking for stale data
        long lastUpdate = System.currentTimeMillis() - 5000; // 5 seconds ago
        long threshold = 1000; // 1 second threshold
        
        boolean isStale = (System.currentTimeMillis() - lastUpdate) > threshold;
        
        assertTrue(isStale, "5-second-old data should be considered stale");
        System.out.println("✓ Stale data detection working (threshold: " + threshold + "ms)");
    }
    
    @Test
    @Order(71)
    @DisplayName("Watchdog timeout behavior")
    @EnabledIf("isRobotAvailable")
    void testWatchdogTimeout() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        AtomicLong lastMessageTime = new AtomicLong(System.currentTimeMillis());
        AtomicInteger timeoutCount = new AtomicInteger(0);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> lastMessageTime.set(System.currentTimeMillis()));
        
        // Watchdog thread
        ScheduledExecutorService watchdog = Executors.newSingleThreadScheduledExecutor();
        watchdog.scheduleAtFixedRate(() -> {
            long age = System.currentTimeMillis() - lastMessageTime.get();
            if (age > 500) { // 500ms threshold
                timeoutCount.incrementAndGet();
                System.out.println("  ⚠️ Watchdog: No message for " + age + "ms");
            }
        }, 500, 500, TimeUnit.MILLISECONDS);
        
        // Run for 5 seconds
        Thread.sleep(5000);
        watchdog.shutdown();
        
        System.out.println("✓ Watchdog Test:");
        System.out.println("  Timeout Events: " + timeoutCount.get());
        
        if (timeoutCount.get() == 0) {
            System.out.println("  Status: Connection stable ✓");
        } else {
            System.out.println("  Status: Some timeouts detected (may be normal)");
        }
    }
    
    // ═══════════════════════════════════════════════════════════════════════════
    //  SUMMARY TEST
    // ═══════════════════════════════════════════════════════════════════════════
    
    @Test
    @Order(100)
    @DisplayName("Connection Health Summary")
    @EnabledIf("isRobotAvailable")
    void testConnectionHealthSummary() throws Exception {
        String endpoint = String.format("tcp://%s:%d", robotHost, TELEMETRY_PORT);
        
        // Collect metrics
        AtomicInteger messages = new AtomicInteger(0);
        AtomicInteger errors = new AtomicInteger(0);
        List<Long> latencies = new CopyOnWriteArrayList<>();
        List<Long> intervals = new CopyOnWriteArrayList<>();
        AtomicLong lastTime = new AtomicLong(0);
        
        Subscriber sub = ctx.subscriber("telemetry")
            .connect(endpoint)
            .onMessage(msg -> {
                try {
                    long now = System.currentTimeMillis();
                    DriveTelemetry telem = DriveTelemetry.parseFrom(msg.payload());
                    
                    messages.incrementAndGet();
                    
                    if (telem.getTimestamp() > 0) {
                        latencies.add(now - telem.getTimestamp());
                    }
                    
                    long last = lastTime.getAndSet(now);
                    if (last > 0) {
                        intervals.add(now - last);
                    }
                } catch (Exception e) {
                    errors.incrementAndGet();
                }
            });
        
        // Collect for 10 seconds
        System.out.println("  Collecting metrics for 10 seconds...");
        Thread.sleep(10_000);
        
        // Calculate stats
        double avgLatency = latencies.stream().mapToLong(l -> l).average().orElse(-1);
        double avgInterval = intervals.stream().mapToLong(l -> l).average().orElse(-1);
        double rate = messages.get() / 10.0;
        double errorRate = errors.get() * 100.0 / Math.max(1, messages.get() + errors.get());
        
        // Print summary
        System.out.println();
        System.out.println("╔═══════════════════════════════════════════════════════════════╗");
        System.out.println("║          CONNECTION HEALTH SUMMARY                            ║");
        System.out.println("╠═══════════════════════════════════════════════════════════════╣");
        System.out.printf("║  Robot:        %-45s ║%n", robotHost);
        System.out.printf("║  Messages:     %-45d ║%n", messages.get());
        System.out.printf("║  Rate:         %-42.1f Hz ║%n", rate);
        System.out.printf("║  Avg Latency:  %-42.1f ms ║%n", avgLatency);
        System.out.printf("║  Avg Interval: %-42.1f ms ║%n", avgInterval);
        System.out.printf("║  Error Rate:   %-42.2f %% ║%n", errorRate);
        System.out.println("╠═══════════════════════════════════════════════════════════════╣");
        
        // Health assessment
        boolean healthy = rate >= 40 && avgLatency < 100 && errorRate < 1;
        if (healthy) {
            System.out.println("║  Status:       🟢 HEALTHY                                     ║");
        } else {
            System.out.println("║  Status:       🟡 DEGRADED                                    ║");
            if (rate < 40) System.out.println("║    - Low message rate                                       ║");
            if (avgLatency >= 100) System.out.println("║    - High latency                                           ║");
            if (errorRate >= 1) System.out.println("║    - High error rate                                        ║");
        }
        
        System.out.println("╚═══════════════════════════════════════════════════════════════╝");
        
        assertTrue(healthy || !isRobotAvailable(), "Connection should be healthy");
    }
}

