package com.onetouch.discovery;

import java.time.Instant;

/**
 * Event fired when a service registration changes.
 */
public record ServiceEvent(
    Type type,
    ServiceInfo service,
    Instant timestamp
) {
    public enum Type {
        /** New service registered */
        REGISTERED,
        /** Service deregistered */
        DEREGISTERED,
        /** Service metadata/endpoint updated */
        UPDATED,
        /** Service heartbeat received */
        HEARTBEAT
    }
    
    public static ServiceEvent registered(ServiceInfo service) {
        return new ServiceEvent(Type.REGISTERED, service, Instant.now());
    }
    
    public static ServiceEvent deregistered(ServiceInfo service) {
        return new ServiceEvent(Type.DEREGISTERED, service, Instant.now());
    }
    
    public static ServiceEvent updated(ServiceInfo service) {
        return new ServiceEvent(Type.UPDATED, service, Instant.now());
    }
    
    public static ServiceEvent heartbeat(ServiceInfo service) {
        return new ServiceEvent(Type.HEARTBEAT, service, Instant.now());
    }
}

