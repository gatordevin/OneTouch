package com.onetouch.control.trajectory;

import com.onetouch.control.Pose2D;
import java.util.ArrayList;
import java.util.List;

/**
 * Coverage path patterns for area coverage (lawn mowing, vacuuming, etc).
 * 
 * <h2>Available Patterns</h2>
 * <ul>
 *   <li>{@link #zigzag} - Back-and-forth (boustrophedon)</li>
 *   <li>{@link #spiral} - Inward or outward spiral</li>
 *   <li>{@link #parallel} - Parallel lines (one direction)</li>
 *   <li>{@link #grid} - Two-pass perpendicular coverage</li>
 *   <li>{@link #concentric} - Concentric rectangles</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Zig-zag mowing pattern
 * var bounds = new CoveragePatterns.Rectangle(0, 0, 10, 8);
 * List<Pose2D> path = CoveragePatterns.zigzag(bounds, 0.5);  // 0.5m spacing
 * 
 * // Spiral pattern (robot vacuum style)
 * List<Pose2D> spiral = CoveragePatterns.spiral(center, 5.0, 0.3, true);
 * 
 * // Custom polygon coverage
 * var polygon = List.of(p1, p2, p3, p4);
 * List<Pose2D> coverage = CoveragePatterns.coverPolygon(polygon, 0.4);
 * }</pre>
 */
public final class CoveragePatterns {
    
    private CoveragePatterns() {}
    
    // ==================== BASIC SHAPES ====================
    
    public record Rectangle(double x, double y, double width, double height) {
        public double minX() { return x; }
        public double maxX() { return x + width; }
        public double minY() { return y; }
        public double maxY() { return y + height; }
        public Pose2D center() { return Pose2D.of(x + width/2, y + height/2); }
        
        public static Rectangle centered(double cx, double cy, double width, double height) {
            return new Rectangle(cx - width/2, cy - height/2, width, height);
        }
        
        public static Rectangle fromCorners(double x1, double y1, double x2, double y2) {
            return new Rectangle(
                Math.min(x1, x2), Math.min(y1, y2),
                Math.abs(x2 - x1), Math.abs(y2 - y1)
            );
        }
    }
    
    // ==================== ZIG-ZAG (BOUSTROPHEDON) ====================
    
    /**
     * Generate zig-zag (boustrophedon) coverage pattern.
     * 
     * Classic lawn mower pattern - back and forth with alternating directions.
     * 
     * @param bounds  Area to cover
     * @param spacing Distance between passes (should be <= tool width)
     * @return List of waypoints
     */
    public static List<Pose2D> zigzag(Rectangle bounds, double spacing) {
        return zigzag(bounds, spacing, true, 0);
    }
    
    /**
     * Generate zig-zag with options.
     * 
     * @param bounds     Area to cover
     * @param spacing    Distance between passes
     * @param horizontal True for horizontal passes, false for vertical
     * @param overlap    Overlap percentage (0-0.5, e.g., 0.1 = 10% overlap)
     */
    public static List<Pose2D> zigzag(Rectangle bounds, double spacing, 
            boolean horizontal, double overlap) {
        List<Pose2D> path = new ArrayList<>();
        double effectiveSpacing = spacing * (1 - overlap);
        
        if (horizontal) {
            // Horizontal passes (moving in X, stepping in Y)
            int numPasses = (int) Math.ceil(bounds.height / effectiveSpacing) + 1;
            boolean leftToRight = true;
            
            for (int i = 0; i < numPasses; i++) {
                double y = bounds.minY() + i * effectiveSpacing;
                if (y > bounds.maxY()) y = bounds.maxY();
                
                if (leftToRight) {
                    path.add(Pose2D.of(bounds.minX(), y, 0));
                    path.add(Pose2D.of(bounds.maxX(), y, 0));
                } else {
                    path.add(Pose2D.of(bounds.maxX(), y, Math.PI));
                    path.add(Pose2D.of(bounds.minX(), y, Math.PI));
                }
                leftToRight = !leftToRight;
            }
        } else {
            // Vertical passes (moving in Y, stepping in X)
            int numPasses = (int) Math.ceil(bounds.width / effectiveSpacing) + 1;
            boolean bottomToTop = true;
            
            for (int i = 0; i < numPasses; i++) {
                double x = bounds.minX() + i * effectiveSpacing;
                if (x > bounds.maxX()) x = bounds.maxX();
                
                if (bottomToTop) {
                    path.add(Pose2D.of(x, bounds.minY(), Math.PI / 2));
                    path.add(Pose2D.of(x, bounds.maxY(), Math.PI / 2));
                } else {
                    path.add(Pose2D.of(x, bounds.maxY(), -Math.PI / 2));
                    path.add(Pose2D.of(x, bounds.minY(), -Math.PI / 2));
                }
                bottomToTop = !bottomToTop;
            }
        }
        
        return path;
    }
    
