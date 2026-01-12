package com.onetouch.robot;

import java.io.*;
import java.nio.file.*;
import java.util.*;

/**
 * GPS geofence boundary for robot containment.
 * 
 * Supports:
 *   - Rectangle (min/max lat/lon)
 *   - Polygon (list of points)
 *   - Point-in-polygon testing
 *   - Distance to boundary calculation
 *   - Save/load from file
 */
public class GpsBoundary {
    
    private final List<double[]> points;  // List of [lat, lon] points
    private final double minLat, maxLat, minLon, maxLon;
    private final boolean isRectangle;
    
    // Earth radius in meters (for distance calculations)
    private static final double EARTH_RADIUS = 6371000;
    
    /**
     * Create a rectangular boundary.
     */
    public static GpsBoundary rectangle(double lat1, double lon1, double lat2, double lon2) {
        double minLat = Math.min(lat1, lat2);
        double maxLat = Math.max(lat1, lat2);
        double minLon = Math.min(lon1, lon2);
        double maxLon = Math.max(lon1, lon2);
        
        List<double[]> corners = Arrays.asList(
            new double[]{minLat, minLon},
            new double[]{minLat, maxLon},
            new double[]{maxLat, maxLon},
            new double[]{maxLat, minLon}
        );
        
        return new GpsBoundary(corners, true);
    }
    
    /**
     * Create a polygon boundary from a list of points.
     */
    public static GpsBoundary polygon(List<double[]> points) {
        return new GpsBoundary(points, false);
    }
    
    private GpsBoundary(List<double[]> points, boolean isRectangle) {
        this.points = new ArrayList<>(points);
        this.isRectangle = isRectangle;
        
        // Calculate bounding box
        double minLat = Double.MAX_VALUE, maxLat = -Double.MAX_VALUE;
        double minLon = Double.MAX_VALUE, maxLon = -Double.MAX_VALUE;
        for (double[] p : points) {
            minLat = Math.min(minLat, p[0]);
            maxLat = Math.max(maxLat, p[0]);
            minLon = Math.min(minLon, p[1]);
            maxLon = Math.max(maxLon, p[1]);
        }
        this.minLat = minLat;
        this.maxLat = maxLat;
        this.minLon = minLon;
        this.maxLon = maxLon;
    }
    
    /**
     * Check if a point is inside the boundary.
     */
    public boolean contains(double lat, double lon) {
        if (isRectangle) {
            return lat >= minLat && lat <= maxLat && lon >= minLon && lon <= maxLon;
        }
        return pointInPolygon(lat, lon);
    }
    
    /**
     * Ray casting algorithm for point-in-polygon test.
     */
    private boolean pointInPolygon(double lat, double lon) {
        boolean inside = false;
        int n = points.size();
        
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double[] pi = points.get(i);
            double[] pj = points.get(j);
            
            if ((pi[1] > lon) != (pj[1] > lon) &&
                (lat < (pj[0] - pi[0]) * (lon - pi[1]) / (pj[1] - pi[1]) + pi[0])) {
                inside = !inside;
            }
        }
        
