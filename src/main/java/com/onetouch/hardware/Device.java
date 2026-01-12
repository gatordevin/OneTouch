package com.onetouch.hardware;

import java.util.Map;

/**
 * Base interface for all hardware devices.
 * 
 * <p>A device is a logical hardware component (e.g., Motor, Camera, IMU)
 * that has a lifecycle and reporting metrics.
 */
public interface Device extends AutoCloseable {
    
    /**
     * Unique identifier for this device instance.
     */
    String getId();
    
    /**
     * Human-readable name of the device.
     */
    String getName();
    
    /**
     * Returns the type of device.
     */
    DeviceType getType();
    
    /**
     * Returns the current operational state.
     */
    DeviceState getState();
    
    /**
     * Initializes the device and its driver.
     * 
     * @throws DeviceException if initialization fails
     */
    void initialize() throws DeviceException;
    
    /**
     * Shuts down the device gracefully.
     */
    void shutdown();
    
    /**
     * Returns true if the device is currently connected and responsive.
     */
    boolean isConnected();
    
    /**
     * Returns true if the device is ready for operation.
     */
    default boolean isReady() {
        return getState() == DeviceState.READY || getState() == DeviceState.RUNNING;
    }
    
    /**
     * Returns device-specific capabilities.
     */
    Map<String, Object> getCapabilities();
    
    @Override
    default void close() {
        shutdown();
    }
    
    // ============ Common Enums ============
    
    enum DeviceType {
        MOTOR,
        CAMERA,
        IMU,
        LIDAR,
        GPS,
        ULTRASONIC,
        GPIO,
        SERVO,
        ENCODER,
        CUSTOM
    }
    
    enum DeviceState {
        DISCONNECTED,
        CONNECTING,
        INITIALIZING,
        READY,
        RUNNING,
        ERROR,
        DISABLED
    }
}



