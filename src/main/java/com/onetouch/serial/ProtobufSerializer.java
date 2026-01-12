package com.onetouch.serial;

import com.google.protobuf.InvalidProtocolBufferException;
import com.google.protobuf.MessageLite;
import com.google.protobuf.Parser;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.concurrent.ConcurrentHashMap;

/**
 * High-performance Protocol Buffers serializer.
 * 
 * <p>Protobuf provides:
 * <ul>
 *   <li>3-10x faster serialization than JSON</li>
 *   <li>50-80% smaller message sizes</li>
 *   <li>Strong type safety with generated classes</li>
 *   <li>Forward/backward compatibility</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * // Create serializer for a specific message type
 * var serializer = ProtobufSerializer.of(MotorTelemetry.class);
 * 
 * // Serialize
 * byte[] bytes = serializer.serialize(telemetry);
 * 
 * // Deserialize
 * MotorTelemetry decoded = serializer.deserialize(bytes);
 * }</pre>
 * 
 * @param <T> The Protocol Buffer message type
 */
public final class ProtobufSerializer<T extends MessageLite> implements Serializer<T> {
    
    private static final ConcurrentHashMap<Class<?>, Parser<?>> parserCache = new ConcurrentHashMap<>();
    
    private final Parser<T> parser;
    private final Class<T> messageClass;
    
    private ProtobufSerializer(Class<T> messageClass, Parser<T> parser) {
        this.messageClass = messageClass;
        this.parser = parser;
    }
    
    /**
     * Creates a serializer for the given message type.
     * The parser is obtained via reflection from the generated class.
     * 
     * @param messageClass The Protocol Buffer message class
     * @return A serializer for that message type
     */
    @SuppressWarnings("unchecked")
    public static <T extends MessageLite> ProtobufSerializer<T> of(Class<T> messageClass) {
        Parser<T> parser = (Parser<T>) parserCache.computeIfAbsent(messageClass, clazz -> {
            try {
                Method parserMethod = clazz.getMethod("parser");
                return (Parser<T>) parserMethod.invoke(null);
            } catch (NoSuchMethodException | IllegalAccessException | InvocationTargetException e) {
                throw new IllegalArgumentException(
                    "Cannot get parser for " + clazz.getName() + 
                    ". Ensure it's a valid Protocol Buffer message class.", e);
            }
        });
        return new ProtobufSerializer<>(messageClass, parser);
    }
    
    /**
     * Creates a serializer with an explicit parser.
     * Use this when you already have the parser instance.
     * 
     * @param parser The Protocol Buffer parser
     * @return A serializer using that parser
     */
    public static <T extends MessageLite> ProtobufSerializer<T> of(Parser<T> parser) {
        return new ProtobufSerializer<>(null, parser);
    }
    
    @Override
    public byte[] serialize(T message) {
        if (message == null) {
            return new byte[0];
        }
        return message.toByteArray();
    }
    
    @Override
    public T deserialize(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        try {
            return parser.parseFrom(data);
        } catch (InvalidProtocolBufferException e) {
            throw new SerializationException("Failed to deserialize Protocol Buffer message", e);
        }
    }
    
    /**
     * Deserializes from a byte array with offset and length.
     * Useful for zero-copy scenarios.
     */
    public T deserialize(byte[] data, int offset, int length) {
        if (data == null || length == 0) {
            return null;
        }
        try {
            return parser.parseFrom(data, offset, length);
        } catch (InvalidProtocolBufferException e) {
            throw new SerializationException("Failed to deserialize Protocol Buffer message", e);
        }
    }
    
    @Override
    public String contentType() {
        return "application/x-protobuf";
    }
    
    @Override
    public int estimateSize(T message) {
        if (message == null) {
            return 0;
        }
        return message.getSerializedSize();
    }
    
    /**
     * Returns the message class this serializer handles.
     */
    public Class<T> getMessageClass() {
        return messageClass;
    }
    
    /**
     * Returns the parser instance.
     */
    public Parser<T> getParser() {
        return parser;
    }
    
    /**
     * Clears the parser cache (for testing).
     */
    public static void clearCache() {
        parserCache.clear();
    }
}

