package com.onetouch.pico;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Binary codec for OneTouch protocol.
 * 
 * Frame Format:
 * ┌──────────┬──────────┬──────────┬──────────┬──────────────────┐
 * │  Magic   │   Type   │  Flags   │  Length  │     Payload      │
 * │  2 bytes │  1 byte  │  1 byte  │  2 bytes │  N bytes         │
 * └──────────┴──────────┴──────────┴──────────┴──────────────────┘
 * 
 * Magic:   0x4F54 ("OT" for OneTouch)
 * Type:    MessageType enum
 * Flags:   Bit flags (priority, requires_ack, etc.)
 * Length:  Payload length (big-endian)
 * Payload: Binary-encoded message
 */
public final class OneTouchCodec {
    
    public static final short FRAME_MAGIC = 0x4F54;  // "OT"
    public static final int HEADER_SIZE = 6;
    public static final int MAX_FRAME_SIZE = 512;
    
    // Message Types (matches proto/Arduino)
    public enum MessageType {
        UNKNOWN(0),
        TELEMETRY(1),
        COMMAND(2),
        EVENT(3),
        REQUEST(4),
        RESPONSE(5),
        HEARTBEAT(6),
        ERROR(7),
        DISCOVERY(8);
        
        public final int value;
        MessageType(int value) { this.value = value; }
        
        public static MessageType fromValue(int value) {
            for (var t : values()) if (t.value == value) return t;
            return UNKNOWN;
        }
    }
    
    // Flags
    public static final byte FLAG_NONE = 0x00;
    public static final byte FLAG_REQUIRES_ACK = 0x01;
    public static final byte FLAG_PRIORITY_HIGH = 0x02;
    
    // Command Types
    public enum CommandType {
        UNKNOWN(0),
        SET_VELOCITY(1),
        SET_POSITION(2),
        SET_TORQUE(3),
        SET_DUTY(4),
        STOP(5),
        HOLD(6),
        ESTOP(7),
        CLEAR_ERROR(8),
        CALIBRATE(9),
        HOME(10),
        SET_PID(11),
        GET_STATE(12),
        ENABLE_SAFETY(13),
        DISABLE_SAFETY(14),
        HEARTBEAT(15),
        PING(16),
        APPLY_CONFIG(17),
        SAVE_CONFIG(18),
        REBOOT(19);
        
        public final int value;
        CommandType(int value) { this.value = value; }
    }
    
    // Motor State
    public enum MotorState {
        UNKNOWN(0),
        DISABLED(1),
        IDLE(2),
        RUNNING(3),
        CALIBRATING(4),
        ERROR(5),
        ESTOP(6);
        
        public final int value;
        MotorState(int value) { this.value = value; }
        
        public static MotorState fromValue(int value) {
            for (var s : values()) if (s.value == value) return s;
            return UNKNOWN;
        }
    }
    
    // Control Mode
    public enum ControlMode {
        DISABLED(0),
        VELOCITY(1),
        POSITION(2),
        TORQUE(3),
        DUTY_CYCLE(4);
        
        public final int value;
        ControlMode(int value) { this.value = value; }
        
        public static ControlMode fromValue(int value) {
            for (var m : values()) if (m.value == value) return m;
            return DISABLED;
        }
    }
    
    // ================================================================
    // MESSAGE STRUCTURES (match Arduino packed structs)
    // ================================================================
    
