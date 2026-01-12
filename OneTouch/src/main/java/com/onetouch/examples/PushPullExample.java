package com.onetouch.examples;

import com.onetouch.OneTouch;

import java.util.concurrent.atomic.AtomicInteger;

/**
 * Example: Push-Pull Pattern for Task Distribution
 * 
 * <p>Demonstrates reliable task distribution using PUSH-PULL.
 * Tasks are load-balanced across workers with guaranteed delivery.
 */
public class PushPullExample {
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== OneTouch Push-Pull Example ===\n");
        
        try (var ctx = OneTouch.context()) {
            
            // Create task pusher
            var pusher = ctx.pusher("image-processing")
                .highWaterMark(50)
                .bind("tcp://*:5556");
            
            System.out.println("Task pusher started on tcp://*:5556");
            
            // Create multiple workers (simulates distributed workers)
            AtomicInteger processedCount = new AtomicInteger(0);
            
            for (int w = 0; w < 3; w++) {
                int workerId = w;
                ctx.puller("image-processing")
                    .connect("tcp://localhost:5556")
                    .onStringTask(task -> {
                        int count = processedCount.incrementAndGet();
                        System.out.printf("Worker %d processing: %s (total: %d)%n",
                            workerId, task, count);
                        
                        // Simulate work
                        try { Thread.sleep(100); } 
                        catch (InterruptedException e) {}
                    });
            }
            
            System.out.println("3 workers started and connected\n");
            Thread.sleep(100);
            
            // Push tasks
            for (int i = 0; i < 15; i++) {
                String task = "process-image-" + i;
                pusher.send(task);
                System.out.println("Pushed: " + task);
            }
            
            // Wait for workers to finish
            Thread.sleep(1000);
            System.out.println("\nTotal processed: " + processedCount.get());
        }
    }
}

