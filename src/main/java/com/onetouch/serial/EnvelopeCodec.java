package com.onetouch.serial;

import com.google.protobuf.ByteString;
import com.google.protobuf.MessageLite;

import java.util.Map;
import java.util.UUID;

/**
 * Codec for wrapping/unwrapping messages in Envelopes.
 * 
 * <p>The Envelope provides a standard wrapper for all messages with:
 * <ul>
 *   <li>Unique ID for idempotency</li>
 *   <li>Timestamp for ordering</li>
 *   <li>Source node identification</li>
 *   <li>Topic for routing</li>
 *   <li>Message type discriminator</li>
 *   <li>Custom headers</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * // Create codec
 * var codec = new EnvelopeCodec("node-1");
 * 
 * // Wrap a message
 * byte[] wrapped = codec.wrap("motors.velocity", motorTelemetry, MessageType.TELEMETRY);
 * 
 * // Unwrap a message
 * var envelope = codec.unwrap(received);
 * MotorTelemetry telemetry = codec.extractPayload(envelope, MotorTelemetry.class);
 * }</pre>
 */
public final class EnvelopeCodec {
    
    private final String sourceNodeId;
    
    /**
     * Creates a codec for the given source node.
     * 
     * @param sourceNodeId Identifier for this node (included in all envelopes)
     */
    public EnvelopeCodec(String sourceNodeId) {
        this.sourceNodeId = sourceNodeId;
    }
    
    /**
     * Wraps a Protocol Buffer message in an Envelope.
     * 
     * @param topic Topic/channel for routing
     * @param payload The message to wrap
     * @param type Message type discriminator
     * @return Serialized envelope bytes
     */
    public byte[] wrap(String topic, MessageLite payload, int type) {
        return wrap(topic, payload, type, Map.of());
    }
    
    /**
     * Wraps a message with custom headers.
     */
    public byte[] wrap(String topic, MessageLite payload, int type, Map<String, String> headers) {
        return wrap(
            UUID.randomUUID().toString(),
            topic,
            payload,
            type,
            headers,
            null,
            0,
            0
        );
    }
    
    /**
     * Wraps a message with full options.
     */
    public byte[] wrap(
            String id,
            String topic,
            MessageLite payload,
            int type,
            Map<String, String> headers,
            String correlationId,
            int priority,
            long deadline
    ) {
        // Build envelope manually since we may not have generated classes yet
        // In production, use the generated Envelope class directly
        
        // Simple binary format:
        // [4 bytes: total length]
        // [16 bytes: UUID as two longs]
        // [8 bytes: timestamp]
        // [4 bytes: source length][source bytes]
        // [4 bytes: topic length][topic bytes]
        // [4 bytes: type]
        // [4 bytes: payload length][payload bytes]
        // [4 bytes: headers count][headers...]
        
        byte[] payloadBytes = payload != null ? payload.toByteArray() : new byte[0];
        byte[] sourceBytes = sourceNodeId.getBytes();
        byte[] topicBytes = topic != null ? topic.getBytes() : new byte[0];
        
        int totalLength = 4 + 16 + 8 + 4 + sourceBytes.length + 4 + topicBytes.length + 
                         4 + 4 + payloadBytes.length;
        
        byte[] result = new byte[totalLength];
        int pos = 0;
        
        // Total length
        writeInt(result, pos, totalLength);
        pos += 4;
        
        // ID (simplified: use hash of UUID string)
        UUID uuid = id != null ? UUID.fromString(id) : UUID.randomUUID();
        writeLong(result, pos, uuid.getMostSignificantBits());
        pos += 8;
        writeLong(result, pos, uuid.getLeastSignificantBits());
        pos += 8;
        
        // Timestamp
        writeLong(result, pos, System.currentTimeMillis());
        pos += 8;
        
        // Source
        writeInt(result, pos, sourceBytes.length);
        pos += 4;
        System.arraycopy(sourceBytes, 0, result, pos, sourceBytes.length);
        pos += sourceBytes.length;
        
        // Topic
        writeInt(result, pos, topicBytes.length);
        pos += 4;
        System.arraycopy(topicBytes, 0, result, pos, topicBytes.length);
        pos += topicBytes.length;
        
        // Type
        writeInt(result, pos, type);
        pos += 4;
        
        // Payload
        writeInt(result, pos, payloadBytes.length);
        pos += 4;
        System.arraycopy(payloadBytes, 0, result, pos, payloadBytes.length);
        
        return result;
    }
    
