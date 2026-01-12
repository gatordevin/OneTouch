package com.onetouch.examples;

import com.onetouch.OneTouch;

/**
 * Example: Request-Reply Pattern with Lazy Pirate
 * 
 * <p>Demonstrates synchronous RPC with automatic retry on failure.
 * Uses the "Lazy Pirate" reliability pattern.
 */
public class RequestReplyExample {
    
    public static void main(String[] args) throws Exception {
        System.out.println("=== OneTouch Request-Reply Example ===\n");
        
        try (var ctx = OneTouch.context()) {
            
            // Create responder (server)
            ctx.responder()
                .bind("tcp://*:5557")
                .onStringRequest(request -> {
                    System.out.println("Server received: " + request);
                    
                    return switch (request) {
                        case "status" -> "OK";
                        case "version" -> "1.0.0";
                        case "time" -> String.valueOf(System.currentTimeMillis());
                        case "slow" -> {
                            // Simulate slow processing
                            try { Thread.sleep(500); } 
                            catch (InterruptedException e) {}
                            yield "done-slowly";
                        }
                        default -> "UNKNOWN: " + request;
                    };
                });
            
            System.out.println("Server started on tcp://*:5557\n");
            Thread.sleep(100);
            
            // Create requester (client) with Lazy Pirate pattern
            var client = ctx.requester()
                .timeout(2000)  // 2 second timeout
                .retries(3)     // Retry up to 3 times
                .connect("tcp://localhost:5557");
            
            // Make requests
            String[] requests = {"status", "version", "time", "hello", "slow"};
            
            for (String req : requests) {
                System.out.println("Requesting: " + req);
                var response = client.request(req);
                response.ifPresentOrElse(
                    r -> System.out.println("Response: " + r + "\n"),
                    () -> System.out.println("No response (timeout)\n")
                );
            }
        }
    }
}

