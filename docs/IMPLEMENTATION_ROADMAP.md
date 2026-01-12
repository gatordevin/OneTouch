# OneTouch Implementation Roadmap
## Hierarchical TODO List: Current State → Full Specification

---

# Overview

This document provides a tiered, hierarchical breakdown of all work required to bring the current OneTouch implementation into full compliance with the specification. Tasks are organized by:

1. **Tier** - Strategic priority level
2. **Phase** - Logical grouping within tier
3. **Task** - Individual work item
4. **Subtask** - Granular implementation step

**Legend:**
- ✅ Complete
- 🟡 Partial
- ❌ Not Started
- 🔒 Blocked (dependency)

---

# Tier 0: Foundation (Critical Path)
*Must complete before any other work. Blocks all downstream tasks.*

## Phase 0.1: Build System Hardening
**Goal:** Reliable, reproducible builds with proper dependency management

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 0.1.1 | Fix Gradle wrapper JAR generation | ❌ | 1h | - |
| 0.1.2 | Configure Protobuf code generation | ❌ | 2h | 0.1.1 |
| 0.1.3 | Add FlatBuffers compiler integration | ❌ | 3h | 0.1.1 |
| 0.1.4 | Create multi-module project structure | ❌ | 2h | 0.1.1 |
| 0.1.5 | Add JMH benchmark subproject | ❌ | 1h | 0.1.4 |
| 0.1.6 | Configure JaCoCo code coverage | ❌ | 1h | 0.1.4 |
| 0.1.7 | Add Checkstyle/SpotBugs static analysis | ❌ | 1h | 0.1.4 |

### Subtasks for 0.1.2 (Protobuf Code Generation):
```
□ Add protobuf-gradle-plugin to build.gradle.kts
□ Configure source set for generated code
□ Create base message schemas (Envelope, MessageType)
□ Generate Java classes from .proto files
□ Add generated sources to IDE source path
□ Write unit test validating serialization round-trip
```

### Subtasks for 0.1.4 (Multi-Module Structure):
```
Target structure:
onetouch/
├── onetouch-core/          # Core messaging
├── onetouch-reliable/      # Reliability patterns
├── onetouch-serial/        # Serialization
├── onetouch-hardware/      # HAL interfaces
├── onetouch-motor/         # Motor extension
├── onetouch-vision/        # Camera extension
├── onetouch-sensor/        # Sensor extension
├── onetouch-discovery/     # ZRE/Service registry
└── onetouch-examples/      # Example applications
```

## Phase 0.2: Core API Completion
**Goal:** Complete the core messaging API to specification

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 0.2.1 | Add ContextConfig builder | 🟡 | 2h | - |
| 0.2.2 | Implement Dealer socket wrapper | ❌ | 3h | - |
| 0.2.3 | Implement Router socket wrapper | ❌ | 3h | - |
| 0.2.4 | Implement Proxy (XPUB/XSUB) | ❌ | 4h | - |
| 0.2.5 | Add multipart message support | ❌ | 2h | - |
| 0.2.6 | Add batch send/receive methods | ❌ | 2h | - |
| 0.2.7 | Add conflation mode to PUB/SUB | ❌ | 1h | - |
| 0.2.8 | Implement ContextMetrics | ❌ | 2h | - |

### Subtasks for 0.2.1 (ContextConfig):
```
□ Create ContextConfig record with all fields
□ Create ContextConfig.Builder class
□ Add defaults() factory method
□ Update OneTouchContext.create(ContextConfig)
□ Wire maxSockets, ipv6Enabled, socketLinger to ZContext
□ Add instanceName to logging MDC
□ Write unit tests for all configurations
```

### Subtasks for 0.2.4 (Proxy):
```
□ Create Proxy class with PUB/SUB and PUSH/PULL modes
□ Implement frontendBind() and backendBind()
□ Implement captureConnect() for monitoring
□ Implement start() blocking mode
□ Implement startAsync() background thread mode
□ Implement stop() graceful shutdown
□ Write integration test with capture socket
```

---

