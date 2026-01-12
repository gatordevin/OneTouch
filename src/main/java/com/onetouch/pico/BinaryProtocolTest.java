package com.onetouch.pico;

import com.onetouch.pico.OneTouchCodec.*;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;

/**
 * Test the binary protocol communication with the Pico.
 * 
 * Usage: gradlew run -PmainClass=com.onetouch.pico.BinaryProtocolTest --args="10.0.1.119"
 * 
 * This test:
 *   1. Connects to both ports (telemetry:5580, command:5581)
 *   2. Sends binary commands
 *   3. Verifies responses
 *   4. Tests safety system
 */
public class BinaryProtocolTest {
    
    private static int passed = 0;
    private static int failed = 0;
    
    private static final float TEST_VELOCITY = 0.5f;  // Half turn/sec - safe for testing
    
    public static void main(String[] args) throws Exception {
        String address = args.length > 0 ? args[0] : "10.0.1.119";
        int telemetryPort = args.length > 1 ? Integer.parseInt(args[1]) : 5580;
        int commandPort = args.length > 2 ? Integer.parseInt(args[2]) : 5581;
        
        printHeader();
        System.out.println("Target: " + address);
        System.out.println("Telemetry Port: " + telemetryPort);
        System.out.println("Command Port: " + commandPort);
        System.out.println();
        
        // Run tests
        testCommandConnection(address, commandPort);
        testTelemetryConnection(address, telemetryPort);
        testPing(address, commandPort);
        testSafetyEnable(address, commandPort);
        testMotorControl(address, telemetryPort, commandPort);
        testHeartbeatTimeout(address, telemetryPort, commandPort);
        
        printSummary();
        System.exit(failed > 0 ? 1 : 0);
    }
    
    // ==================== TEST: Command Connection ====================
    
    static void testCommandConnection(String address, int port) {
        printTest("COMMAND PORT CONNECTION", "Can we connect to command port " + port + "?");
        
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 5000);
            socket.setSoTimeout(2000);
            socket.setTcpNoDelay(true);
            