    /**
     * Motor telemetry - 44 bytes
     */
    public record MotorTelemetry(
        long timestamp,        // 8 bytes
        float velocity,        // 4 bytes
        float position,        // 4 bytes
        float torque,          // 4 bytes
        float current,         // 4 bytes
        float temperature,     // 4 bytes
        float busVoltage,      // 4 bytes
        int errorFlags,        // 4 bytes
        int sequence,          // 4 bytes
        MotorState state,      // 1 byte
        int controlMode        // 1 byte
    ) {
        public static final int SIZE = 44;
        
        public static MotorTelemetry decode(ByteBuffer buf) {
            buf.order(ByteOrder.LITTLE_ENDIAN);
            return new MotorTelemetry(
                buf.getLong(),        // timestamp
                buf.getFloat(),       // velocity
                buf.getFloat(),       // position
                buf.getFloat(),       // torque
                buf.getFloat(),       // current
                buf.getFloat(),       // temperature
                buf.getFloat(),       // busVoltage
                buf.getInt(),         // errorFlags
                buf.getInt(),         // sequence
                MotorState.fromValue(buf.get() & 0xFF),  // state
                buf.get() & 0xFF      // controlMode
            );
        }
        
        public boolean hasError() { return errorFlags != 0; }
        public boolean isRunning() { return state == MotorState.RUNNING; }
        public boolean isIdle() { return state == MotorState.IDLE; }
    }
    
    /**
     * Motor command - 32 bytes
     */
    public record MotorCommand(
        int commandId,         // 4 bytes
        float targetValue,     // 4 bytes
        float maxVelocity,     // 4 bytes
        float maxAcceleration, // 4 bytes
        long deadlineMs,       // 8 bytes
        CommandType commandType, // 1 byte
        int priority           // 1 byte
    ) {
        public static final int SIZE = 32;
        
        public byte[] encode() {
            ByteBuffer buf = ByteBuffer.allocate(SIZE);
            buf.order(ByteOrder.LITTLE_ENDIAN);
            buf.putInt(commandId);
            buf.putFloat(targetValue);
            buf.putFloat(maxVelocity);
            buf.putFloat(maxAcceleration);
            buf.putLong(deadlineMs);
            buf.put((byte) commandType.value);
            buf.put((byte) priority);
            buf.put(new byte[6]);  // reserved
            return buf.array();
        }
        
        public static MotorCommand create(CommandType type, float value) {
            return new MotorCommand(
                nextCommandId(),
                value,
                0, 0, 0,
                type,
                0
            );
        }
        
        private static int commandIdCounter = 0;
        private static int nextCommandId() {
            return ++commandIdCounter;
        }
    }
    
    /**
     * Command response - 24 bytes
     */
    public record CommandResponse(
        int correlationId,     // 4 bytes
        float resultValue,     // 4 bytes
        int errorCode,         // 4 bytes
        boolean success,       // 1 byte
        MotorState state       // 1 byte
    ) {
        public static final int SIZE = 24;
        
        public static CommandResponse decode(ByteBuffer buf) {
            buf.order(ByteOrder.LITTLE_ENDIAN);
            return new CommandResponse(
                buf.getInt(),         // correlationId
                buf.getFloat(),       // resultValue
                buf.getInt(),         // errorCode
                buf.get() != 0,       // success
                MotorState.fromValue(buf.get() & 0xFF)  // state
            );
        }
    }
    
    /**
     * Heartbeat message - 36+ bytes
     */
    public record Heartbeat(
        long timestamp,
        long uptimeMs,
        int freeHeap,
        int sequence,
        int status,
        int clientCount,
        boolean safetyEnabled,
        boolean motorAllowed,
        boolean jetsonConnected,
        boolean odriveConnected,
        float commandedVelocity
    ) {
        public static final int SIZE = 40;
        
        public static Heartbeat decode(ByteBuffer buf) {
            buf.order(ByteOrder.LITTLE_ENDIAN);
            return new Heartbeat(
                buf.getLong(),        // timestamp
                buf.getLong(),        // uptimeMs
                buf.getInt(),         // freeHeap
                buf.getInt(),         // sequence
                buf.get() & 0xFF,     // status
                buf.get() & 0xFF,     // clientCount
                buf.get() != 0,       // safetyEnabled
                buf.get() != 0,       // motorAllowed
                buf.get() != 0,       // jetsonConnected
                buf.get() != 0,       // odriveConnected
                buf.getFloat()        // commandedVelocity
            );
        }
    }
    