# Tier 1: Serialization Layer
*Required for type-safe communication and performance*

## Phase 1.1: Protobuf Integration
**Goal:** Full Protocol Buffers support as primary serialization

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 1.1.1 | Define complete message schemas | 🟡 | 4h | 0.1.2 |
| 1.1.2 | Create ProtobufSerializer<T> class | ❌ | 2h | 1.1.1 |
| 1.1.3 | Create EnvelopeCodec utility | ❌ | 2h | 1.1.1 |
| 1.1.4 | Add typed publish/subscribe methods | ❌ | 3h | 1.1.2 |
| 1.1.5 | Add typed request/response methods | ❌ | 2h | 1.1.2 |
| 1.1.6 | Benchmark vs JSON (must be 3x faster) | ❌ | 2h | 1.1.2, 0.1.5 |

### Subtasks for 1.1.1 (Message Schemas):
```
□ Complete Envelope message with all fields
□ Define MessageType enum
□ Define MotorTelemetry message
□ Define MotorCommand message
□ Define CameraFrame message
□ Define IMUTelemetry message
□ Define Heartbeat message with SystemMetrics
□ Define Request/Response wrappers
□ Generate Java classes
□ Create message factory utilities
```

### Schema Files to Create:
```
src/main/proto/
├── onetouch/
│   ├── envelope.proto          # Core envelope
│   ├── common.proto            # Vector3, Quaternion, etc.
│   ├── motor.proto             # Motor messages
│   ├── camera.proto            # Camera messages
│   ├── sensors.proto           # IMU, LIDAR, GPS
│   └── system.proto            # Heartbeat, diagnostics
```

## Phase 1.2: FlatBuffers Integration
**Goal:** Zero-copy serialization for high-bandwidth data

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 1.2.1 | Create FlatBuffer schemas | ❌ | 3h | 0.1.3 |
| 1.2.2 | Create FlatBufferSerializer<T> | ❌ | 3h | 1.2.1 |
| 1.2.3 | Implement zero-copy deserialize | ❌ | 2h | 1.2.2 |
| 1.2.4 | Add CameraFrame FlatBuffer | ❌ | 2h | 1.2.1 |
| 1.2.5 | Add PointCloud FlatBuffer | ❌ | 2h | 1.2.1 |
| 1.2.6 | Benchmark zero-copy vs Protobuf | ❌ | 2h | 1.2.3, 0.1.5 |

## Phase 1.3: Serializer Registry
**Goal:** Unified serialization management

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 1.3.1 | Create SerializerRegistry class | ❌ | 2h | 1.1.2 |
| 1.3.2 | Add content-type detection | ❌ | 1h | 1.3.1 |
| 1.3.3 | Add automatic serializer selection | ❌ | 2h | 1.3.1 |
| 1.3.4 | Add serializer performance metrics | ❌ | 1h | 1.3.1 |

---

# Tier 2: Reliability Layer Enhancement
*Production-grade fault tolerance*

## Phase 2.1: Idempotency Enhancement
**Goal:** Pluggable storage backends for idempotency

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 2.1.1 | Create IdempotencyStore interface | ❌ | 1h | - |
| 2.1.2 | Refactor IdempotencyGuard to use interface | 🟡 | 2h | 2.1.1 |
| 2.1.3 | Implement InMemoryIdempotencyStore | ✅ | - | - |
| 2.1.4 | Implement RedisIdempotencyStore | ❌ | 3h | 2.1.1 |
| 2.1.5 | Implement RocksDbIdempotencyStore | ❌ | 4h | 2.1.1 |
| 2.1.6 | Add TTL-based eviction | 🟡 | 1h | 2.1.2 |
| 2.1.7 | Add batch operations | ❌ | 2h | 2.1.2 |

