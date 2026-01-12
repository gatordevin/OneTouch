package com.onetouch.serial;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;

/**
 * High-performance binary serializer for primitive types and simple objects.
 * 
 * <p>Format: [type_byte][length (if variable)][data]
 * 
 * <p>For complex domain objects, use Protocol Buffers instead.
 */
public class BinarySerializer {
    
    // Type markers
    private static final byte TYPE_NULL = 0;
    private static final byte TYPE_BOOL = 1;
    private static final byte TYPE_INT = 2;
    private static final byte TYPE_LONG = 3;
    private static final byte TYPE_DOUBLE = 4;
    private static final byte TYPE_STRING = 5;
    private static final byte TYPE_BYTES = 6;
    
    /**
     * Serializes a value to bytes.
     */
    public byte[] serialize(Object value) {
        if (value == null) {
            return new byte[]{TYPE_NULL};
        }
        
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             DataOutputStream dos = new DataOutputStream(baos)) {
            
            writeValue(dos, value);
            return baos.toByteArray();
            
        } catch (IOException e) {
            throw new RuntimeException("Serialization failed", e);
        }
    }
    
    /**
     * Deserializes bytes to a value.
     */
    public Object deserialize(byte[] data) {
        try (ByteArrayInputStream bais = new ByteArrayInputStream(data);
             DataInputStream dis = new DataInputStream(bais)) {
            
            return readValue(dis);
            
        } catch (IOException e) {
            throw new RuntimeException("Deserialization failed", e);
        }
    }
    
    private void writeValue(DataOutputStream dos, Object value) throws IOException {
        if (value == null) {
            dos.writeByte(TYPE_NULL);
        } else if (value instanceof Boolean b) {
            dos.writeByte(TYPE_BOOL);
            dos.writeBoolean(b);
        } else if (value instanceof Integer i) {
            dos.writeByte(TYPE_INT);
            dos.writeInt(i);
        } else if (value instanceof Long l) {
            dos.writeByte(TYPE_LONG);
            dos.writeLong(l);
        } else if (value instanceof Double d) {
            dos.writeByte(TYPE_DOUBLE);
            dos.writeDouble(d);
        } else if (value instanceof String s) {
            dos.writeByte(TYPE_STRING);
            byte[] bytes = s.getBytes(StandardCharsets.UTF_8);
            dos.writeInt(bytes.length);
            dos.write(bytes);
        } else if (value instanceof byte[] bytes) {
            dos.writeByte(TYPE_BYTES);
            dos.writeInt(bytes.length);
            dos.write(bytes);
        } else {
            throw new IllegalArgumentException("Unsupported type: " + value.getClass());
        }
    }
    
    private Object readValue(DataInputStream dis) throws IOException {
        byte type = dis.readByte();
        return switch (type) {
            case TYPE_NULL -> null;
            case TYPE_BOOL -> dis.readBoolean();
            case TYPE_INT -> dis.readInt();
            case TYPE_LONG -> dis.readLong();
            case TYPE_DOUBLE -> dis.readDouble();
            case TYPE_STRING -> {
                int len = dis.readInt();
                byte[] bytes = new byte[len];
                dis.readFully(bytes);
                yield new String(bytes, StandardCharsets.UTF_8);
            }
            case TYPE_BYTES -> {
                int len = dis.readInt();
                byte[] bytes = new byte[len];
                dis.readFully(bytes);
                yield bytes;
            }
            default -> throw new IOException("Unknown type: " + type);
        };
    }
    
    // Convenience methods for common types
    
    public static byte[] packInt(int value) {
        return ByteBuffer.allocate(4).putInt(value).array();
    }
    
    public static int unpackInt(byte[] data) {
        return ByteBuffer.wrap(data).getInt();
    }
    
    public static byte[] packLong(long value) {
        return ByteBuffer.allocate(8).putLong(value).array();
    }
    
    public static long unpackLong(byte[] data) {
        return ByteBuffer.wrap(data).getLong();
    }
    
    public static byte[] packDouble(double value) {
        return ByteBuffer.allocate(8).putDouble(value).array();
    }
    
    public static double unpackDouble(byte[] data) {
        return ByteBuffer.wrap(data).getDouble();
    }
    
    public static byte[] packDoubles(double... values) {
        ByteBuffer buf = ByteBuffer.allocate(values.length * 8);
        for (double v : values) {
            buf.putDouble(v);
        }
        return buf.array();
    }
    
    public static double[] unpackDoubles(byte[] data) {
        ByteBuffer buf = ByteBuffer.wrap(data);
        double[] result = new double[data.length / 8];
        for (int i = 0; i < result.length; i++) {
            result[i] = buf.getDouble();
        }
        return result;
    }
}

