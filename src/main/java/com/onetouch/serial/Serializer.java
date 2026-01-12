package com.onetouch.serial;

/**
 * Interface for message serialization/deserialization.
 * 
 * <p>Implement this for custom serialization formats.
 * Built-in implementations:
 * <ul>
 *   <li>{@link ProtobufSerializer} - High-performance binary (recommended)</li>
 *   <li>{@link FlatBufferSerializer} - Zero-copy for large data</li>
 *   <li>{@link JsonSerializer} - Human-readable (debug)</li>
 *   <li>{@link BinarySerializer} - Simple primitives</li>
 * </ul>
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
    
    /**
     * Estimates the serialized size of an object.
     * Returns -1 if unknown.
     */
    default int estimateSize(T object) {
        return -1;
    }
}
