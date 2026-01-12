# OneTouch Bridge - High-Performance Motor Controller

Binary protocol motor controller for Pico W5100S + ODrive, following the OneTouch specification.

## Architecture

```
┌─────────────────────────────────────────────────────────────────┐
│                    OneTouchBridge (Pico)                        │
├─────────────────────────────────────────────────────────────────┤
│  ┌─────────────────┐  ┌─────────────────┐  ┌────────────────┐  │
│  │ Telemetry Port  │  │  Command Port   │  │  Discovery     │  │
│  │   TCP:5580      │  │   TCP:5581      │  │  UDP:5670      │  │
│  │   (PUB)         │  │   (REQ/REP)     │  │  (Multicast)   │  │
│  │                 │  │                 │  │                │  │
│  │ MotorTelemetry  │  │ MotorCommand    │  │ DiscoveryBeacon│  │
│  │ Heartbeat       │  │ CommandResponse │  │                │  │
│  │ SafetyEvent     │  │                 │  │                │  │
│  └─────────────────┘  └─────────────────┘  └────────────────┘  │
├─────────────────────────────────────────────────────────────────┤
│                      ODrive (UART)                              │
│                      Serial2: 115200                            │
└─────────────────────────────────────────────────────────────────┘
```

## Binary Protocol (v2.0)

### Frame Format

```
┌──────────┬──────────┬──────────┬──────────┬──────────────────┐
│  Magic   │   Type   │  Flags   │  Length  │     Payload      │
│  2 bytes │  1 byte  │  1 byte  │  2 bytes │  N bytes         │
└──────────┴──────────┴──────────┴──────────┴──────────────────┘

Magic:   0x4F54 ("OT" for OneTouch)
Type:    MessageType enum
Flags:   Bit flags
Length:  Payload length (big-endian, max 506 bytes)
```

### Message Types

| Type | Value | Channel | Use |
|------|-------|---------|-----|
| TELEMETRY | 1 | TCP:5580 | Motor state at 20Hz |
| COMMAND | 2 | TCP:5581 | Motor commands |
| EVENT | 3 | TCP:5580 | Safety events |
| RESPONSE | 5 | TCP:5581 | Command responses |
| HEARTBEAT | 6 | TCP:5580 | Node liveness at 2Hz |
| DISCOVERY | 8 | UDP:5670 | Service discovery |

### Telemetry Message (44 bytes)

Published at 20Hz on TCP:5580.

```c
struct MotorTelemetry {
    uint64_t timestamp;       // millis since boot
    float velocity;           // turns/sec
    float position;           // turns
    float torque;             // Nm
    float current;            // Amps
    float temperature;        // Celsius
    float bus_voltage;        // V
    uint32_t error_flags;     // bitfield
    uint32_t sequence;        
    uint8_t state;            // MotorState
    uint8_t control_mode;     // ControlMode
    uint8_t _reserved[2];     
};
```

### Command Message (32 bytes)

Sent to TCP:5581, expects CommandResponse.

```c
struct MotorCommand {
    uint32_t command_id;      // for idempotency
    float target_value;       
    float max_velocity;       
    float max_acceleration;   
    uint64_t deadline_ms;     // 0 = no deadline
    uint8_t command_type;     // CommandType
    uint8_t priority;         
    uint8_t _reserved[6];     
};
```

### Command Types

| Command | Value | Description |
|---------|-------|-------------|
| SET_VELOCITY | 1 | Set velocity (turns/sec) |
| SET_POSITION | 2 | Set position (turns) |
| SET_TORQUE | 3 | Set torque (Nm) |
| STOP | 5 | Coast/IDLE |
| HOLD | 6 | Active brake |
| ESTOP | 7 | Emergency stop |
| CLEAR_ERROR | 8 | Clear ODrive errors |
| CALIBRATE | 9 | Run calibration |
| ENABLE_SAFETY | 13 | Enable safety system |
| DISABLE_SAFETY | 14 | Disable safety |
| HEARTBEAT | 15 | Jetson heartbeat |
| PING | 16 | Test connectivity |

