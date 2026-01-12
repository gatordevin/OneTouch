package com.onetouch.robot.testing;

import com.onetouch.proto.WheelCommand;
import com.onetouch.proto.WheelFeedback;
import com.onetouch.proto.DriveTelemetry;
import com.onetouch.robot.DriveConfig;
import com.onetouch.robot.Joystick;
import com.onetouch.robot.WheelCommand.SetVelocity;

import java.util.Random;

/**
 * Performance benchmarks for critical robot operations.
 * 
 * Measures:
 *   - Kinematics calculation time
 *   - Protobuf serialization/deserialization time
 *   - Joystick processing time
 *   - Memory usage
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.PerformanceBenchmark
 */
public class PerformanceBenchmark {
    
    private static final int WARMUP_ITERATIONS = 10_000;
    private static final int BENCHMARK_ITERATIONS = 100_000;
    
    public static void main(String[] args) throws Exception {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Performance Benchmarks                          ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        System.out.printf("Warmup: %,d iterations%n", WARMUP_ITERATIONS);
        System.out.printf("Benchmark: %,d iterations%n", BENCHMARK_ITERATIONS);
        System.out.println();
        
        // Force GC before starting
        System.gc();
        Thread.sleep(500);
        
        benchmarkKinematics();
        benchmarkProtobufSerialization();
        benchmarkProtobufDeserialization();
        benchmarkJoystickProcessing();
        benchmarkMemoryAllocation();
        
        System.out.println("\n══════════════════════════════════════════════════════════════");
        System.out.println("Benchmarks complete!");
        System.out.println("══════════════════════════════════════════════════════════════");
    }
    
    private static void benchmarkKinematics() {
        section("Kinematics: velocityToWheelRps()");
        
        DriveConfig config = DriveConfig.create("bench")
            .trackWidth(0.4f)
            .wheelRadius(0.08f)
            .maxWheelRps(10f)
            .build();
        
        // Warmup
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            config.velocityToWheelRps(1.0f, 0.5f);
        }
        