    /**
     * Generate diagonal zig-zag pattern.
     * 
     * @param bounds Area to cover
     * @param spacing Distance between passes
     * @param angle Angle of passes in radians (0 = horizontal, PI/4 = 45 degrees)
     */
    public static List<Pose2D> zigzagDiagonal(Rectangle bounds, double spacing, double angle) {
        List<Pose2D> path = new ArrayList<>();
        
        double cos = Math.cos(angle);
        double sin = Math.sin(angle);
        
        // Calculate perpendicular direction for stepping
        double perpX = -sin;
        double perpY = cos;
        
        // Diagonal length of bounds
        double diag = Math.sqrt(bounds.width * bounds.width + bounds.height * bounds.height);
        int numPasses = (int) Math.ceil(diag / spacing) * 2;
        
        Pose2D center = bounds.center();
        boolean forward = true;
        
        for (int i = -numPasses/2; i <= numPasses/2; i++) {
            double offset = i * spacing;
            double startX = center.x() + perpX * offset - cos * diag;
            double startY = center.y() + perpY * offset - sin * diag;
            double endX = center.x() + perpX * offset + cos * diag;
            double endY = center.y() + perpY * offset + sin * diag;
            
            // Clip to bounds
            // (simplified - full implementation would clip line to rectangle)
            if (forward) {
                path.add(Pose2D.of(startX, startY, angle));
                path.add(Pose2D.of(endX, endY, angle));
            } else {
                path.add(Pose2D.of(endX, endY, angle + Math.PI));
                path.add(Pose2D.of(startX, startY, angle + Math.PI));
            }
            forward = !forward;
        }
        
        return path;
    }
    
    // ==================== SPIRAL ====================
    
    /**
     * Generate spiral coverage pattern.
     * 
     * Good for robot vacuums - starts at center and spirals outward.
     * 
     * @param center   Center point of spiral
     * @param maxRadius Maximum radius
     * @param spacing  Distance between spiral arms
     * @param outward  True = spiral out, False = spiral in
     */
    public static List<Pose2D> spiral(Pose2D center, double maxRadius, 
            double spacing, boolean outward) {
        List<Pose2D> path = new ArrayList<>();
        
        // Archimedean spiral: r = a + b*theta
        double b = spacing / (2 * Math.PI);  // Spacing per revolution
        double maxTheta = maxRadius / b;
        
        int numPoints = (int) (maxTheta * 20);  // ~20 points per radian
        
        for (int i = 0; i <= numPoints; i++) {
            double theta = outward ? (i * maxTheta / numPoints) : (maxTheta - i * maxTheta / numPoints);
            double r = b * theta;
            
            double x = center.x() + r * Math.cos(theta);
            double y = center.y() + r * Math.sin(theta);
            double heading = theta + Math.PI / 2;  // Tangent to spiral
            
            if (!outward) heading += Math.PI;
            
            path.add(Pose2D.of(x, y, Pose2D.normalizeAngle(heading)));
        }
        
        return path;
    }
    