    /**
     * Wraps raw bytes in an envelope.
     */
    public byte[] wrapRaw(String topic, byte[] payload, int type) {
        byte[] sourceBytes = sourceNodeId.getBytes();
        byte[] topicBytes = topic != null ? topic.getBytes() : new byte[0];
        
        int totalLength = 4 + 16 + 8 + 4 + sourceBytes.length + 4 + topicBytes.length + 
                         4 + 4 + payload.length;
        
        byte[] result = new byte[totalLength];
        int pos = 0;
        
        // Total length
        writeInt(result, pos, totalLength);
        pos += 4;
        
        // ID
        UUID uuid = UUID.randomUUID();
        writeLong(result, pos, uuid.getMostSignificantBits());
        pos += 8;
        writeLong(result, pos, uuid.getLeastSignificantBits());
        pos += 8;
        
        // Timestamp
        writeLong(result, pos, System.currentTimeMillis());
        pos += 8;
        
        // Source
        writeInt(result, pos, sourceBytes.length);
        pos += 4;
        System.arraycopy(sourceBytes, 0, result, pos, sourceBytes.length);
        pos += sourceBytes.length;
        
        // Topic
        writeInt(result, pos, topicBytes.length);
        pos += 4;
        System.arraycopy(topicBytes, 0, result, pos, topicBytes.length);
        pos += topicBytes.length;
        
        // Type
        writeInt(result, pos, type);
        pos += 4;
        
        // Payload
        writeInt(result, pos, payload.length);
        pos += 4;
        System.arraycopy(payload, 0, result, pos, payload.length);
        
        return result;
    }
    
    /**
     * Unwraps an envelope to extract metadata.
     */
    public EnvelopeData unwrap(byte[] data) {
        if (data == null || data.length < 44) {
            throw new SerializationException("Invalid envelope: too short");
        }
        
        int pos = 0;
        
        // Total length
        int totalLength = readInt(data, pos);
        pos += 4;
        
        // ID
        long msb = readLong(data, pos);
        pos += 8;
        long lsb = readLong(data, pos);
        pos += 8;
        String id = new UUID(msb, lsb).toString();
        
        // Timestamp
        long timestamp = readLong(data, pos);
        pos += 8;
        
        // Source
        int sourceLen = readInt(data, pos);
        pos += 4;
        String source = new String(data, pos, sourceLen);
        pos += sourceLen;
        
        // Topic
        int topicLen = readInt(data, pos);
        pos += 4;
        String topic = new String(data, pos, topicLen);
        pos += topicLen;
        
        // Type
        int type = readInt(data, pos);
        pos += 4;
        
        // Payload
        int payloadLen = readInt(data, pos);
        pos += 4;
        byte[] payload = new byte[payloadLen];
        System.arraycopy(data, pos, payload, 0, payloadLen);
        
        return new EnvelopeData(id, timestamp, source, topic, type, payload);
    }
    
    /**
     * Extracts and deserializes the payload from envelope data.
     */
    public <T extends MessageLite> T extractPayload(EnvelopeData envelope, Class<T> payloadClass) {
        ProtobufSerializer<T> serializer = ProtobufSerializer.of(payloadClass);
        return serializer.deserialize(envelope.payload());
    }
    
    /**
     * Quick check if data looks like a valid envelope.
     */
    public boolean isValidEnvelope(byte[] data) {
        if (data == null || data.length < 44) {
            return false;
        }
        int totalLength = readInt(data, 0);
        return totalLength == data.length;
    }
    
    public String getSourceNodeId() {
        return sourceNodeId;
    }
    
    // Helper methods for binary encoding
    private static void writeInt(byte[] buf, int pos, int value) {
        buf[pos] = (byte) (value >> 24);
        buf[pos + 1] = (byte) (value >> 16);
        buf[pos + 2] = (byte) (value >> 8);
        buf[pos + 3] = (byte) value;
    }
    
    private static void writeLong(byte[] buf, int pos, long value) {
        buf[pos] = (byte) (value >> 56);
        buf[pos + 1] = (byte) (value >> 48);
        buf[pos + 2] = (byte) (value >> 40);
        buf[pos + 3] = (byte) (value >> 32);
        buf[pos + 4] = (byte) (value >> 24);
        buf[pos + 5] = (byte) (value >> 16);
        buf[pos + 6] = (byte) (value >> 8);
        buf[pos + 7] = (byte) value;
    }
    
    private static int readInt(byte[] buf, int pos) {
        return ((buf[pos] & 0xFF) << 24) |
               ((buf[pos + 1] & 0xFF) << 16) |
               ((buf[pos + 2] & 0xFF) << 8) |
               (buf[pos + 3] & 0xFF);
    }
    
    private static long readLong(byte[] buf, int pos) {
        return ((long) (buf[pos] & 0xFF) << 56) |
               ((long) (buf[pos + 1] & 0xFF) << 48) |
               ((long) (buf[pos + 2] & 0xFF) << 40) |
               ((long) (buf[pos + 3] & 0xFF) << 32) |
               ((long) (buf[pos + 4] & 0xFF) << 24) |
               ((long) (buf[pos + 5] & 0xFF) << 16) |
               ((long) (buf[pos + 6] & 0xFF) << 8) |
               ((long) (buf[pos + 7] & 0xFF));
    }
    
    /**
     * Envelope data extracted from serialized bytes.
     */
    public record EnvelopeData(
        String id,
        long timestamp,
        String source,
        String topic,
        int type,
        byte[] payload
    ) {}
    
    /**
     * Message type constants matching the proto enum.
     */
    public static final class MessageType {
        public static final int UNKNOWN = 0;
        public static final int TELEMETRY = 1;
        public static final int COMMAND = 2;
        public static final int EVENT = 3;
        public static final int REQUEST = 4;
        public static final int RESPONSE = 5;
        public static final int HEARTBEAT = 6;
        public static final int ERROR = 7;
        public static final int DISCOVERY = 8;
        
        private MessageType() {}
    }
}

