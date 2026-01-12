package com.onetouch.robot.testing;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Requester;
import com.onetouch.proto.WheelCommand;
import com.onetouch.proto.WheelFeedback;

import java.util.ArrayList;
import java.util.List;

/**
 * Network diagnostic tool for testing Arduino connectivity.
 * 
 * Tests:
 *   - Connection to each Arduino
 *   - Round-trip latency
 *   - Packet loss
 *   - Protobuf serialization
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.NetworkDiagnostic
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.NetworkDiagnostic -Pargs="192.168.1.101 192.168.1.102"
 */
public class NetworkDiagnostic {
    
    public static void main(String[] args) {
        String leftHost = args.length > 0 ? args[0] : "localhost";
        String rightHost = args.length > 1 ? args[1] : "localhost";
        int leftPort = 5000;
        int rightPort = args.length > 1 ? 5000 : 5001;  // Same port if different hosts
        
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Network Diagnostic Tool                         ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        
        OneTouchContext ctx = OneTouchContext.create();
        
        try {
            // Test left Arduino
            System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            System.out.printf("Testing LEFT Arduino: %s:%d%n", leftHost, leftPort);
            System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            testArduino(ctx, "left", leftHost, leftPort);
            
            System.out.println();
            
            // Test right Arduino
            System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            System.out.printf("Testing RIGHT Arduino: %s:%d%n", rightHost, rightPort);
            System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            testArduino(ctx, "right", rightHost, rightPort);
            
            System.out.println();
            System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
            System.out.println("Diagnostic complete!");
            
        } finally {
            ctx.close();
        }
    }
    
    private static void testArduino(OneTouchContext ctx, String wheelId, String host, int port) {
        String endpoint = String.format("tcp://%s:%d", host, port);
        
        // Test 1: Connection
        System.out.println("\n[1] Connection Test");
        Requester req = null;
        try {
            req = ctx.requester()
                .timeout(2000)
                .retries(1)
                .connect(endpoint);
            System.out.println("    ✅ Socket created");
        } catch (Exception e) {
            System.out.println("    ❌ Failed to create socket: " + e.getMessage());
            return;
        }
        
        // Test 2: Single request
        System.out.println("\n[2] Single Request Test");
        WheelCommand cmd = WheelCommand.newBuilder()
            .setCommandId("test-1")
            .setWheelId(wheelId)
            .setTargetRps(0)
            .setTimestamp(System.currentTimeMillis())
            .build();
        
        long start = System.nanoTime();
        var response = req.request(cmd.toByteArray());
        long latency = (System.nanoTime() - start) / 1_000_000;
        
        if (response.isPresent()) {
            System.out.printf("    ✅ Response received in %d ms%n", latency);
            try {
                WheelFeedback feedback = WheelFeedback.parseFrom(response.get());
                System.out.printf("    ✅ Protobuf valid (wheel=%s, rps=%.2f)%n", 
                    feedback.getWheelId(), feedback.getActualRps());
            } catch (Exception e) {
                System.out.println("    ⚠️ Response not valid protobuf: " + e.getMessage());
            }
        } else {
            System.out.printf("    ❌ No response (timeout after 2000ms)%n");
            return;
        }
        
        // Test 3: Latency test (10 requests)
        System.out.println("\n[3] Latency Test (10 requests)");
        List<Long> latencies = new ArrayList<>();
        int failures = 0;
        
        for (int i = 0; i < 10; i++) {
            cmd = WheelCommand.newBuilder()
                .setCommandId("test-" + i)
                .setWheelId(wheelId)
                .setTargetRps(0)
                .setTimestamp(System.currentTimeMillis())
                .build();
            
            start = System.nanoTime();
            response = req.request(cmd.toByteArray());
            latency = (System.nanoTime() - start) / 1_000_000;
            
            if (response.isPresent()) {
                latencies.add(latency);
            } else {
                failures++;
            }
        }
        
        if (!latencies.isEmpty()) {
            long min = latencies.stream().mapToLong(l -> l).min().orElse(0);
            long max = latencies.stream().mapToLong(l -> l).max().orElse(0);
            double avg = latencies.stream().mapToLong(l -> l).average().orElse(0);
            
            System.out.printf("    Min: %d ms%n", min);
            System.out.printf("    Max: %d ms%n", max);
            System.out.printf("    Avg: %.1f ms%n", avg);
            System.out.printf("    Lost: %d/%d (%.0f%%)%n", failures, 10, failures * 10.0);
            
            if (avg < 5) {
                System.out.println("    ✅ Excellent latency");
            } else if (avg < 20) {
                System.out.println("    ✅ Good latency");
            } else if (avg < 50) {
                System.out.println("    ⚠️ Acceptable latency");
            } else {
                System.out.println("    ❌ High latency - may affect control");
            }
        } else {
            System.out.println("    ❌ All requests failed");
        }
        
        // Test 4: Throughput test
        System.out.println("\n[4] Throughput Test (50Hz for 1 second)");
        int sent = 0;
        int received = 0;
        long testStart = System.currentTimeMillis();
        
        while (System.currentTimeMillis() - testStart < 1000) {
            cmd = WheelCommand.newBuilder()
                .setCommandId("throughput-" + sent)
                .setWheelId(wheelId)
                .setTargetRps(0)
                .setTimestamp(System.currentTimeMillis())
                .build();
            
            sent++;
            response = req.request(cmd.toByteArray());
            if (response.isPresent()) {
                received++;
            }
            
            // Target 50Hz = 20ms per request
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                break;
            }
        }
        
        System.out.printf("    Sent: %d%n", sent);
        System.out.printf("    Received: %d%n", received);
        System.out.printf("    Rate: %.1f Hz%n", received / 1.0);
        
        if (received >= 45) {
            System.out.println("    ✅ Can sustain 50Hz control loop");
        } else if (received >= 30) {
            System.out.println("    ⚠️ May struggle at 50Hz, consider 30Hz");
        } else {
            System.out.println("    ❌ Cannot sustain required rate");
        }
        
        req.close();
    }
}