## Phase 2.2: Circuit Breaker
**Goal:** Prevent cascade failures

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 2.2.1 | Create CircuitBreaker class | ❌ | 4h | - |
| 2.2.2 | Implement state machine (CLOSED/OPEN/HALF_OPEN) | ❌ | 2h | 2.2.1 |
| 2.2.3 | Add configurable thresholds | ❌ | 1h | 2.2.1 |
| 2.2.4 | Add CircuitMetrics | ❌ | 1h | 2.2.1 |
| 2.2.5 | Add async execute support | ❌ | 2h | 2.2.1 |
| 2.2.6 | Integrate with ReliableWorker | ❌ | 2h | 2.2.1 |

### Subtasks for 2.2.1 (CircuitBreaker):
```
□ Create CircuitBreaker class with builder pattern
□ Add failureThreshold configuration
□ Add successThreshold configuration
□ Add timeout configuration
□ Implement execute(Supplier<T>) with exception counting
□ Implement executeOptional() variant
□ Implement state transitions
□ Add forceOpen()/forceClose()/reset() methods
□ Write comprehensive state machine tests
```

## Phase 2.3: Retry Policy Framework
**Goal:** Flexible retry strategies

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 2.3.1 | Create RetryPolicy interface | ❌ | 1h | - |
| 2.3.2 | Implement FixedRetryPolicy | ❌ | 1h | 2.3.1 |
| 2.3.3 | Implement ExponentialBackoffPolicy | ❌ | 2h | 2.3.1 |
| 2.3.4 | Implement FibonacciRetryPolicy | ❌ | 1h | 2.3.1 |
| 2.3.5 | Create RetryExecutor | ❌ | 2h | 2.3.1 |
| 2.3.6 | Integrate with Requester | ❌ | 2h | 2.3.5 |

## Phase 2.4: Heartbeat Enhancement
**Goal:** Production-grade node health monitoring

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 2.4.1 | Add NodeState enum (ALIVE/SUSPECT/DEAD) | ❌ | 1h | - |
| 2.4.2 | Add gracePeriod configuration | ❌ | 1h | 2.4.1 |
| 2.4.3 | Add onNodeSuspect callback | ❌ | 1h | 2.4.1 |
| 2.4.4 | Add SystemMetrics to heartbeat payload | ❌ | 2h | 1.1.1 |
| 2.4.5 | Add capabilities advertisement | ❌ | 2h | 2.4.4 |
| 2.4.6 | Create NodeInfo record with full metadata | ❌ | 1h | 2.4.4 |

---

# Tier 3: Discovery & Networking
*Zero-configuration networking and service discovery*

## Phase 3.1: ZRE Implementation
**Goal:** Automatic peer discovery on LAN

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 3.1.1 | Research JZRE library or implement from spec | ❌ | 4h | - |
| 3.1.2 | Create Discovery class | ❌ | 6h | 3.1.1 |
| 3.1.3 | Implement UDP beacon broadcasting | ❌ | 3h | 3.1.2 |
| 3.1.4 | Implement peer tracking | ❌ | 3h | 3.1.2 |
| 3.1.5 | Implement whisper (private messaging) | ❌ | 2h | 3.1.2 |
| 3.1.6 | Implement shout (group messaging) | ❌ | 2h | 3.1.2 |
| 3.1.7 | Implement join/leave group management | ❌ | 2h | 3.1.2 |

### Subtasks for 3.1.2 (Discovery):
```
□ Create Discovery class with builder pattern
□ Add port(), beacon(), beaconInterval() configuration
□ Add headers() for node metadata
□ Create Peer record with all fields
□ Implement onPeerEnter callback
□ Implement onPeerExit callback  
□ Implement onPeerHeaders callback
□ Create background threads for beacon send/receive
□ Add getPeers() query method
□ Write integration test with multiple nodes
```

## Phase 3.2: Service Registry
**Goal:** Named service discovery

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 3.2.1 | Create ServiceRegistry interface | ❌ | 1h | - |
| 3.2.2 | Create ServiceInfo record | ❌ | 1h | 3.2.1 |
| 3.2.3 | Implement ZreServiceRegistry | ❌ | 4h | 3.1.2, 3.2.1 |
| 3.2.4 | Implement StaticServiceRegistry | ❌ | 2h | 3.2.1 |
| 3.2.5 | Add subscribe for service events | ❌ | 2h | 3.2.1 |
| 3.2.6 | Add load balancing weights | ❌ | 2h | 3.2.1 |

