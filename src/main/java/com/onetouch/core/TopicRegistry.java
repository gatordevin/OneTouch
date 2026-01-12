package com.onetouch.core;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Lightweight hierarchical topic registry.
 * 
 * <p>Topics use "/" as hierarchy separator. All topics are automatically
 * prefixed with the node ID to prevent collisions between robots.
 * 
 * <h2>Topic Format</h2>
 * <pre>
 * {node-id}/{component}/{subcomponent}/...
 * 
 * Examples:
 *   farmbot-1/telemetry
 *   farmbot-1/motor/left/feedback
 *   farmbot-1/motor/right/feedback
 *   farmbot-1/sensor/imu/raw
 *   farmbot-1/sensor/camera/detections
 * </pre>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * var topics = new TopicRegistry("farmbot-1");
 * 
 * // Register topics
 * topics.register("telemetry");
 * topics.register("motor/left/feedback");
 * topics.register("motor/right/feedback");
 * topics.register("sensor/imu");
 * 
 * // Get full topic name (with prefix)
 * String topic = topics.topic("motor/left/feedback");
 * // → "farmbot-1/motor/left/feedback"
 * 
 * // List all topics
 * Set<String> all = topics.all();
 * 
 * // List topics under a path
 * Set<String> motors = topics.under("motor");
 * // → ["motor/left/feedback", "motor/right/feedback"]
 * 
 * // For discovery advertisement
 * String topicList = topics.toHeaderValue();
 * // → "telemetry,motor/left/feedback,motor/right/feedback,sensor/imu"
 * }</pre>
 */
public class TopicRegistry {
    
    private final String nodeId;
    private final Set<String> topics = ConcurrentHashMap.newKeySet();
    private final Map<String, String> metadata = new ConcurrentHashMap<>();
    
    public TopicRegistry(String nodeId) {
        this.nodeId = nodeId;
    }
    
    /**
     * Register a topic.
     * 
     * @param path Topic path (without node prefix), e.g., "motor/left/feedback"
     * @return this for chaining
     */
    public TopicRegistry register(String path) {
        topics.add(normalize(path));
        return this;
    }
    
    /**
     * Register a topic with metadata.
     * 
     * @param path Topic path
     * @param meta Metadata string (e.g., "proto:DriveTelemetry,rate:50")
     */
    public TopicRegistry register(String path, String meta) {
        String normalized = normalize(path);
        topics.add(normalized);
        if (meta != null) {
            metadata.put(normalized, meta);
        }
        return this;
    }
    
    /**
     * Unregister a topic.
     */
    public TopicRegistry unregister(String path) {
        String normalized = normalize(path);
        topics.remove(normalized);
        metadata.remove(normalized);
        return this;
    }
    
    /**
     * Get the full topic name with node prefix.
     * 
     * @param path Topic path (without prefix)
     * @return Full topic name, e.g., "farmbot-1/motor/left/feedback"
     */
    public String topic(String path) {
        return nodeId + "/" + normalize(path);
    }
    
    /**
     * Get all registered topic paths (without node prefix).
     */
    public Set<String> all() {
        return new HashSet<>(topics);
    }
    
    /**
     * Get all full topic names (with node prefix).
     */
    public Set<String> allFull() {
        Set<String> result = new HashSet<>();
        for (String t : topics) {
            result.add(nodeId + "/" + t);
        }
        return result;
    }
    
    /**
     * Get topics under a path prefix.
     * 
     * @param prefix Path prefix, e.g., "motor" or "sensor/camera"
     * @return Topics matching the prefix
     */
    public Set<String> under(String prefix) {
        String normalizedPrefix = normalize(prefix);
        Set<String> result = new HashSet<>();
        for (String t : topics) {
            if (t.startsWith(normalizedPrefix + "/") || t.equals(normalizedPrefix)) {
                result.add(t);
            }
        }
        return result;
    }
    
    /**
     * Check if a topic is registered.
     */
    public boolean has(String path) {
        return topics.contains(normalize(path));
    }
    
    /**
     * Get metadata for a topic.
     */
    public String getMeta(String path) {
        return metadata.get(normalize(path));
    }
    
    /**
     * Get the node ID.
     */
    public String getNodeId() {
        return nodeId;
    }
    
    /**
     * Convert to comma-separated string for discovery header.
     */
    public String toHeaderValue() {
        return String.join(",", topics);
    }
    
    /**
     * Parse from discovery header value.
     */
    public static TopicRegistry fromHeaderValue(String nodeId, String headerValue) {
        TopicRegistry registry = new TopicRegistry(nodeId);
        if (headerValue != null && !headerValue.isEmpty()) {
            for (String topic : headerValue.split(",")) {
                registry.register(topic.trim());
            }
        }
        return registry;
    }
    
    /**
     * Build a topic tree for display.
     * 
     * @return Nested map representing the topic hierarchy
     */
    public Map<String, Object> toTree() {
        Map<String, Object> root = new LinkedHashMap<>();
        
        for (String topic : topics) {
            String[] parts = topic.split("/");
            Map<String, Object> current = root;
            
            for (int i = 0; i < parts.length; i++) {
                String part = parts[i];
                boolean isLeaf = (i == parts.length - 1);
                
                if (isLeaf) {
                    // Leaf node - store the full topic path
                    current.put(part, topic);
                } else {
                    // Branch node - get or create nested map
                    @SuppressWarnings("unchecked")
                    Map<String, Object> next = (Map<String, Object>) current.get(part);
                    if (next == null) {
                        next = new LinkedHashMap<>();
                        current.put(part, next);
                    }
                    current = next;
                }
            }
        }
        
        return root;
    }
    
    /**
     * Convert tree to JSON string.
     */
    public String toTreeJson() {
        return mapToJson(toTree());
    }
    
    private String mapToJson(Map<String, Object> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("\"").append(entry.getKey()).append("\":");
            if (entry.getValue() instanceof Map) {
                @SuppressWarnings("unchecked")
                Map<String, Object> nested = (Map<String, Object>) entry.getValue();
                sb.append(mapToJson(nested));
            } else {
                sb.append("\"").append(entry.getValue()).append("\"");
            }
        }
        sb.append("}");
        return sb.toString();
    }
    
    private String normalize(String path) {
        // Remove leading/trailing slashes, collapse multiple slashes
        if (path == null) return "";
        return path.replaceAll("^/+|/+$", "").replaceAll("/+", "/");
    }
    
    @Override
    public String toString() {
        return "TopicRegistry[" + nodeId + ": " + topics + "]";
    }
}