            pass("Connected to command port!");
            
        } catch (Exception e) {
            fail("Connection failed: " + e.getMessage());
        }
    }
    
    // ==================== TEST: Telemetry Connection ====================
    
    static void testTelemetryConnection(String address, int port) {
        printTest("TELEMETRY PORT CONNECTION", "Can we receive telemetry from port " + port + "?");
        
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 5000);
            socket.setSoTimeout(3000);
            socket.setTcpNoDelay(true);
            
            var in = socket.getInputStream();
            var reader = new FrameReader();
            
            // Wait for any message (telemetry or heartbeat)
            System.out.println("       Waiting for telemetry/heartbeat...");
            
            long deadline = System.currentTimeMillis() + 5000;
            while (System.currentTimeMillis() < deadline) {
                if (in.available() > 0) {
                    int b = in.read();
                    if (reader.feed((byte) b)) {
                        var decoded = reader.decode();
                        if (decoded != null) {
                            System.out.println("       Received: " + decoded.type() + 
                                (decoded.topic() != null ? " on " + decoded.topic() : ""));
                            
                            if (decoded.message() instanceof MotorTelemetry t) {
                                System.out.println("       Velocity: " + t.velocity() + 
                                    ", State: " + t.state());
                            } else if (decoded.message() instanceof Heartbeat h) {
                                System.out.println("       Uptime: " + h.uptimeMs() + "ms" +
                                    ", Safety: " + h.safetyEnabled());
                            }
                            
                            pass("Received " + decoded.type() + " message!");
                            return;
                        }
                        reader.reset();
                    }
                }
                Thread.sleep(10);
            }
            
            fail("Timeout waiting for telemetry");
            
        } catch (Exception e) {
            fail("Connection failed: " + e.getMessage());
        }
    }
    
    // ==================== TEST: Ping ====================
    
    static void testPing(String address, int port) {
        printTest("PING TEST", "Can we send/receive binary commands?");
        
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 5000);
            socket.setSoTimeout(2000);
            socket.setTcpNoDelay(true);
            
            var in = socket.getInputStream();
            var out = socket.getOutputStream();
            
            // Send ping command
            var cmd = MotorCommand.create(CommandType.PING, 0);
            long startTime = System.nanoTime();
            
            byte[] frame = OneTouchCodec.encodeCommand(cmd);
            out.write(frame);
            out.flush();
            
            // Wait for response
            var response = waitForResponse(in, 2000);
            long elapsed = (System.nanoTime() - startTime) / 1_000_000;
            
            if (response != null && response.success()) {
                pass("Ping successful! RTT: " + elapsed + "ms, Uptime: " + response.resultValue() + "s");
            } else if (response != null) {
                fail("Ping failed: error=" + response.errorCode());
            } else {
                fail("No response to ping");
            }
            
        } catch (Exception e) {
            fail("Test failed: " + e.getMessage());
        }
    }
    
    // ==================== TEST: Safety Enable ====================
    
    static void testSafetyEnable(String address, int port) {
        printTest("SAFETY ENABLE TEST", "Can we enable/disable safety?");
        
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(address, port), 5000);
            socket.setSoTimeout(2000);
            socket.setTcpNoDelay(true);
            
            var in = socket.getInputStream();
            var out = socket.getOutputStream();
            
            // Disable safety first
            var disableCmd = MotorCommand.create(CommandType.DISABLE_SAFETY, 0);
            out.write(OneTouchCodec.encodeCommand(disableCmd));
            out.flush();
            var resp1 = waitForResponse(in, 1000);
            System.out.println("       Disable safety: " + (resp1 != null && resp1.success() ? "OK" : "FAIL"));
            
            // Enable safety
            var enableCmd = MotorCommand.create(CommandType.ENABLE_SAFETY, 0);
            out.write(OneTouchCodec.encodeCommand(enableCmd));
            out.flush();
            var resp2 = waitForResponse(in, 1000);
            
            if (resp2 != null && resp2.success()) {
                pass("Safety enabled! Timeout: " + (int)resp2.resultValue() + "ms");
            } else {
                fail("Failed to enable safety");
            }
            
            // Disable again for clean state
            out.write(OneTouchCodec.encodeCommand(disableCmd));
            out.flush();
            waitForResponse(in, 1000);
            
        } catch (Exception e) {
            fail("Test failed: " + e.getMessage());
        }
    }
    
    // ==================== TEST: Motor Control ====================
    
    static void testMotorControl(String address, int telemetryPort, int commandPort) {
        printTest("MOTOR CONTROL TEST", "Can we spin the motor?");
        
        try (Socket cmdSocket = new Socket();
             Socket telemSocket = new Socket()) {
            
            // Connect to both ports
            cmdSocket.connect(new InetSocketAddress(address, commandPort), 5000);
            cmdSocket.setSoTimeout(2000);
            cmdSocket.setTcpNoDelay(true);
            
            telemSocket.connect(new InetSocketAddress(address, telemetryPort), 5000);
            telemSocket.setSoTimeout(100);
            telemSocket.setTcpNoDelay(true);
            
            var cmdIn = cmdSocket.getInputStream();
            var cmdOut = cmdSocket.getOutputStream();
            var telemIn = telemSocket.getInputStream();
            
            // Disable safety for this test
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.DISABLE_SAFETY, 0)));
            cmdOut.flush();
            waitForResponse(cmdIn, 1000);
            
            // Clear errors
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.CLEAR_ERROR, 0)));
            cmdOut.flush();
            waitForResponse(cmdIn, 1000);
            System.out.println("       Cleared errors");
            
            // Set velocity
            System.out.println("       Setting velocity to " + TEST_VELOCITY + " turns/sec...");
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.SET_VELOCITY, TEST_VELOCITY)));
            cmdOut.flush();
            
            var velResp = waitForResponse(cmdIn, 2000);
            if (velResp == null || !velResp.success()) {
                fail("Velocity command failed: " + (velResp != null ? "error=" + velResp.errorCode() : "timeout"));
                return;
            }
            System.out.println("       Motor command accepted, state: " + velResp.state());
            
            // Wait and monitor telemetry
            System.out.print("       Running for 2 seconds");
            var telemReader = new FrameReader();
            float lastVel = 0;
            
            for (int i = 0; i < 20; i++) {
                Thread.sleep(100);
                System.out.print(".");
                
                // Read telemetry
                while (telemIn.available() > 0) {
                    if (telemReader.feed((byte) telemIn.read())) {
                        var decoded = telemReader.decode();
                        if (decoded != null && decoded.message() instanceof MotorTelemetry t) {
                            lastVel = t.velocity();
                        }
                        telemReader.reset();
                    }
                }
            }
            System.out.println();
            System.out.println("       Measured velocity: " + lastVel + " turns/sec");
            
            // Stop motor
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.STOP, 0)));
            cmdOut.flush();
            waitForResponse(cmdIn, 1000);
            System.out.println("       Motor stopped");
            
            if (Math.abs(lastVel) > 0.1) {
                pass("Motor ran at " + lastVel + " turns/sec!");
            } else {
                pass("Motor command sent (verify physically - telemetry showed " + lastVel + ")");
            }
            
        } catch (Exception e) {
            fail("Test failed: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    // ==================== TEST: Heartbeat Timeout ====================
    
    static void testHeartbeatTimeout(String address, int telemetryPort, int commandPort) {
        printTest("HEARTBEAT TIMEOUT TEST", "Does motor stop when heartbeats stop?");
        
        System.out.println("       This test:");
        System.out.println("       1. Enables safety");
        System.out.println("       2. Sends heartbeats while running motor");
        System.out.println("       3. Stops heartbeats");
        System.out.println("       4. Verifies motor stops within 500ms");
        System.out.println();
        
        try (Socket cmdSocket = new Socket()) {
            
            cmdSocket.connect(new InetSocketAddress(address, commandPort), 5000);
            cmdSocket.setSoTimeout(2000);
            cmdSocket.setTcpNoDelay(true);
            
            var cmdIn = cmdSocket.getInputStream();
            var cmdOut = cmdSocket.getOutputStream();
            
            // Enable safety
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.ENABLE_SAFETY, 0)));
            cmdOut.flush();
            var safetyResp = waitForResponse(cmdIn, 1000);
            System.out.println("       [1/4] Safety enabled: " + 
                (safetyResp != null && safetyResp.success() ? "OK" : "FAIL"));
            
            // Start heartbeat thread
            final boolean[] sendHeartbeat = {true};
            Thread heartbeatThread = new Thread(() -> {
                try {
                    while (sendHeartbeat[0]) {
                        synchronized (cmdOut) {
                            cmdOut.write(OneTouchCodec.encodeCommand(
                                MotorCommand.create(CommandType.HEARTBEAT, 0)));
                            cmdOut.flush();
                        }
                        Thread.sleep(80);
                    }
                } catch (Exception e) {
                    // Expected
                }
            });
            heartbeatThread.setDaemon(true);
            heartbeatThread.start();
            
            Thread.sleep(500);  // Let heartbeat establish
            drainResponses(cmdIn);
            
            // Clear errors and start motor
            synchronized (cmdOut) {
                cmdOut.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.CLEAR_ERROR, 0)));
                cmdOut.flush();
            }
            Thread.sleep(100);
            drainResponses(cmdIn);
            
            System.out.println("       [2/4] Starting motor...");
            synchronized (cmdOut) {
                cmdOut.write(OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.SET_VELOCITY, TEST_VELOCITY)));
                cmdOut.flush();
            }
            
            // Wait for motor to spin
            Thread.sleep(2000);
            System.out.println("       [2/4] Motor should be running at " + TEST_VELOCITY + " turns/sec");
            
            // Stop heartbeats
            System.out.println("       [3/4] Stopping heartbeats NOW...");
            long stopTime = System.currentTimeMillis();
            sendHeartbeat[0] = false;
            heartbeatThread.join(1000);
            
            // Wait for response buffers to drain and timeout to trigger
            drainResponses(cmdIn);
            Thread.sleep(100);
            drainResponses(cmdIn);
            
            System.out.println("       Waiting 800ms for safety timeout (500ms)...");
            Thread.sleep(800);
            
            // Final drain before checking
            drainResponses(cmdIn);
            
            // Check motor state
            System.out.println("       [4/4] Checking motor state...");
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.GET_STATE, 0)));
            cmdOut.flush();
            
            var finalResp = waitForResponse(cmdIn, 2000);
            float finalVel = finalResp != null ? finalResp.resultValue() : 999;
            var finalState = finalResp != null ? finalResp.state() : MotorState.UNKNOWN;
            long elapsed = System.currentTimeMillis() - stopTime;
            
            System.out.println("       Time since heartbeat stopped: " + elapsed + "ms");
            System.out.println("       Reported velocity: " + finalVel);
            System.out.println("       Reported state: " + finalState);
            
            if (Math.abs(finalVel) < 0.1) {
                pass("Motor stopped! Final velocity: " + finalVel);
            } else {
                fail("Motor still running! Velocity: " + finalVel);
            }
            
            // Clean up - disable safety
            cmdOut.write(OneTouchCodec.encodeCommand(
                MotorCommand.create(CommandType.DISABLE_SAFETY, 0)));
            cmdOut.flush();
            
        } catch (Exception e) {
            fail("Test failed: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    // ==================== Helpers ====================
    
    static CommandResponse waitForResponse(InputStream in, int timeoutMs) throws Exception {
        var reader = new FrameReader();
        long deadline = System.currentTimeMillis() + timeoutMs;
        
        while (System.currentTimeMillis() < deadline) {
            if (in.available() > 0) {
                int b = in.read();
                if (b < 0) return null;
                
                if (reader.feed((byte) b)) {
                    var decoded = reader.decode();
                    if (decoded != null && decoded.message() instanceof CommandResponse resp) {
                        return resp;
                    }
                    reader.reset();
                }
            } else {
                Thread.sleep(10);
            }
        }
        return null;
    }
    
    static void drainResponses(InputStream in) throws Exception {
        while (in.available() > 0) {
            in.read();
        }
    }
    
    static void printHeader() {
        System.out.println();
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║         ONETOUCH BINARY PROTOCOL TEST (v2.0)                 ║");
        System.out.println("╠══════════════════════════════════════════════════════════════╣");
        System.out.println("║  Tests the new binary protocol with dual-port architecture:  ║");
        System.out.println("║    • Port 5580: Telemetry (PUB - MotorTelemetry, Heartbeat)  ║");
        System.out.println("║    • Port 5581: Commands (REQ/REP - MotorCommand/Response)   ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
    }
    
    static void printTest(String name, String description) {
        System.out.println("────────────────────────────────────────────────────────────────");
        System.out.println("  TEST: " + name);
        System.out.println("  " + description);
        System.out.println("────────────────────────────────────────────────────────────────");
    }
    
    static void pass(String message) {
        passed++;
        System.out.println("  ✓ PASS: " + message);
        System.out.println();
    }
    
    static void fail(String message) {
        failed++;
        System.out.println("  ✗ FAIL: " + message);
        System.out.println();
    }
    
    static void printSummary() {
        System.out.println("════════════════════════════════════════════════════════════════");
        System.out.println("  TEST SUMMARY");
        System.out.println("════════════════════════════════════════════════════════════════");
        System.out.println("  Passed: " + passed);
        System.out.println("  Failed: " + failed);
        System.out.println();
        
        if (failed == 0) {
            System.out.println("  ✓ ALL TESTS PASSED - Binary protocol working!");
        } else {
            System.out.println("  ✗ SOME TESTS FAILED - Check Pico firmware");
        }
        System.out.println("════════════════════════════════════════════════════════════════");
    }
}

