package com.onetouch.serial;

import com.google.flatbuffers.FlatBufferBuilder;
import com.google.flatbuffers.Table;

import java.nio.ByteBuffer;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * Zero-copy FlatBuffers serializer for high-bandwidth data.
 * 
 * <p>FlatBuffers provides:
 * <ul>
 *   <li>Zero-copy access - read data directly from buffer without parsing</li>
 *   <li>Random access - read any field without parsing entire message</li>
 *   <li>Memory efficient - no intermediate objects created</li>
 *   <li>Fast serialization - schema-driven, no reflection</li>
 * </ul>
 * 
 * <p>Use for:
 * <ul>
 *   <li>High-resolution camera frames</li>
 *   <li>LIDAR point clouds</li>
 *   <li>Large batch telemetry</li>
 *   <li>Any message &gt;1KB where parsing overhead matters</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * // Create serializer with root accessor
 * var serializer = FlatBufferSerializer.of(CameraFrame::getRootAsCameraFrame);
 * 
 * // Build and serialize
 * FlatBufferBuilder builder = new FlatBufferBuilder(1024);
 * // ... build message ...
 * byte[] bytes = serializer.serialize(builder);
 * 
 * // Zero-copy deserialize
 * CameraFrame frame = serializer.deserializeZeroCopy(ByteBuffer.wrap(bytes));
 * }</pre>
 * 
 * @param <T> The FlatBuffer Table type
 */
public final class FlatBufferSerializer<T extends Table> implements Serializer<T> {
    
    private final Function<ByteBuffer, T> rootAccessor;
    private final BiFunction<FlatBufferBuilder, T, Integer> builderSerializer;
    
    private FlatBufferSerializer(
            Function<ByteBuffer, T> rootAccessor,
            BiFunction<FlatBufferBuilder, T, Integer> builderSerializer) {
        this.rootAccessor = rootAccessor;
        this.builderSerializer = builderSerializer;
    }
    
    /**
     * Creates a serializer with a root accessor function.
     * The accessor is typically generated as getRootAsXxx(ByteBuffer).
     * 
     * @param rootAccessor Function to get root table from ByteBuffer
     * @return A serializer for that FlatBuffer type
     */
    public static <T extends Table> FlatBufferSerializer<T> of(
            Function<ByteBuffer, T> rootAccessor) {
        return new FlatBufferSerializer<>(rootAccessor, null);
    }
    
    /**
     * Creates a serializer with both accessor and builder function.
     * 
     * @param rootAccessor Function to get root table from ByteBuffer
     * @param builderSerializer Function to serialize object to builder offset
     * @return A serializer for that FlatBuffer type
     */
    public static <T extends Table> FlatBufferSerializer<T> of(
            Function<ByteBuffer, T> rootAccessor,
            BiFunction<FlatBufferBuilder, T, Integer> builderSerializer) {
        return new FlatBufferSerializer<>(rootAccessor, builderSerializer);
    }
    
    @Override
    public byte[] serialize(T object) {
        if (object == null) {
            return new byte[0];
        }
        
        // Get the underlying ByteBuffer using reflection
        try {
            java.lang.reflect.Field bbField = Table.class.getDeclaredField("bb");
            bbField.setAccessible(true);
            ByteBuffer bb = (ByteBuffer) bbField.get(object);
            
            if (bb == null) {
                throw new SerializationException("FlatBuffer object has no backing buffer");
            }
            
            // Return a copy of the buffer contents
            byte[] result = new byte[bb.remaining()];
            bb.duplicate().get(result);
            return result;
        } catch (NoSuchFieldException | IllegalAccessException e) {
            throw new SerializationException("Failed to access FlatBuffer internal buffer", e);
        }
    }
    
    /**
     * Serializes from a FlatBufferBuilder.
     * Call this after finishing the builder.
     */
    public byte[] serialize(FlatBufferBuilder builder) {
        return builder.sizedByteArray();
    }
    
    @Override
    public T deserialize(byte[] data) {
        if (data == null || data.length == 0) {
            return null;
        }
        return rootAccessor.apply(ByteBuffer.wrap(data));
    }
    
    /**
     * Zero-copy deserialize from a ByteBuffer.
     * The returned Table reads directly from the buffer without copying.
     * 
     * <p><b>Important:</b> The returned object is only valid while the
     * ByteBuffer remains unchanged. Do not modify the buffer!
     * 
     * @param buffer ByteBuffer containing the FlatBuffer data
     * @return Table reading directly from the buffer
     */
    public T deserializeZeroCopy(ByteBuffer buffer) {
        if (buffer == null || !buffer.hasRemaining()) {
            return null;
        }
        return rootAccessor.apply(buffer);
    }
    
    /**
     * Deserialize from a byte array with offset.
     * Useful for reading from larger buffers.
     */
    public T deserialize(byte[] data, int offset, int length) {
        if (data == null || length == 0) {
            return null;
        }
        return rootAccessor.apply(ByteBuffer.wrap(data, offset, length));
    }
    
    @Override
    public String contentType() {
        return "application/x-flatbuffers";
    }
    
    @Override
    public int estimateSize(T object) {
        if (object == null) {
            return 0;
        }
        try {
            java.lang.reflect.Field bbField = Table.class.getDeclaredField("bb");
            bbField.setAccessible(true);
            ByteBuffer bb = (ByteBuffer) bbField.get(object);
            return bb != null ? bb.remaining() : -1;
        } catch (Exception e) {
            return -1;
        }
    }
    
    /**
     * Creates a new FlatBufferBuilder with default initial size.
     */
    public static FlatBufferBuilder newBuilder() {
        return new FlatBufferBuilder(1024);
    }
    
    /**
     * Creates a new FlatBufferBuilder with specified initial size.
     */
    public static FlatBufferBuilder newBuilder(int initialSize) {
        return new FlatBufferBuilder(initialSize);
    }
    
    /**
     * Utility to finish a builder and get bytes.
     */
    public static byte[] finish(FlatBufferBuilder builder, int rootOffset) {
        builder.finish(rootOffset);
        return builder.sizedByteArray();
    }
}
