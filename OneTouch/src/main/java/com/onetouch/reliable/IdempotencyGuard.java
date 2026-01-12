package com.onetouch.reliable;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Idempotency guard for ensuring "exactly-once" processing semantics.
 * 
 * <p>In distributed systems, messages may be delivered multiple times
 * (at-least-once delivery). This guard tracks processed message IDs
 * to prevent duplicate processing.
 * 
 * <p>Usage:
 * <pre>{@code
 * var guard = new IdempotencyGuard(10000);
 * 
 * void handleCommand(Message msg) {
 *     if (guard.isDuplicate(msg.id())) {
 *         log.info("Ignoring duplicate: {}", msg.id());
 *         return;
 *     }
 *     
 *     processCommand(msg);
 *     guard.markProcessed(msg.id());
 * }
 * }</pre>
 */
public class IdempotencyGuard {
    
    private final LRUCache<String, Long> processedIds;
    private final long ttlMs;
    
    /**
     * Creates a guard with specified capacity.
     * Old entries are evicted when capacity is reached.
     * 
     * @param maxEntries Maximum number of IDs to track
     */
    public IdempotencyGuard(int maxEntries) {
        this(maxEntries, 3600_000); // 1 hour default TTL
    }
    
    /**
     * Creates a guard with specified capacity and TTL.
     * 
     * @param maxEntries Maximum number of IDs to track
     * @param ttlMs Time-to-live for entries in milliseconds
     */
    public IdempotencyGuard(int maxEntries, long ttlMs) {
        this.processedIds = new LRUCache<>(maxEntries);
        this.ttlMs = ttlMs;
    }
    
    /**
     * Checks if a message ID has already been processed.
     */
    public synchronized boolean isDuplicate(String messageId) {
        Long timestamp = processedIds.get(messageId);
        if (timestamp == null) {
            return false;
        }
        // Check if entry has expired
        if (System.currentTimeMillis() - timestamp > ttlMs) {
            processedIds.remove(messageId);
            return false;
        }
        return true;
    }
    
    /**
     * Marks a message ID as processed.
     */
    public synchronized void markProcessed(String messageId) {
        processedIds.put(messageId, System.currentTimeMillis());
    }
    
    /**
     * Atomically checks and marks a message.
     * Returns true if the message should be processed (not a duplicate).
     */
    public synchronized boolean tryProcess(String messageId) {
        if (isDuplicate(messageId)) {
            return false;
        }
        markProcessed(messageId);
        return true;
    }
    
    /**
     * Generates a new unique message ID.
     */
    public static String newId() {
        return UUID.randomUUID().toString();
    }
    
    /**
     * Generates a shorter unique ID (first 16 chars of UUID).
     */
    public static String newShortId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 16);
    }
    
    /**
     * Returns the number of tracked IDs.
     */
    public synchronized int size() {
        return processedIds.size();
    }
    
    /**
     * Clears all tracked IDs.
     */
    public synchronized void clear() {
        processedIds.clear();
    }
    
    // Simple LRU cache using LinkedHashMap
    private static class LRUCache<K, V> extends LinkedHashMap<K, V> {
        private final int maxSize;
        
        LRUCache(int maxSize) {
            super(16, 0.75f, true); // accessOrder = true for LRU
            this.maxSize = maxSize;
        }
        
        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > maxSize;
        }
    }
}

