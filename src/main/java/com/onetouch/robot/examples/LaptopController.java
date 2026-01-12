package com.onetouch.robot.examples;

import java.util.Scanner;

import com.onetouch.robot.RemoteController;

/**
 * Example: Control robot from laptop.
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.examples.LaptopController -Pargs=192.168.1.50
 */
public class LaptopController {
    
    public static void main(String[] args) throws Exception {
        
        String robotHost = args.length > 0 ? args[0] : "localhost";
        
        System.out.println("🎮 Connecting to robot at " + robotHost + "...\n");
        
        // ============ CONNECT (simplified API!) ============
        
        var remote = RemoteController.connect(robotHost)
            .onTelemetry(t -> {
                String icon = switch (t.getState()) {
                    case DRIVE_ESTOP -> "🛑";
                    case DRIVE_ERROR -> "⚠️";
                    case DRIVE_RUNNING -> "✅";
                    default -> "⏸️";
                };
                System.out.printf("\r📊 (%.2f, %.2f) %.1f° | v=%.2f | %s    ",
                    t.getX(), t.getY(), Math.toDegrees(t.getTheta()),
                    t.getLinearVelocity(), icon);
            })
            .go();  // Creates and starts!
        
        System.out.println("✅ Connected!\n");
        System.out.println("Commands:");
        System.out.println("  w/s     - Forward/backward");
        System.out.println("  a/d     - Turn left/right");
        System.out.println("  space   - Stop");
        System.out.println("  q       - Quit");
        System.out.println();
        
        Scanner scanner = new Scanner(System.in);
        float speed = 0.5f;
        float turnSpeed = 1.0f;
        
        boolean running = true;
        while (running) {
            System.out.print("> ");
            String line = scanner.nextLine().trim().toLowerCase();
            
            if (line.isEmpty()) continue;
            
            char cmd = line.charAt(0);
            switch (cmd) {
                case 'w' -> {
                    System.out.println("→ Forward");
                    remote.forward(speed);
                }
                case 's' -> {
                    System.out.println("← Backward");
                    remote.backward(speed);
                }
                case 'a' -> {
                    System.out.println("↺ Turn left");
                    remote.turnLeft(turnSpeed);
                }
                case 'd' -> {
                    System.out.println("↻ Turn right");
                    remote.turnRight(turnSpeed);
                }
                case ' ' -> {
                    System.out.println("■ Stop");
                    remote.stop();
                }
                case 'q' -> running = false;
                case '+' -> {
                    speed = Math.min(2.0f, speed + 0.1f);
                    System.out.printf("Speed: %.1f m/s%n", speed);
                }
                case '-' -> {
                    speed = Math.max(0.1f, speed - 0.1f);
                    System.out.printf("Speed: %.1f m/s%n", speed);
                }
                default -> System.out.println("Unknown: " + cmd);
            }
        }
        
        remote.stop();
        remote.close();
        System.out.println("\n👋 Bye!");
    }
}
