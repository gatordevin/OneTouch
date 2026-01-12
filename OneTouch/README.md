# OneTouch Messaging

**High-Performance Java Messaging with ZeroMQ + Project Loom**

A lightweight, brokerless messaging library for distributed systems, robotics, and microservices. Combines Push-Pull and Pub-Sub patterns for optimal performance and reliability.

## Features

- **Microsecond Latency**: Brokerless ZeroMQ architecture (no broker overhead)
- **Virtual Threads**: Project Loom for millions of concurrent connections
- **Hybrid Patterns**: Pub-Sub for telemetry, Push-Pull for commands
- **Reliability**: Lazy Pirate retry, Paranoid Pirate heartbeating
- **Idempotency**: Built-in duplicate message detection
- **Zero Config**: No broker setup, just connect and go

## Requirements

- Java 21+
- Gradle 8.x

## Quick Start

```bash
# Build the project
./gradlew build

# Run examples
./gradlew run -PmainClass=com.onetouch.examples.PubSubExample
./gradlew run -PmainClass=com.onetouch.examples.PushPullExample
./gradlew run -PmainClass=com.onetouch.examples.HybridSystemExample
```

## Usage

### Basic Pub-Sub (Telemetry)

```java
try (var ctx = OneTouch.context()) {
    // Publisher
    var pub = ctx.publisher("sensors")
        .bind("tcp://*:5555");
    
    // Subscriber (runs in virtual thread)
    ctx.subscriber("sensors")
        .connect("tcp://localhost:5555")
        .onMessage(msg -> {
            System.out.println(msg.payloadAsString());
        });
    
    // Publish
    pub.send("temperature", "23.5");
}
```

### Push-Pull (Task Distribution)

```java
try (var ctx = OneTouch.context()) {
    // Task pusher
    var pusher = ctx.pusher("tasks")
        .bind("tcp://*:5556");
    
    // Workers (auto load-balanced)
    ctx.puller("tasks")
        .connect("tcp://localhost:5556")
        .onStringTask(task -> process(task));
    
    // Send tasks
    pusher.send("process-image:123");
}
```

### Request-Reply (RPC)

```java
try (var ctx = OneTouch.context()) {
    // Server
    ctx.responder()
        .bind("tcp://*:5557")
        .onStringRequest(req -> switch(req) {
            case "status" -> "OK";
            default -> "UNKNOWN";
        });
    
    // Client with retry
    var client = ctx.requester()
        .timeout(2000)
        .retries(3)
        .connect("tcp://localhost:5557");
    
    client.request("status").ifPresent(System.out::println);
}
```

### Heartbeat Monitoring

```java
// Monitor
var monitor = Heartbeat.monitor(ctx)
    .timeout(3000)
    .onNodeDead(id -> handleFailure(id))
    .connect("tcp://localhost:5600")
    .start();

// Node heartbeat
Heartbeat.sender(ctx, "node-1")
    .interval(1000)
    .bind("tcp://*:5600")
    .start();
```

## Architecture

```
┌─────────────────────────────────────────────────────────────┐
│                    OneTouch Architecture                     │
├─────────────────────────────────────────────────────────────┤
│                                                             │
│  ┌─────────────┐         PUB/SUB          ┌─────────────┐  │
│  │   Sensors   │ ───────(lossy)─────────▶ │   Viewers   │  │
│  │  (Publisher)│      High-frequency       │(Subscribers)│  │
│  └─────────────┘                          └─────────────┘  │
│                                                             │
│  ┌─────────────┐        PUSH/PULL         ┌─────────────┐  │
│  │   Control   │ ──────(reliable)───────▶ │   Workers   │  │
│  │   (Pusher)  │      Load-balanced       │  (Pullers)  │  │
│  └─────────────┘                          └─────────────┘  │
│                                                             │
│  ┌─────────────┐        REQ/REP           ┌─────────────┐  │
│  │   Client    │ ◀──────(RPC)──────────▶  │   Server    │  │
│  │ (Requester) │    Lazy Pirate retry     │ (Responder) │  │
│  └─────────────┘                          └─────────────┘  │
│                                                             │
│  ┌─────────────────────────────────────────────────────┐   │
│  │                  Heartbeat Monitor                   │   │
│  │              (Paranoid Pirate Pattern)               │   │
│  └─────────────────────────────────────────────────────┘   │
│                                                             │
└─────────────────────────────────────────────────────────────┘
```

## Patterns

| Pattern | Socket Types | Use Case | Delivery |
|---------|-------------|----------|----------|
| **Pub-Sub** | PUB → SUB | Telemetry, Events | Lossy (latest-is-best) |
| **Push-Pull** | PUSH → PULL | Tasks, Commands | Reliable (queued) |
| **Request-Reply** | REQ ↔ REP | RPC, Config | Synchronous |

## Configuration

### JVM Options (Recommended)

```bash
java -XX:+UseZGC \            # Sub-millisecond GC pauses
     -XX:+ZGenerational \     # Better throughput
     --enable-preview \       # Virtual threads
     -Xms256m -Xmx2g \
     -jar your-app.jar
```

### High Water Marks

```java
// Pub-Sub: Small HWM, drop old data
ctx.publisher("sensors").highWaterMark(10);

// Push-Pull: Larger HWM, queue tasks
ctx.pusher("commands").highWaterMark(1000);
```

## Performance Tips

1. **Use Binary Serialization**: `BinarySerializer` or Protobuf instead of JSON
2. **Virtual Threads**: Every socket can have its own thread (zero cost)
3. **Batching**: Send multiple messages in quick succession
4. **IPC Transport**: Use `ipc://` for same-machine communication
5. **I/O Threads**: `OneTouch.context(4)` for high throughput

## Project Structure

```
src/main/java/com/onetouch/
├── OneTouch.java           # Main entry point & builders
├── core/
│   ├── OneTouchContext.java   # ZMQ context manager
│   ├── Publisher.java         # PUB socket wrapper
│   ├── Subscriber.java        # SUB socket wrapper
│   ├── Pusher.java           # PUSH socket wrapper
│   ├── Puller.java           # PULL socket wrapper
│   ├── Requester.java        # REQ with Lazy Pirate
│   └── Responder.java        # REP server
├── reliable/
│   ├── Heartbeat.java        # Paranoid Pirate heartbeating
│   ├── IdempotencyGuard.java # Duplicate detection
│   └── ReliableWorker.java   # Production-ready worker
├── serial/
│   ├── Serializer.java       # Serialization interface
│   ├── BinarySerializer.java # Fast binary encoding
│   └── JsonSerializer.java   # Lightweight JSON
└── examples/
    ├── PubSubExample.java
    ├── PushPullExample.java
    ├── RequestReplyExample.java
    ├── HeartbeatExample.java
    └── HybridSystemExample.java
```

## License

MIT