## Phase 3.3: Endpoint Utilities
**Goal:** Clean endpoint string generation

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 3.3.1 | Create Endpoints utility class | ❌ | 2h | - |
| 3.3.2 | Add tcp(), ipc(), inproc() factories | ❌ | 1h | 3.3.1 |
| 3.3.3 | Add pgm(), epgm() multicast factories | ❌ | 1h | 3.3.1 |
| 3.3.4 | Add parse() for endpoint info extraction | ❌ | 1h | 3.3.1 |
| 3.3.5 | Create EndpointInfo and Transport records | ❌ | 1h | 3.3.1 |

---

# Tier 4: Hardware Abstraction Layer
*Device interfaces and management*

## Phase 4.1: Device Model
**Goal:** Core device abstractions

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 4.1.1 | Create Device interface | ❌ | 2h | - |
| 4.1.2 | Create DeviceType enum | ❌ | 1h | 4.1.1 |
| 4.1.3 | Create DeviceState enum | ❌ | 1h | 4.1.1 |
| 4.1.4 | Create DeviceMetrics interface | ❌ | 1h | 4.1.1 |
| 4.1.5 | Create DeviceException hierarchy | ❌ | 1h | 4.1.1 |
| 4.1.6 | Create DeviceConfig interface | ❌ | 2h | 4.1.1 |
| 4.1.7 | Add YAML/JSON config parsing | ❌ | 2h | 4.1.6 |

## Phase 4.2: Device Manager
**Goal:** Centralized device lifecycle management

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 4.2.1 | Create DeviceManager class | ❌ | 4h | 4.1.1 |
| 4.2.2 | Implement device registration | ❌ | 2h | 4.2.1 |
| 4.2.3 | Implement typed device lookup | ❌ | 1h | 4.2.1 |
| 4.2.4 | Implement initializeAll/shutdownAll | ❌ | 2h | 4.2.1 |
| 4.2.5 | Add health status subscription | ❌ | 2h | 4.2.1 |
| 4.2.6 | Add messaging integration helpers | ❌ | 2h | 4.2.1 |

---

# Tier 5: Motor Extension
*Motor control and motion planning*

## Phase 5.1: Motor Interface
**Goal:** Comprehensive motor abstraction

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 5.1.1 | Create Motor interface | ❌ | 4h | 4.1.1 |
| 5.1.2 | Create MotorState enum | ❌ | 1h | 5.1.1 |
| 5.1.3 | Create ControlMode enum | ❌ | 1h | 5.1.1 |
| 5.1.4 | Create MotorError enum | ❌ | 1h | 5.1.1 |
| 5.1.5 | Create PIDGains record | ❌ | 1h | 5.1.1 |
| 5.1.6 | Add velocity/position/torque control | ❌ | 3h | 5.1.1 |
| 5.1.7 | Add homing support | ❌ | 2h | 5.1.1 |
| 5.1.8 | Add emergency stop | ❌ | 1h | 5.1.1 |

## Phase 5.2: Motor Controller
**Goal:** Multi-motor coordinated control

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 5.2.1 | Create MotorController interface | ❌ | 3h | 5.1.1 |
| 5.2.2 | Add coordinated setAllVelocities | ❌ | 2h | 5.2.1 |
| 5.2.3 | Add PID configuration | ❌ | 2h | 5.2.1 |
| 5.2.4 | Add controller status/voltage/current | ❌ | 1h | 5.2.1 |

## Phase 5.3: Motor Protocol Messages
**Goal:** Protobuf messages for motor communication

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 5.3.1 | Define MotorTelemetry proto | ❌ | 1h | 1.1.1 |
| 5.3.2 | Define MotorCommand proto | ❌ | 1h | 1.1.1 |
| 5.3.3 | Create MotorTelemetryPublisher | ❌ | 2h | 5.3.1, 5.1.1 |
| 5.3.4 | Create MotorCommandHandler | ❌ | 2h | 5.3.2, 5.1.1 |