    /**
     * Generate square/rectangular spiral pattern.
     */
    public static List<Pose2D> spiralRectangle(Rectangle bounds, double spacing, boolean outward) {
        List<Pose2D> path = new ArrayList<>();
        
        double left = bounds.minX();
        double right = bounds.maxX();
        double bottom = bounds.minY();
        double top = bounds.maxY();
        
        List<Pose2D> layer = new ArrayList<>();
        
        while (left < right && bottom < top) {
            // Go around rectangle
            layer.clear();
            layer.add(Pose2D.of(left, bottom, 0));           // Bottom-left
            layer.add(Pose2D.of(right, bottom, 0));          // Bottom-right
            layer.add(Pose2D.of(right, top, Math.PI/2));     // Top-right
            layer.add(Pose2D.of(left, top, Math.PI));        // Top-left
            layer.add(Pose2D.of(left, bottom + spacing, -Math.PI/2)); // Back to start (offset)
            
            if (outward) {
                path.addAll(0, layer);  // Prepend for outward
            } else {
                path.addAll(layer);
            }
            
            // Shrink bounds
            left += spacing;
            right -= spacing;
            bottom += spacing;
            top -= spacing;
        }
        
        return path;
    }
    
    // ==================== PARALLEL LINES ====================
    
    /**
     * Generate parallel line pattern (one direction only).
     * 
     * Unlike zigzag, always goes same direction (good for some agricultural applications).
     */
    public static List<Pose2D> parallel(Rectangle bounds, double spacing, boolean horizontal) {
        List<Pose2D> path = new ArrayList<>();
        double effectiveSpacing = spacing;
        
        if (horizontal) {
            int numPasses = (int) Math.ceil(bounds.height / effectiveSpacing) + 1;
            
            for (int i = 0; i < numPasses; i++) {
                double y = bounds.minY() + i * effectiveSpacing;
                if (y > bounds.maxY()) y = bounds.maxY();
                
                // Always left to right
                path.add(Pose2D.of(bounds.minX(), y, 0));
                path.add(Pose2D.of(bounds.maxX(), y, 0));
                
                // Return path (outside working area)
                if (i < numPasses - 1) {
                    path.add(Pose2D.of(bounds.maxX(), y, -Math.PI/2));  // Turn
                    path.add(Pose2D.of(bounds.maxX(), bounds.minY() + (i+1) * effectiveSpacing, -Math.PI/2));
                    path.add(Pose2D.of(bounds.minX(), bounds.minY() + (i+1) * effectiveSpacing, Math.PI));
                }
            }
        } else {
            int numPasses = (int) Math.ceil(bounds.width / effectiveSpacing) + 1;
            
            for (int i = 0; i < numPasses; i++) {
                double x = bounds.minX() + i * effectiveSpacing;
                if (x > bounds.maxX()) x = bounds.maxX();
                
                path.add(Pose2D.of(x, bounds.minY(), Math.PI/2));
                path.add(Pose2D.of(x, bounds.maxY(), Math.PI/2));
            }
        }
        
        return path;
    }
    
    // ==================== GRID (TWO-PASS) ====================
    
    /**
     * Generate grid pattern (two perpendicular passes).
     * 
     * First horizontal passes, then vertical - ensures full coverage.
     */
    public static List<Pose2D> grid(Rectangle bounds, double spacing) {
        List<Pose2D> path = new ArrayList<>();
        
        // Horizontal passes
        path.addAll(zigzag(bounds, spacing, true, 0));
        
        // Vertical passes
        path.addAll(zigzag(bounds, spacing, false, 0));
        
        return path;
    }
    
    // ==================== CONCENTRIC RECTANGLES ====================
    
    /**
     * Generate concentric rectangle pattern.
     * 
     * Outlines from outside in or inside out.
     */
    public static List<Pose2D> concentric(Rectangle bounds, double spacing, boolean inward) {
        return spiralRectangle(bounds, spacing, !inward);
    }
    
