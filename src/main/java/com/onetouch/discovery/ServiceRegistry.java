package com.onetouch.discovery;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Service registry for named service discovery.
 * 
 * <p>Allows services to register themselves and clients to discover
 * available instances of a service by name.
 * 
 * <p>Usage:
 * <pre>{@code
 * // Register a service
 * registry.register(ServiceInfo.builder()
 *     .name("motor-controller")
 *     .endpoint("tcp://192.168.1.10:5556")
 *     .metadata(Map.of("version", "1.0"))
 *     .build());
 * 
 * // Discover services
 * List<ServiceInfo> motors = registry.discover("motor-controller");
 * 
 * // Subscribe to changes
 * registry.subscribe("motor-controller", event -> {
 *     if (event.type() == ServiceEvent.Type.REGISTERED) {
 *         connectTo(event.service());
 *     }
 * });
 * }</pre>
 */
public interface ServiceRegistry {
    
    /**
     * Registers a service instance.
     */
    void register(ServiceInfo service);
    
    /**
     * Deregisters a service by ID.
     */
    void deregister(String serviceId);
    
    /**
     * Discovers all instances of a service by name.
     */
    List<ServiceInfo> discover(String serviceName);
    
    /**
     * Discovers one instance of a service (for simple cases).
     * May use load balancing to select instance.
     */
    Optional<ServiceInfo> discoverOne(String serviceName);
    
    /**
     * Gets a specific service by ID.
     */
    Optional<ServiceInfo> getById(String serviceId);
    
    /**
     * Returns all registered services.
     */
    List<ServiceInfo> getAll();
    
    /**
     * Subscribes to service changes for a specific service name.
     */
    void subscribe(String serviceName, Consumer<ServiceEvent> handler);
    
    /**
     * Subscribes to all service changes.
     */
    void subscribeAll(Consumer<ServiceEvent> handler);
    
    /**
     * Unsubscribes from service changes.
     */
    void unsubscribe(String serviceName, Consumer<ServiceEvent> handler);
    
    /**
     * Closes the registry and releases resources.
     */
    void close();
}

