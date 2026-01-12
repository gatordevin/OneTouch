/**
 * OneTouch Robot API - Two-wheel differential drive with ODrive.
 * 
 * <h2>Quick Start (3 lines!)</h2>
 * <pre>{@code
 * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102").go();
 * robot.drive(0.5f, 0);   // Forward 0.5 m/s
 * robot.close();
 * }</pre>
 * 
 * <h2>With Configuration</h2>
 * <pre>{@code
 * var robot = DriveRobot.connect("192.168.1.101", "192.168.1.102")
 *     .wheels(0.4f, 0.08f)                    // trackWidth, wheelRadius
 *     .maxSpeed(2.0f, 3.0f)                   // linear, angular
 *     .preset(DriveRobot.WheelPreset.LARGE)   // Or use a preset
 *     .go();
 * 
 * robot.forward(0.5f);    // Forward 0.5 m/s
 * robot.turnLeft(1.0f);   // Turn left 1 rad/s
 * robot.arc(0.3f, 0.5f);  // Arc: forward + turn
 * robot.stop();
 * }</pre>
 * 
 * <h2>For Testing (localhost)</h2>
 * <pre>{@code
 * var robot = DriveRobot.localhost().go();
 * robot.drive(0.5f, 0);
 * }</pre>
 * 
 * <h2>Hardware Architecture</h2>
 * <pre>
 *           LAPTOP (optional)
 *               │
 *               │ WiFi (Protobuf)
 *               ▼
 *          JETSON NANO
 *          DriveRobot
 *               │
 *      ┌────────┴────────┐
 *      │ Ethernet        │ Ethernet
 *      │ (Protobuf)      │ (Protobuf)
 *      ▼                 ▼
 *   Arduino 1         Arduino 2
 *   (Nanopb)          (Nanopb)
 *      │                 │
 *      ▼                 ▼
 *   ODrive            ODrive
 *   (PID)             (PID)
 *      │                 │
 *      ▼                 ▼
 *   LEFT WHEEL       RIGHT WHEEL
 * </pre>
 * 
 * <h2>Key Insight: ODrive Has Built-in PID</h2>
 * 
 * The ODrive handles motor-level velocity control internally.
 * We just send a velocity setpoint (RPS) and it makes the motor match.
 * 
 * <ul>
 *   <li><b>Open-loop</b> (joystick): Works without any feedback sensors!</li>
 *   <li><b>Closed-loop</b> (autonomous): Requires SLAM or IMU for pose feedback</li>
 * </ul>
 * 
 * <h2>Drive Methods</h2>
 * <table border="1">
 *   <tr><th>Method</th><th>Description</th></tr>
 *   <tr><td>{@code drive(forward, turn)}</td><td>Set velocity (m/s, rad/s)</td></tr>
 *   <tr><td>{@code forward(speed)}</td><td>Drive forward</td></tr>
 *   <tr><td>{@code backward(speed)}</td><td>Drive backward</td></tr>
 *   <tr><td>{@code turnLeft(rate)}</td><td>Turn counterclockwise</td></tr>
 *   <tr><td>{@code turnRight(rate)}</td><td>Turn clockwise</td></tr>
 *   <tr><td>{@code arc(forward, turn)}</td><td>Arc turn</td></tr>
 *   <tr><td>{@code stop()}</td><td>Stop motors</td></tr>
 * </table>
 * 
 * <h2>Wire Protocol (Protocol Buffers)</h2>
 * 
 * Per SPECIFICATION.md Section 4.2. Arduino uses Nanopb.
 * 
 * <h3>Robot → Arduino (WheelCommand)</h3>
 * <pre>
 * message WheelCommand {
 *   string command_id = 1;    // UUID for idempotency
 *   string wheel_id = 2;      // "left" or "right"
 *   float target_rps = 3;     // Rotations per second
 *   int64 timestamp = 4;
 * }
 * </pre>
 * 
 * <h3>Arduino → Robot (WheelFeedback)</h3>
 * <pre>
 * message WheelFeedback {
 *   string wheel_id = 1;
 *   float actual_rps = 3;
 *   float current = 4;
 *   uint32 error_code = 7;
 * }
 * </pre>
 * 
 * <h2>Wheel Presets</h2>
 * <pre>{@code
 * .preset(WheelPreset.SMALL)     // 4" wheels, 30cm track
 * .preset(WheelPreset.STANDARD)  // 6" wheels, 40cm track
 * .preset(WheelPreset.LARGE)     // 8" wheels, 50cm track
 * .preset(WheelPreset.XLARGE)    // 10" wheels, 60cm track
 * }</pre>
 * 
 * <h2>With SLAM (for autonomous navigation)</h2>
 * <pre>{@code
 * var robot = DriveRobot.connect(...).go();
 * 
 * // Feed SLAM poses
 * slamSystem.onPose(pose -> robot.updateSlam(pose));
 * 
 * // Now autonomous works!
 * robot.goTo(5, 3);
 * while (!robot.isAtTarget()) Thread.sleep(100);
 * }</pre>
 * 
 * @see DriveRobot
 * @see DriveRobot.Builder
 * @see DriveRobot.WheelPreset
 */
package com.onetouch.robot;
