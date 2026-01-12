/**
 * Test utilities for OneTouch API.
 * 
 * This package provides test doubles (mocks/fakes) for unit testing
 * robot code without real network connections.
 * 
 * <h2>Usage</h2>
 * 
 * <pre>{@code
 * // Test robot logic
 * var robot = TestRobot.create("test-bot");
 * robot.onCommand(Commands.Drive.class, cmd -> {
 *     // Your drive logic
 * });
 * robot.start();
 * 
 * // Simulate commands
 * robot.simulateCommand(Commands.Drive.forward(0.5f));
 * 
 * // Verify behavior
 * assertTrue(robot.receivedCommand(Commands.Drive.class));
 * 
 * // Test controller logic
 * var controller = TestController.create();
 * controller.whenCommandSucceeds(Commands.Drive.class);
 * controller.start();
 * 
 * var result = controller.send(new Commands.Drive(0.5f, 0.5f));
 * assertTrue(result.isSuccess());
 * }</pre>
 */
package com.onetouch.api.testing;