        return inside;
    }
    
    /**
     * Get approximate distance to nearest boundary edge (in meters).
     * Returns negative if outside the boundary.
     */
    public double distanceToBoundary(double lat, double lon) {
        if (isRectangle) {
            // Distance to nearest edge of rectangle
            double dLat = Math.min(
                Math.abs(lat - minLat),
                Math.abs(lat - maxLat)
            ) * 111320;  // degrees lat to meters
            
            double dLon = Math.min(
                Math.abs(lon - minLon),
                Math.abs(lon - maxLon)
            ) * 111320 * Math.cos(Math.toRadians(lat));  // degrees lon to meters
            
            double dist = Math.min(dLat, dLon);
            return contains(lat, lon) ? dist : -dist;
        }
        
        // For polygon, find distance to nearest edge
        double minDist = Double.MAX_VALUE;
        int n = points.size();
        
        for (int i = 0, j = n - 1; i < n; j = i++) {
            double[] pi = points.get(i);
            double[] pj = points.get(j);
            double dist = pointToSegmentDistance(lat, lon, pi[0], pi[1], pj[0], pj[1]);
            minDist = Math.min(minDist, dist);
        }
        
        return contains(lat, lon) ? minDist : -minDist;
    }
    
    /**
     * Distance from point to line segment (in meters).
     */
    private double pointToSegmentDistance(double lat, double lon, 
                                          double lat1, double lon1, 
                                          double lat2, double lon2) {
        // Convert to local meters
        double x = (lon - lon1) * 111320 * Math.cos(Math.toRadians(lat));
        double y = (lat - lat1) * 111320;
        double dx = (lon2 - lon1) * 111320 * Math.cos(Math.toRadians(lat));
        double dy = (lat2 - lat1) * 111320;
        
        double segLen = Math.sqrt(dx * dx + dy * dy);
        if (segLen < 0.001) return Math.sqrt(x * x + y * y);
        
        // Project point onto line
        double t = Math.max(0, Math.min(1, (x * dx + y * dy) / (segLen * segLen)));
        double projX = t * dx;
        double projY = t * dy;
        
        return Math.sqrt((x - projX) * (x - projX) + (y - projY) * (y - projY));
    }
    
    /**
     * Get the center of the boundary.
     */
    public double[] getCenter() {
        return new double[]{(minLat + maxLat) / 2, (minLon + maxLon) / 2};
    }
    
    /**
     * Get approximate area in square meters.
     */
    public double getAreaSquareMeters() {
        double latMeters = (maxLat - minLat) * 111320;
        double lonMeters = (maxLon - minLon) * 111320 * Math.cos(Math.toRadians((minLat + maxLat) / 2));
        
        if (isRectangle) {
            return latMeters * lonMeters;
        }
        
        // For polygon, use shoelace formula (approximate)
        return Math.abs(shoelaceArea()) * 111320 * 111320 
               * Math.cos(Math.toRadians((minLat + maxLat) / 2));
    }
    
    private double shoelaceArea() {
        double area = 0;
        int n = points.size();
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            area += points.get(i)[0] * points.get(j)[1];
            area -= points.get(j)[0] * points.get(i)[1];
        }
        return area / 2;
    }
    
    /**
     * Get boundary points.
     */
    public List<double[]> getPoints() {
        return Collections.unmodifiableList(points);
    }
    
    /**
     * Save boundary to file.
     */
    public void save(Path path) throws IOException {
        try (PrintWriter out = new PrintWriter(Files.newBufferedWriter(path))) {
            out.println("# GPS Boundary");
            out.println("# Format: lat,lon (one point per line)");
            out.println("type=" + (isRectangle ? "rectangle" : "polygon"));
            for (double[] p : points) {
                out.printf(Locale.US, "%.8f,%.8f%n", p[0], p[1]);
            }
        }
    }
    
    /**
     * Load boundary from file.
     */
    public static GpsBoundary load(Path path) throws IOException {
        List<String> lines = Files.readAllLines(path);
        List<double[]> points = new ArrayList<>();
        boolean isRect = false;
        
        for (String line : lines) {
            line = line.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            
            if (line.startsWith("type=")) {
                isRect = line.contains("rectangle");
                continue;
            }
            
            String[] parts = line.split(",");
            if (parts.length >= 2) {
                double lat = Double.parseDouble(parts[0].trim());
                double lon = Double.parseDouble(parts[1].trim());
                points.add(new double[]{lat, lon});
            }
        }
        
        if (points.size() < 3) {
            throw new IOException("Boundary must have at least 3 points");
        }
        
        return new GpsBoundary(points, isRect && points.size() == 4);
    }
    
    @Override
    public String toString() {
        double[] center = getCenter();
        return String.format(Locale.US, "GpsBoundary[%s, %d points, center=%.6f,%.6f, area=%.0f m²]",
            isRectangle ? "rectangle" : "polygon",
            points.size(),
            center[0], center[1],
            getAreaSquareMeters());
    }
}

