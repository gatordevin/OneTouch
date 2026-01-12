package com.onetouch.examples;

import com.onetouch.OneTouch;

/**
 * Example: Pub-Sub Pattern for Sensor Telemetry
 * 
 * <p>Demonstrates high-frequency state distribution using PUB-SUB.
 * This pattern is ideal for sensor data where latest-is-best and
 * some message loss is acceptable.
 */
public class PubSubExample {
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== OneTouch Pub-Sub Example ===\n");
        
        try (var ctx = OneTouch.context()) {
            
            // Create publisher for sensor data
            var publisher = ctx.publisher("sensors")
                .highWaterMark(100)  // Buffer up to 100 messages
                .bind("tcp://*:5555");
            
            System.out.println("Publisher started on tcp://*:5555");
            
            // Create subscriber - runs in virtual thread
            ctx.subscriber("sensors")
                .connect("tcp://localhost:5555")
                .onMessage(msg -> {
                    System.out.printf("Received [%s]: %s%n", 
                        msg.topic(), msg.payloadAsString());
                });
            
            System.out.println("Subscriber connected and listening...\n");
            
            // Give subscriber time to connect (slow joiner problem)
            Thread.sleep(100);
            
            // Simulate sensor readings
            for (int i = 0; i < 10; i++) {
                double temp = 20.0 + Math.random() * 10;
                double humidity = 40.0 + Math.random() * 30;
                
                publisher.send("sensors.temperature", 
                    String.format("%.2f", temp));
                publisher.send("sensors.humidity", 
                    String.format("%.2f", humidity));
                
                Thread.sleep(500);
            }
            
            System.out.println("\nPublishing complete.");
            Thread.sleep(100);
        }
    }
}

