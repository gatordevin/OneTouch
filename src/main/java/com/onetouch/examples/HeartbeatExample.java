package com.onetouch.examples;

import com.onetouch.OneTouch;
import com.onetouch.reliable.Heartbeat;

/**
 * Example: Heartbeat Monitoring (Paranoid Pirate Pattern)
 * 
 * <p>Demonstrates node health monitoring using heartbeats.
 * Detects when nodes become unresponsive.
 */
public class HeartbeatExample {
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== OneTouch Heartbeat Example ===\n");
        
        try (var ctx = OneTouch.context()) {
            
            // Start monitor first
            var monitor = Heartbeat.monitor(ctx)
                .timeout(2000)        // Node is dead after 2s without heartbeat
                .checkInterval(500)   // Check every 500ms
                .onNodeAlive(nodeId -> 
                    System.out.println("Node ALIVE: " + nodeId))
                .onNodeDead(nodeId -> 
                    System.out.println("Node DEAD: " + nodeId))
                .connect("tcp://localhost:5600", "tcp://localhost:5601")
                .start();
            
            System.out.println("Monitor started, watching for nodes...\n");
            
            // Start two heartbeat senders (simulating distributed nodes)
            var node1 = Heartbeat.sender(ctx, "sensor-node-1")
                .interval(500)  // Heartbeat every 500ms
                .bind("tcp://*:5600")
                .start();
            
            var node2 = Heartbeat.sender(ctx, "motor-node-2")
                .interval(500)
                .bind("tcp://*:5601")
                .start();
            
            System.out.println("Two nodes started with heartbeats\n");
            
            // Let nodes run for a while
            Thread.sleep(3000);
            
            // Stop one node to simulate failure
            System.out.println("\n--- Stopping node 1 (simulating failure) ---\n");
            node1.stop();
            
            // Wait for monitor to detect death
            Thread.sleep(3000);
            
            // Check alive nodes
            System.out.println("\nAlive nodes: " + monitor.getAliveNodes());
            
            // Cleanup
            node2.stop();
            monitor.stop();
        }
    }
}

