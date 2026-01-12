package com.onetouch.discovery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;

/**
 * In-memory service registry implementation.
 * 
 * <p>Simple, fast, and suitable for single-node deployments or testing.
 * For distributed systems, use a shared registry (e.g., backed by ZRE discovery).
 */
public final class InMemoryServiceRegistry implements ServiceRegistry {
    
    private static final Logger log = LoggerFactory.getLogger(InMemoryServiceRegistry.class);
    
    private final ConcurrentHashMap<String, ServiceInfo> servicesById = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<ServiceInfo>> servicesByName = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, List<Consumer<ServiceEvent>>> subscribers = new ConcurrentHashMap<>();
    private final List<Consumer<ServiceEvent>> globalSubscribers = new CopyOnWriteArrayList<>();
    
    // Round-robin counters for load balancing
    private final ConcurrentHashMap<String, AtomicInteger> roundRobinCounters = new ConcurrentHashMap<>();
    
    @Override
    public void register(ServiceInfo service) {
        servicesById.put(service.id(), service);
        
        servicesByName.computeIfAbsent(service.name(), k -> new CopyOnWriteArrayList<>())
            .add(service);
        
        log.info("Registered service: {} ({}) at {}", 
            service.name(), service.id(), service.endpoint());
        
        notifySubscribers(service.name(), ServiceEvent.registered(service));
    }
    
    @Override
    public void deregister(String serviceId) {
        ServiceInfo service = servicesById.remove(serviceId);
        if (service != null) {
            List<ServiceInfo> nameList = servicesByName.get(service.name());
            if (nameList != null) {
                nameList.removeIf(s -> s.id().equals(serviceId));
            }
            
            log.info("Deregistered service: {} ({})", service.name(), serviceId);
            notifySubscribers(service.name(), ServiceEvent.deregistered(service));
        }
    }
    
    @Override
    public List<ServiceInfo> discover(String serviceName) {
        return new ArrayList<>(servicesByName.getOrDefault(serviceName, List.of()));
    }
    
    @Override
    public Optional<ServiceInfo> discoverOne(String serviceName) {
        List<ServiceInfo> services = servicesByName.get(serviceName);
        if (services == null || services.isEmpty()) {
            return Optional.empty();
        }
        
        // Round-robin load balancing
        AtomicInteger counter = roundRobinCounters.computeIfAbsent(
            serviceName, k -> new AtomicInteger(0));
        int index = counter.getAndIncrement() % services.size();
        
        return Optional.of(services.get(Math.abs(index)));
    }
    
    @Override
    public Optional<ServiceInfo> getById(String serviceId) {
        return Optional.ofNullable(servicesById.get(serviceId));
    }
    
    @Override
    public List<ServiceInfo> getAll() {
        return new ArrayList<>(servicesById.values());
    }
    
    /**
     * Updates the lastSeen time for a service (heartbeat).
     */
    public void heartbeat(String serviceId) {
        ServiceInfo service = servicesById.get(serviceId);
        if (service != null) {
            ServiceInfo updated = service.withLastSeen(Instant.now());
            servicesById.put(serviceId, updated);
            
            // Update in name list too
            List<ServiceInfo> nameList = servicesByName.get(service.name());
            if (nameList != null) {
                for (int i = 0; i < nameList.size(); i++) {
                    if (nameList.get(i).id().equals(serviceId)) {
                        nameList.set(i, updated);
                        break;
                    }
                }
            }
            
            notifySubscribers(service.name(), ServiceEvent.heartbeat(updated));
        }
    }
    
    @Override
    public void subscribe(String serviceName, Consumer<ServiceEvent> handler) {
        subscribers.computeIfAbsent(serviceName, k -> new CopyOnWriteArrayList<>())
            .add(handler);
    }
    
    @Override
    public void subscribeAll(Consumer<ServiceEvent> handler) {
        globalSubscribers.add(handler);
    }
    
    @Override
    public void unsubscribe(String serviceName, Consumer<ServiceEvent> handler) {
        List<Consumer<ServiceEvent>> list = subscribers.get(serviceName);
        if (list != null) {
            list.remove(handler);
        }
    }
    
    private void notifySubscribers(String serviceName, ServiceEvent event) {
        // Notify service-specific subscribers
        List<Consumer<ServiceEvent>> list = subscribers.get(serviceName);
        if (list != null) {
            for (Consumer<ServiceEvent> handler : list) {
                try {
                    handler.accept(event);
                } catch (Exception e) {
                    log.error("Error in service event handler", e);
                }
            }
        }
        
        // Notify global subscribers
        for (Consumer<ServiceEvent> handler : globalSubscribers) {
            try {
                handler.accept(event);
            } catch (Exception e) {
                log.error("Error in global service event handler", e);
            }
        }
    }
    
    @Override
    public void close() {
        servicesById.clear();
        servicesByName.clear();
        subscribers.clear();
        globalSubscribers.clear();
    }
    
    /**
     * Returns service count (for monitoring).
     */
    public int getServiceCount() {
        return servicesById.size();
    }
    
    /**
     * Returns unique service name count.
     */
    public int getServiceNameCount() {
        return servicesByName.size();
    }
}

