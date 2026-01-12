# Real Robot Quick Start

Two-wheel differential drive robot with ODrive motor controllers.

## Hardware Setup

```
                    LAPTOP (optional remote control)
                           │
                           │ WiFi
                           ▼
                      JETSON NANO
                           │
            ┌──────────────┴──────────────┐
            │ Ethernet                    │ Ethernet
            ▼                             ▼
      Arduino 1                     Arduino 2
   192.168.1.101                 192.168.1.102
         │                             │
         ▼                             ▼
      ODrive                        ODrive
    (built-in PID)               (built-in PID)
         │                             │
         ▼                             ▼
    LEFT WHEEL                   RIGHT WHEEL
```

## Key Insight: ODrive Handles Motor PID

**The ODrive has built-in velocity control.** You send it an RPS (rotations per second) setpoint, and it makes the motor match that speed.

This means:
- **Open-loop** (joystick driving) works with **no sensors** - just send velocity commands
- **Closed-loop** (autonomous) needs **SLAM or IMU** for position feedback

## Configuration

```java
var config = DriveConfig.create("my-robot")
    
    // Physical dimensions
    .trackWidth(0.4f)         // Distance between wheels (meters)
    .wheelRadius(0.08f)       // Wheel radius (meters)
    // or: .wheelDiameter(0.16f)
    
    // Speed limits
    .maxWheelRps(10f)         // Max wheel rotations per second
    .maxLinearSpeed(1.5f)     // Max robot forward speed (m/s)
    .maxAngularSpeed(2.0f)    // Max robot turn speed (rad/s)
    
    // Arduino addresses (one per wheel)
    .leftArduino("192.168.1.101", 5000)
    .rightArduino("192.168.1.102", 5000)
    
    // Remote control ports
    .remotePorts(5580, 5581)
    
    .build();
```

## On the Jetson (Robot)

```java
var robot = DriveRobot.create(config);
robot.start();
robot.setEnabled(true);  // Enable motors

// Drive! (open-loop - no sensors needed)
robot.setVelocity(0.5f, 0);      // Forward 0.5 m/s
robot.setVelocity(0, 1.0f);      // Turn left 1 rad/s  
robot.setVelocity(0.3f, -0.5f);  // Arc right
robot.stop();                     // Stop
```

## On Your Laptop (Remote Control)

```java
var remote = RemoteController.create("192.168.1.50")  // Jetson IP
    .onTelemetry(t -> {
        System.out.printf("Robot: (%.1f, %.1f) heading %.0f°%n",
            t.x(), t.y(), Math.toDegrees(t.theta()));
    })
    .build();

remote.start();

// Send velocity commands
remote.setVelocity(0.5f, 0);   // Forward
remote.setVelocity(0, 0.5f);   // Turn left
remote.stop();
```

## Joystick Control

```java
// The robot handles joystick input automatically
// Just send raw joystick data:

var input = new Joystick.Input(
    leftStickX, leftStickY,
    rightStickX, rightStickY,
    leftTrigger, rightTrigger,
    buttonBitmask,
    System.currentTimeMillis()
);

remote.sendJoystick(input);

// Arcade mode (default):
//   Left stick Y  = forward/back
//   Right stick X = turn
```

## Adding SLAM (Optional)

When you have a SLAM system (ORB-SLAM3, RTAB-Map, etc.):

```java
// Bridge SLAM poses to robot
var slamBridge = new SlamBridge()
    .configure("localhost", 5700, 5701)
    .subscribeToPoses(pose -> robot.updateSlam(pose));

// Now autonomous navigation works!
robot.goTo(5.0f, 3.0f);  // Go to (5, 3) meters

while (!robot.isAtTarget()) {
    Thread.sleep(100);
}
System.out.println("Arrived!");
```

## Adding IMU (Optional)

```java
// Feed IMU data to improve pose estimation
var imu = new SensorData.IMU(
    roll, pitch, yaw,       // Orientation (radians)
    gyroX, gyroY, gyroZ,    // Angular velocity (rad/s)
    accelX, accelY, accelZ, // Acceleration (m/s²)
    confidence,             // 0-1
    timestamp
);

robot.updateIMU(imu);
```

## Control Modes

| Mode | What It Does | Requires |
|------|--------------|----------|
| `OPEN_LOOP` | Direct velocity → wheel RPS | Nothing (default) |
| `CLOSED_LOOP` | Position control with feedback | SLAM or IMU |

```java
// Open-loop (default) - just send velocities
robot.setVelocity(0.5f, 0.2f);

// Closed-loop - requires pose feedback
if (robot.hasReliablePose()) {
    robot.goTo(5, 3);  // Navigate to position
}
```

## Arduino Code

Each Arduino receives JSON commands over TCP:

```json
{"rps": 3.5, "timestamp": 1704067200000}
```

Arduino should:
1. Parse the `rps` value
2. Send to ODrive: `odrive.SetVelocity(rps)`
3. Reply with `"OK"` or status JSON

Example Arduino sketch:

```cpp
#include <Ethernet.h>
#include <ArduinoJson.h>
#include <ODriveArduino.h>

ODriveArduino odrive(Serial1);
EthernetServer server(5000);

void loop() {
    EthernetClient client = server.available();
    if (client) {
        String json = client.readStringUntil('\n');
        
        StaticJsonDocument<64> doc;
        deserializeJson(doc, json);
        
        float rps = doc["rps"];
        odrive.SetVelocity(0, rps);  // Axis 0
        
        client.println("OK");
    }
}
```

## Safety

```java
// Emergency stop
robot.emergencyStop("Obstacle detected");

// Check status
if (robot.isEstopped()) {
    robot.reset();  // Reset before driving again
}

// Motors must be enabled
robot.setEnabled(true);
```

## Example Commands

```bash
# Start robot on Jetson
./gradlew run -PmainClass=com.onetouch.robot.examples.JetsonRobot

# Run demo sequence
./gradlew run -PmainClass=com.onetouch.robot.examples.JetsonRobot -Pargs="--demo"

# Enable SLAM integration
./gradlew run -PmainClass=com.onetouch.robot.examples.JetsonRobot -Pargs="--slam"

# Start laptop controller
./gradlew run -PmainClass=com.onetouch.robot.examples.LaptopController -Pargs="192.168.1.50"

# Mock SLAM (for testing)
./gradlew run -PmainClass=com.onetouch.robot.examples.SlamNode
```
