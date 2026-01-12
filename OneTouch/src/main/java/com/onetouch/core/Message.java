package com.onetouch.core;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

/**
 * Immutable message wrapper for all OneTouch communications.
 * Supports both binary payloads and string data.
 * 
 * <p>Each message has a unique ID for idempotency checking.
 */
public record Message(
    String id,
    String topic,
    byte[] payload,
    long timestamp,
    String source
) {
    
    /**
     * Creates a new message with auto-generated ID and timestamp.
     */
    public static Message create(String topic, byte[] payload) {
        return new Message(
            UUID.randomUUID().toString(),
            topic,
            payload,
            System.currentTimeMillis(),
            null
        );
    }
    
    /**
     * Creates a new message with string payload.
     */
    public static Message create(String topic, String payload) {
        return create(topic, payload.getBytes(StandardCharsets.UTF_8));
    }
    
    /**
     * Creates a message with a specific source identifier.
     */
    public static Message create(String topic, byte[] payload, String source) {
        return new Message(
            UUID.randomUUID().toString(),
            topic,
            payload,
            System.currentTimeMillis(),
            source
        );
    }
    
    /**
     * Returns payload as a UTF-8 string.
     */
    public String payloadAsString() {
        return new String(payload, StandardCharsets.UTF_8);
    }
    
    /**
     * Returns the timestamp as an Instant.
     */
    public Instant timestampAsInstant() {
        return Instant.ofEpochMilli(timestamp);
    }
    
    /**
     * Creates a copy with a new source.
     */
    public Message withSource(String newSource) {
        return new Message(id, topic, payload, timestamp, newSource);
    }
    
    @Override
    public String toString() {
        return "Message[id=" + id.substring(0, 8) + 
               ", topic=" + topic + 
               ", size=" + payload.length + "B" +
               ", ts=" + timestamp + "]";
    }
}

