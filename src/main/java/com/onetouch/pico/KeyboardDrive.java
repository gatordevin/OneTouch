package com.onetouch.pico;

import com.onetouch.pico.OneTouchCodec.*;

import java.io.*;
import java.net.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Keyboard-controlled tank drive using the binary protocol.
 * 
 * Controls:
 *   W/S     - Both motors forward/backward (or single motor if only one connected)
 *   A/D     - Turn left/right (differential)
 *   Q/E     - Left motor only forward/backward
 *   I/K     - Right motor only forward/backward  
 *   SPACE   - Stop all motors
 *   +/-     - Increase/decrease speed
 *   ESC/X   - Exit
 * 
 * Run with one motor:
 *   gradlew run -PmainClass=com.onetouch.pico.KeyboardDrive --args="10.0.1.119"
 * 
 * Run with two motors:
 *   gradlew run -PmainClass=com.onetouch.pico.KeyboardDrive --args="10.0.1.119 10.0.1.120"
 */
public class KeyboardDrive {
    
    // Motor connections
    private static Motor leftMotor;
    private static Motor rightMotor;
    
    // Current state
    private static final AtomicReference<float[]> targetVelocity = new AtomicReference<>(new float[]{0, 0});
    private static volatile float maxSpeed = 1.0f;  // turns/sec
    private static volatile boolean running = true;
    private static volatile boolean safetyEnabled = false;
    
    public static void main(String[] args) {
        printBanner();
        
        if (args.length < 1) {
            System.out.println("Usage: KeyboardDrive <motor1-ip> [motor2-ip]");
            System.out.println();
            System.out.println("Examples:");
            System.out.println("  One motor:  KeyboardDrive 10.0.1.119");
            System.out.println("  Two motors: KeyboardDrive 10.0.1.119 10.0.1.120");
            return;
        }
        
        String motor1Ip = args[0];
        String motor2Ip = args.length > 1 ? args[1] : null;
        
        try {
            // Connect to motor(s)
            System.out.println("🔌 Connecting to motor(s)...\n");
            
            leftMotor = new Motor("LEFT", motor1Ip);
            if (!leftMotor.connect()) {
                System.out.println("❌ Failed to connect to left motor at " + motor1Ip);
                return;
            }
            System.out.println("✅ Left motor connected: " + motor1Ip);
            
            if (motor2Ip != null) {
                rightMotor = new Motor("RIGHT", motor2Ip);
                if (!rightMotor.connect()) {
                    System.out.println("⚠️ Failed to connect to right motor at " + motor2Ip);
                    System.out.println("   Continuing with single motor mode...");
                    rightMotor = null;
                } else {
                    System.out.println("✅ Right motor connected: " + motor2Ip);
                }
            }
            
            System.out.println();
            printControls();
            
            // Enable safety on all motors
            enableSafety();
            
            // Start heartbeat thread
            Thread heartbeatThread = new Thread(KeyboardDrive::heartbeatLoop, "heartbeat");
            heartbeatThread.setDaemon(true);
            heartbeatThread.start();
            
            // Start motor control thread
            Thread controlThread = new Thread(KeyboardDrive::controlLoop, "control");
            controlThread.setDaemon(true);
            controlThread.start();
            
            // Start telemetry display thread
            Thread telemetryThread = new Thread(KeyboardDrive::telemetryLoop, "telemetry");
            telemetryThread.setDaemon(true);
            telemetryThread.start();
            
            // Main keyboard input loop
            keyboardLoop();
            
        } catch (Exception e) {
            System.out.println("❌ Error: " + e.getMessage());
            e.printStackTrace();
        } finally {
            // Cleanup
            running = false;
            stopAllMotors();
            
            if (leftMotor != null) leftMotor.disconnect();
            if (rightMotor != null) rightMotor.disconnect();
            
            System.out.println("\n👋 Goodbye!");
        }
    }
    
    static void keyboardLoop() {
        try {
            // Set terminal to raw mode for immediate key input
            ProcessBuilder pb = new ProcessBuilder("cmd", "/c", "mode con: cols=120");
            pb.inheritIO().start().waitFor();
        } catch (Exception e) {
            // Ignore - works without it
        }
        
        System.out.println("\n🎮 Ready! Press keys to drive (no Enter needed)");
        System.out.println("   Press 'h' for help, 'x' to exit\n");
        
        try {
            BufferedReader reader = new BufferedReader(new InputStreamReader(System.in));
            
            while (running) {
                if (System.in.available() > 0 || reader.ready()) {
                    String line = reader.readLine();
                    if (line != null && !line.isEmpty()) {
                        processInput(line.toLowerCase().charAt(0));
                    }
                } else {
                    Thread.sleep(50);
                }
            }
        } catch (Exception e) {
            // Exit
        }
    }
    