        // Benchmark
        long start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            config.velocityToWheelRps(1.0f, 0.5f);
        }
        long elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
        
        // Reverse direction
        section("Kinematics: wheelRpsToVelocity()");
        
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            config.wheelRpsToVelocity(5.0f, 5.5f);
        }
        
        start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            config.wheelRpsToVelocity(5.0f, 5.5f);
        }
        elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
    }
    
    private static void benchmarkProtobufSerialization() {
        section("Protobuf: WheelCommand serialization");
        
        WheelCommand cmd = WheelCommand.newBuilder()
            .setCommandId("bench-12345678")
            .setWheelId("left")
            .setTargetRps(5.5f)
            .setTimestamp(System.currentTimeMillis())
            .build();
        
        // Warmup
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            cmd.toByteArray();
        }
        
        // Benchmark
        long start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            cmd.toByteArray();
        }
        long elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
        System.out.printf("  Message size: %d bytes%n", cmd.toByteArray().length);
        
        // Larger message
        section("Protobuf: DriveTelemetry serialization");
        
        DriveTelemetry telem = DriveTelemetry.newBuilder()
            .setRobotId("bench-robot")
            .setX(1.5f)
            .setY(2.5f)
            .setTheta(0.785f)
            .setLinearVelocity(0.5f)
            .setAngularVelocity(0.2f)
            .setLeftWheel(WheelFeedback.newBuilder()
                .setWheelId("left")
                .setActualRps(5.0f)
                .setCurrent(1.5f)
                .setTemperature(35.0f)
                .build())
            .setRightWheel(WheelFeedback.newBuilder()
                .setWheelId("right")
                .setActualRps(5.2f)
                .setCurrent(1.6f)
                .setTemperature(36.0f)
                .build())
            .build();
        
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            telem.toByteArray();
        }
        
        start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            telem.toByteArray();
        }
        elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
        System.out.printf("  Message size: %d bytes%n", telem.toByteArray().length);
    }
    
    private static void benchmarkProtobufDeserialization() throws Exception {
        section("Protobuf: WheelCommand deserialization");
        
        byte[] cmdBytes = WheelCommand.newBuilder()
            .setCommandId("bench-12345678")
            .setWheelId("left")
            .setTargetRps(5.5f)
            .setTimestamp(System.currentTimeMillis())
            .build()
            .toByteArray();
        
        // Warmup
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            WheelCommand.parseFrom(cmdBytes);
        }
        
        // Benchmark
        long start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            WheelCommand.parseFrom(cmdBytes);
        }
        long elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
        
        // Larger message
        section("Protobuf: DriveTelemetry deserialization");
        
        byte[] telemBytes = DriveTelemetry.newBuilder()
            .setRobotId("bench-robot")
            .setX(1.5f)
            .setY(2.5f)
            .setTheta(0.785f)
            .setLinearVelocity(0.5f)
            .setAngularVelocity(0.2f)
            .setLeftWheel(WheelFeedback.newBuilder()
                .setWheelId("left")
                .setActualRps(5.0f)
                .build())
            .setRightWheel(WheelFeedback.newBuilder()
                .setWheelId("right")
                .setActualRps(5.2f)
                .build())
            .build()
            .toByteArray();
        
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            DriveTelemetry.parseFrom(telemBytes);
        }
        
        start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            DriveTelemetry.parseFrom(telemBytes);
        }
        elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
    }
    
    private static void benchmarkJoystickProcessing() {
        section("Joystick: Input processing");
        
        Joystick.Processor processor = new Joystick.Processor(Joystick.Config.defaults());
        Joystick.Input input = new Joystick.Input(0.3f, -0.7f, 0, 0, 0, 0, 0, 0);
        
        // Warmup
        for (int i = 0; i < WARMUP_ITERATIONS; i++) {
            processor.process(input);
        }
        
        // Benchmark
        long start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            processor.process(input);
        }
        long elapsed = System.nanoTime() - start;
        
        printResults(elapsed);
    }
    
    private static void benchmarkMemoryAllocation() {
        section("Memory: Allocation rate");
        
        DriveConfig config = DriveConfig.create("mem").build();
        
        // Force GC and get baseline
        System.gc();
        try { Thread.sleep(100); } catch (InterruptedException ignored) {}
        
        Runtime runtime = Runtime.getRuntime();
        long memBefore = runtime.totalMemory() - runtime.freeMemory();
        
        // Create many temporary objects (simulating a control loop)
        long start = System.nanoTime();
        for (int i = 0; i < BENCHMARK_ITERATIONS; i++) {
            // These are the allocations that happen in the control loop
            float[] rps = config.velocityToWheelRps(1.0f, 0.5f);
            WheelCommand cmd = WheelCommand.newBuilder()
                .setCommandId("cmd-" + i)
                .setWheelId("left")
                .setTargetRps(rps[0])
                .setTimestamp(System.currentTimeMillis())
                .build();
            byte[] bytes = cmd.toByteArray();
        }
        long elapsed = System.nanoTime() - start;
        
        long memAfter = runtime.totalMemory() - runtime.freeMemory();
        long memUsed = memAfter - memBefore;
        
        printResults(elapsed);
        System.out.printf("  Memory used: %,.0f KB%n", memUsed / 1024.0);
        System.out.printf("  Per iteration: %,.0f bytes%n", (double) memUsed / BENCHMARK_ITERATIONS);
    }
    
    // ==================== HELPERS ====================
    
    private static void section(String name) {
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println(name);
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
    }
    
    private static void printResults(long elapsedNanos) {
        double totalMs = elapsedNanos / 1_000_000.0;
        double perOpNs = (double) elapsedNanos / BENCHMARK_ITERATIONS;
        double opsPerSec = 1_000_000_000.0 / perOpNs;
        
        System.out.printf("  Total time:    %.2f ms%n", totalMs);
        System.out.printf("  Per operation: %.0f ns%n", perOpNs);
        System.out.printf("  Throughput:    %,.0f ops/sec%n", opsPerSec);
        
        // Check if performance is acceptable for 50Hz control loop (20ms period)
        // Each operation should take << 1ms
        if (perOpNs < 1_000_000) { // < 1ms
            System.out.println("  ✅ Acceptable for real-time control");
        } else {
            System.out.println("  ⚠️ May be too slow for real-time control");
        }
    }
}