## Phase 5.4: Motion Control
**Goal:** Trajectory generation and execution

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 5.4.1 | Create Trajectory interface | ❌ | 2h | - |
| 5.4.2 | Create TrajectoryGenerator interface | ❌ | 1h | 5.4.1 |
| 5.4.3 | Implement TrapezoidalTrajectory | ❌ | 4h | 5.4.1 |
| 5.4.4 | Implement SCurveTrajectory | ❌ | 6h | 5.4.1 |
| 5.4.5 | Create MotionController | ❌ | 6h | 5.4.1, 5.1.1 |
| 5.4.6 | Add trajectory progress/pause/abort | ❌ | 2h | 5.4.5 |

## Phase 5.5: Drive Systems
**Goal:** Pre-built drive train abstractions

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 5.5.1 | Create DifferentialDrive class | ❌ | 6h | 5.1.1 |
| 5.5.2 | Add arcade/tank/curvature drive modes | ❌ | 3h | 5.5.1 |
| 5.5.3 | Add odometry integration | ❌ | 4h | 5.5.1 |
| 5.5.4 | Create MecanumDrive class | ❌ | 6h | 5.1.1 |
| 5.5.5 | Add field-oriented control | ❌ | 3h | 5.5.4 |
| 5.5.6 | Create Pose2D record | ❌ | 1h | 5.5.1 |

---

# Tier 6: Vision Extension
*Camera interfaces and vision pipeline*

## Phase 6.1: Camera Interface
**Goal:** Comprehensive camera abstraction

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 6.1.1 | Create Camera interface | ❌ | 4h | 4.1.1 |
| 6.1.2 | Create Frame interface | ❌ | 3h | 6.1.1 |
| 6.1.3 | Create PixelFormat enum | ❌ | 1h | 6.1.2 |
| 6.1.4 | Create Resolution record | ❌ | 1h | 6.1.1 |
| 6.1.5 | Add capture/stream methods | ❌ | 3h | 6.1.2 |
| 6.1.6 | Add exposure/gain/white balance config | ❌ | 2h | 6.1.1 |
| 6.1.7 | Add JPEG/PNG compression | ❌ | 2h | 6.1.2 |

## Phase 6.2: Depth Camera
**Goal:** RGB-D camera support

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 6.2.1 | Create DepthCamera interface | ❌ | 3h | 6.1.1 |
| 6.2.2 | Create DepthFrame interface | ❌ | 2h | 6.2.1 |
| 6.2.3 | Create PointCloud interface | ❌ | 3h | 6.2.1 |
| 6.2.4 | Add PLY/PCD export | ❌ | 2h | 6.2.3 |
| 6.2.5 | Create CameraIntrinsics record | ❌ | 1h | 6.2.1 |
| 6.2.6 | Add aligned frame capture | ❌ | 2h | 6.2.1 |

## Phase 6.3: Camera Protocol Messages
**Goal:** Protobuf/FlatBuffer for camera data

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 6.3.1 | Define CameraFrame proto | ❌ | 2h | 1.1.1 |
| 6.3.2 | Define DepthFrame proto | ❌ | 1h | 1.1.1 |
| 6.3.3 | Define PointCloud proto | ❌ | 1h | 1.1.1 |
| 6.3.4 | Create CameraFrame FlatBuffer | ❌ | 2h | 1.2.1 |
| 6.3.5 | Benchmark Protobuf vs FlatBuffer for frames | ❌ | 2h | 6.3.4 |

## Phase 6.4: Vision Pipeline
**Goal:** Composable image processing

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 6.4.1 | Create VisionPipeline builder | ❌ | 4h | 6.1.2 |
| 6.4.2 | Create FrameFilter interface | ❌ | 1h | 6.4.1 |
| 6.4.3 | Create ObjectDetector interface | ❌ | 2h | 6.4.1 |
| 6.4.4 | Create Detection/BoundingBox records | ❌ | 1h | 6.4.3 |
| 6.4.5 | Add pipeline publish integration | ❌ | 2h | 6.4.1 |
| 6.4.6 | Add parallel/dropIfBusy configuration | ❌ | 2h | 6.4.1 |