    static void processInput(char key) {
        float[] vel = targetVelocity.get();
        float left = vel[0];
        float right = vel[1];
        
        switch (key) {
            // Forward/backward (both motors)
            case 'w' -> {
                left = maxSpeed;
                right = maxSpeed;
                System.out.println("⬆️  Forward");
            }
            case 's' -> {
                left = -maxSpeed;
                right = -maxSpeed;
                System.out.println("⬇️  Backward");
            }
            
            // Turn (differential)
            case 'a' -> {
                left = -maxSpeed * 0.7f;
                right = maxSpeed * 0.7f;
                System.out.println("↺  Turn Left");
            }
            case 'd' -> {
                left = maxSpeed * 0.7f;
                right = -maxSpeed * 0.7f;
                System.out.println("↻  Turn Right");
            }
            
            // Individual motor control
            case 'q' -> {
                left = maxSpeed;
                System.out.println("◀️  Left motor forward");
            }
            case 'z' -> {
                left = -maxSpeed;
                System.out.println("◀️  Left motor backward");
            }
            case 'e' -> {
                right = maxSpeed;
                System.out.println("▶️  Right motor forward");
            }
            case 'c' -> {
                right = -maxSpeed;
                System.out.println("▶️  Right motor backward");
            }
            
            // Stop
            case ' ', '0' -> {
                left = 0;
                right = 0;
                System.out.println("⏹️  STOP");
            }
            
            // Speed control
            case '+', '=' -> {
                maxSpeed = Math.min(3.0f, maxSpeed + 0.25f);
                System.out.printf("🔼 Speed: %.2f turns/sec%n", maxSpeed);
            }
            case '-', '_' -> {
                maxSpeed = Math.max(0.25f, maxSpeed - 0.25f);
                System.out.printf("🔽 Speed: %.2f turns/sec%n", maxSpeed);
            }
            
            // Safety toggle
            case 't' -> {
                safetyEnabled = !safetyEnabled;
                if (safetyEnabled) {
                    enableSafety();
                    System.out.println("🛡️  Safety ENABLED (motor stops if connection lost)");
                } else {
                    disableSafety();
                    System.out.println("⚠️  Safety DISABLED (motor keeps running if connection lost)");
                }
            }
            
            // Help
            case 'h' -> printControls();
            
            // Exit
            case 'x', 27 -> {
                System.out.println("👋 Exiting...");
                running = false;
            }
            
            default -> {
                // Ignore unknown keys
            }
        }
        
        targetVelocity.set(new float[]{left, right});
    }
    
    static void controlLoop() {
        float[] lastSent = {0, 0};
        
        while (running) {
            try {
                float[] target = targetVelocity.get();
                
                // Only send if changed
                if (target[0] != lastSent[0] || target[1] != lastSent[1]) {
                    // Send to left motor
                    if (leftMotor != null && leftMotor.isConnected()) {
                        leftMotor.setVelocity(target[0]);
                    }
                    
                    // Send to right motor (or mirror left if only one motor)
                    if (rightMotor != null && rightMotor.isConnected()) {
                        rightMotor.setVelocity(target[1]);
                    }
                    
                    lastSent[0] = target[0];
                    lastSent[1] = target[1];
                }
                
                Thread.sleep(50);  // 20Hz control rate
                
            } catch (Exception e) {
                if (running) {
                    System.out.println("⚠️ Control error: " + e.getMessage());
                }
            }
        }
    }
    
    static void heartbeatLoop() {
        while (running) {
            try {
                if (safetyEnabled) {
                    if (leftMotor != null && leftMotor.isConnected()) {
                        leftMotor.sendHeartbeat();
                    }
                    if (rightMotor != null && rightMotor.isConnected()) {
                        rightMotor.sendHeartbeat();
                    }
                }
                Thread.sleep(80);  // ~12Hz heartbeat
            } catch (Exception e) {
                // Ignore
            }
        }
    }
    
    static void telemetryLoop() {
        while (running) {
            try {
                StringBuilder sb = new StringBuilder();
                sb.append("\r📊 ");
                
                if (leftMotor != null) {
                    sb.append(String.format("L: %.2f ", leftMotor.getLastVelocity()));
                }
                if (rightMotor != null) {
                    sb.append(String.format("R: %.2f ", rightMotor.getLastVelocity()));
                }
                sb.append(String.format("| Max: %.2f t/s | Safety: %s    ", 
                    maxSpeed, safetyEnabled ? "ON" : "OFF"));
                
                System.out.print(sb);
                
                Thread.sleep(200);  // 5Hz display update
            } catch (Exception e) {
                // Ignore
            }
        }
    }
    
