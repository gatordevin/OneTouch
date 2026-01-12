# OneTouch API Quick Start

A simple, type-safe API for building robot systems.

## 30-Second Example

### Robot Side (receives commands, publishes telemetry)

```java
var robot = Robot.create("my-robot")
    .onCommand(Commands.Drive.class, cmd -> {
        motors.set(cmd.left(), cmd.right());
    })
    .onCommand(Commands.Stop.class, cmd -> {
        motors.stop();
    })
    .build();

robot.start();

// In your loop:
robot.publish(new Telemetries.Position(x, y, heading));
```

### Controller Side (sends commands, receives telemetry)

```java
var controller = Controller.create()
    .onTelemetry(Telemetries.Position.class, pos -> {
        System.out.println("Robot at: " + pos.x() + ", " + pos.y());
    })
    .build();

controller.start();

// Send commands - type-safe!
controller.send(Commands.Drive.forward(0.5f));
controller.send(new Commands.Stop());
```

## Key Concepts

### Commands (Controller → Robot)

Built-in commands in `Commands` class:

| Command | Description | Example |
|---------|-------------|---------|
| `Drive` | Set motor power | `new Commands.Drive(0.5f, 0.5f)` |
| `Stop` | Stop all motors | `new Commands.Stop()` |
| `EmergencyStop` | Trigger E-STOP | `new Commands.EmergencyStop("reason")` |
| `Reset` | Reset after E-STOP | `new Commands.Reset()` |
| `Status` | Request status | `new Commands.Status()` |
| `MoveTo` | Move to position | `new Commands.MoveTo(10f, 20f)` |

Convenience methods on `Commands.Drive`:
```java
Commands.Drive.forward(0.5f)     // Both motors forward
Commands.Drive.backward(0.5f)   // Both motors backward  
Commands.Drive.turnLeft(0.3f)   // Turn in place
Commands.Drive.turnRight(0.3f)  // Turn in place
Commands.Drive.arcade(fwd, turn) // Arcade-style control
```

### Telemetry (Robot → Controller)

Built-in telemetry in `Telemetries` class:

| Telemetry | Fields | Usage |
|-----------|--------|-------|
| `Position` | x, y, heading | Basic position |
| `RobotState` | x, y, heading, motors, state, battery | Full robot state |
| `Motors` | leftPower, rightPower, velocities | Motor status |
| `Battery` | voltage, percentage, charging | Battery status |
| `IMU` | roll, pitch, yaw, accel, gyro | Inertial data |

### Results (Type-Safe Error Handling)

Commands return `Result<String>` instead of throwing exceptions:

```java
Result<String> result = controller.send(command);

// Pattern matching (Java 21+)
switch (result) {
    case Result.Success<String> s -> System.out.println("OK: " + s.value());
    case Result.Failure<String> f -> System.out.println("Failed: " + f.message());
}

// Or fluent API
result.onSuccess(msg -> log.info("Sent: {}", msg))
      .onFailure(err -> log.error("Failed: {}", err.message()));

// Or simple checks
if (result.isSuccess()) {
    String response = result.get();
}
```

## Configuration

### Robot Configuration

```java
// Use defaults
var config = RobotConfig.defaults("my-robot");

// Or customize
var config = RobotConfig.builder("my-robot")
    .ports(5580, 5581)          // Command, telemetry ports
    .telemetryRate(20)          // Hz
    .withSafety()               // Enable safety controller
    .withMonitoring()           // Enable health monitoring
    .maxSpeed(0.8f)             // Limit max speed
    .build();
```

### Controller Configuration

```java
// Use defaults (localhost)
var config = ControllerConfig.defaults();

// Or connect to remote robot
var config = ControllerConfig.builder()
    .host("192.168.1.100")
    .ports(5580, 5581)
    .sendTimeout(Duration.ofSeconds(1))
    .maxRetries(3)
    .build();
```

## Unit Testing

Use test doubles - no network required!

```java
// Test robot logic
var robot = TestRobot.create("test");
robot.onCommand(Commands.Drive.class, cmd -> {
    // Your logic
});
robot.start();

// Simulate commands
robot.simulateCommand(Commands.Drive.forward(0.5f));

// Verify
assertTrue(robot.receivedCommand(Commands.Drive.class));

// Test controller logic
var controller = TestController.create();
controller.whenCommandSucceeds(Commands.Drive.class);
controller.start();

var result = controller.send(new Commands.Drive(0.5f, 0.5f));
assertTrue(result.isSuccess());
```

## Safety Features

When safety is enabled (`withSafety()`):

- **Speed Limiting**: Automatically limits motor power
- **Command Watchdog**: Stops if no commands received
- **Emergency Stop**: Blocks all drive commands until reset
- **Health Monitoring**: Tracks communication health

```java
// Check safety state
if (robot.isSafe()) {
    // Full operation
} else {
    // Safety triggered
}

// Manual E-STOP
robot.emergencyStop("reason");

// Check allowed speed
float limitedSpeed = robot.limitSpeed(requestedSpeed);
```

## Running Examples

```bash
# Terminal 1: Start robot
run-api-example.bat basic-robot

# Terminal 2: Start controller
run-api-example.bat basic-controller

# Run unit tests
run-api-example.bat test
```

## Custom Commands & Telemetry

Define your own:

```java
// Custom command
public record ArmCommand(float shoulder, float elbow, float gripper) 
    implements Command {
    @Override public String type() { return "ARM"; }
}

// Custom telemetry
public record ArmTelemetry(float[] jointAngles, boolean gripping) 
    implements Telemetry {}

// Use them
robot.onCommand(ArmCommand.class, cmd -> {
    arm.move(cmd.shoulder(), cmd.elbow(), cmd.gripper());
});

robot.publish(new ArmTelemetry(angles, isGripping));
```

## Package Structure

```
com.onetouch.api
├── Robot              - Robot-side main class
├── Controller         - Controller-side main class
├── Commands           - Built-in command types
├── Telemetries        - Built-in telemetry types
├── Result             - Type-safe result type
├── RobotConfig        - Robot configuration
├── ControllerConfig   - Controller configuration
└── testing
    ├── TestRobot      - Robot test double
    └── TestController - Controller test double
```

