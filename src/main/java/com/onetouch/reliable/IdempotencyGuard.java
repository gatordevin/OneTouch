package com.onetouch.reliable;

import java.time.Duration;
import java.util.Collection;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Idempotency guard for ensuring "exactly-once" processing semantics.
 * 
 * <p>In distributed systems, messages may be delivered multiple times
 * (at-least-once delivery). This guard tracks processed message IDs
 * to prevent duplicate processing.
 * 
 * <p>Supports pluggable storage backends via {@link IdempotencyStore}:
 * <ul>
 *   <li>{@link InMemoryIdempotencyStore} - Fast, volatile (default)</li>
 *   <li>{@link FileIdempotencyStore} - Persistent, survives restarts</li>
 *   <li>Custom implementations for Redis, RocksDB, etc.</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * // Simple in-memory guard
 * var guard = new IdempotencyGuard(10000);
 * 
 * // With custom store
 * var store = new FileIdempotencyStore(Path.of("/data"), "commands", 10000);
 * var guard = new IdempotencyGuard(store, Duration.ofHours(1));
 * 
 * void handleCommand(Message msg) {
 *     if (!guard.tryProcess(msg.id())) {
 *         log.info("Ignoring duplicate: {}", msg.id());
 *         return;
 *     }
 *     processCommand(msg);
 * }
 * }</pre>
 */
public final class IdempotencyGuard implements AutoCloseable {
    
    private final IdempotencyStore store;
    private final long ttlMs;
    private final ScheduledExecutorService evictionScheduler;
    
    /**
     * Creates a guard with in-memory storage and 1-hour TTL.
     * 
     * @param maxEntries Maximum number of IDs to track
     */
    public IdempotencyGuard(int maxEntries) {
        this(new InMemoryIdempotencyStore(maxEntries), Duration.ofHours(1));
    }
    
    /**
     * Creates a guard with in-memory storage and custom TTL.
     * 
     * @param maxEntries Maximum number of IDs to track
     * @param ttl Time-to-live for entries
     */
    public IdempotencyGuard(int maxEntries, Duration ttl) {
        this(new InMemoryIdempotencyStore(maxEntries), ttl);
    }
    
    /**
     * Creates a guard with a custom storage backend.
     * 
     * @param store Storage backend implementation
     * @param ttl Time-to-live for entries
     */
    public IdempotencyGuard(IdempotencyStore store, Duration ttl) {
        this.store = store;
        this.ttlMs = ttl.toMillis();
        
        // Schedule periodic eviction
        this.evictionScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "idempotency-eviction");
            t.setDaemon(true);
            return t;
        });
        
        long evictionIntervalMs = Math.max(ttlMs / 10, 1000); // At least every second
        evictionScheduler.scheduleAtFixedRate(
            this::evictExpired,
            evictionIntervalMs,
            evictionIntervalMs,
            TimeUnit.MILLISECONDS
        );
    }
    
    /**
     * Checks if a message ID has already been processed.
     * Does not mark the ID as processed.
     */
    public boolean isDuplicate(String messageId) {
        return store.exists(messageId);
    }
    
    /**
     * Marks a message ID as processed.
     */
    public void markProcessed(String messageId) {
        store.store(messageId, System.currentTimeMillis());
    }
    
    /**
     * Atomically checks and marks a message.
     * Returns true if the message should be processed (not a duplicate).
     * 
     * <p>This is the recommended method for most use cases as it's atomic.
     * 
     * @param messageId The message ID to check
     * @return true if new (should process), false if duplicate (skip)
     */
    public boolean tryProcess(String messageId) {
        return store.tryStore(messageId, System.currentTimeMillis());
    }
    
    /**
     * Filters a collection of IDs, returning only those that are duplicates.
     * 
     * @param ids Collection of message IDs to check
     * @return Set of IDs that are duplicates
     */
    public Set<String> findDuplicates(Collection<String> ids) {
        return ids.stream()
            .filter(store::exists)
            .collect(Collectors.toSet());
    }
    
    /**
     * Filters a collection of IDs, returning only those that are new.
     * 
     * @param ids Collection of message IDs to check
     * @return Set of IDs that are NOT duplicates
     */
    public Set<String> filterNew(Collection<String> ids) {
        return ids.stream()
            .filter(id -> !store.exists(id))
            .collect(Collectors.toSet());
    }
    
    /**
     * Marks multiple IDs as processed in batch.
     * 
     * @param ids Collection of message IDs to mark
     */
    public void markProcessedBatch(Collection<String> ids) {
        long now = System.currentTimeMillis();
        for (String id : ids) {
            store.store(id, now);
        }
    }
    
    /**
     * Removes a specific ID from tracking.
     * Use with caution - allows the ID to be processed again.
     */
    public void forget(String messageId) {
        store.remove(messageId);
    }
    
    /**
     * Returns the number of tracked IDs.
     */
    public int size() {
        return store.size();
    }
    
    /**
     * Clears all tracked IDs.
     * Use with caution - allows all IDs to be processed again.
     */
    public void clear() {
        store.clear();
    }
    
    /**
     * Manually triggers eviction of expired entries.
     */
    public void evictExpired() {
        long cutoff = System.currentTimeMillis() - ttlMs;
        store.evictOlderThan(cutoff);
    }
    
    /**
     * Returns the underlying store (for testing/advanced use).
     */
    public IdempotencyStore getStore() {
        return store;
    }
    
    @Override
    public void close() {
        evictionScheduler.shutdown();
        try {
            evictionScheduler.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        
        if (store instanceof AutoCloseable closeable) {
            try {
                closeable.close();
            } catch (Exception e) {
                // Log and continue
            }
        }
    }
    
    // ============ ID Generation Utilities ============
    
    /**
     * Generates a new unique message ID (full UUID).
     */
    public static String newId() {
        return UUID.randomUUID().toString();
    }
    
    /**
     * Generates a shorter unique ID (16-char hex).
     */
    public static String newShortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
    
    /**
     * Generates a time-based sortable ID.
     * Format: {timestamp_hex}-{random_hex}
     */
    public static String newTimeBasedId() {
        long timestamp = System.currentTimeMillis();
        String timePart = Long.toHexString(timestamp);
        String randomPart = Long.toHexString(UUID.randomUUID().getMostSignificantBits())
            .substring(0, 8);
        return timePart + "-" + randomPart;
    }
}
