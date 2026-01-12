/**
 * OneTouch High-Level Robot API
 * 
 * <p>This package provides a simple, type-safe API for building robot systems.
 * It's designed to be easy to use and hard to mess up.
 * 
 * <h2>Quick Start - Robot Side</h2>
 * <pre>{@code
 * var robot = Robot.create("my-robot")
 *     .onCommand(Commands.Drive.class, cmd -> {
 *         motors.set(cmd.left(), cmd.right());
 *     })
 *     .onCommand(Commands.Stop.class, cmd -> {
 *         motors.stop();
 *     })
 *     .build();
 * 
 * robot.start();
 * 
 * // In your main loop:
 * robot.publish(Telemetries.RobotState.of(x, y, heading));
 * }</pre>
 * 
 * <h2>Quick Start - Controller Side</h2>
 * <pre>{@code
 * var controller = Controller.create()
 *     .onTelemetry(Telemetries.RobotState.class, state -> {
 *         System.out.println("Robot at: " + state.x() + ", " + state.y());
 *     })
 *     .build();
 * 
 * controller.start();
 * 
 * // Send commands (type-safe!)
 * controller.send(Commands.Drive.forward(0.5f));
 * controller.send(new Commands.Stop());
 * }</pre>
 * 
 * <h2>Key Classes</h2>
 * <ul>
 *   <li>{@link Robot} - Robot-side API for receiving commands and publishing telemetry</li>
 *   <li>{@link Controller} - Controller-side API for sending commands and receiving telemetry</li>
 *   <li>{@link Commands} - Built-in command types (Drive, Stop, EmergencyStop, etc.)</li>
 *   <li>{@link Telemetries} - Built-in telemetry types (Position, RobotState, etc.)</li>
 *   <li>{@link Result} - Type-safe result type for operations that can fail</li>
 *   <li>{@link RobotConfig} - Configuration for Robot instances</li>
 *   <li>{@link ControllerConfig} - Configuration for Controller instances</li>
 * </ul>
 * 
 * <h2>Testing</h2>
 * <p>Use the test doubles in {@link com.onetouch.api.testing} for unit testing:
 * <pre>{@code
 * var robot = TestRobot.create("test");
 * robot.onCommand(Commands.Drive.class, cmd -> { ... });
 * robot.simulateCommand(Commands.Drive.forward(0.5f));
 * assertTrue(robot.receivedCommand(Commands.Drive.class));
 * }</pre>
 * 
 * <h2>Design Principles</h2>
 * <ul>
 *   <li><b>Type Safety</b> - Commands and telemetry are strongly typed</li>
 *   <li><b>Pit of Success</b> - Hard to use incorrectly</li>
 *   <li><b>Sensible Defaults</b> - Works out of the box</li>
 *   <li><b>Safety First</b> - Integrated safety features</li>
 *   <li><b>Testable</b> - Test doubles included</li>
 * </ul>
 */
package com.onetouch.api;

