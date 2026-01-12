# OneTouch Messaging Framework
## Complete Technical Specification v1.0

---

# Table of Contents

1. [Executive Summary](#1-executive-summary)
2. [Architecture Overview](#2-architecture-overview)
3. [Core Messaging Layer](#3-core-messaging-layer)
4. [Serialization Layer](#4-serialization-layer)
5. [Reliability Layer](#5-reliability-layer)
6. [Discovery & Networking](#6-discovery--networking)
7. [Hardware Abstraction Layer](#7-hardware-abstraction-layer)
8. [Motor & Motion Control Extension](#8-motor--motion-control-extension)
9. [Vision & Camera Extension](#9-vision--camera-extension)
10. [Sensor Integration Extension](#10-sensor-integration-extension)
11. [Configuration & Management](#11-configuration--management)
12. [Performance Requirements](#12-performance-requirements)
13. [Security Considerations](#13-security-considerations)
14. [API Reference](#14-api-reference)
15. [Glossary](#15-glossary)

---

# 1. Executive Summary

## 1.1 Purpose

OneTouch is a high-performance, brokerless messaging framework designed for real-time distributed systems, with a primary focus on robotics, autonomous vehicles, and industrial automation. The framework provides:

- **Microsecond-level latency** through direct peer-to-peer communication
- **Massive concurrency** via Project Loom virtual threads
- **Deterministic behavior** with ZGC garbage collection
- **Hardware abstraction** for motors, cameras, and sensors
- **Production reliability** through proven messaging patterns

## 1.2 Design Philosophy

| Principle | Description |
|-----------|-------------|
| **Zero Broker** | No central point of failure; smart endpoints handle routing |
| **Pattern Synergy** | Hybrid Pub-Sub + Push-Pull for optimal data flow |
| **Type Safety** | Strong typing via Protocol Buffers; compile-time guarantees |
| **Fail Fast** | Heartbeat monitoring detects failures in milliseconds |
| **Idempotent by Default** | Every command is safe to retry |

## 1.3 Target Environments

- **Robotics**: ROS2 alternative for Java-based systems
- **Industrial IoT**: Factory automation, PLC integration
- **Autonomous Vehicles**: Sensor fusion, motion planning
- **Microservices**: High-throughput event-driven architectures
- **Edge Computing**: Low-latency local processing

---

# 2. Architecture Overview

## 2.1 System Layers

```
┌─────────────────────────────────────────────────────────────────────────┐
│                        APPLICATION LAYER                                 │
│    Robot Control Logic │ Vision Pipeline │ Path Planning │ UI/HMI       │
├─────────────────────────────────────────────────────────────────────────┤
│                     HARDWARE ABSTRACTION LAYER                           │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐ │
│  │ Motor Driver │  │ Camera Driver│  │ Sensor Driver│  │ GPIO Driver  │ │
│  └──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘ │
├─────────────────────────────────────────────────────────────────────────┤
│                        RELIABILITY LAYER                                 │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐ │
│  │  Heartbeat   │  │  Idempotency │  │    Retry     │  │   Circuit    │ │
│  │   Monitor    │  │    Guard     │  │    Policy    │  │   Breaker    │ │
│  └──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘ │
├─────────────────────────────────────────────────────────────────────────┤
│                       SERIALIZATION LAYER                                │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐ │
│  │   Protobuf   │  │ FlatBuffers  │  │    Nanopb    │  │     JSON     │ │
│  │  (Default)   │  │ (Zero-Copy)  │  │  (Arduino)   │  │   (Debug)    │ │
│  └──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘ │
├─────────────────────────────────────────────────────────────────────────┤
│                      CORE MESSAGING LAYER                                │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐ │
│  │   PUB/SUB    │  │  PUSH/PULL   │  │   REQ/REP    │  │ DEALER/ROUTER│ │
│  │  (Telemetry) │  │   (Tasks)    │  │    (RPC)     │  │  (Advanced)  │ │
│  └──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘ │
├─────────────────────────────────────────────────────────────────────────┤
│                       TRANSPORT LAYER                                    │
│  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐  ┌──────────────┐ │
│  │     TCP      │  │     IPC      │  │    INPROC    │  │     PGM      │ │
│  │  (Network)   │  │   (Local)    │  │  (In-Proc)   │  │ (Multicast)  │ │
│  └──────────────┘  └──────────────┘  └──────────────┘  └──────────────┘ │
├─────────────────────────────────────────────────────────────────────────┤
│                         JVM RUNTIME                                      │
│           Java 21+ │ Project Loom │ ZGC │ JeroMQ                        │
└─────────────────────────────────────────────────────────────────────────┘
```

## 2.2 Component Topology

```
                              ┌─────────────────┐
                              │  Config Server  │
                              │    (REP/REQ)    │
                              └────────┬────────┘
                                       │
        ┌──────────────────────────────┼──────────────────────────────┐
        │                              │                              │
        ▼                              ▼                              ▼
┌───────────────┐              ┌───────────────┐              ┌───────────────┐
│  Sensor Node  │              │ Control Node  │              │  Motor Node   │
│               │              │               │              │               │
│ ┌───────────┐ │   PUB/SUB    │ ┌───────────┐ │   PUSH/PULL  │ ┌───────────┐ │
│ │  Camera   │─┼──(telemetry)─▶│ │  Planner  │─┼──(commands)─▶│ │  Driver   │ │
│ │   IMU     │ │              │ │  Fusion   │ │              │ │Controller │ │
│ │  LIDAR    │ │              │ └───────────┘ │              │ └───────────┘ │
│ └───────────┘ │              └───────────────┘              └───────────────┘
│               │                      │                              │
│  Heartbeat ●──┼──────────────────────┼──────────────────────────────┤
└───────────────┘                      │                              │
                                       ▼                              │
                              ┌───────────────┐                       │
                              │Health Monitor │◀──────────────────────┘
                              │  (Paranoid)   │
                              └───────────────┘
```

## 2.3 Data Flow Classification

| Flow Type | Pattern | Delivery | Latency Target | Use Case |
|-----------|---------|----------|----------------|----------|
| **Telemetry** | PUB/SUB | Lossy (Latest-is-Best) | < 1ms | Sensor data, state |
| **Commands** | PUSH/PULL | Reliable (Queued) | < 10ms | Motor control, actions |
| **Queries** | REQ/REP | Synchronous | < 100ms | Configuration, status |
| **Events** | PUB/SUB | Best-Effort | < 5ms | Alerts, state changes |
| **Streams** | PUSH/PULL | Ordered | < 50ms | Video frames, logs |

---

# 3. Core Messaging Layer

## 3.1 Context Management

### 3.1.1 OneTouchContext

The central manager for all messaging resources.

```java
public final class OneTouchContext implements AutoCloseable {
    
    // Factory Methods
    public static OneTouchContext create();
    public static OneTouchContext create(int ioThreads);
    public static OneTouchContext create(ContextConfig config);
    
    // Node Factories
    public Publisher publisher(String topic);
    public Subscriber subscriber(String... topics);
    public Pusher pusher(String pipeline);
    public Puller puller(String pipeline);
    public Requester requester();
    public Responder responder();
    public Dealer dealer(String identity);
    public Router router();
    
    // Lifecycle
    public void close();
    public boolean isClosed();
    
    // Metrics
    public ContextMetrics getMetrics();
}
```

### 3.1.2 Context Configuration

```java
public record ContextConfig(
    int ioThreads,              // Default: 1, Range: 1-16
    int maxSockets,             // Default: 1024
    boolean ipv6Enabled,        // Default: false
    Duration socketLinger,      // Default: 0 (no linger)
    String instanceName         // For logging/metrics
) {
    public static ContextConfig defaults() { ... }
    public static Builder builder() { ... }
}
```

## 3.2 Publisher-Subscriber Pattern

### 3.2.1 Publisher Specification

```java
public final class Publisher extends Node {
    
    // Configuration (Fluent Builder)
    public Publisher highWaterMark(int hwm);        // Default: 1000
    public Publisher sendTimeout(int ms);           // Default: -1 (block)
    public Publisher conflate(boolean enable);      // Default: false (keep last only)
    public Publisher multicastLoop(boolean enable); // Default: true
    
    // Binding
    public Publisher bind(String endpoint);
    public Publisher bind(String... endpoints);
    public Publisher connect(String endpoint);      // For XPUB/XSUB proxy
    
    // Publishing
    public boolean send(String topic, byte[] data);
    public boolean send(String topic, Message msg);
    public boolean send(Message msg);               // Uses msg.topic()
    public boolean sendMore(byte[] data);           // Multipart
    
    // Async Publishing
    public CompletableFuture<Boolean> sendAsync(String topic, byte[] data);
    
    // Metrics
    public long getMessagesSent();
    public long getBytesTransmitted();
}
```

### 3.2.2 Subscriber Specification

```java
public final class Subscriber extends Node {
    
    // Configuration
    public Subscriber highWaterMark(int hwm);
    public Subscriber receiveTimeout(int ms);
    public Subscriber conflate(boolean enable);
    public Subscriber subscribe(String topic);      // Add subscription
    public Subscriber unsubscribe(String topic);    // Remove subscription
    
    // Connection
    public Subscriber connect(String endpoint);
    public Subscriber connect(String... endpoints);
    
    // Synchronous Receive
    public Message receive();                       // Blocking
    public Optional<Message> poll(int timeoutMs);   // Non-blocking
    public Optional<Message> pollImmediate();       // Zero timeout
    
    // Asynchronous Receive (Virtual Threads)
    public Subscriber onMessage(Consumer<Message> handler);
    public Subscriber onMessage(Consumer<Message> handler, 
                                Consumer<Exception> errorHandler);
    public Subscriber onMessage(MessageHandler handler);
    
    // Batch Receive
    public List<Message> receiveBatch(int maxMessages, int timeoutMs);
    
    // Subscription Management
    public Set<String> getSubscriptions();
    public boolean isSubscribedTo(String topic);
}

@FunctionalInterface
public interface MessageHandler {
    void handle(Message message) throws Exception;
}
```

### 3.2.3 Topic Naming Convention

```
<domain>.<category>.<identifier>[.<qualifier>]

Examples:
  sensors.imu.front_left.raw
  sensors.imu.front_left.filtered
  sensors.camera.main.compressed
  motors.velocity.wheel_fl
  motors.position.arm_joint_1
  system.health.node_status
  events.collision.detected
```

### 3.2.4 High-Water Mark Behavior

| Scenario | HWM Reached | Behavior |
|----------|-------------|----------|
| Publisher (PUB) | Send buffer full | Drop oldest messages |
| Subscriber (SUB) | Receive buffer full | Drop oldest messages |
| Publisher (PUSH) | Send buffer full | Block sender |

## 3.3 Push-Pull Pattern

### 3.3.1 Pusher Specification

```java
public final class Pusher extends Node {
    
    // Configuration
    public Pusher highWaterMark(int hwm);           // Default: 1000
    public Pusher sendTimeout(int ms);              // Default: -1 (block)
    public Pusher immediate(boolean enable);        // Default: false
    
    // Binding
    public Pusher bind(String endpoint);
    public Pusher connect(String endpoint);         // Connect to PULL
    
    // Sending
    public boolean send(byte[] data);
    public boolean send(String data);
    public boolean send(Task task);
    public boolean sendWithPriority(byte[] data, Priority priority);
    
    // Multipart Messages
    public boolean sendMore(byte[] data);
    public boolean sendLast(byte[] data);
    
    // Batch Sending
    public int sendBatch(List<byte[]> messages);
    
    // Metrics
    public long getTasksPushed();
    public int getQueueDepth();                     // Approximate
}
```

### 3.3.2 Puller Specification

```java
public final class Puller extends Node {
    
    // Configuration
    public Puller highWaterMark(int hwm);
    public Puller receiveTimeout(int ms);
    
    // Connection
    public Puller connect(String endpoint);
    public Puller connect(String... endpoints);     // Multiple pushers
    public Puller bind(String endpoint);            // Workers bind
    
    // Receiving
    public byte[] receive();
    public String receiveString();
    public Optional<byte[]> poll(int timeoutMs);
    public Task receiveTask();
    
    // Async Handlers
    public Puller onTask(Consumer<byte[]> handler);
    public Puller onTask(TaskHandler handler);
    public Puller onTaskParallel(int workers, Consumer<byte[]> handler);
    
    // Batch Receive
    public List<byte[]> receiveBatch(int max, int timeoutMs);
    
    // Metrics
    public long getTasksProcessed();
    public double getAverageProcessingTimeMs();
}

@FunctionalInterface
public interface TaskHandler {
    void handle(Task task) throws Exception;
}
```

### 3.3.3 Task Wrapper

```java
public record Task(
    String id,                  // UUID for idempotency
    Priority priority,          // CRITICAL, HIGH, NORMAL, LOW
    long createdAt,            // Epoch millis
    long deadlineAt,           // Optional deadline (0 = none)
    String source,             // Origin node
    byte[] payload
) {
    public static Task create(byte[] payload);
    public static Task create(byte[] payload, Priority priority);
    public static Task withDeadline(byte[] payload, Duration deadline);
    
    public boolean isExpired();
    public Duration timeRemaining();
    public <T> T payloadAs(Serializer<T> serializer);
}

public enum Priority {
    CRITICAL(0),    // Immediate, bypass queue
    HIGH(1),        // Process before NORMAL
    NORMAL(2),      // Default
    LOW(3);         // Process when idle
    
    public final int value;
}
```

## 3.4 Request-Reply Pattern

### 3.4.1 Requester Specification

```java
public final class Requester extends Node {
    
    // Configuration
    public Requester timeout(int ms);               // Default: 2500
    public Requester retries(int max);              // Default: 3
    public Requester retryDelay(int ms);            // Default: 100
    public Requester noRetry();                     // Disable Lazy Pirate
    
    // Connection
    public Requester connect(String endpoint);
    public Requester connect(String... endpoints);  // Round-robin
    
    // Synchronous Request
    public Optional<byte[]> request(byte[] data);
    public Optional<String> request(String data);
    public <T, R> Optional<R> request(T request, 
                                       Serializer<T> reqSerializer,
                                       Serializer<R> respSerializer);
    
    // Async Request
    public CompletableFuture<Optional<byte[]>> requestAsync(byte[] data);
    public CompletableFuture<Optional<byte[]>> requestAsync(byte[] data, 
                                                             Duration timeout);
    
    // Correlated Request
    public Optional<byte[]> requestWithCorrelation(String correlationId, 
                                                    byte[] data);
    
    // Metrics
    public long getRequestsSent();
    public long getResponsesReceived();
    public long getTimeouts();
    public double getAverageLatencyMs();
}
```

### 3.4.2 Responder Specification

```java
public final class Responder extends Node {
    
    // Configuration
    public Responder receiveTimeout(int ms);
    
    // Binding
    public Responder bind(String endpoint);
    public Responder bind(String... endpoints);
    
    // Manual Request-Response Cycle
    public byte[] receive();
    public boolean respond(byte[] data);
    
    // Automatic Handler
    public Responder onRequest(Function<byte[], byte[]> handler);
    public Responder onStringRequest(Function<String, String> handler);
    public <T, R> Responder onRequest(RequestHandler<T, R> handler,
                                       Serializer<T> reqSerializer,
                                       Serializer<R> respSerializer);
    
    // Async Handler
    public Responder onRequestAsync(Function<byte[], CompletableFuture<byte[]>> handler);
    
    // Metrics
    public long getRequestsReceived();
    public long getResponsesSent();
    public double getAverageProcessingTimeMs();
}

@FunctionalInterface
public interface RequestHandler<T, R> {
    R handle(T request) throws Exception;
}
```

## 3.5 Advanced Patterns

### 3.5.1 Dealer-Router (Async REQ/REP)

```java
public final class Dealer extends Node {
    public Dealer(OneTouchContext ctx, String identity);
    
    public Dealer connect(String endpoint);
    public boolean send(byte[] data);
    public byte[] receive();
    public Dealer onMessage(Consumer<byte[]> handler);
}

public final class Router extends Node {
    public Router bind(String endpoint);
    public RouterMessage receive();    // Includes identity
    public boolean send(String identity, byte[] data);
    public Router onMessage(Consumer<RouterMessage> handler);
}

public record RouterMessage(String identity, byte[] payload) {}
```

### 3.5.2 Proxy (XPUB/XSUB)

```java
public final class Proxy {
    public static Proxy pubSub(OneTouchContext ctx);
    public static Proxy pushPull(OneTouchContext ctx);
    
    public Proxy frontendBind(String endpoint);
    public Proxy backendBind(String endpoint);
    public Proxy captureConnect(String endpoint);   // Tap for monitoring
    
    public void start();                            // Blocking
    public void startAsync();                       // Background thread
    public void stop();
}
```

---

# 4. Serialization Layer

## 4.1 Serializer Interface

```java
public interface Serializer<T> {
    byte[] serialize(T object);
    T deserialize(byte[] data);
    
    default String contentType() {
        return "application/octet-stream";
    }
    
    default int estimateSize(T object) {
        return -1;  // Unknown
    }
}
```

## 4.2 Protocol Buffers (Primary)

### 4.2.1 Schema Requirements

All messages MUST be defined in `.proto` files with:

```protobuf
syntax = "proto3";
package onetouch;

option java_package = "com.onetouch.proto";
option java_multiple_files = true;
option optimize_for = SPEED;

// Required envelope for all messages
message Envelope {
    string id = 1;              // UUID (required)
    int64 timestamp = 2;        // Unix millis (required)
    string source = 3;          // Node ID (required)
    string topic = 4;           // Topic name
    MessageType type = 5;       // Type discriminator
    bytes payload = 6;          // Nested message bytes
    map<string, string> headers = 7;  // Custom metadata
}

enum MessageType {
    UNKNOWN = 0;
    TELEMETRY = 1;
    COMMAND = 2;
    EVENT = 3;
    REQUEST = 4;
    RESPONSE = 5;
    HEARTBEAT = 6;
    ERROR = 7;
}
```

### 4.2.2 Protobuf Serializer

```java
public final class ProtobufSerializer<T extends Message> implements Serializer<T> {
    
    public static <T extends Message> ProtobufSerializer<T> of(Class<T> type);
    public static <T extends Message> ProtobufSerializer<T> of(Parser<T> parser);
    
    @Override
    public byte[] serialize(T message);
    
    @Override  
    public T deserialize(byte[] data);
    
    @Override
    public String contentType() {
        return "application/x-protobuf";
    }
    
    @Override
    public int estimateSize(T message) {
        return message.getSerializedSize();
    }
}
```

## 4.3 FlatBuffers (Zero-Copy)

### 4.3.1 Use Cases

- High-resolution camera frames (>1080p)
- Point cloud data (LIDAR)
- Large batch telemetry
- Any message >1KB where parsing overhead matters

### 4.3.2 FlatBuffer Serializer

```java
public final class FlatBufferSerializer<T extends Table> implements Serializer<T> {
    
    public static <T extends Table> FlatBufferSerializer<T> of(
        Function<ByteBuffer, T> rootAccessor);
    
    @Override
    public byte[] serialize(T object);
    
    @Override
    public T deserialize(byte[] data);  // Zero-copy: Returns view of data
    
    @Override
    public String contentType() {
        return "application/x-flatbuffers";
    }
    
    // Zero-copy access
    public T deserializeZeroCopy(ByteBuffer buffer);
}
```

## 4.4 JSON (Debug/Interop)

```java
public final class JsonSerializer<T> implements Serializer<T> {
    
    public static JsonSerializer<Object> generic();
    public static <T> JsonSerializer<T> of(Class<T> type);
    
    @Override
    public byte[] serialize(T object);
    
    @Override
    public T deserialize(byte[] data);
    
    @Override
    public String contentType() {
        return "application/json";
    }
    
    // Pretty printing for debugging
    public String serializeToString(T object);
    public String serializePretty(T object);
}
```

## 4.5 Binary Primitives

```java
public final class BinaryCodec {
    
    // Packing
    public static byte[] packInt(int value);
    public static byte[] packLong(long value);
    public static byte[] packFloat(float value);
    public static byte[] packDouble(double value);
    public static byte[] packDoubles(double... values);
    public static byte[] packString(String value);
    
    // Unpacking
    public static int unpackInt(byte[] data);
    public static long unpackLong(byte[] data);
    public static float unpackFloat(byte[] data);
    public static double unpackDouble(byte[] data);
    public static double[] unpackDoubles(byte[] data);
    public static String unpackString(byte[] data);
    
    // Structured
    public static byte[] pack(Object... values);
    public static Object[] unpack(byte[] data, Class<?>... types);
}
```

---

# 5. Reliability Layer

## 5.1 Heartbeat System (Paranoid Pirate)

### 5.1.1 HeartbeatSender

```java
public final class HeartbeatSender {
    
    public static HeartbeatSender create(OneTouchContext ctx, String nodeId);
    
    // Configuration
    public HeartbeatSender interval(int ms);            // Default: 1000
    public HeartbeatSender payload(Supplier<byte[]> fn); // Custom payload
    
    // Transport
    public HeartbeatSender bind(String endpoint);
    public HeartbeatSender connect(String endpoint);
    
    // Lifecycle
    public HeartbeatSender start();
    public void stop();
    public boolean isRunning();
    
    // Metrics
    public long getHeartbeatsSent();
    public long getUptime();
}
```

### 5.1.2 HeartbeatMonitor

```java
public final class HeartbeatMonitor {
    
    public static HeartbeatMonitor create(OneTouchContext ctx);
    
    // Configuration
    public HeartbeatMonitor timeout(int ms);            // Default: 3000
    public HeartbeatMonitor checkInterval(int ms);      // Default: 1000
    public HeartbeatMonitor gracePeriod(int ms);        // Default: 0
    
    // Callbacks
    public HeartbeatMonitor onNodeAlive(Consumer<NodeInfo> handler);
    public HeartbeatMonitor onNodeDead(Consumer<NodeInfo> handler);
    public HeartbeatMonitor onNodeSuspect(Consumer<NodeInfo> handler);
    
    // Connection
    public HeartbeatMonitor connect(String... endpoints);
    
    // Lifecycle
    public HeartbeatMonitor start();
    public void stop();
    
    // Queries
    public boolean isAlive(String nodeId);
    public Set<String> getAliveNodes();
    public Map<String, NodeInfo> getAllNodes();
    public Optional<NodeInfo> getNode(String nodeId);
}

public record NodeInfo(
    String nodeId,
    NodeState state,
    long lastHeartbeat,
    long uptime,
    int missedBeats,
    Map<String, String> metadata
) {}

public enum NodeState {
    ALIVE,      // Receiving heartbeats
    SUSPECT,    // Missed 1-2 beats
    DEAD,       // Missed > threshold
    UNKNOWN     // Never seen
}
```

### 5.1.3 Heartbeat Protocol

```protobuf
message Heartbeat {
    string node_id = 1;
    int64 timestamp = 2;
    int64 uptime_ms = 3;
    NodeStatus status = 4;
    SystemMetrics metrics = 5;
    repeated string capabilities = 6;
}

message SystemMetrics {
    double cpu_percent = 1;
    double memory_percent = 2;
    int64 messages_processed = 3;
    double avg_latency_ms = 4;
}

enum NodeStatus {
    STARTING = 0;
    RUNNING = 1;
    DEGRADED = 2;
    STOPPING = 3;
}
```

## 5.2 Idempotency Guard

### 5.2.1 Specification

```java
public final class IdempotencyGuard {
    
    // Constructors
    public IdempotencyGuard(int maxEntries);
    public IdempotencyGuard(int maxEntries, Duration ttl);
    public IdempotencyGuard(IdempotencyStore store);  // Pluggable storage
    
    // Core Operations
    public boolean isDuplicate(String messageId);
    public void markProcessed(String messageId);
    public boolean tryProcess(String messageId);       // Atomic check+mark
    
    // Batch Operations
    public Set<String> filterDuplicates(Collection<String> ids);
    public void markProcessedBatch(Collection<String> ids);
    
    // Management
    public int size();
    public void clear();
    public void evictExpired();
    
    // ID Generation
    public static String newId();           // Full UUID
    public static String newShortId();      // 16-char hex
    public static String newTimeBasedId();  // Sortable
}

public interface IdempotencyStore {
    boolean exists(String id);
    void store(String id, long timestamp);
    void remove(String id);
    void evictOlderThan(long timestamp);
}

// Implementations
public class InMemoryIdempotencyStore implements IdempotencyStore { ... }
public class RedisIdempotencyStore implements IdempotencyStore { ... }
public class RocksDbIdempotencyStore implements IdempotencyStore { ... }
```

## 5.3 Circuit Breaker

### 5.3.1 Specification

```java
public final class CircuitBreaker {
    
    public static CircuitBreaker create(String name);
    
    // Configuration
    public CircuitBreaker failureThreshold(int count);      // Default: 5
    public CircuitBreaker successThreshold(int count);      // Default: 3
    public CircuitBreaker timeout(Duration duration);       // Default: 30s
    public CircuitBreaker halfOpenRequests(int max);        // Default: 1
    
    // Execution
    public <T> T execute(Supplier<T> action) throws CircuitOpenException;
    public <T> Optional<T> executeOptional(Supplier<T> action);
    public <T> CompletableFuture<T> executeAsync(Supplier<T> action);
    
    // State Management
    public CircuitState getState();
    public void reset();
    public void forceOpen();
    public void forceClose();
    
    // Metrics
    public CircuitMetrics getMetrics();
}

public enum CircuitState {
    CLOSED,     // Normal operation
    OPEN,       // Failing fast
    HALF_OPEN   // Testing recovery
}

public record CircuitMetrics(
    long successCount,
    long failureCount,
    long rejectedCount,
    double failureRate,
    Instant lastFailure,
    Instant lastSuccess
) {}
```

## 5.4 Retry Policy

```java
public interface RetryPolicy {
    boolean shouldRetry(int attempt, Exception exception);
    Duration getDelay(int attempt);
    
    static RetryPolicy none();
    static RetryPolicy fixed(int maxRetries, Duration delay);
    static RetryPolicy exponential(int maxRetries, Duration initial, Duration max);
    static RetryPolicy fibonacci(int maxRetries, Duration initial);
}

public class RetryExecutor {
    public RetryExecutor(RetryPolicy policy);
    
    public <T> T execute(Supplier<T> action);
    public <T> CompletableFuture<T> executeAsync(Supplier<T> action);
    public void executeVoid(Runnable action);
}
```

## 5.5 Reliable Worker

```java
public final class ReliableWorker {
    
    public static ReliableWorker create(OneTouchContext ctx, String workerId);
    
    // Task Connection
    public ReliableWorker connectTasks(String endpoint);
    public ReliableWorker connectTasks(String... endpoints);
    
    // Heartbeat
    public ReliableWorker bindHeartbeat(String endpoint);
    public ReliableWorker connectHeartbeat(String endpoint);
    public ReliableWorker heartbeatInterval(int ms);
    
    // Idempotency
    public ReliableWorker idempotencyGuard(IdempotencyGuard guard);
    public ReliableWorker idempotencyStore(IdempotencyStore store);
    
    // Circuit Breaker
    public ReliableWorker circuitBreaker(CircuitBreaker breaker);
    
    // Task Handling
    public ReliableWorker onTask(TaskHandler handler);
    public ReliableWorker onTask(Consumer<Task> handler);
    public ReliableWorker parallelWorkers(int count);
    
    // Error Handling
    public ReliableWorker onError(BiConsumer<Task, Exception> handler);
    public ReliableWorker retryPolicy(RetryPolicy policy);
    public ReliableWorker deadLetterQueue(Pusher dlq);
    
    // Lifecycle
    public ReliableWorker start();
    public void stop();
    public void stopGracefully(Duration timeout);
    
    // Metrics
    public WorkerMetrics getMetrics();
}

public record WorkerMetrics(
    long tasksReceived,
    long tasksProcessed,
    long tasksFailed,
    long duplicatesIgnored,
    double avgProcessingTimeMs,
    Instant lastTaskTime
) {}
```

---

# 6. Discovery & Networking

## 6.1 ZeroMQ Realtime Exchange (ZRE)

### 6.1.1 Peer Discovery

```java
public final class Discovery {
    
    public static Discovery create(OneTouchContext ctx, String nodeId);
    
    // Configuration
    public Discovery port(int port);                    // Default: 5670
    public Discovery beacon(String address);            // Default: 255.255.255.255
    public Discovery beaconInterval(int ms);            // Default: 1000
    public Discovery headers(Map<String, String> meta); // Node metadata
    
    // Callbacks
    public Discovery onPeerEnter(Consumer<Peer> handler);
    public Discovery onPeerExit(Consumer<Peer> handler);
    public Discovery onPeerHeaders(BiConsumer<Peer, Map<String, String>> handler);
    
    // Lifecycle
    public Discovery start();
    public void stop();
    
    // Peer Management
    public Set<Peer> getPeers();
    public Optional<Peer> getPeer(String peerId);
    public void whisper(String peerId, byte[] data);    // Private message
    public void shout(String group, byte[] data);       // Group message
    public void join(String group);
    public void leave(String group);
}

public record Peer(
    String id,
    String address,
    int port,
    Map<String, String> headers,
    Set<String> groups,
    Instant connectedAt
) {}
```

### 6.1.2 Service Registry

```java
public interface ServiceRegistry {
    void register(ServiceInfo service);
    void deregister(String serviceId);
    List<ServiceInfo> discover(String serviceName);
    Optional<ServiceInfo> discoverOne(String serviceName);
    void subscribe(String serviceName, Consumer<ServiceEvent> handler);
}

public record ServiceInfo(
    String id,
    String name,
    String endpoint,
    Map<String, String> metadata,
    int weight,             // For load balancing
    Instant registeredAt
) {}

public record ServiceEvent(
    EventType type,         // REGISTERED, DEREGISTERED, UPDATED
    ServiceInfo service
) {}

// Implementations
public class ZreServiceRegistry implements ServiceRegistry { ... }
public class StaticServiceRegistry implements ServiceRegistry { ... }
public class ConsulServiceRegistry implements ServiceRegistry { ... }
```

## 6.2 Endpoint Management

```java
public final class Endpoints {
    
    // TCP
    public static String tcp(String host, int port);
    public static String tcp(int port);                 // Binds to *
    public static String tcpLocal(int port);            // 127.0.0.1
    
    // IPC (Unix Domain Sockets / Named Pipes)
    public static String ipc(String name);
    public static String ipc(Path path);
    
    // In-Process
    public static String inproc(String name);
    
    // Multicast (PGM/EPGM)
    public static String pgm(String multicastGroup, int port);
    public static String epgm(String multicastGroup, int port);
    
    // Parsing
    public static EndpointInfo parse(String endpoint);
}

public record EndpointInfo(
    Transport transport,
    String host,
    int port,
    String path
) {}

public enum Transport {
    TCP, IPC, INPROC, PGM, EPGM
}
```

---

# 7. Hardware Abstraction Layer

## 7.1 Device Model

### 7.1.1 Core Abstractions

```java
public interface Device extends AutoCloseable {
    String getId();
    String getName();
    DeviceType getType();
    DeviceState getState();
    
    void initialize() throws DeviceException;
    void shutdown();
    
    boolean isConnected();
    boolean isReady();
    
    Map<String, Object> getCapabilities();
    DeviceMetrics getMetrics();
}

public enum DeviceType {
    MOTOR,
    MOTOR_CONTROLLER,
    ENCODER,
    CAMERA,
    DEPTH_CAMERA,
    LIDAR,
    IMU,
    GPS,
    ULTRASONIC,
    INFRARED,
    GPIO,
    ANALOG_INPUT,
    SERVO,
    STEPPER,
    ACTUATOR,
    CUSTOM
}

public enum DeviceState {
    DISCONNECTED,
    CONNECTING,
    INITIALIZING,
    READY,
    RUNNING,
    ERROR,
    DISABLED
}
```

### 7.1.2 Device Manager

```java
public final class DeviceManager {
    
    public static DeviceManager create(OneTouchContext ctx);
    
    // Registration
    public <T extends Device> void register(T device);
    public void deregister(String deviceId);
    
    // Discovery
    public <T extends Device> Optional<T> get(String id, Class<T> type);
    public <T extends Device> List<T> getAll(Class<T> type);
    public List<Device> getAllDevices();
    
    // Lifecycle
    public void initializeAll();
    public void shutdownAll();
    
    // Health
    public Map<String, DeviceState> getHealthStatus();
    public void subscribeHealth(Consumer<DeviceHealthEvent> handler);
    
    // Messaging Integration
    public Publisher createTelemetryPublisher(String topic);
    public Subscriber createCommandSubscriber(String topic);
}
```

### 7.1.3 Device Configuration

```java
public interface DeviceConfig {
    String getDeviceId();
    DeviceType getDeviceType();
    Map<String, Object> getParameters();
    
    static DeviceConfig fromYaml(Path path);
    static DeviceConfig fromJson(String json);
    static Builder builder();
}

// Example YAML:
// device:
//   id: motor_fl
//   type: MOTOR
//   driver: canbus
//   parameters:
//     can_id: 0x01
//     max_rpm: 6000
//     gear_ratio: 10.5
```

---

# 8. Motor & Motion Control Extension

## 8.1 Motor Abstraction

### 8.1.1 Motor Interface

```java
public interface Motor extends Device {
    
    // State
    MotorState getMotorState();
    double getCurrentVelocity();        // RPM or rad/s
    double getCurrentPosition();        // Radians or encoder ticks
    double getCurrentTorque();          // Nm
    double getCurrentCurrent();         // Amps
    double getTemperature();            // Celsius
    
    // Control Modes
    void setControlMode(ControlMode mode);
    ControlMode getControlMode();
    
    // Velocity Control
    void setVelocity(double velocity);
    void setVelocity(double velocity, double acceleration);
    
    // Position Control
    void setPosition(double position);
    void setPosition(double position, double velocity, double acceleration);
    
    // Torque Control
    void setTorque(double torque);
    
    // Direct PWM/Duty Cycle
    void setDutyCycle(double duty);     // -1.0 to 1.0
    
    // Emergency
    void stop();
    void emergencyStop();
    void brake();
    void coast();
    
    // Limits
    void setVelocityLimit(double limit);
    void setPositionLimits(double min, double max);
    void setCurrentLimit(double limit);
    
    // Homing
    void home();
    void home(HomingStrategy strategy);
    boolean isHomed();
    void setHomePosition(double position);
    
    // Status
    boolean hasError();
    MotorError getError();
    void clearError();
}

public enum ControlMode {
    VELOCITY,
    POSITION,
    TORQUE,
    DUTY_CYCLE,
    DISABLED
}

public enum MotorState {
    DISABLED,
    IDLE,
    RUNNING,
    HOMING,
    ERROR,
    ESTOP
}

public enum MotorError {
    NONE,
    OVER_CURRENT,
    OVER_TEMPERATURE,
    ENCODER_FAULT,
    COMMUNICATION_ERROR,
    POSITION_LIMIT,
    VELOCITY_LIMIT,
    STALL_DETECTED,
    HARDWARE_FAULT
}
```

### 8.1.2 Motor Controller

```java
public interface MotorController extends Device {
    
    // Motor Management
    List<Motor> getMotors();
    Motor getMotor(int index);
    Motor getMotor(String name);
    int getMotorCount();
    
    // Coordinated Control
    void setAllVelocities(double... velocities);
    void setAllPositions(double... positions);
    void stopAll();
    void emergencyStopAll();
    
    // Controller Status
    double getBusVoltage();
    double getTotalCurrent();
    ControllerStatus getStatus();
    
    // Configuration
    void setPIDGains(int motorIndex, PIDGains gains);
    PIDGains getPIDGains(int motorIndex);
}

public record PIDGains(
    double kP,
    double kI,
    double kD,
    double kF,          // Feed-forward
    double iZone,       // Integral zone
    double maxOutput
) {
    public static PIDGains velocity(double kP, double kI, double kD);
    public static PIDGains position(double kP, double kI, double kD);
}
```

### 8.1.3 Motor Protocol Messages

```protobuf
// Motor telemetry (PUB/SUB, 100Hz+)
message MotorTelemetry {
    string motor_id = 1;
    int64 timestamp = 2;
    double velocity = 3;        // rad/s
    double position = 4;        // radians
    double torque = 5;          // Nm
    double current = 6;         // Amps
    double temperature = 7;     // Celsius
    double bus_voltage = 8;
    MotorState state = 9;
    uint32 error_flags = 10;
}

// Motor command (PUSH/PULL, reliable)
message MotorCommand {
    string command_id = 1;      // For idempotency
    string motor_id = 2;
    MotorCommandType type = 3;
    double target_value = 4;
    double max_velocity = 5;    // For position commands
    double max_acceleration = 6;
    int64 deadline_ms = 7;      // 0 = no deadline
}

enum MotorCommandType {
    SET_VELOCITY = 0;
    SET_POSITION = 1;
    SET_TORQUE = 2;
    SET_DUTY = 3;
    STOP = 4;
    EMERGENCY_STOP = 5;
    HOME = 6;
    CLEAR_ERROR = 7;
}
```

## 8.2 Motion Control

### 8.2.1 Trajectory Generator

```java
public interface TrajectoryGenerator {
    Trajectory generate(MotionProfile profile);
    Trajectory generate(List<Waypoint> waypoints, MotionConstraints constraints);
}

public record Waypoint(
    double position,
    double velocity,
    double acceleration,
    Duration time
) {}

public record MotionConstraints(
    double maxVelocity,
    double maxAcceleration,
    double maxJerk
) {}

public interface Trajectory {
    double getPosition(Duration time);
    double getVelocity(Duration time);
    double getAcceleration(Duration time);
    Duration getDuration();
    boolean isComplete(Duration time);
}

// Implementations
public class TrapezoidalTrajectory implements Trajectory { ... }
public class SCurveTrajectory implements Trajectory { ... }
public class SplineTrajectory implements Trajectory { ... }
```

### 8.2.2 Motion Controller

```java
public final class MotionController {
    
    public static MotionController create(Motor motor);
    public static MotionController create(List<Motor> motors);  // Coordinated
    
    // Profile Execution
    public void executeTrajectory(Trajectory trajectory);
    public void executeProfile(MotionProfile profile);
    public void moveTo(double position, MotionConstraints constraints);
    public void moveBy(double delta, MotionConstraints constraints);
    
    // Monitoring
    public boolean isMoving();
    public boolean isComplete();
    public double getProgress();        // 0.0 - 1.0
    public MotionState getState();
    
    // Control
    public void pause();
    public void resume();
    public void abort();
    
    // Events
    public void onComplete(Runnable handler);
    public void onError(Consumer<MotionError> handler);
}
```

## 8.3 Differential Drive

```java
public final class DifferentialDrive {
    
    public DifferentialDrive(Motor leftMotor, Motor rightMotor, 
                              DriveConfig config);
    
    // Arcade Drive
    public void arcadeDrive(double forward, double rotation);
    
    // Tank Drive
    public void tankDrive(double leftSpeed, double rightSpeed);
    
    // Curvature Drive
    public void curvatureDrive(double speed, double curvature, 
                                boolean quickTurn);
    
    // Velocity Control (m/s)
    public void setVelocities(double linearVel, double angularVel);
    
    // Odometry
    public Pose2D getPose();
    public void resetPose(Pose2D pose);
    
    // Stop
    public void stop();
    public void brake();
}

public record DriveConfig(
    double trackWidth,          // Meters
    double wheelRadius,         // Meters
    double maxLinearVel,        // m/s
    double maxAngularVel,       // rad/s
    double maxLinearAccel,      // m/s²
    double maxAngularAccel      // rad/s²
) {}

public record Pose2D(
    double x,       // Meters
    double y,       // Meters
    double theta    // Radians
) {}
```

## 8.4 Mecanum Drive

```java
public final class MecanumDrive {
    
    public MecanumDrive(Motor fl, Motor fr, Motor rl, Motor rr,
                        MecanumConfig config);
    
    // Holonomic Control
    public void driveCartesian(double xSpeed, double ySpeed, 
                                double rotation);
    public void drivePolar(double magnitude, double angle, 
                           double rotation);
    
    // Field-Oriented
    public void driveFieldOriented(double xSpeed, double ySpeed, 
                                    double rotation, double gyroAngle);
    
    // Direct Wheel Control
    public void setWheelSpeeds(MecanumWheelSpeeds speeds);
    
    // Odometry
    public Pose2D getPose();
    public void resetPose(Pose2D pose);
}

public record MecanumWheelSpeeds(
    double frontLeft,
    double frontRight,
    double rearLeft,
    double rearRight
) {}
```

---

# 9. Vision & Camera Extension

## 9.1 Camera Abstraction

### 9.1.1 Camera Interface

```java
public interface Camera extends Device {
    
    // Capture
    Frame capture();
    Frame capture(CaptureConfig config);
    
    // Stream
    void startStream(Consumer<Frame> handler);
    void startStream(int fps, Consumer<Frame> handler);
    void stopStream();
    boolean isStreaming();
    
    // Configuration
    void setResolution(int width, int height);
    void setFrameRate(int fps);
    void setExposure(double exposureMs);
    void setGain(double gain);
    void setWhiteBalance(int temperature);
    void setAutoExposure(boolean enabled);
    void setAutoWhiteBalance(boolean enabled);
    
    // Properties
    Resolution getResolution();
    int getFrameRate();
    List<Resolution> getSupportedResolutions();
    List<PixelFormat> getSupportedFormats();
    
    // Focus (if supported)
    void setFocus(double focus);
    void autoFocus();
    boolean supportsAutoFocus();
}

public record Resolution(int width, int height) {
    public int pixels() { return width * height; }
    public double aspectRatio() { return (double) width / height; }
}

public enum PixelFormat {
    RGB888,
    BGR888,
    RGBA8888,
    BGRA8888,
    GRAY8,
    GRAY16,
    YUV420,
    YUV422,
    MJPEG,
    H264,
    RAW_BAYER
}
```

### 9.1.2 Frame

```java
public interface Frame {
    
    // Metadata
    long getTimestamp();
    int getWidth();
    int getHeight();
    PixelFormat getFormat();
    int getFrameNumber();
    
    // Data Access
    byte[] getData();
    ByteBuffer getDataBuffer();         // Zero-copy
    int getStride();
    
    // Conversions
    Frame convertTo(PixelFormat format);
    Frame resize(int width, int height);
    Frame crop(int x, int y, int width, int height);
    Frame rotate(Rotation rotation);
    Frame flip(FlipMode mode);
    
    // Compression
    byte[] toJpeg(int quality);
    byte[] toPng();
    
    // Serialization
    byte[] toBytes();                   // For transmission
    static Frame fromBytes(byte[] data);
}

public enum Rotation {
    NONE, CW_90, CW_180, CW_270
}

public enum FlipMode {
    NONE, HORIZONTAL, VERTICAL, BOTH
}
```

### 9.1.3 Depth Camera

```java
public interface DepthCamera extends Camera {
    
    // Depth Data
    DepthFrame captureDepth();
    void startDepthStream(Consumer<DepthFrame> handler);
    
    // Point Cloud
    PointCloud capturePointCloud();
    void startPointCloudStream(Consumer<PointCloud> handler);
    
    // Aligned Streams
    AlignedFrame captureAligned();      // Color + Depth aligned
    
    // Configuration
    void setDepthRange(double min, double max);  // Meters
    DepthRange getDepthRange();
    
    // Intrinsics
    CameraIntrinsics getColorIntrinsics();
    CameraIntrinsics getDepthIntrinsics();
    Matrix4 getExtrinsics();            // Depth to Color
}

public interface DepthFrame {
    float getDepth(int x, int y);       // Meters
    float[] getDepthData();
    int getWidth();
    int getHeight();
    long getTimestamp();
}

public interface PointCloud {
    int getPointCount();
    float[] getPoints();                // [x,y,z, x,y,z, ...]
    float[] getColors();                // [r,g,b, r,g,b, ...] (optional)
    byte[] toPly();
    byte[] toPcd();
}

public record CameraIntrinsics(
    double fx, double fy,               // Focal length
    double cx, double cy,               // Principal point
    double[] distortion                 // Distortion coefficients
) {}
```

### 9.1.4 Camera Protocol Messages

```protobuf
// Camera frame (PUB/SUB, variable rate)
message CameraFrame {
    string camera_id = 1;
    int64 timestamp = 2;
    int32 frame_number = 3;
    int32 width = 4;
    int32 height = 5;
    PixelFormat format = 6;
    CompressionType compression = 7;
    bytes data = 8;
    CameraMetadata metadata = 9;
}

message CameraMetadata {
    double exposure_ms = 1;
    double gain = 2;
    int32 white_balance = 3;
    double focal_length = 4;
    double aperture = 5;
}

message DepthFrame {
    string camera_id = 1;
    int64 timestamp = 2;
    int32 width = 3;
    int32 height = 4;
    float min_depth = 5;
    float max_depth = 6;
    bytes depth_data = 7;       // float16 or float32
}

message PointCloud {
    string source_id = 1;
    int64 timestamp = 2;
    int32 point_count = 3;
    bytes points = 4;           // float32 xyz interleaved
    bytes colors = 5;           // uint8 rgb interleaved (optional)
    PointCloudFormat format = 6;
}

enum CompressionType {
    NONE = 0;
    JPEG = 1;
    PNG = 2;
    H264 = 3;
    H265 = 4;
}
```

## 9.2 Vision Pipeline

### 9.2.1 Pipeline Builder

```java
public final class VisionPipeline {
    
    public static Builder builder();
    
    public static class Builder {
        public Builder source(Camera camera);
        public Builder source(String topic);            // From pub/sub
        
        public Builder resize(int width, int height);
        public Builder crop(int x, int y, int w, int h);
        public Builder convert(PixelFormat format);
        public Builder rotate(Rotation rotation);
        
        public Builder filter(FrameFilter filter);
        public Builder detector(ObjectDetector detector);
        public Builder tracker(ObjectTracker tracker);
        
        public Builder publishTo(String topic);
        public Builder publishTo(Publisher publisher);
        
        public Builder onFrame(Consumer<ProcessedFrame> handler);
        public Builder onDetection(Consumer<Detection> handler);
        
        public Builder parallel(int threads);
        public Builder dropIfBusy(boolean drop);
        
        public VisionPipeline build();
    }
    
    public void start();
    public void stop();
    public boolean isRunning();
    public PipelineMetrics getMetrics();
}

public interface FrameFilter {
    Frame apply(Frame input);
}

public interface ObjectDetector {
    List<Detection> detect(Frame frame);
}

public record Detection(
    String label,
    double confidence,
    BoundingBox box,
    Map<String, Object> attributes
) {}

public record BoundingBox(
    double x, double y,         // Top-left corner (normalized 0-1)
    double width, double height // Size (normalized 0-1)
) {}
```

---

# 10. Sensor Integration Extension

## 10.1 IMU (Inertial Measurement Unit)

### 10.1.1 IMU Interface

```java
public interface IMU extends Device {
    
    // Raw Data
    Vector3 getAcceleration();          // m/s²
    Vector3 getGyroscope();             // rad/s
    Vector3 getMagnetometer();          // µT (if available)
    
    // Processed Data
    Quaternion getOrientation();
    EulerAngles getEulerAngles();       // Roll, Pitch, Yaw
    double getTemperature();            // Celsius
    
    // Stream
    void startStream(int hz, Consumer<IMUReading> handler);
    void stopStream();
    
    // Calibration
    void calibrate();
    void calibrateGyro();
    void calibrateAccel();
    void calibrateMag();
    boolean isCalibrated();
    CalibrationStatus getCalibrationStatus();
    
    // Configuration
    void setAccelRange(AccelRange range);
    void setGyroRange(GyroRange range);
    void setSampleRate(int hz);
}

public record Vector3(double x, double y, double z) {
    public double magnitude() { ... }
    public Vector3 normalize() { ... }
    public Vector3 cross(Vector3 other) { ... }
    public double dot(Vector3 other) { ... }
}

public record Quaternion(double w, double x, double y, double z) {
    public EulerAngles toEuler() { ... }
    public Matrix3 toRotationMatrix() { ... }
    public Quaternion multiply(Quaternion other) { ... }
    public Quaternion conjugate() { ... }
    public static Quaternion fromEuler(double roll, double pitch, double yaw) { ... }
}

public record EulerAngles(double roll, double pitch, double yaw) {
    public Quaternion toQuaternion() { ... }
}

public record IMUReading(
    long timestamp,
    Vector3 acceleration,
    Vector3 gyroscope,
    Vector3 magnetometer,
    Quaternion orientation,
    double temperature
) {}

public enum AccelRange {
    G2, G4, G8, G16
}

public enum GyroRange {
    DPS250, DPS500, DPS1000, DPS2000
}
```

### 10.1.2 IMU Protocol Messages

```protobuf
message IMUTelemetry {
    string imu_id = 1;
    int64 timestamp = 2;
    Vector3 acceleration = 3;
    Vector3 gyroscope = 4;
    Vector3 magnetometer = 5;
    Quaternion orientation = 6;
    double temperature = 7;
    uint32 sequence = 8;
}

message Vector3 {
    double x = 1;
    double y = 2;
    double z = 3;
}

message Quaternion {
    double w = 1;
    double x = 2;
    double y = 3;
    double z = 4;
}
```

## 10.2 LIDAR

### 10.2.1 LIDAR Interface

```java
public interface Lidar extends Device {
    
    // Single Scan
    LidarScan scan();
    
    // Continuous Scanning
    void startScanning(Consumer<LidarScan> handler);
    void stopScanning();
    boolean isScanning();
    
    // Configuration
    void setScanRate(int hz);
    void setAngularResolution(double degrees);
    void setRange(double minMeters, double maxMeters);
    
    // Properties
    LidarType getType();
    double getMinRange();
    double getMaxRange();
    double getAngularResolution();
    int getPointsPerScan();
}

public enum LidarType {
    LIDAR_2D,       // Single plane (e.g., RPLidar)
    LIDAR_3D,       // Multi-plane (e.g., Velodyne)
    SOLID_STATE     // No moving parts
}

public interface LidarScan {
    long getTimestamp();
    int getPointCount();
    
    // 2D Access
    float[] getRanges();                // Meters
    float[] getAngles();                // Radians
    float[] getIntensities();           // Normalized 0-1
    
    // 3D Access (if 3D LIDAR)
    float[] getPoints();                // [x,y,z, x,y,z, ...]
    
    // Conversion
    PointCloud toPointCloud();
    List<Point2D> toCartesian2D();
}

public record Point2D(double x, double y) {}
```

## 10.3 GPS/GNSS

### 10.3.1 GPS Interface

```java
public interface GPS extends Device {
    
    // Position
    GpsPosition getPosition();
    double getLatitude();
    double getLongitude();
    double getAltitude();               // Meters above sea level
    
    // Velocity
    double getSpeed();                  // m/s
    double getCourse();                 // Degrees from north
    
    // Accuracy
    double getHorizontalAccuracy();     // Meters
    double getVerticalAccuracy();       // Meters
    
    // Satellites
    int getSatelliteCount();
    List<SatelliteInfo> getSatellites();
    
    // Fix Status
    GpsFix getFixType();
    boolean hasFix();
    
    // Time
    Instant getUtcTime();
    
    // Stream
    void startStream(int hz, Consumer<GpsReading> handler);
    void stopStream();
}

public record GpsPosition(
    double latitude,        // Degrees
    double longitude,       // Degrees
    double altitude,        // Meters
    double accuracy         // Meters
) {
    public double distanceTo(GpsPosition other) { ... }
    public double bearingTo(GpsPosition other) { ... }
}

public enum GpsFix {
    NO_FIX,
    GPS_FIX,        // Standard GPS
    DGPS_FIX,       // Differential GPS
    RTK_FLOAT,      // RTK floating
    RTK_FIX         // RTK fixed (cm accuracy)
}
```

## 10.4 Distance Sensors

### 10.4.1 Ultrasonic

```java
public interface UltrasonicSensor extends Device {
    
    double getDistance();               // Meters
    double getDistanceCm();
    double getDistanceInches();
    
    boolean isInRange();
    double getMinRange();
    double getMaxRange();
    
    void startStream(int hz, Consumer<Double> handler);
    void stopStream();
    
    void setRange(double minMeters, double maxMeters);
}
```

### 10.4.2 Time-of-Flight

```java
public interface ToFSensor extends Device {
    
    double getDistance();               // Meters
    int getRangeStatus();               // Validity indicator
    double getSignalRate();
    double getAmbientRate();
    
    void setTimingBudget(int microseconds);
    void setDistanceMode(DistanceMode mode);
    
    // ROI (Region of Interest)
    void setROI(int width, int height);
    void setROICenter(int x, int y);
}

public enum DistanceMode {
    SHORT,      // ~1.3m max, better ambient immunity
    MEDIUM,     // ~3m max
    LONG        // ~4m max
}
```

## 10.5 Generic Sensor Interface

```java
public interface Sensor<T> extends Device {
    
    T read();
    Optional<T> readIfReady();
    
    void startStream(int hz, Consumer<T> handler);
    void stopStream();
    
    double getUpdateRate();
    SensorRange<T> getRange();
}

public record SensorRange<T>(T min, T max) {}

// Factory for common sensors
public final class Sensors {
    public static Sensor<Double> analog(String id, int pin, double vRef);
    public static Sensor<Boolean> digital(String id, int pin);
    public static Sensor<Double> temperature(String id, TemperatureSensorType type);
    public static Sensor<Double> pressure(String id, PressureSensorType type);
    public static Sensor<Double> humidity(String id);
}
```

---

# 11. Configuration & Management

## 11.1 Configuration System

### 11.1.1 Configuration Sources

```java
public interface ConfigSource {
    Optional<String> get(String key);
    Map<String, String> getAll();
    Map<String, String> getWithPrefix(String prefix);
    
    void subscribe(String key, Consumer<String> handler);
    void subscribePrefix(String prefix, Consumer<Map<String, String>> handler);
}

// Implementations
public class YamlConfigSource implements ConfigSource { ... }
public class JsonConfigSource implements ConfigSource { ... }
public class EnvironmentConfigSource implements ConfigSource { ... }
public class RemoteConfigSource implements ConfigSource { ... }  // Via REQ/REP
```

### 11.1.2 Configuration Manager

```java
public final class ConfigManager {
    
    public static ConfigManager create();
    
    public ConfigManager addSource(ConfigSource source, int priority);
    public ConfigManager addSource(Path yamlFile);
    public ConfigManager addRemoteSource(String endpoint);
    
    // Typed Access
    public String getString(String key);
    public String getString(String key, String defaultValue);
    public int getInt(String key);
    public double getDouble(String key);
    public boolean getBoolean(String key);
    public Duration getDuration(String key);
    public <T> T getObject(String key, Class<T> type);
    
    // Binding
    public <T> T bind(Class<T> configClass);
    public <T> T bind(String prefix, Class<T> configClass);
    
    // Hot Reload
    public void enableHotReload(Duration checkInterval);
    public void onConfigChange(String key, Consumer<String> handler);
}

// Example config class
@ConfigPrefix("motor")
public record MotorConfig(
    @ConfigKey("max_velocity") double maxVelocity,
    @ConfigKey("max_acceleration") double maxAcceleration,
    @ConfigKey("pid.kp") double pidKp,
    @ConfigKey("pid.ki") double pidKi,
    @ConfigKey("pid.kd") double pidKd
) {}
```

## 11.2 Logging & Diagnostics

### 11.2.1 Structured Logging

```java
public final class Log {
    
    public static Logger get(Class<?> clazz);
    public static Logger get(String name);
    
    // Structured logging
    public void info(String message, Object... args);
    public void warn(String message, Object... args);
    public void error(String message, Throwable t, Object... args);
    public void debug(String message, Object... args);
    public void trace(String message, Object... args);
    
    // Context
    public Logger with(String key, Object value);
    public Logger withNodeId(String nodeId);
    public Logger withCorrelationId(String correlationId);
    
    // Metrics integration
    public void metric(String name, double value);
    public void metric(String name, double value, Map<String, String> tags);
}
```

### 11.2.2 Diagnostics Publisher

```java
public final class Diagnostics {
    
    public static Diagnostics create(OneTouchContext ctx, String nodeId);
    
    public Diagnostics publishTo(String topic);
    public Diagnostics interval(Duration interval);
    
    public void addCheck(String name, Supplier<DiagnosticStatus> check);
    public void addMetric(String name, Supplier<Double> metric);
    
    public void start();
    public void stop();
    
    public DiagnosticReport getReport();
}

public record DiagnosticStatus(
    Level level,
    String message,
    Map<String, String> details
) {
    public enum Level { OK, WARN, ERROR, STALE }
}
```

## 11.3 Metrics Collection

```java
public interface MetricsRegistry {
    
    Counter counter(String name, String... tags);
    Gauge gauge(String name, Supplier<Double> valueSupplier, String... tags);
    Histogram histogram(String name, String... tags);
    Timer timer(String name, String... tags);
    
    void export(MetricsExporter exporter);
}

public interface Counter {
    void increment();
    void increment(long amount);
    long getCount();
}

public interface Gauge {
    double getValue();
}

public interface Histogram {
    void record(double value);
    double getMean();
    double getP50();
    double getP95();
    double getP99();
}

public interface Timer {
    void record(Duration duration);
    <T> T time(Supplier<T> action);
    void timeVoid(Runnable action);
}

// Exporters
public class PrometheusExporter implements MetricsExporter { ... }
public class InfluxDbExporter implements MetricsExporter { ... }
public class OneTouchMetricsPublisher implements MetricsExporter { ... }
```

---

# 12. Performance Requirements

## 12.1 Latency Targets

| Operation | Target | Maximum |
|-----------|--------|---------|
| PUB/SUB message (same machine) | < 100µs | 1ms |
| PUB/SUB message (LAN) | < 500µs | 5ms |
| PUSH/PULL task dispatch | < 200µs | 2ms |
| REQ/REP round-trip (same machine) | < 500µs | 5ms |
| REQ/REP round-trip (LAN) | < 2ms | 20ms |
| Protobuf serialize (1KB) | < 10µs | 100µs |
| Protobuf deserialize (1KB) | < 10µs | 100µs |
| Motor command response | < 1ms | 10ms |
| Camera frame capture | < 10ms | 50ms |
| IMU reading | < 100µs | 1ms |

## 12.2 Throughput Targets

| Scenario | Target |
|----------|--------|
| Messages/second (small, same machine) | > 1,000,000 |
| Messages/second (small, LAN) | > 500,000 |
| Bandwidth (raw) | > 1 GB/s (limited by NIC) |
| Concurrent virtual threads | > 1,000,000 |
| Active sockets per context | > 10,000 |

## 12.3 Memory Requirements

| Component | Target |
|-----------|--------|
| Context overhead | < 10 MB |
| Per-socket overhead | < 100 KB |
| Per-message overhead | < 1 KB |
| Idempotency guard (10K entries) | < 5 MB |
| Heartbeat monitor (100 nodes) | < 1 MB |

## 12.4 JVM Configuration

```bash
# Recommended JVM flags for production
java \
  --enable-preview \
  -XX:+UseZGC \
  -XX:+ZGenerational \
  -XX:MaxGCPauseMillis=1 \
  -XX:+AlwaysPreTouch \
  -XX:+UseNUMA \
  -Xms1g \
  -Xmx4g \
  -XX:+HeapDumpOnOutOfMemoryError \
  -XX:HeapDumpPath=/var/log/onetouch/heap.hprof \
  -Djava.net.preferIPv4Stack=true \
  -jar onetouch.jar
```

---

# 13. Security Considerations

## 13.1 Transport Security

### 13.1.1 CurveZMQ Encryption

```java
public final class CurveKeyPair {
    public static CurveKeyPair generate();
    public static CurveKeyPair fromSecretKey(byte[] secretKey);
    
    public byte[] getPublicKey();
    public byte[] getSecretKey();
    
    public String getPublicKeyZ85();
    public String getSecretKeyZ85();
}

// Usage
var serverKeys = CurveKeyPair.generate();
var clientKeys = CurveKeyPair.generate();

// Server
ctx.responder()
    .curveServer(serverKeys)
    .bind("tcp://*:5557");

// Client
ctx.requester()
    .curveClient(clientKeys, serverKeys.getPublicKey())
    .connect("tcp://server:5557");
```

### 13.1.2 Authentication

```java
public interface Authenticator {
    boolean authenticate(String identity, byte[] credentials);
}

public final class ZapAuthenticator {
    public ZapAuthenticator domain(String domain);
    public ZapAuthenticator allowAll();
    public ZapAuthenticator denyAll();
    public ZapAuthenticator allowIP(String... addresses);
    public ZapAuthenticator allowCurveKey(byte[] publicKey);
    public ZapAuthenticator custom(Authenticator auth);
    
    public void start();
    public void stop();
}
```

## 13.2 Message Integrity

```java
public interface MessageSigner {
    byte[] sign(byte[] data);
    boolean verify(byte[] data, byte[] signature);
}

// HMAC-based signing
public class HmacSigner implements MessageSigner {
    public HmacSigner(byte[] secretKey);
    public HmacSigner(byte[] secretKey, String algorithm);  // HmacSHA256
}

// Envelope with signature
message SecureEnvelope {
    Envelope envelope = 1;
    bytes signature = 2;
    string algorithm = 3;
}
```

---

# 14. API Reference

## 14.1 Core Package (`com.onetouch.core`)

| Class | Description |
|-------|-------------|
| `OneTouchContext` | Central context manager |
| `Publisher` | PUB socket wrapper |
| `Subscriber` | SUB socket wrapper |
| `Pusher` | PUSH socket wrapper |
| `Puller` | PULL socket wrapper |
| `Requester` | REQ socket with Lazy Pirate |
| `Responder` | REP socket wrapper |
| `Dealer` | DEALER socket wrapper |
| `Router` | ROUTER socket wrapper |
| `Message` | Immutable message container |
| `Task` | Task with priority and deadline |

## 14.2 Reliable Package (`com.onetouch.reliable`)

| Class | Description |
|-------|-------------|
| `Heartbeat` | Heartbeat sender/monitor |
| `IdempotencyGuard` | Duplicate detection |
| `CircuitBreaker` | Fault tolerance |
| `RetryPolicy` | Retry strategies |
| `ReliableWorker` | Production worker |

## 14.3 Serial Package (`com.onetouch.serial`)

| Class | Description |
|-------|-------------|
| `Serializer<T>` | Serialization interface |
| `ProtobufSerializer` | Protobuf implementation |
| `FlatBufferSerializer` | FlatBuffer implementation |
| `JsonSerializer` | JSON implementation |
| `BinaryCodec` | Primitive encoding |

## 14.4 Hardware Package (`com.onetouch.hardware`)

| Class | Description |
|-------|-------------|
| `Device` | Base device interface |
| `DeviceManager` | Device registry |
| `Motor` | Motor interface |
| `MotorController` | Multi-motor controller |
| `Camera` | Camera interface |
| `DepthCamera` | Depth camera interface |
| `IMU` | Inertial measurement unit |
| `Lidar` | LIDAR sensor |
| `GPS` | GPS/GNSS receiver |

## 14.5 Motion Package (`com.onetouch.motion`)

| Class | Description |
|-------|-------------|
| `TrajectoryGenerator` | Motion profile generator |
| `MotionController` | Trajectory execution |
| `DifferentialDrive` | Tank/arcade drive |
| `MecanumDrive` | Holonomic drive |

---

# 15. Glossary

| Term | Definition |
|------|------------|
| **Broker** | Central message router (not used in OneTouch) |
| **Brokerless** | Direct peer-to-peer communication |
| **HWM** | High-Water Mark - buffer limit before dropping/blocking |
| **Idempotent** | Operation safe to repeat without side effects |
| **JIT** | Just-In-Time compilation |
| **Lazy Pirate** | Client-side retry pattern for REQ/REP |
| **Loom** | Project Loom - JVM virtual threads |
| **Paranoid Pirate** | Heartbeat-based worker health monitoring |
| **Protobuf** | Protocol Buffers - binary serialization |
| **PUB/SUB** | Publish-Subscribe pattern |
| **PUSH/PULL** | Pipeline pattern for task distribution |
| **REQ/REP** | Request-Reply pattern |
| **Virtual Thread** | Lightweight user-mode thread |
| **ZGC** | Z Garbage Collector - low-latency GC |
| **ZMQ** | ZeroMQ - messaging library |
| **ZRE** | ZeroMQ Realtime Exchange - discovery protocol |

---

# Document History

| Version | Date | Author | Changes |
|---------|------|--------|---------|
| 1.0 | 2024-12-31 | OneTouch Team | Initial specification |

---

*End of Specification*

