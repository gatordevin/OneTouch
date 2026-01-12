package com.onetouch.hardware;

/**
 * Base exception for device-related failures.
 */
public class DeviceException extends Exception {
    
    private final String deviceId;
    
    public DeviceException(String deviceId, String message) {
        super("[" + deviceId + "] " + message);
        this.deviceId = deviceId;
    }
    
    public DeviceException(String deviceId, String message, Throwable cause) {
        super("[" + deviceId + "] " + message, cause);
        this.deviceId = deviceId;
    }
    
    public String getDeviceId() {
        return deviceId;
    }
}



