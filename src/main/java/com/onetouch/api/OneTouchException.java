package com.onetouch.api;

/**
 * Exception thrown by OneTouch operations.
 * 
 * This is a runtime exception to avoid polluting APIs with checked exceptions.
 * Prefer using Result types for expected failures; this is for unexpected errors.
 */
public class OneTouchException extends RuntimeException {
    
    private final Result.ErrorKind kind;
    
    public OneTouchException(String message) {
        super(message);
        this.kind = Result.ErrorKind.UNKNOWN;
    }
    
    public OneTouchException(String message, Throwable cause) {
        super(message, cause);
        this.kind = Result.ErrorKind.UNKNOWN;
    }
    
    public OneTouchException(String message, Result.ErrorKind kind) {
        super(message);
        this.kind = kind;
    }
    
    public OneTouchException(String message, Result.ErrorKind kind, Throwable cause) {
        super(message, cause);
        this.kind = kind;
    }
    
    public Result.ErrorKind getKind() {
        return kind;
    }
    
    public boolean isRetriable() {
        return kind == Result.ErrorKind.TIMEOUT || kind == Result.ErrorKind.NETWORK;
    }
}

