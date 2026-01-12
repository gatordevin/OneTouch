package com.onetouch.gps;

import com.onetouch.proto.GpsProtos.*;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Interface for GPS devices.
 * 
 * <p>Implementations provide position data from various GPS receivers.
 * The primary implementation is {@link ZedF9P} for u-blox ZED-F9P receivers.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * GpsDevice gps = ZedF9P.onPort("COM3")
 *     .withRtk("rtk.example.com", 2101)
 *     .onPosition(pos -> System.out.println("Position: " + pos))
 *     .onError(err -> System.err.println("Error: " + err))
 *     .connect();
 * 
 * // Later...
 * gps.disconnect();
 * }</pre>
 */
public interface GpsDevice extends AutoCloseable {
    
    /**
     * Get the device ID.
     */
    String getId();
    
    /**
     * Get the current position if available.
     */
    Optional<GpsPosition> getPosition();
    
    /**
     * Get current satellite info if available.
     */
    Optional<GpsSatellites> getSatellites();
    
    /**
     * Get device status.
     */
    GpsStatus getStatus();
    
    /**
     * Check if connected and receiving data.
     */
    boolean isConnected();
    
    /**
     * Check if RTK corrections are being received.
     */
    boolean hasRtkFix();
    
    /**
     * Get the current fix type.
     */
    GpsFixType getFixType();
    
    /**
     * Disconnect and release resources.
     */
    void disconnect();
    
    @Override
    default void close() {
        disconnect();
    }
    
    // ==================== LISTENER REGISTRATION ====================
    
    /**
     * Register a position listener.
     * Called each time a new position is received (typically 5-10 Hz).
     */
    GpsDevice onPosition(Consumer<GpsPosition> listener);
    
    /**
     * Register a satellite info listener.
     * Called when satellite info is updated (typically 1 Hz).
     */
    GpsDevice onSatellites(Consumer<GpsSatellites> listener);
    
    /**
     * Register a status change listener.
     */
    GpsDevice onStatusChange(Consumer<GpsStatus> listener);
    
    /**
     * Register an error listener.
     */
    GpsDevice onError(Consumer<GpsError> listener);
    
    // ==================== ERROR TYPE ====================
    
    record GpsError(
        ErrorType type,
        String message,
        Throwable cause
    ) {
        public enum ErrorType {
            CONNECTION_FAILED,
            CONNECTION_LOST,
            PARSE_ERROR,
            RTK_DISCONNECTED,
            TIMEOUT,
            CONFIGURATION_ERROR
        }
        
        public static GpsError connectionFailed(String msg, Throwable cause) {
            return new GpsError(ErrorType.CONNECTION_FAILED, msg, cause);
        }
        
        public static GpsError connectionLost(String msg) {
            return new GpsError(ErrorType.CONNECTION_LOST, msg, null);
        }
        
        public static GpsError parseError(String msg) {
            return new GpsError(ErrorType.PARSE_ERROR, msg, null);
        }
        
        public static GpsError timeout(String msg) {
            return new GpsError(ErrorType.TIMEOUT, msg, null);
        }
    }
}


