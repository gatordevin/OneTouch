/**
 * Trajectory generation and path planning utilities.
 * 
 * <h2>Coverage Patterns</h2>
 * <pre>{@code
 * // Lawn mowing zig-zag
 * var bounds = new CoveragePatterns.Rectangle(0, 0, 10, 8);
 * List<Pose2D> path = CoveragePatterns.zigzag(bounds, 0.5);
 * 
 * // Robot vacuum spiral
 * List<Pose2D> spiral = CoveragePatterns.spiral(center, 5.0, 0.3, true);
 * 
 * // Grid pattern (two passes)
 * List<Pose2D> grid = CoveragePatterns.grid(bounds, 0.4);
 * }</pre>
 * 
 * <h2>Curve Generation</h2>
 * <pre>{@code
 * // Bezier curve
 * List<Pose2D> bezier = Curves.bezierCubic(start, cp1, cp2, end, 50);
 * 
 * // Circular arc
 * List<Pose2D> arc = Curves.arc(center, radius, 0, Math.PI, 30);
 * 
 * // Smooth spline through waypoints
 * List<Pose2D> spline = Curves.catmullRom(waypoints, 20);
 * 
 * // Dubins path (car-like robot)
 * List<Pose2D> dubins = Curves.dubins(start, end, minRadius, 50);
 * }</pre>
 * 
 * <h2>Path Smoothing</h2>
 * <pre>{@code
 * // Round sharp corners
 * List<Pose2D> smooth = PathSmoothing.roundCorners(path, 0.3);
 * 
 * // Iterative smoothing
 * List<Pose2D> smooth = PathSmoothing.smoothPath(path, 0.5, 0.001);
 * 
 * // Chaikin subdivision
 * List<Pose2D> smooth = PathSmoothing.chaikinSmooth(path, 3);
 * }</pre>
 * 
 * <h2>Trajectory Planning</h2>
 * <pre>{@code
 * // Plan time-optimal trajectory
 * var planner = new WaypointPlanner()
 *     .setMaxVelocity(2.0)
 *     .setMaxAcceleration(1.0);
 * 
 * var trajectory = planner.plan(waypoints);
 * 
 * // Sample at time
 * var point = trajectory.sample(1.5);
 * Pose2D pose = point.pose();
 * double velocity = point.velocity();
 * }</pre>
 * 
 * @see com.onetouch.control.trajectory.CoveragePatterns
 * @see com.onetouch.control.trajectory.Curves
 * @see com.onetouch.control.trajectory.PathSmoothing
 * @see com.onetouch.control.trajectory.WaypointPlanner
 */
package com.onetouch.control.trajectory;