---

# Tier 7: Sensor Extension
*IMU, LIDAR, GPS, and generic sensors*

## Phase 7.1: IMU Interface
**Goal:** Inertial measurement abstraction

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 7.1.1 | Create IMU interface | ❌ | 3h | 4.1.1 |
| 7.1.2 | Create Vector3 record | ❌ | 2h | - |
| 7.1.3 | Create Quaternion record | ❌ | 3h | - |
| 7.1.4 | Create EulerAngles record | ❌ | 1h | 7.1.3 |
| 7.1.5 | Add quaternion ↔ euler conversions | ❌ | 2h | 7.1.3, 7.1.4 |
| 7.1.6 | Add calibration support | ❌ | 2h | 7.1.1 |
| 7.1.7 | Define IMUTelemetry proto | ❌ | 1h | 1.1.1 |

## Phase 7.2: LIDAR Interface
**Goal:** 2D/3D LIDAR abstraction

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 7.2.1 | Create Lidar interface | ❌ | 3h | 4.1.1 |
| 7.2.2 | Create LidarScan interface | ❌ | 2h | 7.2.1 |
| 7.2.3 | Create LidarType enum | ❌ | 1h | 7.2.1 |
| 7.2.4 | Add point cloud conversion | ❌ | 2h | 6.2.3, 7.2.2 |
| 7.2.5 | Add 2D cartesian conversion | ❌ | 1h | 7.2.2 |

## Phase 7.3: GPS Interface
**Goal:** GNSS positioning abstraction

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 7.3.1 | Create GPS interface | ❌ | 3h | 4.1.1 |
| 7.3.2 | Create GpsPosition record | ❌ | 2h | 7.3.1 |
| 7.3.3 | Create GpsFix enum | ❌ | 1h | 7.3.1 |
| 7.3.4 | Add distance/bearing calculations | ❌ | 2h | 7.3.2 |
| 7.3.5 | Add RTK support markers | ❌ | 1h | 7.3.1 |

## Phase 7.4: Distance Sensors
**Goal:** Ultrasonic and ToF abstractions

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 7.4.1 | Create UltrasonicSensor interface | ❌ | 2h | 4.1.1 |
| 7.4.2 | Create ToFSensor interface | ❌ | 2h | 4.1.1 |
| 7.4.3 | Add ROI configuration for ToF | ❌ | 1h | 7.4.2 |

## Phase 7.5: Generic Sensor Framework
**Goal:** Parameterized sensor interface

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 7.5.1 | Create Sensor<T> interface | ❌ | 2h | 4.1.1 |
| 7.5.2 | Create SensorRange<T> record | ❌ | 1h | 7.5.1 |
| 7.5.3 | Create Sensors factory class | ❌ | 3h | 7.5.1 |
| 7.5.4 | Add analog/digital/temperature factories | ❌ | 2h | 7.5.3 |

---

# Tier 8: Configuration & Management
*System configuration and observability*

## Phase 8.1: Configuration System
**Goal:** Multi-source configuration with hot reload

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 8.1.1 | Create ConfigSource interface | ❌ | 2h | - |
| 8.1.2 | Implement YamlConfigSource | ❌ | 3h | 8.1.1 |
| 8.1.3 | Implement EnvironmentConfigSource | ❌ | 1h | 8.1.1 |
| 8.1.4 | Implement RemoteConfigSource | ❌ | 3h | 8.1.1 |
| 8.1.5 | Create ConfigManager | ❌ | 4h | 8.1.1 |
| 8.1.6 | Add typed getters | ❌ | 2h | 8.1.5 |
| 8.1.7 | Add config class binding | ❌ | 3h | 8.1.5 |
| 8.1.8 | Add hot reload support | ❌ | 3h | 8.1.5 |

