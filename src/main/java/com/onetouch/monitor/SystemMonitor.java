package com.onetouch.monitor;

import java.lang.management.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Consumer;

/**
 * System resource monitor for CPU, memory, threads, and GC.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var monitor = new SystemMonitor();
 * monitor.onUpdate(stats -> {
 *     System.out.println("CPU: " + stats.cpuUsage() + "%");
 *     System.out.println("Memory: " + stats.usedMemoryMB() + " MB");
 * });
 * monitor.start();
 * 
 * // Later
 * monitor.stop();
 * }</pre>
 */
public class SystemMonitor {
    
    private final ScheduledExecutorService scheduler;
    private final List<Consumer<SystemStats>> listeners = new CopyOnWriteArrayList<>();
    private final int sampleRateMs;
    
    // JMX beans
    private final OperatingSystemMXBean osMxBean;
    private final MemoryMXBean memoryMxBean;
    private final ThreadMXBean threadMxBean;
    private final RuntimeMXBean runtimeMxBean;
    private final List<GarbageCollectorMXBean> gcBeans;
    
    // CPU calculation
    private long prevCpuTime = 0;
    private long prevUptime = 0;
    
    // History
    private final List<SystemStats> history = new ArrayList<>();
    private int maxHistory = 300;  // 5 minutes at 1 second intervals
    
    // ==================== RECORDS ====================
    
    public record SystemStats(
        long timestamp,
        double cpuUsage,           // 0-100%
        double processCpuUsage,    // 0-100%
        long usedMemoryBytes,
        long maxMemoryBytes,
        long totalMemoryBytes,
        long freeMemoryBytes,
        int threadCount,
        int peakThreadCount,
        int daemonThreadCount,
        long gcCount,
        long gcTimeMs,
        long uptime
    ) {
        public double usedMemoryMB() { return usedMemoryBytes / (1024.0 * 1024.0); }
        public double maxMemoryMB() { return maxMemoryBytes / (1024.0 * 1024.0); }
        public double memoryUsagePercent() { return 100.0 * usedMemoryBytes / maxMemoryBytes; }
        public String uptimeFormatted() {
            long seconds = uptime / 1000;
            long mins = seconds / 60;
            long hours = mins / 60;
            return String.format("%02d:%02d:%02d", hours, mins % 60, seconds % 60);
        }
    }
    
    // ==================== CONSTRUCTOR ====================
    
    public SystemMonitor() {
        this(1000);  // Default 1 second
    }
    
    public SystemMonitor(int sampleRateMs) {
        this.sampleRateMs = sampleRateMs;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "system-monitor");
            t.setDaemon(true);
            return t;
        });
        
        this.osMxBean = ManagementFactory.getOperatingSystemMXBean();
        this.memoryMxBean = ManagementFactory.getMemoryMXBean();
        this.threadMxBean = ManagementFactory.getThreadMXBean();
        this.runtimeMxBean = ManagementFactory.getRuntimeMXBean();
        this.gcBeans = ManagementFactory.getGarbageCollectorMXBeans();
    }
    
    // ==================== CONTROL ====================
    
    public SystemMonitor start() {
        scheduler.scheduleAtFixedRate(this::sample, 0, sampleRateMs, TimeUnit.MILLISECONDS);
        return this;
    }
    
    public void stop() {
        scheduler.shutdown();
    }
    
    public SystemMonitor onUpdate(Consumer<SystemStats> listener) {
        listeners.add(listener);
        return this;
    }
    
    public SystemMonitor setMaxHistory(int size) {
        this.maxHistory = size;
        return this;
    }
    
    // ==================== SAMPLING ====================
    
    private void sample() {
        try {
            SystemStats stats = collectStats();
            
            synchronized (history) {
                history.add(stats);
                while (history.size() > maxHistory) {
                    history.remove(0);
                }
            }
            
            for (var listener : listeners) {
                listener.accept(stats);
            }
        } catch (Exception e) {
            // Ignore sampling errors
        }
    }
    
    private SystemStats collectStats() {
        // Memory
        MemoryUsage heapUsage = memoryMxBean.getHeapMemoryUsage();
        Runtime runtime = Runtime.getRuntime();
        
        long usedMemory = heapUsage.getUsed();
        long maxMemory = heapUsage.getMax();
        long totalMemory = runtime.totalMemory();
        long freeMemory = runtime.freeMemory();
        
        // CPU (process)
        double cpuUsage = getProcessCpuUsage();
        double systemCpu = getSystemCpuUsage();
        
        // Threads
        int threadCount = threadMxBean.getThreadCount();
        int peakThreads = threadMxBean.getPeakThreadCount();
        int daemonThreads = threadMxBean.getDaemonThreadCount();
        
        // GC
        long gcCount = 0, gcTime = 0;
        for (var gc : gcBeans) {
            gcCount += gc.getCollectionCount();
            gcTime += gc.getCollectionTime();
        }
        
        // Uptime
        long uptime = runtimeMxBean.getUptime();
        
        return new SystemStats(
            System.currentTimeMillis(),
            systemCpu,
            cpuUsage,
            usedMemory,
            maxMemory,
            totalMemory,
            freeMemory,
            threadCount,
            peakThreads,
            daemonThreads,
            gcCount,
            gcTime,
            uptime
        );
    }
    
    private double getProcessCpuUsage() {
        if (osMxBean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            return sunBean.getProcessCpuLoad() * 100;
        }
        return -1;
    }
    
    private double getSystemCpuUsage() {
        if (osMxBean instanceof com.sun.management.OperatingSystemMXBean sunBean) {
            return sunBean.getCpuLoad() * 100;
        }
        return osMxBean.getSystemLoadAverage();
    }
    
    // ==================== GETTERS ====================
    
    public SystemStats getLatest() {
        synchronized (history) {
            return history.isEmpty() ? null : history.get(history.size() - 1);
        }
    }
    
    public List<SystemStats> getHistory() {
        synchronized (history) {
            return new ArrayList<>(history);
        }
    }
    
    public List<SystemStats> getHistory(int lastN) {
        synchronized (history) {
            int start = Math.max(0, history.size() - lastN);
            return new ArrayList<>(history.subList(start, history.size()));
        }
    }
    
    // ==================== STATIC INFO ====================
    
    public static String getJvmInfo() {
        return String.format("Java %s (%s)", 
            System.getProperty("java.version"),
            System.getProperty("java.vendor"));
    }
    
    public static String getOsInfo() {
        return String.format("%s %s (%s)",
            System.getProperty("os.name"),
            System.getProperty("os.version"),
            System.getProperty("os.arch"));
    }
    
    public static int getAvailableProcessors() {
        return Runtime.getRuntime().availableProcessors();
    }
    
    public static long getMaxMemoryMB() {
        return Runtime.getRuntime().maxMemory() / (1024 * 1024);
    }
}



