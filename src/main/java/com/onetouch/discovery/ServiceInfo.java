package com.onetouch.discovery;

import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Information about a registered service instance.
 */
public record ServiceInfo(
    String id,
    String name,
    String endpoint,
    Map<String, String> metadata,
    int weight,
    Instant registeredAt,
    Instant lastSeen
) {
    /**
     * Creates a new ServiceInfo builder.
     */
    public static Builder builder() {
        return new Builder();
    }
    
    /**
     * Creates a copy with updated lastSeen time.
     */
    public ServiceInfo withLastSeen(Instant time) {
        return new ServiceInfo(id, name, endpoint, metadata, weight, registeredAt, time);
    }
    
    /**
     * Gets a metadata value.
     */
    public String getMetadata(String key) {
        return metadata.get(key);
    }
    
    /**
     * Gets a metadata value with default.
     */
    public String getMetadata(String key, String defaultValue) {
        return metadata.getOrDefault(key, defaultValue);
    }
    
    /**
     * Builder for ServiceInfo.
     */
    public static class Builder {
        private String id;
        private String name;
        private String endpoint;
        private Map<String, String> metadata = new HashMap<>();
        private int weight = 1;
        private Instant registeredAt;
        
        public Builder id(String id) {
            this.id = id;
            return this;
        }
        
        public Builder name(String name) {
            this.name = name;
            return this;
        }
        
        public Builder endpoint(String endpoint) {
            this.endpoint = endpoint;
            return this;
        }
        
        public Builder metadata(Map<String, String> metadata) {
            this.metadata.putAll(metadata);
            return this;
        }
        
        public Builder metadata(String key, String value) {
            this.metadata.put(key, value);
            return this;
        }
        
        public Builder weight(int weight) {
            this.weight = weight;
            return this;
        }
        
        public Builder registeredAt(Instant time) {
            this.registeredAt = time;
            return this;
        }
        
        public ServiceInfo build() {
            if (id == null) {
                id = UUID.randomUUID().toString();
            }
            if (name == null) {
                throw new IllegalStateException("Service name is required");
            }
            if (endpoint == null) {
                throw new IllegalStateException("Service endpoint is required");
            }
            if (registeredAt == null) {
                registeredAt = Instant.now();
            }
            
            return new ServiceInfo(
                id, name, endpoint, 
                Map.copyOf(metadata), 
                weight, registeredAt, registeredAt
            );
        }
    }
}