    // ==================== POLYGON COVERAGE ====================
    
    /**
     * Generate coverage path for arbitrary convex polygon.
     * 
     * @param polygon List of vertices (counterclockwise order)
     * @param spacing Distance between passes
     */
    public static List<Pose2D> coverPolygon(List<Pose2D> polygon, double spacing) {
        if (polygon.size() < 3) return new ArrayList<>();
        
        // Find bounding box
        double minX = Double.MAX_VALUE, maxX = Double.MIN_VALUE;
        double minY = Double.MAX_VALUE, maxY = Double.MIN_VALUE;
        
        for (Pose2D p : polygon) {
            minX = Math.min(minX, p.x());
            maxX = Math.max(maxX, p.x());
            minY = Math.min(minY, p.y());
            maxY = Math.max(maxY, p.y());
        }
        
        // Generate zigzag within bounding box, clip to polygon
        List<Pose2D> path = new ArrayList<>();
        int numPasses = (int) Math.ceil((maxY - minY) / spacing) + 1;
        boolean leftToRight = true;
        
        for (int i = 0; i < numPasses; i++) {
            double y = minY + i * spacing;
            
            // Find intersections with polygon edges
            List<Double> intersections = findPolygonIntersections(polygon, y);
            if (intersections.size() >= 2) {
                double startX = intersections.get(0);
                double endX = intersections.get(intersections.size() - 1);
                
                if (leftToRight) {
                    path.add(Pose2D.of(startX, y, 0));
                    path.add(Pose2D.of(endX, y, 0));
                } else {
                    path.add(Pose2D.of(endX, y, Math.PI));
                    path.add(Pose2D.of(startX, y, Math.PI));
                }
            }
            leftToRight = !leftToRight;
        }
        
        return path;
    }
    
    /**
     * Find X coordinates where horizontal line intersects polygon.
     */
    private static List<Double> findPolygonIntersections(List<Pose2D> polygon, double y) {
        List<Double> intersections = new ArrayList<>();
        
        for (int i = 0; i < polygon.size(); i++) {
            Pose2D p1 = polygon.get(i);
            Pose2D p2 = polygon.get((i + 1) % polygon.size());
            
            // Check if edge crosses y
            if ((p1.y() <= y && p2.y() > y) || (p2.y() <= y && p1.y() > y)) {
                double t = (y - p1.y()) / (p2.y() - p1.y());
                double x = p1.x() + t * (p2.x() - p1.x());
                intersections.add(x);
            }
        }
        
        intersections.sort(Double::compareTo);
        return intersections;
    }
    
    // ==================== UTILITY ====================
    
    /**
     * Add intermediate points to path for smoother motion.
     */
    public static List<Pose2D> interpolatePath(List<Pose2D> path, double maxSegmentLength) {
        if (path.size() < 2) return new ArrayList<>(path);
        
        List<Pose2D> result = new ArrayList<>();
        result.add(path.get(0));
        
        for (int i = 1; i < path.size(); i++) {
            Pose2D prev = path.get(i - 1);
            Pose2D curr = path.get(i);
            double dist = prev.distanceTo(curr);
            
            if (dist > maxSegmentLength) {
                int segments = (int) Math.ceil(dist / maxSegmentLength);
                for (int j = 1; j < segments; j++) {
                    double t = (double) j / segments;
                    result.add(prev.interpolate(curr, t));
                }
            }
            result.add(curr);
        }
        
        return result;
    }
    
    /**
     * Calculate total path length.
     */
    public static double pathLength(List<Pose2D> path) {
        double length = 0;
        for (int i = 1; i < path.size(); i++) {
            length += path.get(i - 1).distanceTo(path.get(i));
        }
        return length;
    }
    
    /**
     * Estimate time to complete path at given speed.
     */
    public static double estimateTime(List<Pose2D> path, double speed) {
        return pathLength(path) / speed;
    }
}



