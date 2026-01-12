package com.onetouch.examples;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.OneTouch;

/**
 * MinimalRobot - The absolute simplest robot example.
 * 
 * Just 30 lines of actual code!
 * 
 * Usage:
 *   Terminal 1 (Robot):      gradlew run -PmainClass=com.onetouch.examples.MinimalRobot
 *   Terminal 2 (Controller): gradlew run -PmainClass=com.onetouch.examples.MinimalRobot -Pargs=controller
 */
public class MinimalRobot {
    
    private static final Logger log = LoggerFactory.getLogger(MinimalRobot.class);
    
    public static void main(String[] args) throws Exception {
        boolean isController = args.length > 0 && args[0].equals("controller");
        
        try (var ctx = OneTouch.context()) {
            
            if (isController) {
                // === CONTROLLER: Send commands, receive telemetry ===
                
                var cmdPub = ctx.publisher("robot/cmd").bind("tcp://*:5555");
                ctx.subscriber("robot/telemetry")
                    .connect("tcp://localhost:5556")
                    .onMessage(msg -> System.out.println("📊 " + msg.payloadAsString()));
                
                log.info("🎮 Controller ready!");
                Thread.sleep(500);
                
                // Send commands
                for (String cmd : new String[]{"FORWARD", "LEFT", "FORWARD", "RIGHT", "STOP"}) {
                    log.info("→ Sending: {}", cmd);
                    cmdPub.send(cmd);
                    Thread.sleep(1000);
                }
                
            } else {
                // === ROBOT: Receive commands, send telemetry ===
                
                var telemetry = ctx.publisher("robot/telemetry").bind("tcp://*:5556");
                ctx.subscriber("robot/cmd")
                    .connect("tcp://localhost:5555")
                    .onMessage(msg -> log.info("🤖 Received: {}", msg.payloadAsString()));
                
                log.info("🤖 Robot ready! Waiting for commands...");
                
                // Publish telemetry every second
                int tick = 0;
                while (true) {
                    telemetry.send("tick=" + (tick++) + " status=OK");
                    Thread.sleep(1000);
                }
            }
        }
    }
}

