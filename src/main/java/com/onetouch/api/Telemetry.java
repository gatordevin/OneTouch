package com.onetouch.api;

/**
 * Marker interface for all telemetry data.
 * 
 * Telemetry is type-safe data published from robot to controller.
 * Implement this interface to define custom telemetry types.
 * 
 * <pre>{@code
 * public record PositionTelemetry(float x, float y, float heading) implements Telemetry {}
 * }</pre>
 */
public interface Telemetry {
    
    /**
     * Returns the timestamp when this telemetry was created.
     * Override to provide custom timestamp, defaults to current time.
     */
    default long timestamp() {
        return System.currentTimeMillis();
    }
}

