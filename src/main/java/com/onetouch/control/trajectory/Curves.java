package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Parametric curve generation for smooth trajectories.
 * 
 * <h2>Available Curves</h2>
 * <ul>
 *   <li>{@link #line} - Straight line with interpolated points</li>
 *   <li>{@link #arc} - Circular arc</li>
 *   <li>{@link #bezierQuadratic} - Quadratic Bezier (1 control point)</li>
 *   <li>{@link #bezierCubic} - Cubic Bezier (2 control points)</li>
 *   <li>{@link #catmullRom} - Catmull-Rom spline through points</li>
 *   <li>{@link #clothoid} - Euler spiral (constant curvature rate)</li>
 *   <li>{@link #dubins} - Shortest path with curvature constraint</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Bezier curve
 * var curve = Curves.bezierCubic(start, cp1, cp2, end, 50);
 * 
 * // Arc turn
 * var arc = Curves.arc(center, radius, startAngle, endAngle, 20);
 * 
 * // Smooth spline through waypoints
 * var spline = Curves.catmullRom(waypoints, 10);
 * }</pre>
 */
public final class Curves {
    
    private Curves() {}
    
    // ==================== LINE ====================
    
    /**
     * Generate points along a straight line.
     */
    public static List<Pose2D> line(Pose2D start, Pose2D end, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        double heading = Math.atan2(end.y() - start.y(), end.x() - start.x());
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double x = start.x() + t * (end.x() - start.x());
            double y = start.y() + t * (end.y() - start.y());
            points.add(Pose2D.of(x, y, heading));
        }
        
        return points;
    }
    
    /**
     * Generate line with specified spacing.
     */
    public static List<Pose2D> lineSpaced(Pose2D start, Pose2D end, double spacing) {
        double dist = start.distanceTo(end);
        int numPoints = Math.max(2, (int) Math.ceil(dist / spacing));
        return line(start, end, numPoints);
    }
    
    // ==================== ARC ====================
    
    /**
     * Generate circular arc.
     * 
     * @param center    Center of circle
     * @param radius    Arc radius
     * @param startAngle Start angle (radians)
     * @param endAngle   End angle (radians)
     * @param numPoints Number of points
     */
    public static List<Pose2D> arc(Pose2D center, double radius, 
            double startAngle, double endAngle, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        
        double direction = endAngle > startAngle ? 1 : -1;
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double angle = startAngle + t * (endAngle - startAngle);
            
            double x = center.x() + radius * Math.cos(angle);
            double y = center.y() + radius * Math.sin(angle);
            double heading = angle + direction * Math.PI / 2;  // Tangent
            
            points.add(Pose2D.of(x, y, Pose2D.normalizeAngle(heading)));
        }
        
        return points;
    }
    
    /**
     * Generate arc from current pose with given radius and sweep angle.
     */
    public static List<Pose2D> arcFromPose(Pose2D start, double radius, 
            double sweepAngle, int numPoints) {
        // Find center perpendicular to heading
        double perpAngle = start.theta() + (sweepAngle > 0 ? Math.PI/2 : -Math.PI/2);
        double cx = start.x() + radius * Math.cos(perpAngle);
        double cy = start.y() + radius * Math.sin(perpAngle);
        
        double startAngle = Math.atan2(start.y() - cy, start.x() - cx);
        double endAngle = startAngle + sweepAngle;
        
        return arc(Pose2D.of(cx, cy), radius, startAngle, endAngle, numPoints);
    }
    
    // ==================== BEZIER CURVES ====================
    
    /**
     * Quadratic Bezier curve (one control point).
     */
    public static List<Pose2D> bezierQuadratic(Pose2D p0, Pose2D p1, Pose2D p2, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double mt = 1 - t;
            
            // B(t) = (1-t)²P0 + 2(1-t)tP1 + t²P2
            double x = mt*mt*p0.x() + 2*mt*t*p1.x() + t*t*p2.x();
            double y = mt*mt*p0.y() + 2*mt*t*p1.y() + t*t*p2.y();
            
            // Derivative for heading: B'(t) = 2(1-t)(P1-P0) + 2t(P2-P1)
            double dx = 2*mt*(p1.x()-p0.x()) + 2*t*(p2.x()-p1.x());
            double dy = 2*mt*(p1.y()-p0.y()) + 2*t*(p2.y()-p1.y());
            double heading = Math.atan2(dy, dx);
            
            points.add(Pose2D.of(x, y, heading));
        }
        
        return points;
    }
    
    /**
     * Cubic Bezier curve (two control points).
     */
    public static List<Pose2D> bezierCubic(Pose2D p0, Pose2D p1, Pose2D p2, Pose2D p3, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double mt = 1 - t;
            
            // B(t) = (1-t)³P0 + 3(1-t)²tP1 + 3(1-t)t²P2 + t³P3
            double x = mt*mt*mt*p0.x() + 3*mt*mt*t*p1.x() + 3*mt*t*t*p2.x() + t*t*t*p3.x();
            double y = mt*mt*mt*p0.y() + 3*mt*mt*t*p1.y() + 3*mt*t*t*p2.y() + t*t*t*p3.y();
            
            // Derivative: B'(t) = 3(1-t)²(P1-P0) + 6(1-t)t(P2-P1) + 3t²(P3-P2)
            double dx = 3*mt*mt*(p1.x()-p0.x()) + 6*mt*t*(p2.x()-p1.x()) + 3*t*t*(p3.x()-p2.x());
            double dy = 3*mt*mt*(p1.y()-p0.y()) + 6*mt*t*(p2.y()-p1.y()) + 3*t*t*(p3.y()-p2.y());
            double heading = Math.atan2(dy, dx);
            
            points.add(Pose2D.of(x, y, heading));
        }
        
        return points;
    }
    
    // ==================== CATMULL-ROM SPLINE ====================
    
    /**
     * Catmull-Rom spline through waypoints.
     * 
     * Smooth curve that passes through all control points.
     * 
     * @param waypoints Control points (minimum 4)
     * @param pointsPerSegment Points between each pair of waypoints
     */
    public static List<Pose2D> catmullRom(List<Pose2D> waypoints, int pointsPerSegment) {
        if (waypoints.size() < 2) return new ArrayList<>(waypoints);
        if (waypoints.size() < 4) {
            // Pad with duplicates for short paths
            List<Pose2D> padded = new ArrayList<>();
            padded.add(waypoints.get(0));
            padded.addAll(waypoints);
            padded.add(waypoints.get(waypoints.size() - 1));
            return catmullRomInternal(padded, pointsPerSegment);
        }
        return catmullRomInternal(waypoints, pointsPerSegment);
    }
    
    private static List<Pose2D> catmullRomInternal(List<Pose2D> waypoints, int pointsPerSegment) {
        List<Pose2D> result = new ArrayList<>();
        
        for (int i = 0; i < waypoints.size() - 3; i++) {
            Pose2D p0 = waypoints.get(i);
            Pose2D p1 = waypoints.get(i + 1);
            Pose2D p2 = waypoints.get(i + 2);
            Pose2D p3 = waypoints.get(i + 3);
            
            for (int j = 0; j < pointsPerSegment; j++) {
                double t = (double) j / pointsPerSegment;
                
                // Catmull-Rom basis functions
                double t2 = t * t;
                double t3 = t2 * t;
                
                double b0 = -0.5*t3 + t2 - 0.5*t;
                double b1 = 1.5*t3 - 2.5*t2 + 1;
                double b2 = -1.5*t3 + 2*t2 + 0.5*t;
                double b3 = 0.5*t3 - 0.5*t2;
                
                double x = b0*p0.x() + b1*p1.x() + b2*p2.x() + b3*p3.x();
                double y = b0*p0.y() + b1*p1.y() + b2*p2.y() + b3*p3.y();
                
                // Derivative for heading
                double db0 = -1.5*t2 + 2*t - 0.5;
                double db1 = 4.5*t2 - 5*t;
                double db2 = -4.5*t2 + 4*t + 0.5;
                double db3 = 1.5*t2 - t;
                
                double dx = db0*p0.x() + db1*p1.x() + db2*p2.x() + db3*p3.x();
                double dy = db0*p0.y() + db1*p1.y() + db2*p2.y() + db3*p3.y();
                double heading = Math.atan2(dy, dx);
                
                result.add(Pose2D.of(x, y, heading));
            }
        }
        
        // Add last point
        result.add(waypoints.get(waypoints.size() - 2));
        
        return result;
    }
    
    // ==================== CLOTHOID (EULER SPIRAL) ====================
    
    /**
     * Clothoid/Euler spiral - constant rate of curvature change.
     * 
     * Used for smooth transitions between straight lines and curves.
     * 
     * @param start         Starting pose
     * @param length        Arc length
     * @param startCurvature Initial curvature (1/radius, 0 for straight)
     * @param endCurvature   Final curvature
     * @param numPoints      Number of points
     */
    public static List<Pose2D> clothoid(Pose2D start, double length, 
            double startCurvature, double endCurvature, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        
        double x = start.x();
        double y = start.y();
        double theta = start.theta();
        double ds = length / numPoints;
        
        for (int i = 0; i <= numPoints; i++) {
            double s = (double) i / numPoints;
            double curvature = startCurvature + s * (endCurvature - startCurvature);
            
            points.add(Pose2D.of(x, y, theta));
            
            // Integrate position
            x += ds * Math.cos(theta);
            y += ds * Math.sin(theta);
            theta += curvature * ds;
        }
        
        return points;
    }
    
    // ==================== DUBINS PATH ====================
    
    /**
     * Dubins path - shortest path with minimum turning radius constraint.
     * 
     * Consists of at most 3 segments: arc, straight, arc (or arc, arc, arc).
     * Used for car-like robots that can't turn in place.
     * 
     * @param start       Starting pose
     * @param end         Goal pose
     * @param minRadius   Minimum turning radius
     * @param numPoints   Points per segment
     */
    public static List<Pose2D> dubins(Pose2D start, Pose2D end, double minRadius, int numPoints) {
        // Simplified RSR (right-straight-right) implementation
        // Full Dubins would compute all 6 path types and choose shortest
        
        List<Pose2D> path = new ArrayList<>();
        
        // Find centers of turning circles
        double r = minRadius;
        
        // Right turn circle at start
        double cr1x = start.x() + r * Math.cos(start.theta() - Math.PI/2);
        double cr1y = start.y() + r * Math.sin(start.theta() - Math.PI/2);
        
        // Right turn circle at end  
        double cr2x = end.x() + r * Math.cos(end.theta() - Math.PI/2);
        double cr2y = end.y() + r * Math.sin(end.theta() - Math.PI/2);
        
        // Distance between centers
        double dx = cr2x - cr1x;
        double dy = cr2y - cr1y;
        double d = Math.sqrt(dx*dx + dy*dy);
        
        if (d < 2 * r) {
            // Centers too close - fall back to straight line
            return line(start, end, numPoints);
        }
        
        // Angle of tangent line
        double phi = Math.atan2(dy, dx);
        
        // Exit angle from first circle
        double exit1 = phi;
        // Entry angle to second circle
        double entry2 = phi;
        
        // First arc (from start to tangent point)
        double startAngle1 = start.theta() - Math.PI/2;
        double endAngle1 = exit1 - Math.PI/2;
        path.addAll(arc(Pose2D.of(cr1x, cr1y), r, startAngle1, endAngle1, numPoints/3));
        
        // Straight segment
        Pose2D tangent1 = Pose2D.of(
            cr1x + r * Math.cos(exit1 - Math.PI/2),
            cr1y + r * Math.sin(exit1 - Math.PI/2),
            phi
        );
        Pose2D tangent2 = Pose2D.of(
            cr2x + r * Math.cos(entry2 - Math.PI/2),
            cr2y + r * Math.sin(entry2 - Math.PI/2),
            phi
        );
        path.addAll(line(tangent1, tangent2, numPoints/3));
        
        // Second arc (from tangent to end)
        double startAngle2 = entry2 - Math.PI/2;
        double endAngle2 = end.theta() - Math.PI/2;
        path.addAll(arc(Pose2D.of(cr2x, cr2y), r, startAngle2, endAngle2, numPoints/3));
        
        return path;
    }
    
    // ==================== S-CURVE ====================
    
    /**
     * S-curve path between two points (sigmoid shape).
     */
    public static List<Pose2D> sCurve(Pose2D start, Pose2D end, int numPoints) {
        List<Pose2D> points = new ArrayList<>();
        
        double dx = end.x() - start.x();
        double dy = end.y() - start.y();
        double angle = Math.atan2(dy, dx);
        double dist = Math.sqrt(dx*dx + dy*dy);
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            
            // Sigmoid function: smooth S-curve
            double s = t * t * (3 - 2 * t);  // Smoothstep
            
            double x = start.x() + s * dx;
            double y = start.y() + s * dy;
            
            // Derivative of smoothstep for heading
            double ds = 6 * t * (1 - t);
            double heading = angle;  // Simplified - tangent to S-curve
            
            points.add(Pose2D.of(x, y, heading));
        }
        
        return points;
    }
    
    // ==================== UTILITY ====================
    
    /**
     * Sample a continuous path at regular distance intervals.
     */
    public static List<Pose2D> resample(List<Pose2D> path, double spacing) {
        if (path.size() < 2) return new ArrayList<>(path);
        
        List<Pose2D> result = new ArrayList<>();
        result.add(path.get(0));
        
        double accumulated = 0;
        int pathIdx = 0;
        
        while (pathIdx < path.size() - 1) {
            Pose2D curr = path.get(pathIdx);
            Pose2D next = path.get(pathIdx + 1);
            double segmentDist = curr.distanceTo(next);
            
            while (accumulated + segmentDist >= spacing) {
                double t = (spacing - accumulated) / segmentDist;
                result.add(curr.interpolate(next, t));
                accumulated = 0;
                curr = result.get(result.size() - 1);
                segmentDist = curr.distanceTo(next);
            }
            
            accumulated += segmentDist;
            pathIdx++;
        }
        
        // Ensure we include the final point
        if (result.get(result.size() - 1).distanceTo(path.get(path.size() - 1)) > 0.001) {
            result.add(path.get(path.size() - 1));
        }
        
        return result;
    }
}