## Phase 8.2: Logging & Diagnostics
**Goal:** Structured logging and health reporting

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 8.2.1 | Create structured Log facade | ❌ | 2h | - |
| 8.2.2 | Add context enrichment (nodeId, correlationId) | ❌ | 2h | 8.2.1 |
| 8.2.3 | Create Diagnostics class | ❌ | 3h | - |
| 8.2.4 | Add diagnostic checks | ❌ | 2h | 8.2.3 |
| 8.2.5 | Add diagnostic publishing | ❌ | 2h | 8.2.3 |

## Phase 8.3: Metrics Collection
**Goal:** Prometheus-compatible metrics

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 8.3.1 | Create MetricsRegistry interface | ❌ | 2h | - |
| 8.3.2 | Create Counter/Gauge/Histogram/Timer | ❌ | 3h | 8.3.1 |
| 8.3.3 | Implement PrometheusExporter | ❌ | 3h | 8.3.1 |
| 8.3.4 | Implement OneTouchMetricsPublisher | ❌ | 2h | 8.3.1 |
| 8.3.5 | Add automatic metrics to all sockets | ❌ | 3h | 8.3.1 |

---

# Tier 9: Security
*Transport encryption and authentication*

## Phase 9.1: CurveZMQ Encryption
**Goal:** End-to-end message encryption

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 9.1.1 | Create CurveKeyPair class | ❌ | 2h | - |
| 9.1.2 | Add key generation/export | ❌ | 1h | 9.1.1 |
| 9.1.3 | Add curveServer() to server nodes | ❌ | 2h | 9.1.1 |
| 9.1.4 | Add curveClient() to client nodes | ❌ | 2h | 9.1.1 |
| 9.1.5 | Create key file management utilities | ❌ | 2h | 9.1.1 |

## Phase 9.2: ZAP Authentication
**Goal:** Pluggable authentication framework

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 9.2.1 | Create Authenticator interface | ❌ | 1h | - |
| 9.2.2 | Create ZapAuthenticator class | ❌ | 4h | 9.2.1 |
| 9.2.3 | Implement IP whitelist auth | ❌ | 2h | 9.2.2 |
| 9.2.4 | Implement CURVE key auth | ❌ | 2h | 9.2.2, 9.1.1 |
| 9.2.5 | Implement custom authenticator hook | ❌ | 2h | 9.2.2 |

## Phase 9.3: Message Integrity
**Goal:** Message signing for tampering detection

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 9.3.1 | Create MessageSigner interface | ❌ | 1h | - |
| 9.3.2 | Implement HmacSigner | ❌ | 2h | 9.3.1 |
| 9.3.3 | Create SecureEnvelope proto | ❌ | 1h | 1.1.1, 9.3.1 |
| 9.3.4 | Add automatic signing to sockets | ❌ | 3h | 9.3.2 |

---

# Tier 10: Testing & Documentation
*Quality assurance and developer experience*

## Phase 10.1: Unit Tests
**Goal:** >80% code coverage

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 10.1.1 | Core messaging tests | 🟡 | 4h | - |
| 10.1.2 | Reliability layer tests | ❌ | 4h | Tier 2 |
| 10.1.3 | Serialization layer tests | ❌ | 3h | Tier 1 |
| 10.1.4 | Hardware abstraction tests | ❌ | 4h | Tier 4 |
| 10.1.5 | Motor extension tests | ❌ | 4h | Tier 5 |
| 10.1.6 | Vision extension tests | ❌ | 4h | Tier 6 |

## Phase 10.2: Integration Tests
**Goal:** End-to-end scenario validation

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 10.2.1 | Multi-node communication tests | ❌ | 4h | 0.2.* |
| 10.2.2 | Discovery integration tests | ❌ | 4h | Tier 3 |
| 10.2.3 | Hardware simulation tests | ❌ | 6h | Tier 4-7 |
| 10.2.4 | Failure scenario tests | ❌ | 4h | Tier 2 |

## Phase 10.3: Benchmarks
**Goal:** Performance regression detection

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 10.3.1 | Message throughput benchmarks | ❌ | 3h | 0.1.5 |
| 10.3.2 | Latency benchmarks | ❌ | 3h | 0.1.5 |
| 10.3.3 | Serialization benchmarks | ❌ | 2h | 0.1.5, Tier 1 |
| 10.3.4 | Virtual thread scalability benchmarks | ❌ | 3h | 0.1.5 |

