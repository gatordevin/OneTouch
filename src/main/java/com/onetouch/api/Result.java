package com.onetouch.api;

import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Type-safe result type for operations that can fail.
 * 
 * Eliminates Optional abuse and makes error handling explicit.
 * Pattern match on Success/Failure for clean handling.
 * 
 * <pre>{@code
 * Result<String> result = controller.send(new DriveCommand(0.5f, 0.5f));
 * 
 * result.onSuccess(msg -> log.info("Sent: {}", msg))
 *       .onFailure(err -> log.error("Failed: {}", err.message()));
 * 
 * // Or pattern match
 * switch (result) {
 *     case Result.Success<String> s -> System.out.println(s.value());
 *     case Result.Failure<String> f -> System.out.println(f.message());
 * }
 * }</pre>
 */
public sealed interface Result<T> {
    
    /**
     * Successful result with a value.
     */
    record Success<T>(T value) implements Result<T> {
        @Override public boolean isSuccess() { return true; }
        @Override public boolean isFailure() { return false; }
        @Override public T get() { return value; }
        @Override public Optional<T> toOptional() { return Optional.of(value); }
        @Override public String message() { return null; }
    }
    
    /**
     * Failed result with error information.
     */
    record Failure<T>(
        String message,
        ErrorKind kind,
        Throwable cause
    ) implements Result<T> {
        
        public Failure(String message, ErrorKind kind) {
            this(message, kind, null);
        }
        
        public Failure(String message) {
            this(message, ErrorKind.UNKNOWN, null);
        }
        
        @Override public boolean isSuccess() { return false; }
        @Override public boolean isFailure() { return true; }
        @Override public T get() { throw new IllegalStateException("Cannot get value from Failure: " + message); }
        @Override public Optional<T> toOptional() { return Optional.empty(); }
        
        public boolean isRetriable() {
            return kind == ErrorKind.TIMEOUT || kind == ErrorKind.NETWORK;
        }
    }
    
    /**
     * Categories of errors for better handling.
     */
    enum ErrorKind {
        TIMEOUT,        // Operation timed out
        NETWORK,        // Network/connection error  
        REJECTED,       // Command rejected by recipient
        INVALID,        // Invalid input/state
        SAFETY,         // Safety system prevented operation
        NOT_CONNECTED,  // Not connected to target
        UNKNOWN         // Unknown error
    }
    
    // ==================== CORE METHODS ====================
    
    boolean isSuccess();
    boolean isFailure();
    T get();
    String message();
    Optional<T> toOptional();
    
    // ==================== FLUENT API ====================
    
    /**
     * Execute action if successful.
     */
    default Result<T> onSuccess(Consumer<T> action) {
        if (this instanceof Success<T> s) {
            action.accept(s.value());
        }
        return this;
    }
    
    /**
     * Execute action if failed.
     */
    default Result<T> onFailure(Consumer<Failure<T>> action) {
        if (this instanceof Failure<T> f) {
            action.accept(f);
        }
        return this;
    }
    
    /**
     * Transform successful value.
     */
    default <U> Result<U> map(Function<T, U> mapper) {
        if (this instanceof Success<T> s) {
            return new Success<>(mapper.apply(s.value()));
        }
        @SuppressWarnings("unchecked")
        Failure<T> f = (Failure<T>) this;
        return new Failure<>(f.message(), f.kind(), f.cause());
    }
    
    /**
     * Get value or default if failed.
     */
    default T orElse(T defaultValue) {
        return isSuccess() ? get() : defaultValue;
    }
    
    /**
     * Get value or throw exception if failed.
     */
    default T orElseThrow() {
        if (this instanceof Failure<T> f) {
            if (f.cause() != null) {
                throw new OneTouchException(f.message(), f.cause());
            }
            throw new OneTouchException(f.message());
        }
        return get();
    }
    
    // ==================== FACTORY METHODS ====================
    
    static <T> Result<T> success(T value) {
        return new Success<>(value);
    }
    
    static <T> Result<T> failure(String message) {
        return new Failure<>(message);
    }
    
    static <T> Result<T> failure(String message, ErrorKind kind) {
        return new Failure<>(message, kind);
    }
    
    static <T> Result<T> failure(String message, Throwable cause) {
        return new Failure<>(message, ErrorKind.UNKNOWN, cause);
    }
    
    static <T> Result<T> timeout(String message) {
        return new Failure<>(message, ErrorKind.TIMEOUT);
    }
    
    static <T> Result<T> notConnected() {
        return new Failure<>("Not connected", ErrorKind.NOT_CONNECTED);
    }
}