    /**
     * Safety event - 20 bytes
     */
    public record SafetyEvent(
        long timestamp,
        float previousVelocity,
        int eventType,
        boolean motorStopped
    ) {
        public static final int SIZE = 20;
        
        public static SafetyEvent decode(ByteBuffer buf) {
            buf.order(ByteOrder.LITTLE_ENDIAN);
            return new SafetyEvent(
                buf.getLong(),        // timestamp
                buf.getFloat(),       // previousVelocity
                buf.get() & 0xFF,     // eventType
                buf.get() != 0        // motorStopped
            );
        }
        
        public String eventTypeName() {
            return switch (eventType) {
                case 0 -> "TIMEOUT";
                case 1 -> "DISCONNECT";
                case 2 -> "ERROR";
                default -> "UNKNOWN";
            };
        }
    }
    
    // ================================================================
    // FRAME ENCODING
    // ================================================================
    
    /**
     * Encode a command frame.
     */
    public static byte[] encodeCommand(MotorCommand cmd) {
        byte[] payload = cmd.encode();
        return encodeFrame(MessageType.COMMAND, FLAG_REQUIRES_ACK, payload);
    }
    
    /**
     * Encode a frame with header.
     */
    public static byte[] encodeFrame(MessageType type, byte flags, byte[] payload) {
        ByteBuffer buf = ByteBuffer.allocate(HEADER_SIZE + payload.length);
        buf.order(ByteOrder.BIG_ENDIAN);
        
        buf.putShort(FRAME_MAGIC);
        buf.put((byte) type.value);
        buf.put(flags);
        buf.putShort((short) payload.length);
        buf.put(payload);
        
        return buf.array();
    }
    
    // ================================================================
    // FRAME DECODING
    // ================================================================
    
    /**
     * Parse frame header.
     * Returns payload length, or -1 if invalid.
     */
    public static int parseHeader(byte[] data, int offset, FrameHeader out) {
        if (data.length - offset < HEADER_SIZE) return -1;
        
        ByteBuffer buf = ByteBuffer.wrap(data, offset, HEADER_SIZE);
        buf.order(ByteOrder.BIG_ENDIAN);
        
        short magic = buf.getShort();
        if (magic != FRAME_MAGIC) return -1;
        
        out.type = MessageType.fromValue(buf.get() & 0xFF);
        out.flags = buf.get();
        int payloadLen = buf.getShort() & 0xFFFF;
        
        return payloadLen;
    }
    
    /**
     * Decode a complete frame.
     */
    public static DecodedFrame decodeFrame(byte[] data, int offset, int length) {
        FrameHeader header = new FrameHeader();
        int payloadLen = parseHeader(data, offset, header);
        
        if (payloadLen < 0 || length < HEADER_SIZE + payloadLen) {
            return null;
        }
        
        // Check for topic
        int payloadStart = offset + HEADER_SIZE;
        String topic = null;
        int messageStart = payloadStart;
        
        // Messages with topics have: [1-byte topic_len][topic][message]
        if (header.type == MessageType.TELEMETRY || 
            header.type == MessageType.HEARTBEAT ||
            header.type == MessageType.EVENT ||
            header.type == MessageType.DISCOVERY) {
            
            int topicLen = data[payloadStart] & 0xFF;
            if (topicLen > 0 && topicLen < 64) {
                topic = new String(data, payloadStart + 1, topicLen, StandardCharsets.UTF_8);
                messageStart = payloadStart + 1 + topicLen;
            }
        }
        
        int messageLen = payloadLen - (messageStart - payloadStart);
        ByteBuffer msgBuf = ByteBuffer.wrap(data, messageStart, messageLen);
        
        Object message = switch (header.type) {
            case TELEMETRY -> MotorTelemetry.decode(msgBuf);
            case RESPONSE -> CommandResponse.decode(msgBuf);
            case HEARTBEAT -> Heartbeat.decode(msgBuf);
            case EVENT -> SafetyEvent.decode(msgBuf);
            default -> null;
        };
        
        return new DecodedFrame(header.type, header.flags, topic, message);
    }
    
