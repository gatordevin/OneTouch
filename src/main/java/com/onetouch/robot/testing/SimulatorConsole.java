package com.onetouch.robot.testing;

import com.onetouch.robot.DriveRobot;

import java.util.Scanner;

/**
 * Interactive console for testing robot without hardware.
 * 
 * Runs mock Arduinos + robot + keyboard control all in one process.
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.SimulatorConsole
 */
public class SimulatorConsole {
    
    public static void main(String[] args) throws Exception {
        System.out.println("╔══════════════════════════════════════════════╗");
        System.out.println("║       OneTouch Robot Simulator Console       ║");
        System.out.println("╠══════════════════════════════════════════════╣");
        System.out.println("║  Test your robot code without hardware!      ║");
        System.out.println("╚══════════════════════════════════════════════╝");
        System.out.println();
        
        // Start mock Arduinos
        System.out.println("🔧 Starting mock Arduinos...");
        MockArduino leftArduino = new MockArduino("left", 5000);
        MockArduino rightArduino = new MockArduino("right", 5001);
        
        // Small delay to let them bind
        Thread.sleep(500);
        
        // Start robot (default ports are 5000/5001 which match our mock Arduinos)
        System.out.println("🤖 Starting robot...");
        DriveRobot robot = DriveRobot.connect("localhost", "localhost")
            .name("sim-robot")
            .wheels(0.4f, 0.08f)
            .go();
        
        // Add telemetry callback
        robot.onTelemetry(t -> {
            // Clear line and print status
            System.out.printf("\r📊 pos=(%.2f, %.2f) θ=%.1f° | v=%.2f m/s ω=%.2f rad/s | L=%.1f R=%.1f RPS    ",
                t.getX(), t.getY(), Math.toDegrees(t.getTheta()),
                t.getLinearVelocity(), t.getAngularVelocity(),
                t.hasLeftWheel() ? t.getLeftWheel().getActualRps() : 0,
                t.hasRightWheel() ? t.getRightWheel().getActualRps() : 0);
        });
        
        System.out.println();
        System.out.println("✅ Simulator ready!");
        System.out.println();
        System.out.println("┌─────────────────────────────────────┐");
        System.out.println("│  Controls:                          │");
        System.out.println("│    w     - Forward                  │");
        System.out.println("│    s     - Backward                 │");
        System.out.println("│    a     - Turn left                │");
        System.out.println("│    d     - Turn right               │");
        System.out.println("│    q/e   - Arc left/right           │");
        System.out.println("│    space - Stop                     │");
        System.out.println("│    r     - Reset position           │");
        System.out.println("│    +/-   - Adjust speed             │");
        System.out.println("│    x     - Exit                     │");
        System.out.println("└─────────────────────────────────────┘");
        System.out.println();
        
        Scanner scanner = new Scanner(System.in);
        float speed = 0.5f;
        float turnRate = 1.0f;
        
        boolean running = true;
        while (running) {
            System.out.print("\n> ");
            String line = scanner.nextLine().trim().toLowerCase();
            
            if (line.isEmpty()) continue;
            
            char cmd = line.charAt(0);
            switch (cmd) {
                case 'w' -> {
                    System.out.println("→ Forward " + speed + " m/s");
                    robot.forward(speed);
                }
                case 's' -> {
                    System.out.println("← Backward " + speed + " m/s");
                    robot.backward(speed);
                }
                case 'a' -> {
                    System.out.println("↺ Turn left " + turnRate + " rad/s");
                    robot.turnLeft(turnRate);
                }
                case 'd' -> {
                    System.out.println("↻ Turn right " + turnRate + " rad/s");
                    robot.turnRight(turnRate);
                }
                case 'q' -> {
                    System.out.println("↰ Arc left");
                    robot.arc(speed, turnRate);
                }
                case 'e' -> {
                    System.out.println("↱ Arc right");
                    robot.arc(speed, -turnRate);
                }
                case ' ' -> {
                    System.out.println("■ Stop");
                    robot.stop();
                }
                case 'r' -> {
                    System.out.println("🔄 Reset (not implemented - restart to reset)");
                }
                case '+' -> {
                    speed = Math.min(2.0f, speed + 0.1f);
                    System.out.printf("Speed: %.1f m/s%n", speed);
                }
                case '-' -> {
                    speed = Math.max(0.1f, speed - 0.1f);
                    System.out.printf("Speed: %.1f m/s%n", speed);
                }
                case 'x' -> {
                    running = false;
                }
                default -> {
                    System.out.println("Unknown command: " + cmd);
                }
            }
        }
        
        // Cleanup
        System.out.println("\n👋 Shutting down...");
        robot.close();
        leftArduino.close();
        rightArduino.close();
        System.out.println("✅ Done!");
    }
}

