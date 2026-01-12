package com.onetouch.reliable;

import java.time.Duration;

/**
 * Strategy for retrying failed operations.
 * 
 * <p>Retries are essential for surviving temporary network glitches
 * or node restarts in a distributed system.
 */
public interface RetryPolicy {
    
    /**
     * Determines if an operation should be retried.
     * 
     * @param attempt Current attempt number (starts at 1)
     * @param exception The exception that occurred
     * @return true if the operation should be retried
     */
    boolean shouldRetry(int attempt, Exception exception);
    
    /**
     * Calculates the delay before the next retry.
     * 
     * @param attempt Current attempt number
     * @return Duration to wait
     */
    Duration getDelay(int attempt);
    
    /**
     * Maximum number of retry attempts.
     */
    int getMaxRetries();
    
    // ============ Factory Methods ============
    
    /**
     * No retries.
     */
    static RetryPolicy none() {
        return new FixedRetryPolicy(0, Duration.ZERO);
    }
    
    /**
     * Constant delay between retries.
     */
    static RetryPolicy fixed(int maxRetries, Duration delay) {
        return new FixedRetryPolicy(maxRetries, delay);
    }
    
    /**
     * Exponentially increasing delay between retries.
     */
    static RetryPolicy exponential(int maxRetries, Duration initial, Duration max) {
        return new ExponentialRetryPolicy(maxRetries, initial, max);
    }
    
    // ============ Implementations ============
    
    record FixedRetryPolicy(int maxRetries, Duration delay) implements RetryPolicy {
        @Override
        public boolean shouldRetry(int attempt, Exception exception) {
            return attempt <= maxRetries;
        }
        
        @Override
        public Duration getDelay(int attempt) {
            return delay;
        }
        
        @Override
        public int getMaxRetries() {
            return maxRetries;
        }
    }
    
    record ExponentialRetryPolicy(int maxRetries, Duration initial, Duration max) implements RetryPolicy {
        @Override
        public boolean shouldRetry(int attempt, Exception exception) {
            return attempt <= maxRetries;
        }
        
        @Override
        public Duration getDelay(int attempt) {
            long delayMs = initial.toMillis() * (long) Math.pow(2, attempt - 1);
            return Duration.ofMillis(Math.min(delayMs, max.toMillis()));
        }
        
        @Override
        public int getMaxRetries() {
            return maxRetries;
        }
    }
}



