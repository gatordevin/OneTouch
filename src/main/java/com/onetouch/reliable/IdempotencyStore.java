package com.onetouch.reliable;

/**
 * Pluggable storage backend for idempotency tracking.
 * 
 * <p>Implementations must be thread-safe as they may be accessed
 * from multiple virtual threads concurrently.
 * 
 * <p>Built-in implementations:
 * <ul>
 *   <li>{@link InMemoryIdempotencyStore} - Fast, volatile (default)</li>
 *   <li>{@link FileIdempotencyStore} - Persistent, local file</li>
 * </ul>
 * 
 * <p>For production distributed systems, implement with Redis or RocksDB.
 */
public interface IdempotencyStore {
    
    /**
     * Checks if a message ID exists in the store.
     * 
     * @param id Message ID to check
     * @return true if the ID has been stored (duplicate)
     */
    boolean exists(String id);
    
    /**
     * Stores a message ID with its processing timestamp.
     * 
     * @param id Message ID to store
     * @param timestamp Unix timestamp in milliseconds when processed
     */
    void store(String id, long timestamp);
    
    /**
     * Removes a specific ID from the store.
     * 
     * @param id Message ID to remove
     */
    void remove(String id);
    
    /**
     * Evicts all entries older than the given timestamp.
     * Called periodically for TTL-based cleanup.
     * 
     * @param timestamp Entries older than this will be removed
     */
    void evictOlderThan(long timestamp);
    
    /**
     * Returns the number of entries in the store.
     */
    int size();
    
    /**
     * Clears all entries from the store.
     */
    void clear();
    
    /**
     * Atomically checks if ID exists and stores it if not.
     * 
     * @param id Message ID to check and store
     * @param timestamp Processing timestamp
     * @return true if the ID was new and stored, false if duplicate
     */
    default boolean tryStore(String id, long timestamp) {
        if (exists(id)) {
            return false;
        }
        store(id, timestamp);
        return true;
    }
}