## Phase 10.4: Documentation
**Goal:** Complete developer documentation

| ID | Task | Status | Effort | Dependencies |
|----|------|--------|--------|--------------|
| 10.4.1 | API Javadoc for all public classes | 🟡 | 8h | All |
| 10.4.2 | Getting Started guide | 🟡 | 4h | - |
| 10.4.3 | Architecture deep-dive | ❌ | 4h | - |
| 10.4.4 | Pattern cookbook | ❌ | 6h | - |
| 10.4.5 | Hardware integration guides | ❌ | 8h | Tiers 5-7 |
| 10.4.6 | Performance tuning guide | ❌ | 4h | 10.3.* |

---

# Summary Statistics

## By Tier

| Tier | Tasks | Estimated Hours |
|------|-------|-----------------|
| 0 - Foundation | 15 | 28h |
| 1 - Serialization | 16 | 32h |
| 2 - Reliability | 21 | 38h |
| 3 - Discovery | 14 | 28h |
| 4 - HAL | 13 | 22h |
| 5 - Motor | 22 | 58h |
| 6 - Vision | 17 | 42h |
| 7 - Sensors | 19 | 38h |
| 8 - Config | 16 | 34h |
| 9 - Security | 13 | 24h |
| 10 - Testing | 16 | 70h |
| **TOTAL** | **182** | **~414h** |

## By Priority

| Priority | Description | Tasks |
|----------|-------------|-------|
| P0 | Foundation (Blocks everything) | Tier 0 |
| P1 | Core Functionality | Tiers 1-2 |
| P2 | Networking & Discovery | Tier 3 |
| P3 | Hardware Support | Tiers 4-7 |
| P4 | Operations | Tiers 8-9 |
| P5 | Quality | Tier 10 |

---

# Recommended Execution Order

## Sprint 1: Foundation (Weeks 1-2)
- Phase 0.1: Build System
- Phase 0.2: Core API Completion
- Phase 1.1: Protobuf Integration (partial)

## Sprint 2: Reliability (Weeks 3-4)
- Phase 1.1: Complete Protobuf
- Phase 2.1: Idempotency Enhancement
- Phase 2.2: Circuit Breaker
- Phase 2.3: Retry Policy

## Sprint 3: Discovery (Weeks 5-6)
- Phase 3.1: ZRE Implementation
- Phase 3.2: Service Registry
- Phase 2.4: Heartbeat Enhancement

## Sprint 4: Hardware Foundation (Weeks 7-8)
- Phase 4.1: Device Model
- Phase 4.2: Device Manager
- Phase 5.1: Motor Interface
- Phase 5.2: Motor Controller

## Sprint 5: Motion Control (Weeks 9-10)
- Phase 5.3: Motor Protocol
- Phase 5.4: Motion Control
- Phase 5.5: Drive Systems

## Sprint 6: Vision (Weeks 11-12)
- Phase 6.1: Camera Interface
- Phase 6.2: Depth Camera
- Phase 6.3: Camera Protocol
- Phase 1.2: FlatBuffers (for camera data)

## Sprint 7: Sensors (Weeks 13-14)
- Phase 7.1: IMU Interface
- Phase 7.2: LIDAR Interface
- Phase 7.3: GPS Interface
- Phase 7.4-7.5: Distance/Generic Sensors

## Sprint 8: Operations (Weeks 15-16)
- Phase 8.1: Configuration System
- Phase 8.2: Logging & Diagnostics
- Phase 8.3: Metrics Collection

## Sprint 9: Security (Weeks 17-18)
- Phase 9.1: CurveZMQ Encryption
- Phase 9.2: ZAP Authentication
- Phase 9.3: Message Integrity

## Sprint 10: Quality (Weeks 19-20)
- Phase 10.1-10.2: Testing
- Phase 10.3: Benchmarks
- Phase 10.4: Documentation

---

*End of Implementation Roadmap*

