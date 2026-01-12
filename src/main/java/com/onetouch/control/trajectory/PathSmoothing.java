package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Path smoothing and corner rounding utilities.
 * 
 * <h2>Available Methods</h2>
 * <ul>
 *   <li>{@link #roundCorners} - Replace sharp corners with arcs</li>
 *   <li>{@link #smoothPath} - Iterative smoothing algorithm</li>
 *   <li>{@link #bezierSmooth} - Bezier curve through waypoints</li>
 *   <li>{@link #chaikinSmooth} - Corner cutting subdivision</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Round sharp corners
 * List<Pose2D> smoothed = PathSmoothing.roundCorners(path, 0.3);  // 0.3m radius
 * 
 * // Iterative smoothing
 * List<Pose2D> smooth = PathSmoothing.smoothPath(path, 0.5, 0.001);
 * }</pre>
 */
public final class PathSmoothing {
    
    private PathSmoothing() {}
    
    // ==================== CORNER ROUNDING ====================
    
    /**
     * Round corners in a path by replacing sharp turns with arcs.
     * 
     * @param path   Original path with sharp corners
     * @param radius Arc radius for corners
     * @return Smoothed path
     */
    public static List<Pose2D> roundCorners(List<Pose2D> path, double radius) {
        if (path.size() < 3) return new ArrayList<>(path);
        
        List<Pose2D> result = new ArrayList<>();
        result.add(path.get(0));
        
        for (int i = 1; i < path.size() - 1; i++) {
            Pose2D prev = path.get(i - 1);
            Pose2D curr = path.get(i);
            Pose2D next = path.get(i + 1);
            
            // Calculate corner angle
            double angle1 = Math.atan2(curr.y() - prev.y(), curr.x() - prev.x());
            double angle2 = Math.atan2(next.y() - curr.y(), next.x() - curr.x());
            double turnAngle = Pose2D.normalizeAngle(angle2 - angle1);
            
            if (Math.abs(turnAngle) < 0.1) {
                // Nearly straight - no rounding needed
                result.add(curr);
            } else {
                // Add arc
                List<Pose2D> arc = generateArc(prev, curr, next, radius);
                result.addAll(arc);
            }
        }
        
        result.add(path.get(path.size() - 1));
        return result;
    }
    
    private static List<Pose2D> generateArc(Pose2D prev, Pose2D corner, Pose2D next, double radius) {
        List<Pose2D> arc = new ArrayList<>();
        
        // Vectors from corner to adjacent points
        double dx1 = prev.x() - corner.x();
        double dy1 = prev.y() - corner.y();
        double dx2 = next.x() - corner.x();
        double dy2 = next.y() - corner.y();
        
        double len1 = Math.sqrt(dx1*dx1 + dy1*dy1);
        double len2 = Math.sqrt(dx2*dx2 + dy2*dy2);
        
        if (len1 < 1e-6 || len2 < 1e-6) {
            arc.add(corner);
            return arc;
        }
        
        // Normalize
        dx1 /= len1; dy1 /= len1;
        dx2 /= len2; dy2 /= len2;
        
        // Bisector direction
        double bx = dx1 + dx2;
        double by = dy1 + dy2;
        double blen = Math.sqrt(bx*bx + by*by);
        
        if (blen < 1e-6) {
            arc.add(corner);
            return arc;
        }
        
        bx /= blen; by /= blen;
        
        // Half angle
        double dot = dx1*dx2 + dy1*dy2;
        double halfAngle = Math.acos(Math.max(-1, Math.min(1, dot))) / 2;
        
        if (halfAngle < 0.01) {
            arc.add(corner);
            return arc;
        }
        
        // Distance from corner to arc start/end
        double dist = radius / Math.tan(halfAngle);
        dist = Math.min(dist, Math.min(len1, len2) * 0.4);  // Don't go past halfway
        
        // Arc start and end points
        double startX = corner.x() + dx1 * dist;
        double startY = corner.y() + dy1 * dist;
        double endX = corner.x() + dx2 * dist;
        double endY = corner.y() + dy2 * dist;
        
        // Generate arc points
        int numPoints = Math.max(3, (int) (Math.abs(Math.PI - 2*halfAngle) * 5));
        
        for (int i = 0; i <= numPoints; i++) {
            double t = (double) i / numPoints;
            double x = startX + t * (endX - startX);
            double y = startY + t * (endY - startY);
            
            // Bulge toward corner
            double bulge = Math.sin(t * Math.PI) * radius * (1 - Math.cos(halfAngle));
            x -= bx * bulge;
            y -= by * bulge;
            
            double heading = Math.atan2(endY - startY, endX - startX);
            arc.add(Pose2D.of(x, y, heading));
        }
        
        return arc;
    }
    
    // ==================== ITERATIVE SMOOTHING ====================
    
    /**
     * Smooth path using iterative gradient descent.
     * 
     * @param path      Original path
     * @param weight    Smoothing weight (0-1, higher = smoother)
     * @param tolerance Convergence tolerance
     * @return Smoothed path
     */
    public static List<Pose2D> smoothPath(List<Pose2D> path, double weight, double tolerance) {
        if (path.size() < 3) return new ArrayList<>(path);
        
        // Copy path
        double[][] points = new double[path.size()][2];
        for (int i = 0; i < path.size(); i++) {
            points[i][0] = path.get(i).x();
            points[i][1] = path.get(i).y();
        }
        
        double[][] newPoints = new double[path.size()][2];
        for (int i = 0; i < path.size(); i++) {
            newPoints[i][0] = points[i][0];
            newPoints[i][1] = points[i][1];
        }
        
        // Iterative smoothing
        double change = tolerance + 1;
        int maxIterations = 1000;
        int iter = 0;
        
        while (change >= tolerance && iter < maxIterations) {
            change = 0;
            
            for (int i = 1; i < path.size() - 1; i++) {
                for (int j = 0; j < 2; j++) {
                    double original = points[i][j];
                    double smooth = (newPoints[i-1][j] + newPoints[i+1][j]) / 2;
                    
                    double newVal = (1 - weight) * newPoints[i][j] + weight * smooth;
                    change += Math.abs(newVal - newPoints[i][j]);
                    newPoints[i][j] = newVal;
                }
            }
            iter++;
        }
        
        // Convert back to poses
        List<Pose2D> result = new ArrayList<>();
        for (int i = 0; i < path.size(); i++) {
            double heading;
            if (i < path.size() - 1) {
                heading = Math.atan2(
                    newPoints[i+1][1] - newPoints[i][1],
                    newPoints[i+1][0] - newPoints[i][0]
                );
            } else {
                heading = path.get(i).theta();
            }
            result.add(Pose2D.of(newPoints[i][0], newPoints[i][1], heading));
        }
        
        return result;
    }
    
    // ==================== CHAIKIN SMOOTHING ====================
    
    /**
     * Smooth path using Chaikin's corner cutting algorithm.
     * 
     * Simple and fast - each iteration doubles points and rounds corners.
     * 
     * @param path       Original path
     * @param iterations Number of subdivision iterations (2-4 typical)
     */
    public static List<Pose2D> chaikinSmooth(List<Pose2D> path, int iterations) {
        if (path.size() < 2) return new ArrayList<>(path);
        
        List<Pose2D> current = new ArrayList<>(path);
        
        for (int iter = 0; iter < iterations; iter++) {
            List<Pose2D> next = new ArrayList<>();
            next.add(current.get(0));  // Keep first point
            
            for (int i = 0; i < current.size() - 1; i++) {
                Pose2D p0 = current.get(i);
                Pose2D p1 = current.get(i + 1);
                
                // Q = 3/4 * P0 + 1/4 * P1
                // R = 1/4 * P0 + 3/4 * P1
                double qx = 0.75 * p0.x() + 0.25 * p1.x();
                double qy = 0.75 * p0.y() + 0.25 * p1.y();
                double rx = 0.25 * p0.x() + 0.75 * p1.x();
                double ry = 0.25 * p0.y() + 0.75 * p1.y();
                
                double heading = Math.atan2(p1.y() - p0.y(), p1.x() - p0.x());
                
                next.add(Pose2D.of(qx, qy, heading));
                next.add(Pose2D.of(rx, ry, heading));
            }
            
            next.add(current.get(current.size() - 1));  // Keep last point
            current = next;
        }
        
        return current;
    }
    
    // ==================== BEZIER SMOOTHING ====================
    
    /**
     * Generate smooth path using cubic Bezier curves through waypoints.
     * 
     * @param path        Waypoints to pass through
     * @param numPoints   Number of points per segment
     * @return Smooth Bezier path
     */
    public static List<Pose2D> bezierSmooth(List<Pose2D> path, int numPoints) {
        if (path.size() < 2) return new ArrayList<>(path);
        if (path.size() == 2) return Curves.bezierCubic(
            path.get(0), path.get(0), path.get(1), path.get(1), numPoints
        );
        
        List<Pose2D> result = new ArrayList<>();
        
        for (int i = 0; i < path.size() - 1; i++) {
            Pose2D p0 = path.get(i);
            Pose2D p3 = path.get(i + 1);
            
            // Calculate control points based on adjacent points
            Pose2D prev = i > 0 ? path.get(i - 1) : p0;
            Pose2D next = i < path.size() - 2 ? path.get(i + 2) : p3;
            
            double dist = p0.distanceTo(p3);
            double tension = 0.3;
            
            // Control point 1: based on direction from prev to p3
            double angle1 = Math.atan2(p3.y() - prev.y(), p3.x() - prev.x());
            double cp1x = p0.x() + Math.cos(angle1) * dist * tension;
            double cp1y = p0.y() + Math.sin(angle1) * dist * tension;
            
            // Control point 2: based on direction from p0 to next
            double angle2 = Math.atan2(next.y() - p0.y(), next.x() - p0.x());
            double cp2x = p3.x() - Math.cos(angle2) * dist * tension;
            double cp2y = p3.y() - Math.sin(angle2) * dist * tension;
            
            Pose2D cp1 = Pose2D.of(cp1x, cp1y);
            Pose2D cp2 = Pose2D.of(cp2x, cp2y);
            
            List<Pose2D> segment = Curves.bezierCubic(p0, cp1, cp2, p3, numPoints);
            
            // Avoid duplicates at segment boundaries
            if (i > 0 && !segment.isEmpty()) {
                segment.remove(0);
            }
            result.addAll(segment);
        }
        
        return result;
    }
    
    // ==================== HEADING ASSIGNMENT ====================
    
    /**
     * Assign headings based on path direction.
     */
    public static List<Pose2D> assignHeadings(List<Pose2D> path) {
        if (path.size() < 2) return new ArrayList<>(path);
        
        List<Pose2D> result = new ArrayList<>();
        
        for (int i = 0; i < path.size(); i++) {
            double heading;
            if (i < path.size() - 1) {
                heading = Math.atan2(
                    path.get(i + 1).y() - path.get(i).y(),
                    path.get(i + 1).x() - path.get(i).x()
                );
            } else {
                // Last point: use previous heading
                heading = Math.atan2(
                    path.get(i).y() - path.get(i - 1).y(),
                    path.get(i).x() - path.get(i - 1).x()
                );
            }
            
            result.add(Pose2D.of(path.get(i).x(), path.get(i).y(), heading));
        }
        
        return result;
    }
    
    /**
     * Smooth headings to avoid sudden changes.
     */
    public static List<Pose2D> smoothHeadings(List<Pose2D> path, double alpha) {
        if (path.size() < 3) return new ArrayList<>(path);
        
        List<Pose2D> result = new ArrayList<>();
        result.add(path.get(0));
        
        double prevHeading = path.get(0).theta();
        
        for (int i = 1; i < path.size(); i++) {
            Pose2D curr = path.get(i);
            double targetHeading = curr.theta();
            
            // Smooth heading transition
            double diff = Pose2D.normalizeAngle(targetHeading - prevHeading);
            double smoothedHeading = prevHeading + alpha * diff;
            
            result.add(Pose2D.of(curr.x(), curr.y(), smoothedHeading));
            prevHeading = smoothedHeading;
        }
        
        return result;
    }
}