### Command Response (24 bytes)

```c
struct CommandResponse {
    uint32_t correlation_id;  // matches command_id
    float result_value;       
    uint32_t error_code;      
    uint8_t success;          
    uint8_t state;            // MotorState after command
    uint8_t _reserved[10];    
};
```

## Safety System

Multi-level safety chain:

1. **Jetson → Pico**: Heartbeat command every 100ms
   - If no heartbeat for 500ms, motor stops
   
2. **Pico → ODrive**: Watchdog feed every 100ms
   - If no feed for 500ms, ODrive stops motor

```
┌─────────┐   heartbeat    ┌─────────┐   watchdog    ┌─────────┐
│  Jetson │───(100ms)────▶│   Pico  │───(100ms)────▶│  ODrive │
└─────────┘                └─────────┘                └─────────┘
    │                          │                          │
    │  timeout: 500ms          │  timeout: 500ms          │
    └──────▶ STOP ◀────────────┴──────────▶ STOP ◀───────┘
```

### Enable Safety (Java)

```java
var motor = MotorController.connectDirect("10.0.1.119", 5580)
    .enableSafety()
    .go();

motor.setVelocity(1.0f);  // Motor runs
// Heartbeat sent automatically at 100ms intervals
// If Java crashes → Pico stops motor in 500ms
// If Pico crashes → ODrive stops motor in 500ms
```

## Hardware Setup

### Components

- Wiznet W5100S-EVB-Pico2
- ODrive S1 or Pro
- Hub motor with Hall sensors

### Connections

```
Pico                    ODrive
────                    ──────
GPIO 8 (TX) ─────────▶ RX
GPIO 9 (RX) ◀───────── TX
GND ─────────────────── GND
```

### Network

- DHCP or static IP: 10.0.1.141
- Telemetry: TCP port 5580
- Commands: TCP port 5581
- Discovery: UDP multicast 239.0.0.1:5670

## Building

### Arduino IDE

1. Install board support: **Raspberry Pi Pico/RP2040**
2. Install libraries:
   - Ethernet (W5100S)
   - ODriveArduino
3. Select board: **Wiznet W5100S-EVB-Pico**
4. Upload `OneTouchBridge.ino`

### OTA Updates

```bash
# After initial upload, use OTA
arduino-deploy.bat pico-motor-1
```

## Serial Commands (Debug)

```
═══════════════════════════════════
Motor Control:
  vel <n>     - Set velocity (turns/sec)
  idle/stop   - Stop motor (coast)
  calibrate   - Run calibration

Configuration:
  config      - Apply hub motor config
  save        - Save to ODrive flash

Safety:
  safety on   - Enable safety system
  safety off  - Disable safety

System:
  status      - Show status
  reboot      - Reboot Pico
  r <prop>    - Read ODrive property
  w <p> <v>   - Write ODrive property
═══════════════════════════════════
```

## Performance

| Metric | Target | Actual |
|--------|--------|--------|
| Command latency | <10ms | ~2-5ms |
| Telemetry rate | 20Hz | 20Hz |
| Frame size (telemetry) | <64 bytes | 50 bytes |
| Frame size (command) | <64 bytes | 38 bytes |
| Safety timeout | 500ms | 500ms |

## Files

```
OneTouchBridge/
├── OneTouchBridge.ino    # Main sketch
├── OneTouch.h            # Binary protocol codec
lib/
└── proto/
    ├── onetouch.proto    # Protocol definitions
    └── nanopb.proto      # Nanopb options
```

## Migration from v1 (Text Protocol)

The v2 binary protocol is backward compatible with discovery. Java clients will automatically detect protocol version and use the appropriate codec.

| Feature | v1 (Text) | v2 (Binary) |
|---------|-----------|-------------|
| Port | Single 5580 | Dual 5580/5581 |
| Frame format | Pipe-delimited | Binary packed |
| Message size | ~200 bytes | ~50 bytes |
| Latency | ~10ms | ~2ms |
| Safety | Basic | Full watchdog chain |
