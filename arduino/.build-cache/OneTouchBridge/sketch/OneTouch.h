#line 1 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouch.h"
/*
 * OneTouch Protocol Implementation for Arduino/Pico
 * 
 * Binary message format compatible with Java/Python OneTouch clients.
 * Follows the OneTouch specification for high-performance messaging.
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

#ifndef ONETOUCH_H
#define ONETOUCH_H

#include <Arduino.h>
#include <stdint.h>
#include <string.h>

namespace OneTouch {

// ============================================================
// PROTOCOL CONSTANTS
// ============================================================

static const uint16_t FRAME_MAGIC = 0x4F54;  // "OT"
static const uint8_t PROTOCOL_VERSION = 1;
static const size_t MAX_FRAME_SIZE = 512;
static const size_t MAX_STRING_SIZE = 32;
static const size_t HEADER_SIZE = 6;  // Magic(2) + Type(1) + Flags(1) + Length(2)

// ============================================================
// MESSAGE TYPES (matches proto MessageType)
// ============================================================

enum class MessageType : uint8_t {
    UNKNOWN     = 0,
    TELEMETRY   = 1,   // PUB/SUB - lossy, high frequency
    COMMAND     = 2,   // PUSH/PULL - reliable
    EVENT       = 3,   // PUB/SUB - important events
    REQUEST     = 4,   // REQ/REP
    RESPONSE    = 5,   // REQ/REP
    HEARTBEAT   = 6,   // PUB/SUB - liveness
    ERROR       = 7,   // Error notification
    DISCOVERY   = 8,   // UDP broadcast
};

// ============================================================
// FLAGS
// ============================================================

enum class Flags : uint8_t {
    NONE          = 0x00,
    REQUIRES_ACK  = 0x01,  // Command requires acknowledgment
    PRIORITY_HIGH = 0x02,  // High priority message
    COMPRESSED    = 0x04,  // Payload is compressed (future)
    ENCRYPTED     = 0x08,  // Payload is encrypted (future)
};

inline Flags operator|(Flags a, Flags b) {
    return static_cast<Flags>(static_cast<uint8_t>(a) | static_cast<uint8_t>(b));
}

inline bool hasFlag(Flags flags, Flags flag) {
    return (static_cast<uint8_t>(flags) & static_cast<uint8_t>(flag)) != 0;
}

// ============================================================
// MOTOR STATE (matches proto MotorState)
// ============================================================

enum class MotorState : uint8_t {
    UNKNOWN     = 0,
    DISABLED    = 1,
    IDLE        = 2,
    RUNNING     = 3,
    CALIBRATING = 4,
    ERROR       = 5,
    ESTOP       = 6,
};

// ============================================================
// CONTROL MODE (matches proto ControlMode)
// ============================================================

enum class ControlMode : uint8_t {
    DISABLED    = 0,
    VELOCITY    = 1,
    POSITION    = 2,
    TORQUE      = 3,
    DUTY_CYCLE  = 4,
};

// ============================================================
// COMMAND TYPE (matches proto CommandType)
// ============================================================

enum class CommandType : uint8_t {
    UNKNOWN        = 0,
    SET_VELOCITY   = 1,
    SET_POSITION   = 2,
    SET_TORQUE     = 3,
    SET_DUTY       = 4,
    STOP           = 5,   // Coast/IDLE
    HOLD           = 6,   // Active brake
    ESTOP          = 7,
    CLEAR_ERROR    = 8,
    CALIBRATE      = 9,
    HOME           = 10,
    SET_PID        = 11,
    GET_STATE      = 12,
    ENABLE_SAFETY  = 13,
    DISABLE_SAFETY = 14,
    HEARTBEAT      = 15,
    PING           = 16,
    APPLY_CONFIG   = 17,
    SAVE_CONFIG    = 18,
    REBOOT         = 19,
};

// ============================================================
// NODE STATUS (matches proto NodeStatus)
// ============================================================

enum class NodeStatus : uint8_t {
    UNKNOWN   = 0,
    STARTING  = 1,
    RUNNING   = 2,
    DEGRADED  = 3,
    STOPPING  = 4,
    ERROR     = 5,
};

// ============================================================
// MESSAGE STRUCTURES (packed for wire format)
// ============================================================

#pragma pack(push, 1)

// Motor telemetry - 60 bytes payload (extended with config)
struct MotorTelemetry {
    uint64_t timestamp;       // 8 bytes - millis since boot
    float velocity;           // 4 bytes - turns/sec (actual measured)
    float position;           // 4 bytes - turns
    float torque;             // 4 bytes - Nm (estimated)
    float current;            // 4 bytes - Amps
    float temperature;        // 4 bytes - Celsius
    float bus_voltage;        // 4 bytes - V
    uint32_t error_flags;     // 4 bytes - bitfield
    uint32_t sequence;        // 4 bytes
    uint8_t state;            // 1 byte  - MotorState
    uint8_t control_mode;     // 1 byte  - ControlMode
    uint8_t _reserved[2];     // 2 bytes - alignment
    // --- Extended config fields (read from ODrive on startup) ---
    float vel_limit;          // 4 bytes - max velocity in turns/sec
    float current_limit;      // 4 bytes - max current in amps
    float accel_limit;        // 4 bytes - max acceleration in turns/sec²
    float decel_limit;        // 4 bytes - max deceleration in turns/sec²
    // Total: 60 bytes
    
    static const MessageType TYPE = MessageType::TELEMETRY;
    
    void init() {
        memset(this, 0, sizeof(*this));
    }
};

// Motor command - 32 bytes payload
struct MotorCommand {
    uint32_t command_id;      // 4 bytes - for idempotency
    float target_value;       // 4 bytes
    float max_velocity;       // 4 bytes
    float max_acceleration;   // 4 bytes
    uint64_t deadline_ms;     // 8 bytes - 0 = no deadline
    uint8_t command_type;     // 1 byte  - CommandType
    uint8_t priority;         // 1 byte  - 0 = highest
    uint8_t _reserved[6];     // 6 bytes - alignment
    // Total: 32 bytes
    
    static const MessageType TYPE = MessageType::COMMAND;
    
    void init() {
        memset(this, 0, sizeof(*this));
    }
};

// Command response - 24 bytes payload
struct CommandResponse {
    uint32_t correlation_id;  // 4 bytes - matches command_id
    float result_value;       // 4 bytes
    uint32_t error_code;      // 4 bytes
    uint8_t success;          // 1 byte
    uint8_t state;            // 1 byte  - MotorState after command
    uint8_t _reserved[10];    // 10 bytes - alignment/future error message
    // Total: 24 bytes
    
    static const MessageType TYPE = MessageType::RESPONSE;
    
    void init() {
        memset(this, 0, sizeof(*this));
        success = 1;
    }
};

// Heartbeat message - 32 bytes payload
struct Heartbeat {
    uint64_t timestamp;       // 8 bytes
    uint64_t uptime_ms;       // 8 bytes
    uint32_t free_heap;       // 4 bytes
    uint32_t sequence;        // 4 bytes
    uint8_t status;           // 1 byte  - NodeStatus
    uint8_t client_count;     // 1 byte
    uint8_t safety_enabled;   // 1 byte  - bool
    uint8_t motor_allowed;    // 1 byte  - bool
    uint8_t jetson_connected; // 1 byte  - bool
    uint8_t odrive_connected; // 1 byte  - bool
    float commanded_velocity; // 4 bytes
    uint8_t _reserved[2];     // 2 bytes - alignment
    // Total: 36 bytes (round to 40 for alignment)
    
    static const MessageType TYPE = MessageType::HEARTBEAT;
    
    void init() {
        memset(this, 0, sizeof(*this));
    }
};

// Discovery beacon - 24 bytes payload (UDP)
struct DiscoveryBeacon {
    uint32_t ip_address;      // 4 bytes - IPv4
    uint16_t telemetry_port;  // 2 bytes - PUB port
    uint16_t command_port;    // 2 bytes - PULL port
    uint32_t capabilities;    // 4 bytes - bitfield
    uint32_t sequence;        // 4 bytes
    uint8_t status;           // 1 byte  - NodeStatus
    uint8_t odrive_connected; // 1 byte
    uint8_t version_major;    // 1 byte
    uint8_t version_minor;    // 1 byte
    uint8_t version_patch;    // 1 byte
    uint8_t _reserved[3];     // 3 bytes - alignment
    // Total: 24 bytes (node_id sent separately)
    
    static const MessageType TYPE = MessageType::DISCOVERY;
    
    void init() {
        memset(this, 0, sizeof(*this));
    }
};

// Safety event notification - 20 bytes payload
struct SafetyEvent {
    uint64_t timestamp;       // 8 bytes
    float previous_velocity;  // 4 bytes
    uint8_t event_type;       // 1 byte - 0=TIMEOUT, 1=DISCONNECT, 2=ERROR
    uint8_t motor_stopped;    // 1 byte - bool
    uint8_t _reserved[6];     // 6 bytes - alignment
    // Total: 20 bytes
    
    static const MessageType TYPE = MessageType::EVENT;
    
    void init() {
        memset(this, 0, sizeof(*this));
    }
};

#pragma pack(pop)

// ============================================================
// BINARY ENCODER/DECODER
// ============================================================

class BinaryCodec {
public:
    // Encode a message into a buffer
    // Returns: number of bytes written, or 0 on error
    template<typename T>
    static size_t encode(uint8_t* buffer, size_t bufferSize, 
                         const T& message, Flags flags = Flags::NONE) {
        static_assert(sizeof(T) <= MAX_FRAME_SIZE - HEADER_SIZE, "Message too large");
        
        size_t payloadSize = sizeof(T);
        size_t totalSize = HEADER_SIZE + payloadSize;
        
        if (totalSize > bufferSize) return 0;
        
        // Write header
        buffer[0] = (FRAME_MAGIC >> 8) & 0xFF;
        buffer[1] = FRAME_MAGIC & 0xFF;
        buffer[2] = static_cast<uint8_t>(T::TYPE);
        buffer[3] = static_cast<uint8_t>(flags);
        buffer[4] = (payloadSize >> 8) & 0xFF;
        buffer[5] = payloadSize & 0xFF;
        
        // Copy payload
        memcpy(buffer + HEADER_SIZE, &message, payloadSize);
        
        return totalSize;
    }
    
    // Encode with string header (for topic-based routing)
    // Format: [6-byte header][1-byte topic_len][topic][payload]
    template<typename T>
    static size_t encodeWithTopic(uint8_t* buffer, size_t bufferSize,
                                   const char* topic, const T& message, 
                                   Flags flags = Flags::NONE) {
        size_t topicLen = strlen(topic);
        if (topicLen > 63) topicLen = 63;  // Max topic length
        
        size_t payloadSize = 1 + topicLen + sizeof(T);
        size_t totalSize = HEADER_SIZE + payloadSize;
        
        if (totalSize > bufferSize) return 0;
        
        // Write header
        buffer[0] = (FRAME_MAGIC >> 8) & 0xFF;
        buffer[1] = FRAME_MAGIC & 0xFF;
        buffer[2] = static_cast<uint8_t>(T::TYPE);
        buffer[3] = static_cast<uint8_t>(flags);
        buffer[4] = (payloadSize >> 8) & 0xFF;
        buffer[5] = payloadSize & 0xFF;
        
        // Write topic
        buffer[6] = topicLen;
        memcpy(buffer + 7, topic, topicLen);
        
        // Copy payload
        memcpy(buffer + 7 + topicLen, &message, sizeof(T));
        
        return totalSize;
    }
    
    // Parse header from buffer
    // Returns: payload size, or 0 if invalid header
    static size_t parseHeader(const uint8_t* buffer, size_t bufferSize,
                              MessageType* outType, Flags* outFlags) {
        if (bufferSize < HEADER_SIZE) return 0;
        
        // Check magic
        uint16_t magic = (buffer[0] << 8) | buffer[1];
        if (magic != FRAME_MAGIC) return 0;
        
        *outType = static_cast<MessageType>(buffer[2]);
        *outFlags = static_cast<Flags>(buffer[3]);
        
        uint16_t payloadLen = (buffer[4] << 8) | buffer[5];
        return payloadLen;
    }
    
    // Decode a message from buffer
    template<typename T>
    static bool decode(const uint8_t* buffer, size_t bufferSize, T* message) {
        if (bufferSize < HEADER_SIZE) return false;
        
        MessageType type;
        Flags flags;
        size_t payloadLen = parseHeader(buffer, bufferSize, &type, &flags);
        
        if (payloadLen == 0 || type != T::TYPE) return false;
        if (bufferSize < HEADER_SIZE + payloadLen) return false;
        if (payloadLen < sizeof(T)) return false;
        
        memcpy(message, buffer + HEADER_SIZE, sizeof(T));
        return true;
    }
    
    // Decode with topic extraction
    template<typename T>
    static bool decodeWithTopic(const uint8_t* buffer, size_t bufferSize,
                                 char* topicOut, size_t topicBufSize, T* message) {
        if (bufferSize < HEADER_SIZE + 1) return false;
        
        MessageType type;
        Flags flags;
        size_t payloadLen = parseHeader(buffer, bufferSize, &type, &flags);
        
        if (payloadLen == 0 || type != T::TYPE) return false;
        
        uint8_t topicLen = buffer[6];
        if (topicLen > 63) return false;
        if (bufferSize < HEADER_SIZE + 1 + topicLen + sizeof(T)) return false;
        
        // Extract topic
        size_t copyLen = (topicLen < topicBufSize - 1) ? topicLen : topicBufSize - 1;
        memcpy(topicOut, buffer + 7, copyLen);
        topicOut[copyLen] = '\0';
        
        // Extract message
        memcpy(message, buffer + 7 + topicLen, sizeof(T));
        return true;
    }
};

// ============================================================
// FRAME READER (for streaming from TCP/UDP)
// ============================================================

class FrameReader {
public:
    enum class State {
        WAITING_MAGIC_1,
        WAITING_MAGIC_2,
        WAITING_TYPE,
        WAITING_FLAGS,
        WAITING_LENGTH_1,
        WAITING_LENGTH_2,
        READING_PAYLOAD,
        FRAME_READY,
    };
    
    FrameReader() : state(State::WAITING_MAGIC_1), payloadIndex(0), payloadLength(0) {}
    
    // Feed a byte, returns true when a complete frame is ready
    bool feed(uint8_t byte) {
        switch (state) {
            case State::WAITING_MAGIC_1:
                if (byte == ((FRAME_MAGIC >> 8) & 0xFF)) {
                    buffer[0] = byte;
                    state = State::WAITING_MAGIC_2;
                }
                break;
                
            case State::WAITING_MAGIC_2:
                if (byte == (FRAME_MAGIC & 0xFF)) {
                    buffer[1] = byte;
                    state = State::WAITING_TYPE;
                } else {
                    state = State::WAITING_MAGIC_1;
                }
                break;
                
            case State::WAITING_TYPE:
                buffer[2] = byte;
                messageType = static_cast<MessageType>(byte);
                state = State::WAITING_FLAGS;
                break;
                
            case State::WAITING_FLAGS:
                buffer[3] = byte;
                messageFlags = static_cast<Flags>(byte);
                state = State::WAITING_LENGTH_1;
                break;
                
            case State::WAITING_LENGTH_1:
                buffer[4] = byte;
                payloadLength = byte << 8;
                state = State::WAITING_LENGTH_2;
                break;
                
            case State::WAITING_LENGTH_2:
                buffer[5] = byte;
                payloadLength |= byte;
                payloadIndex = 0;
                
                if (payloadLength > MAX_FRAME_SIZE - HEADER_SIZE) {
                    // Invalid frame, reset
                    state = State::WAITING_MAGIC_1;
                } else if (payloadLength == 0) {
                    state = State::FRAME_READY;
                    return true;
                } else {
                    state = State::READING_PAYLOAD;
                }
                break;
                
            case State::READING_PAYLOAD:
                buffer[HEADER_SIZE + payloadIndex++] = byte;
                if (payloadIndex >= payloadLength) {
                    state = State::FRAME_READY;
                    return true;
                }
                break;
                
            case State::FRAME_READY:
                // Should call getFrame() and reset() first
                break;
        }
        return false;
    }
    
    // Get the complete frame buffer
    const uint8_t* getFrame() const {
        return buffer;
    }
    
    // Get total frame size
    size_t getFrameSize() const {
        return HEADER_SIZE + payloadLength;
    }
    
    // Get payload only
    const uint8_t* getPayload() const {
        return buffer + HEADER_SIZE;
    }
    
    // Get payload size
    size_t getPayloadSize() const {
        return payloadLength;
    }
    
    // Get message type
    MessageType getType() const {
        return messageType;
    }
    
    // Get flags
    Flags getFlags() const {
        return messageFlags;
    }
    
    // Check if frame is ready
    bool isReady() const {
        return state == State::FRAME_READY;
    }
    
    // Reset for next frame
    void reset() {
        state = State::WAITING_MAGIC_1;
        payloadIndex = 0;
        payloadLength = 0;
    }
    
private:
    State state;
    uint8_t buffer[MAX_FRAME_SIZE];
    size_t payloadIndex;
    size_t payloadLength;
    MessageType messageType;
    Flags messageFlags;
};

// ============================================================
// IDEMPOTENCY GUARD (duplicate command detection)
// ============================================================

class IdempotencyGuard {
public:
    static const size_t MAX_ENTRIES = 32;
    static const uint32_t TTL_MS = 5000;  // Expire after 5 seconds
    
    IdempotencyGuard() : head(0), count(0) {}
    
    // Check if command ID is duplicate
    bool isDuplicate(uint32_t commandId) {
        uint32_t now = millis();
        
        for (size_t i = 0; i < count; i++) {
            size_t idx = (head + MAX_ENTRIES - i - 1) % MAX_ENTRIES;
            
            // Check expiration
            if (now - entries[idx].timestamp > TTL_MS) {
                continue;
            }
            
            if (entries[idx].commandId == commandId) {
                return true;
            }
        }
        return false;
    }
    
    // Mark command as processed
    void markProcessed(uint32_t commandId) {
        entries[head].commandId = commandId;
        entries[head].timestamp = millis();
        head = (head + 1) % MAX_ENTRIES;
        if (count < MAX_ENTRIES) count++;
    }
    
    // Check and mark in one atomic operation
    bool tryProcess(uint32_t commandId) {
        if (isDuplicate(commandId)) return false;
        markProcessed(commandId);
        return true;
    }
    
private:
    struct Entry {
        uint32_t commandId;
        uint32_t timestamp;
    };
    
    Entry entries[MAX_ENTRIES];
    size_t head;
    size_t count;
};

}  // namespace OneTouch

#endif  // ONETOUCH_H

