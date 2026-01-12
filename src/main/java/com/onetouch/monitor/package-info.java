/**
 * Comprehensive performance monitoring for OneTouch robotics.
 * 
 * <h2>Components</h2>
 * 
 * <h3>{@link SystemMonitor}</h3>
 * Tracks system resources: CPU, memory, threads, and garbage collection.
 * 
 * <pre>{@code
 * var monitor = new SystemMonitor();
 * monitor.onUpdate(stats -> {
 *     System.out.println("CPU: " + stats.cpuUsage() + "%");
 *     System.out.println("Memory: " + stats.usedMemoryMB() + " MB");
 * });
 * monitor.start();
 * }</pre>
 * 
 * <h3>{@link NetworkMonitor}</h3>
 * Tracks network performance per channel: throughput, latency, errors.
 * 
 * <pre>{@code
 * var network = new NetworkMonitor();
 * var cmdChannel = network.register("commands");
 * 
 * // In your message handler:
 * cmdChannel.recordSent(messageSize);
 * cmdChannel.recordLatency(latencyMs);
 * 
 * network.start();
 * var stats = network.getLatest();
 * }</pre>
 * 
 * <h3>{@link LatencyTracker}</h3>
 * High-precision latency tracking with percentiles and jitter analysis.
 * 
 * <pre>{@code
 * var tracker = new LatencyTracker("command-response");
 * 
 * try (var timing = tracker.startTiming()) {
 *     // ... do work ...
 * }
 * 
 * var stats = tracker.getStats();
 * System.out.println("P99: " + stats.p99Ms() + " ms");
 * }</pre>
 * 
 * <h3>{@link MessageProfiler}</h3>
 * Profiles message types, sizes, and rates.
 * 
 * <pre>{@code
 * var profiler = new MessageProfiler();
 * profiler.profileSent("DriveCommand", bytes.length);
 * 
 * var analysis = profiler.getTypeAnalysis("DriveCommand");
 * System.out.println("Rate: " + analysis.rate() + " msg/s");
 * }</pre>
 * 
 * <h3>{@link PerformanceVisualizer}</h3>
 * Real-time dashboard combining all monitors in a GUI.
 * 
 * <pre>{@code
 * var viz = new PerformanceVisualizer(
 *     systemMonitor, networkMonitor, latencyTrackers, messageProfiler
 * );
 * viz.setVisible(true);
 * }</pre>
 * 
 * <h2>Integration Example</h2>
 * 
 * <pre>{@code
 * public class MonitoredRobot {
 *     private final SystemMonitor system = new SystemMonitor();
 *     private final NetworkMonitor network = new NetworkMonitor();
 *     private final LatencyTracker cmdLatency = new LatencyTracker("commands");
 *     private final MessageProfiler profiler = new MessageProfiler();
 *     
 *     private final NetworkMonitor.Channel cmdChannel;
 *     
 *     public MonitoredRobot() {
 *         cmdChannel = network.register("commands");
 *         system.start();
 *         network.start();
 *     }
 *     
 *     public void sendCommand(byte[] cmd) {
 *         try (var timing = cmdLatency.startTiming()) {
 *             // Send command...
 *             cmdChannel.recordSent(cmd.length);
 *             profiler.profileSent("DriveCommand", cmd.length);
 *         }
 *     }
 *     
 *     public void printStats() {
 *         var sys = system.getLatest();
 *         var net = network.getLatest();
 *         var lat = cmdLatency.getStats();
 *         
 *         System.out.printf("CPU: %.1f%%, Memory: %.1f MB%n", 
 *             sys.cpuUsage(), sys.usedMemoryMB());
 *         System.out.printf("Messages: %.1f/s, Latency P99: %.2fms%n",
 *             net.totalMessagesPerSecond(), lat.p99Ms());
 *     }
 * }
 * }</pre>
 * 
 * @since 1.0
 */
package com.onetouch.monitor;



