/**
 * Reusable robotics control utilities.
 * 
 * <h2>Controllers</h2>
 * <ul>
 *   <li>{@link com.onetouch.control.PIDController} - PID controller with anti-windup</li>
 *   <li>{@link com.onetouch.control.PurePursuit} - Path following controller</li>
 * </ul>
 * 
 * <h2>Filters</h2>
 * <ul>
 *   <li>{@link com.onetouch.control.KalmanFilter} - 1D/2D Kalman filter</li>
 *   <li>{@link com.onetouch.control.Filters} - Low-pass, high-pass, median, etc.</li>
 * </ul>
 * 
 * <h2>Motion</h2>
 * <ul>
 *   <li>{@link com.onetouch.control.MotionProfile} - Trapezoidal, S-curve profiles</li>
 *   <li>{@link com.onetouch.control.DifferentialDrive} - Kinematics and odometry</li>
 * </ul>
 * 
 * <h2>Geometry</h2>
 * <ul>
 *   <li>{@link com.onetouch.control.Pose2D} - 2D pose and transformations</li>
 * </ul>
 * 
 * <h2>Quick Examples</h2>
 * <pre>{@code
 * // PID control
 * var pid = new PIDController(1.0, 0.1, 0.05)
 *     .setOutputLimits(-1, 1);
 * double output = pid.calculate(setpoint, measurement, dt);
 * 
 * // Kalman filter
 * var kalman = new KalmanFilter(0.01, 0.1);
 * double filtered = kalman.update(noisySensor);
 * 
 * // Motion profile
 * var profile = MotionProfile.trapezoidal(2.0, 1.0);
 * profile.setTarget(5.0);
 * var state = profile.calculate(time);
 * 
 * // Differential drive
 * var drive = new DifferentialDrive(0.4, 0.08);
 * var wheels = drive.robotToWheel(linear, angular);
 * var pose = drive.updateOdometry(leftDelta, rightDelta);
 * 
 * // Path following
 * var pursuit = new PurePursuit(waypoints)
 *     .setLookahead(0.5);
 * var cmd = pursuit.calculate(robotPose);
 * }</pre>
 * 
 * @see com.onetouch.robot.DriveRobot
 */
package com.onetouch.control;



