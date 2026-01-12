package com.onetouch.serial;

/**
 * Interface for message serialization/deserialization.
 * 
 * <p>Implement this for custom serialization formats.
 * Built-in implementations: ProtobufSerializer, JsonSerializer
 * 
 * @param <T> The type to serialize
 */
public interface Serializer<T> {
    
    /**
     * Serializes an object to bytes.
     */
    byte[] serialize(T object);
    
    /**
     * Deserializes bytes to an object.
     */
    T deserialize(byte[] data);
    
    /**
     * Returns the content type (e.g., "application/protobuf").
     */
    default String contentType() {
        return "application/octet-stream";
    }
}