    public static class FrameHeader {
        public MessageType type;
        public byte flags;
    }
    
    public record DecodedFrame(
        MessageType type,
        byte flags,
        String topic,
        Object message
    ) {}
    
    // ================================================================
    // FRAME READER (streaming)
    // ================================================================
    
    /**
     * Streaming frame reader for TCP connections.
     */
    public static class FrameReader {
        private enum State {
            WAITING_MAGIC_1, WAITING_MAGIC_2, WAITING_TYPE, 
            WAITING_FLAGS, WAITING_LENGTH_1, WAITING_LENGTH_2, 
            READING_PAYLOAD, FRAME_READY
        }
        
        private State state = State.WAITING_MAGIC_1;
        private final byte[] buffer = new byte[MAX_FRAME_SIZE];
        private int payloadIndex = 0;
        private int payloadLength = 0;
        
        /**
         * Feed a byte, returns true when a complete frame is ready.
         */
        public boolean feed(byte b) {
            int unsigned = b & 0xFF;
            
            switch (state) {
                case WAITING_MAGIC_1:
                    if (unsigned == ((FRAME_MAGIC >> 8) & 0xFF)) {
                        buffer[0] = b;
                        state = State.WAITING_MAGIC_2;
                    }
                    break;
                    
                case WAITING_MAGIC_2:
                    if (unsigned == (FRAME_MAGIC & 0xFF)) {
                        buffer[1] = b;
                        state = State.WAITING_TYPE;
                    } else {
                        state = State.WAITING_MAGIC_1;
                    }
                    break;
                    
                case WAITING_TYPE:
                    buffer[2] = b;
                    state = State.WAITING_FLAGS;
                    break;
                    
                case WAITING_FLAGS:
                    buffer[3] = b;
                    state = State.WAITING_LENGTH_1;
                    break;
                    
                case WAITING_LENGTH_1:
                    buffer[4] = b;
                    payloadLength = unsigned << 8;
                    state = State.WAITING_LENGTH_2;
                    break;
                    
                case WAITING_LENGTH_2:
                    buffer[5] = b;
                    payloadLength |= unsigned;
                    payloadIndex = 0;
                    
                    if (payloadLength > MAX_FRAME_SIZE - HEADER_SIZE) {
                        state = State.WAITING_MAGIC_1;
                    } else if (payloadLength == 0) {
                        state = State.FRAME_READY;
                        return true;
                    } else {
                        state = State.READING_PAYLOAD;
                    }
                    break;
                    
                case READING_PAYLOAD:
                    buffer[HEADER_SIZE + payloadIndex++] = b;
                    if (payloadIndex >= payloadLength) {
                        state = State.FRAME_READY;
                        return true;
                    }
                    break;
                    
                case FRAME_READY:
                    // Should call getFrame() and reset() first
                    break;
            }
            return false;
        }
        
        /**
         * Get the complete frame data.
         */
        public byte[] getFrame() {
            byte[] frame = new byte[HEADER_SIZE + payloadLength];
            System.arraycopy(buffer, 0, frame, 0, frame.length);
            return frame;
        }
        
        /**
         * Get frame size.
         */
        public int getFrameSize() {
            return HEADER_SIZE + payloadLength;
        }
        
        /**
         * Decode the current frame.
         */
        public DecodedFrame decode() {
            return decodeFrame(buffer, 0, HEADER_SIZE + payloadLength);
        }
        
        /**
         * Reset for next frame.
         */
        public void reset() {
            state = State.WAITING_MAGIC_1;
            payloadIndex = 0;
            payloadLength = 0;
        }
        
        /**
         * Check if frame is ready.
         */
        public boolean isReady() {
            return state == State.FRAME_READY;
        }
    }
    
    private OneTouchCodec() {} // Static utility class
}

