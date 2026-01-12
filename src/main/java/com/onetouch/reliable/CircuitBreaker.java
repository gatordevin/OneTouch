package com.onetouch.reliable;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

/**
 * Circuit Breaker pattern implementation for fault tolerance.
 * 
 * <p>Prevents cascading failures by "opening" the circuit when a
 * threshold of failures is reached. After a timeout, it allows a trial
 * request ("half-open") to test if the service has recovered.
 * 
 * <p>States:
 * <ul>
 *   <li><b>CLOSED</b> - Normal operation, requests flow through</li>
 *   <li><b>OPEN</b> - Failing fast, requests rejected immediately</li>
 *   <li><b>HALF_OPEN</b> - Testing recovery, one request allowed</li>
 * </ul>
 */
public final class CircuitBreaker {
    
    private static final Logger log = LoggerFactory.getLogger(CircuitBreaker.class);
    
    public enum State { CLOSED, OPEN, HALF_OPEN }
    
    private final String name;
    private int failureThreshold = 5;
    private int successThreshold = 3;
    private long openTimeoutMs = 30000;
    
    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicInteger failureCount = new AtomicInteger(0);
    private final AtomicInteger successCount = new AtomicInteger(0);
    private final AtomicReference<Instant> lastFailureTime = new AtomicReference<>(Instant.MIN);
    
    public CircuitBreaker(String name) {
        this.name = name;
    }
    
    public CircuitBreaker failureThreshold(int count) {
        this.failureThreshold = count;
        return this;
    }
    
    public CircuitBreaker successThreshold(int count) {
        this.successThreshold = count;
        return this;
    }
    
    public CircuitBreaker timeout(long ms) {
        this.openTimeoutMs = ms;
        return this;
    }
    
    /**
     * Executes the given supplier with circuit breaker protection.
     * 
     * @throws CircuitOpenException if the circuit is open
     * @throws Exception if the action fails
     */
    public <T> T execute(Supplier<T> action) throws Exception {
        checkCircuit();
        
        try {
            T result = action.get();
            onSuccess();
            return result;
        } catch (Exception e) {
            onFailure();
            throw e;
        }
    }
    
    private void checkCircuit() throws CircuitOpenException {
        if (state.get() == State.OPEN) {
            if (Instant.now().isAfter(lastFailureTime.get().plusMillis(openTimeoutMs))) {
                if (state.compareAndSet(State.OPEN, State.HALF_OPEN)) {
                    log.info("Circuit Breaker '{}' is HALF-OPEN (testing recovery)", name);
                }
            } else {
                throw new CircuitOpenException("Circuit Breaker '" + name + "' is OPEN");
            }
        }
    }
    
    private void onSuccess() {
        if (state.get() == State.HALF_OPEN) {
            if (successCount.incrementAndGet() >= successThreshold) {
                reset();
            }
        } else if (state.get() == State.CLOSED) {
            failureCount.set(0);
        }
    }
    
    private void onFailure() {
        lastFailureTime.set(Instant.now());
        if (state.get() == State.HALF_OPEN || state.get() == State.CLOSED) {
            if (failureCount.incrementAndGet() >= failureThreshold) {
                if (state.compareAndSet(state.get(), State.OPEN)) {
                    log.warn("Circuit Breaker '{}' is now OPEN (too many failures)", name);
                }
            }
        }
        successCount.set(0);
    }
    
    public void reset() {
        if (state.get() != State.CLOSED) {
            log.info("Circuit Breaker '{}' is now CLOSED (recovered)", name);
        }
        state.set(State.CLOSED);
        failureCount.set(0);
        successCount.set(0);
    }
    
    public State getState() {
        return state.get();
    }
    
    public String getName() {
        return name;
    }
    
    public static class CircuitOpenException extends Exception {
        public CircuitOpenException(String message) {
            super(message);
        }
    }
}



