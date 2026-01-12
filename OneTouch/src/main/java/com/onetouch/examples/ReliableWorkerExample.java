package com.onetouch.examples;

import com.onetouch.OneTouch;
import com.onetouch.reliable.ReliableWorker;

/**
 * Example: Reliable Worker with Idempotency
 * 
 * <p>Demonstrates a production-ready worker that:
 * - Prevents duplicate task processing (idempotency)
 * - Sends heartbeats for health monitoring
 * - Handles errors gracefully
 */
public class ReliableWorkerExample {
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== OneTouch Reliable Worker Example ===\n");
        
        try (var ctx = OneTouch.context()) {
            
            // Create task pusher
            var pusher = ctx.pusher("reliable-tasks")
                .bind("tcp://*:5556");
            
            System.out.println("Task pusher started\n");
            
            // Create reliable worker
            var worker = ReliableWorker.create(ctx, "worker-1")
                .connectTasks("tcp://localhost:5556")
                .bindHeartbeat("tcp://*:5600")
                .heartbeatInterval(500)
                .onTask(task -> {
                    System.out.printf("Processing task [%s]: %s%n",
                        task.id(), task.payloadAsString());
                    
                    // Simulate processing
                    try { Thread.sleep(200); } 
                    catch (InterruptedException e) {}
                })
                .onError(e -> {
                    System.err.println("Worker error: " + e.getMessage());
                })
                .start();
            
            System.out.println("Reliable worker started with heartbeat\n");
            Thread.sleep(100);
            
            // Send tasks (including potential duplicates)
            for (int i = 0; i < 5; i++) {
                var task = ReliableWorker.Task.create("command-" + i);
                pusher.send(task.toBytes());
                System.out.println("Sent task: " + task.id());
            }
            
            // Simulate sending a duplicate task
            var dupTask = ReliableWorker.Task.create("duplicate-command");
            pusher.send(dupTask.toBytes());
            pusher.send(dupTask.toBytes()); // Same task ID
            pusher.send(dupTask.toBytes()); // Same task ID again
            
            System.out.println("\nSent same task 3 times (should only process once)");
            
            // Wait for processing
            Thread.sleep(2000);
            
            worker.stop();
            System.out.println("\nWorker stopped.");
        }
    }
}

