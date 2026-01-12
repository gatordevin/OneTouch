package com.onetouch.reliable;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.locks.ReadWriteLock;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * In-memory LRU-based idempotency store.
 * 
 * <p>Fast and efficient, but volatile - data is lost on restart.
 * Use for development or when message replay on restart is acceptable.
 * 
 * <p>Thread-safe via read-write locking for concurrent access.
 */
public final class InMemoryIdempotencyStore implements IdempotencyStore {
    
    private final LRUMap<String, Long> cache;
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private final int maxSize;
    
    /**
     * Creates a store with the specified maximum capacity.
     * 
     * @param maxSize Maximum number of IDs to track
     */
    public InMemoryIdempotencyStore(int maxSize) {
        this.maxSize = maxSize;
        this.cache = new LRUMap<>(maxSize);
    }
    
    @Override
    public boolean exists(String id) {
        lock.readLock().lock();
        try {
            return cache.containsKey(id);
        } finally {
            lock.readLock().unlock();
        }
    }
    
    @Override
    public void store(String id, long timestamp) {
        lock.writeLock().lock();
        try {
            cache.put(id, timestamp);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public void remove(String id) {
        lock.writeLock().lock();
        try {
            cache.remove(id);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public void evictOlderThan(long timestamp) {
        lock.writeLock().lock();
        try {
            Iterator<Map.Entry<String, Long>> it = cache.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<String, Long> entry = it.next();
                if (entry.getValue() < timestamp) {
                    it.remove();
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public int size() {
        lock.readLock().lock();
        try {
            return cache.size();
        } finally {
            lock.readLock().unlock();
        }
    }
    
    @Override
    public void clear() {
        lock.writeLock().lock();
        try {
            cache.clear();
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    @Override
    public boolean tryStore(String id, long timestamp) {
        lock.writeLock().lock();
        try {
            if (cache.containsKey(id)) {
                return false;
            }
            cache.put(id, timestamp);
            return true;
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    public int getMaxSize() {
        return maxSize;
    }
    
    // LRU Map implementation using LinkedHashMap
    private static class LRUMap<K, V> extends LinkedHashMap<K, V> {
        private final int maxSize;
        
        LRUMap(int maxSize) {
            super(16, 0.75f, true); // accessOrder = true for LRU
            this.maxSize = maxSize;
        }
        
        @Override
        protected boolean removeEldestEntry(Map.Entry<K, V> eldest) {
            return size() > maxSize;
        }
    }
}

