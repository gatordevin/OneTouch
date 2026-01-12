package com.onetouch.reliable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.*;
import java.nio.file.*;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * File-backed persistent idempotency store.
 * 
 * <p>Survives application restarts by persisting IDs to disk.
 * Uses a write-ahead log (WAL) for durability with periodic compaction.
 * 
 * <p>Suitable for single-node deployments where restart durability is needed.
 * For distributed systems, use Redis or another distributed store.
 */
public final class FileIdempotencyStore implements IdempotencyStore, AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(FileIdempotencyStore.class);
    private static final String WAL_SUFFIX = ".wal";
    private static final String DATA_SUFFIX = ".dat";
    
    private final Path dataFile;
    private final Path walFile;
    private final ConcurrentHashMap<String, Long> cache;
    private final int maxSize;
    private final AtomicBoolean dirty = new AtomicBoolean(false);
    private final ScheduledExecutorService compactionScheduler;
    
    private BufferedWriter walWriter;
    
    /**
     * Creates a file-backed store.
     * 
     * @param directory Directory to store data files
     * @param name Store name (used for filename)
     * @param maxSize Maximum entries before LRU eviction
     */
    public FileIdempotencyStore(Path directory, String name, int maxSize) {
        this.dataFile = directory.resolve(name + DATA_SUFFIX);
        this.walFile = directory.resolve(name + WAL_SUFFIX);
        this.maxSize = maxSize;
        this.cache = new ConcurrentHashMap<>();
        
        try {
            Files.createDirectories(directory);
            loadFromDisk();
            openWal();
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize idempotency store", e);
        }
        
        // Schedule periodic compaction
        this.compactionScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "idempotency-compaction");
            t.setDaemon(true);
            return t;
        });
        compactionScheduler.scheduleAtFixedRate(this::compactIfNeeded, 1, 1, TimeUnit.MINUTES);
    }
    
    @Override
    public boolean exists(String id) {
        return cache.containsKey(id);
    }
    
    @Override
    public synchronized void store(String id, long timestamp) {
        cache.put(id, timestamp);
        appendToWal("+" + id + ":" + timestamp);
        dirty.set(true);
        evictIfOverCapacity();
    }
    
    @Override
    public synchronized void remove(String id) {
        if (cache.remove(id) != null) {
            appendToWal("-" + id);
            dirty.set(true);
        }
    }
    
    @Override
    public void evictOlderThan(long timestamp) {
        Iterator<Map.Entry<String, Long>> it = cache.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<String, Long> entry = it.next();
            if (entry.getValue() < timestamp) {
                it.remove();
                dirty.set(true);
            }
        }
        if (dirty.get()) {
            compactIfNeeded();
        }
    }
    
    @Override
    public int size() {
        return cache.size();
    }
    
    @Override
    public void clear() {
        cache.clear();
        dirty.set(true);
        compact();
    }
    
    @Override
    public boolean tryStore(String id, long timestamp) {
        Long existing = cache.putIfAbsent(id, timestamp);
        if (existing != null) {
            return false;
        }
        appendToWal("+" + id + ":" + timestamp);
        dirty.set(true);
        evictIfOverCapacity();
        return true;
    }
    
    private void loadFromDisk() throws IOException {
        // First load compacted data file
        if (Files.exists(dataFile)) {
            try (BufferedReader reader = Files.newBufferedReader(dataFile)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.split(":", 2);
                    if (parts.length == 2) {
                        cache.put(parts[0], Long.parseLong(parts[1]));
                    }
                }
            }
            log.info("Loaded {} entries from {}", cache.size(), dataFile);
        }
        
        // Then replay WAL
        if (Files.exists(walFile)) {
            int walEntries = 0;
            try (BufferedReader reader = Files.newBufferedReader(walFile)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.startsWith("+")) {
                        String[] parts = line.substring(1).split(":", 2);
                        if (parts.length == 2) {
                            cache.put(parts[0], Long.parseLong(parts[1]));
                            walEntries++;
                        }
                    } else if (line.startsWith("-")) {
                        cache.remove(line.substring(1));
                        walEntries++;
                    }
                }
            }
            if (walEntries > 0) {
                log.info("Replayed {} WAL entries from {}", walEntries, walFile);
            }
        }
    }
    
    private void openWal() throws IOException {
        walWriter = Files.newBufferedWriter(walFile, 
            StandardOpenOption.CREATE, 
            StandardOpenOption.APPEND);
    }
    
    private synchronized void appendToWal(String entry) {
        try {
            walWriter.write(entry);
            walWriter.newLine();
            walWriter.flush();
        } catch (IOException e) {
            log.error("Failed to write to WAL: {}", e.getMessage());
        }
    }
    
    private void evictIfOverCapacity() {
        while (cache.size() > maxSize) {
            // Find oldest entry
            String oldestKey = null;
            long oldestTime = Long.MAX_VALUE;
            for (Map.Entry<String, Long> entry : cache.entrySet()) {
                if (entry.getValue() < oldestTime) {
                    oldestTime = entry.getValue();
                    oldestKey = entry.getKey();
                }
            }
            if (oldestKey != null) {
                cache.remove(oldestKey);
            }
        }
    }
    
    private void compactIfNeeded() {
        if (dirty.get()) {
            compact();
        }
    }
    
    private synchronized void compact() {
        try {
            // Close WAL
            if (walWriter != null) {
                walWriter.close();
            }
            
            // Write compacted data
            Path tempFile = dataFile.resolveSibling(dataFile.getFileName() + ".tmp");
            try (BufferedWriter writer = Files.newBufferedWriter(tempFile)) {
                for (Map.Entry<String, Long> entry : cache.entrySet()) {
                    writer.write(entry.getKey() + ":" + entry.getValue());
                    writer.newLine();
                }
            }
            
            // Atomic rename
            Files.move(tempFile, dataFile, StandardCopyOption.REPLACE_EXISTING);
            
            // Clear and reopen WAL
            Files.deleteIfExists(walFile);
            openWal();
            
            dirty.set(false);
            log.debug("Compacted idempotency store: {} entries", cache.size());
            
        } catch (IOException e) {
            log.error("Failed to compact idempotency store: {}", e.getMessage());
        }
    }
    
    @Override
    public void close() {
        compactionScheduler.shutdown();
        try {
            compactionScheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        if (dirty.get()) {
            compact();
        }
        
        try {
            if (walWriter != null) {
                walWriter.close();
            }
        } catch (IOException e) {
            log.error("Failed to close WAL: {}", e.getMessage());
        }
    }
}