    static void enableSafety() {
        safetyEnabled = true;
        if (leftMotor != null) leftMotor.enableSafety();
        if (rightMotor != null) rightMotor.enableSafety();
    }
    
    static void disableSafety() {
        safetyEnabled = false;
        if (leftMotor != null) leftMotor.disableSafety();
        if (rightMotor != null) rightMotor.disableSafety();
    }
    
    static void stopAllMotors() {
        targetVelocity.set(new float[]{0, 0});
        if (leftMotor != null) leftMotor.setVelocity(0);
        if (rightMotor != null) rightMotor.setVelocity(0);
    }
    
    static void printBanner() {
        System.out.println();
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║           🎮 KEYBOARD TANK DRIVE CONTROLLER 🎮               ║");
        System.out.println("║                                                              ║");
        System.out.println("║   Control your motors with keyboard!                         ║");
        System.out.println("║   Uses OneTouch binary protocol (dual-port)                  ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
    }
    
    static void printControls() {
        System.out.println("╔════════════════════════════════════════════╗");
        System.out.println("║              KEYBOARD CONTROLS             ║");
        System.out.println("╠════════════════════════════════════════════╣");
        System.out.println("║   W        - Forward (both motors)         ║");
        System.out.println("║   S        - Backward (both motors)        ║");
        System.out.println("║   A        - Turn left (spin)              ║");
        System.out.println("║   D        - Turn right (spin)             ║");
        System.out.println("║                                            ║");
        System.out.println("║   Q/Z      - Left motor forward/backward   ║");
        System.out.println("║   E/C      - Right motor forward/backward  ║");
        System.out.println("║                                            ║");
        System.out.println("║   SPACE    - STOP all motors               ║");
        System.out.println("║   +/-      - Increase/decrease max speed   ║");
        System.out.println("║   T        - Toggle safety mode            ║");
        System.out.println("║   H        - Show this help                ║");
        System.out.println("║   X        - Exit                          ║");
        System.out.println("╚════════════════════════════════════════════╝");
        System.out.println();
    }
    
    // ==================== Motor Connection ====================
    
    static class Motor {
        private final String name;
        private final String ip;
        private static final int COMMAND_PORT = 5581;
        
        private Socket socket;
        private OutputStream out;
        private InputStream in;
        private volatile float lastVelocity = 0;
        private volatile boolean connected = false;
        
        Motor(String name, String ip) {
            this.name = name;
            this.ip = ip;
        }
        
        boolean connect() {
            try {
                socket = new Socket();
                socket.connect(new InetSocketAddress(ip, COMMAND_PORT), 5000);
                socket.setSoTimeout(2000);
                socket.setTcpNoDelay(true);
                out = socket.getOutputStream();
                in = socket.getInputStream();
                connected = true;
                
                // Clear any startup messages
                Thread.sleep(100);
                while (in.available() > 0) in.read();
                
                return true;
            } catch (Exception e) {
                return false;
            }
        }
        
        void disconnect() {
            connected = false;
            try {
                if (socket != null) socket.close();
            } catch (Exception e) {
                // Ignore
            }
        }
        
        boolean isConnected() {
            return connected && socket != null && socket.isConnected();
        }
        
        void setVelocity(float velocity) {
            if (!isConnected()) return;
            
            try {
                byte[] cmd = OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.SET_VELOCITY, velocity));
                out.write(cmd);
                out.flush();
                lastVelocity = velocity;
                
                // Drain response
                Thread.sleep(10);
                while (in.available() > 0) in.read();
                
            } catch (Exception e) {
                connected = false;
            }
        }
        
        void sendHeartbeat() {
            if (!isConnected()) return;
            
            try {
                byte[] cmd = OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.HEARTBEAT, 0));
                out.write(cmd);
                out.flush();
                
                // Drain response
                while (in.available() > 0) in.read();
                
            } catch (Exception e) {
                // Ignore heartbeat failures
            }
        }
        
        void enableSafety() {
            if (!isConnected()) return;
            
            try {
                byte[] cmd = OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.ENABLE_SAFETY, 0));
                out.write(cmd);
                out.flush();
                Thread.sleep(50);
                while (in.available() > 0) in.read();
            } catch (Exception e) {
                // Ignore
            }
        }
        
        void disableSafety() {
            if (!isConnected()) return;
            
            try {
                byte[] cmd = OneTouchCodec.encodeCommand(
                    MotorCommand.create(CommandType.DISABLE_SAFETY, 0));
                out.write(cmd);
                out.flush();
                Thread.sleep(50);
                while (in.available() > 0) in.read();
            } catch (Exception e) {
                // Ignore
            }
        }
        
        float getLastVelocity() {
            return lastVelocity;
        }
    }
}

