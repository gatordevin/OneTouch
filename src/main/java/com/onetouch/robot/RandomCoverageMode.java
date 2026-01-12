package com.onetouch.robot;

import java.util.Random;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/**
 * Random coverage autonomous mode - "Roomba style" pattern.
 * 
 * Behavior:
 *   1. Drive forward at constant speed
 *   2. When approaching boundary, stop and turn random angle
 *   3. Continue driving
 *   4. Repeat
 * 
 * Usage:
 * <pre>{@code
 * GpsBoundary boundary = GpsBoundary.rectangle(lat1, lon1, lat2, lon2);
 * RandomCoverageMode mode = new RandomCoverageMode(boundary);
 * mode.setGpsSupplier(() -> new double[]{currentLat, currentLon});
 * mode.setDriveCommand((throttle, steering) -> sendDrive(throttle, steering));
 * mode.start();
 * }</pre>
 */
public class RandomCoverageMode implements Runnable {
    
    // Configuration
    private final GpsBoundary boundary;
    private double driveSpeed = 0.5;           // 0-1, throttle when driving forward
    private double turnSpeed = 0.4;            // 0-1, steering when turning
    private double boundaryMargin = 2.0;       // meters - start turning when this close to edge
    private double minTurnAngle = 90;          // degrees
    private double maxTurnAngle = 270;         // degrees
    private double turnTimePerDegree = 0.0333;  // seconds per degree (calibrated: 7s for 180° with 1s startup)
    
    // State
    private volatile boolean running = false;
    private volatile State state = State.STOPPED;
    private volatile double currentLat, currentLon;
    private volatile double lastValidLat, lastValidLon;
    private volatile long lastGpsTime = 0;
    private volatile long lastTurnEndTime = 0;  // When we finished the last turn
    private static final long MIN_DRIVE_TIME_AFTER_TURN_MS = 3000;  // Must drive 3s before turning/checking boundary again
    
    // Trajectory tracking for smarter turns
    private double prevLat, prevLon;  // Previous position for heading calculation
    private long prevPosTime = 0;
    private double currentHeading = 0;  // Degrees, 0=North, 90=East
    private int consecutiveBoundaryHits = 0;  // Anti-stutter detection
    private long lastBoundaryHitTime = 0;
    
    // Callbacks
    private Supplier<double[]> gpsSupplier;
    private BiConsumer<Float, Float> driveCommand;  // (throttle, steering)
    private Runnable onBoundaryHit;
    private Runnable onStateChange;
    
    private final Random random = new Random();
    private Thread controlThread;
    
    public enum State {
        STOPPED,
        DRIVING,
        TURNING,
        WAITING_FOR_GPS,
        OUTSIDE_BOUNDARY,
        PAUSED
    }
    
    public RandomCoverageMode(GpsBoundary boundary) {
        this.boundary = boundary;
    }
    
    // === Configuration ===
    
    public RandomCoverageMode setDriveSpeed(double speed) {
        this.driveSpeed = Math.max(0.1, Math.min(1.0, speed));
        return this;
    }
    
    public RandomCoverageMode setTurnSpeed(double speed) {
        this.turnSpeed = Math.max(0.1, Math.min(1.0, speed));
        return this;
    }
    
    public RandomCoverageMode setBoundaryMargin(double meters) {
        this.boundaryMargin = Math.max(0.5, meters);
        return this;
    }
    
    public RandomCoverageMode setTurnAngleRange(double minDeg, double maxDeg) {
        this.minTurnAngle = Math.max(45, Math.min(180, minDeg));
        this.maxTurnAngle = Math.max(minTurnAngle, Math.min(315, maxDeg));
        return this;
    }
    
    public RandomCoverageMode setTurnRate(double secondsPerDegree) {
        this.turnTimePerDegree = Math.max(0.005, Math.min(0.1, secondsPerDegree));
        return this;
    }
    
    // === Callbacks ===
    
    public RandomCoverageMode setGpsSupplier(Supplier<double[]> supplier) {
        this.gpsSupplier = supplier;
        return this;
    }
    
    public RandomCoverageMode setDriveCommand(BiConsumer<Float, Float> command) {
        this.driveCommand = command;
        return this;
    }
    
    public RandomCoverageMode onBoundaryHit(Runnable callback) {
        this.onBoundaryHit = callback;
        return this;
    }
    
    public RandomCoverageMode onStateChange(Runnable callback) {
        this.onStateChange = callback;
        return this;
    }
    
    // === Control ===
    
    public void start() {
        if (running) return;
        if (gpsSupplier == null || driveCommand == null) {
            throw new IllegalStateException("Must set gpsSupplier and driveCommand before starting");
        }
        
        running = true;
        controlThread = new Thread(this, "random-coverage");
        controlThread.setDaemon(true);
        controlThread.start();
    }
    
    public void stop() {
        running = false;
        sendDrive(0, 0);
        setState(State.STOPPED);
        
        if (controlThread != null) {
            controlThread.interrupt();
            try {
                controlThread.join(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }
    
    public void pause() {
        if (state != State.STOPPED) {
            sendDrive(0, 0);
            setState(State.PAUSED);
        }
    }
    
    public void resume() {
        if (state == State.PAUSED) {
            setState(State.DRIVING);
        }
    }
    
    public State getState() {
        return state;
    }
    
    public boolean isRunning() {
        return running && state != State.STOPPED && state != State.PAUSED;
    }
    
    // === Main Loop ===
    
    @Override
    public void run() {
        System.out.println("🤖 Random Coverage Mode started");
        System.out.println("   Boundary: " + boundary);
        System.out.println("   Margin: " + boundaryMargin + "m");
        System.out.println("   Speed: " + (driveSpeed * 100) + "%");
        
        setState(State.WAITING_FOR_GPS);
        
        while (running) {
            try {
                // Update GPS
                updateGps();
                
                // State machine
                switch (state) {
                    case WAITING_FOR_GPS -> handleWaitingForGps();
                    case DRIVING -> handleDriving();
                    case TURNING -> { } // Handled inline
                    case OUTSIDE_BOUNDARY -> handleOutsideBoundary();
                    case PAUSED, STOPPED -> { } // Do nothing
                }
                
                Thread.sleep(50);  // 20Hz control loop
                
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                System.err.println("⚠️ Coverage mode error: " + e.getMessage());
                sendDrive(0, 0);
                try { Thread.sleep(1000); } catch (InterruptedException ie) { break; }
            }
        }
        
        sendDrive(0, 0);
        System.out.println("🤖 Random Coverage Mode stopped");
    }
    
    private void updateGps() {
        if (gpsSupplier == null) return;
        
        double[] pos = gpsSupplier.get();
        if (pos != null && pos.length >= 2 && Math.abs(pos[0]) > 0.001) {
            // Calculate heading from movement (if we have previous position)
            long now = System.currentTimeMillis();
            if (prevPosTime > 0 && now - prevPosTime > 200) {  // Need at least 200ms between samples
                double dLat = pos[0] - prevLat;
                double dLon = pos[1] - prevLon;
                double distance = Math.sqrt(dLat * dLat + dLon * dLon) * 111320;  // Approx meters
                
                // Only update heading if we moved at least 0.3 meters
                if (distance > 0.3) {
                    // Calculate heading: atan2 gives angle from East, we want from North
                    currentHeading = Math.toDegrees(Math.atan2(dLon, dLat));
                    if (currentHeading < 0) currentHeading += 360;
                    
                    prevLat = pos[0];
                    prevLon = pos[1];
                    prevPosTime = now;
                }
            } else if (prevPosTime == 0) {
                // Initialize previous position
                prevLat = pos[0];
                prevLon = pos[1];
                prevPosTime = now;
            }
            
            currentLat = pos[0];
            currentLon = pos[1];
            lastValidLat = pos[0];
            lastValidLon = pos[1];
            lastGpsTime = now;
        }
    }
    
    private void handleWaitingForGps() {
        long now = System.currentTimeMillis();
        long gpsAge = lastGpsTime > 0 ? now - lastGpsTime : -1;
        
        if (lastGpsTime > 0 && gpsAge < 2000) {
            // Have recent GPS, check if inside boundary
            boolean inside = boundary.contains(currentLat, currentLon);
            System.out.printf("📍 GPS acquired, inside=%s, starting coverage%n", inside);
            
            if (inside) {
                setState(State.DRIVING);
            } else {
                setState(State.OUTSIDE_BOUNDARY);
            }
        }
    }
    
    private void handleDriving() throws InterruptedException {
        // Check GPS freshness
        long gpsAge = System.currentTimeMillis() - lastGpsTime;
        if (gpsAge > 3000) {
            System.out.printf("⚠️ GPS stale (%dms), stopping%n", gpsAge);
            sendDrive(0, 0);
            setState(State.WAITING_FOR_GPS);
            return;
        }
        
        // Check distance to boundary
        double dist = boundary.distanceToBoundary(currentLat, currentLon);
        
        // Grace period after turning - don't check boundary (turning may temporarily put us outside)
        long timeSinceLastTurn = System.currentTimeMillis() - lastTurnEndTime;
        boolean inGracePeriod = timeSinceLastTurn < MIN_DRIVE_TIME_AFTER_TURN_MS;
        
        if (!inGracePeriod && dist < 0) {
            // Outside boundary (and not just finished turning)!
            System.out.println("⚠️ Outside boundary! dist=" + dist);
            sendDrive(0, 0);
            setState(State.OUTSIDE_BOUNDARY);
            return;
        }
        
        if (!inGracePeriod && dist < boundaryMargin) {
            // Approaching boundary - turn!
            sendDrive(0, 0);
            
            if (onBoundaryHit != null) {
                onBoundaryHit.run();
            }
            
            // Anti-stutter detection: if we hit boundary again within 10s, increase turn
            long now = System.currentTimeMillis();
            if (now - lastBoundaryHitTime < 10000) {
                consecutiveBoundaryHits++;
            } else {
                consecutiveBoundaryHits = 1;
            }
            lastBoundaryHitTime = now;
            
            // Calculate smart turn angle based on trajectory and consecutive hits
            double angle;
            boolean turnRight;
            
            if (consecutiveBoundaryHits >= 3) {
                // Stuck! Do a full 180° turn
                angle = 180;
                turnRight = random.nextBoolean();
                System.out.printf("🔄 STUCK (hit %dx)! Doing 180° turn%n", consecutiveBoundaryHits);
            } else {
                // Smart turn: turn roughly perpendicular to our heading
                // Add some randomness but ensure we turn at least 120°
                angle = 120 + random.nextDouble() * 60;  // 120-180°
                
                // Bias turn direction based on boundary geometry
                // For now, use heading to decide: if heading is roughly parallel to boundary,
                // turn away from it. We'll use random with a bias.
                double headingVariance = random.nextDouble() * 0.4 - 0.2;  // -0.2 to +0.2
                turnRight = (currentHeading + headingVariance * 360) % 360 < 180;
            }
            
            System.out.printf("🔄 Boundary at %.1fm (heading=%.0f°, hits=%d) - turning %s %.0f°%n", 
                dist, currentHeading, consecutiveBoundaryHits, turnRight ? "right" : "left", angle);
            
            setState(State.TURNING);
            executeTurn(angle, turnRight);
            lastTurnEndTime = System.currentTimeMillis();  // Record when we finished turning
            // Don't reset consecutiveBoundaryHits here - it resets based on time in the next hit
            setState(State.DRIVING);
            return;
        }
        
        // Clear ahead (or in grace period) - drive forward
        sendDrive((float) driveSpeed, 0);
    }
    
    private void handleOutsideBoundary() throws InterruptedException {
        System.out.println("⚠️ Outside boundary! Waiting to re-enter...");
        sendDrive(0, 0);
        
        // Wait for GPS to show we're back inside
        int waitCount = 0;
        while (running && state == State.OUTSIDE_BOUNDARY) {
            updateGps();
            
            if (boundary.contains(currentLat, currentLon)) {
                System.out.println("✅ Back inside boundary");
                setState(State.DRIVING);
                return;
            }
            
            // Periodically try backing up
            if (++waitCount > 40) {  // Every 2 seconds
                System.out.println("   Trying to back into boundary...");
                sendDrive(-0.3f, 0);
                Thread.sleep(1000);
                sendDrive(0, 0);
                waitCount = 0;
            }
            
            Thread.sleep(50);
        }
    }
    
    private void executeTurn(double angleDegrees, boolean turnRight) throws InterruptedException {
        // FIRST: Stop the robot completely before turning (ensures clean state)
        System.out.println("   Stopping before turn...");
        for (int i = 0; i < 20 && running; i++) {  // Send stop for 1 second (20 x 50ms)
            sendDrive(0, 0);
            Thread.sleep(50);
        }
        
        if (!running) return;  // Coverage was stopped
        
        // Minimum 1 second for motor startup, then add calculated turn time
        double motorStartupMs = 1000;  // 1 second for motors to start moving
        double calculatedTurnMs = angleDegrees * turnTimePerDegree * 1000;
        long totalTurnMs = (long) (motorStartupMs + calculatedTurnMs);
        
        float steering = (float) (turnRight ? turnSpeed : -turnSpeed);
        
        System.out.printf("   Turning for %.1f seconds (%.0f° at steering=%.1f)%n", 
            totalTurnMs / 1000.0, angleDegrees, steering);
        
        // Continuously send turn command to override any safety resets
        long turnStart = System.currentTimeMillis();
        while (running && (System.currentTimeMillis() - turnStart) < totalTurnMs) {
            sendDrive(0, steering);
            Thread.sleep(50);  // Send at 20Hz to keep control
        }
        
        // Stop after turn
        System.out.println("   Turn complete, stopping...");
        for (int i = 0; i < 10 && running; i++) {  // Send stop for 0.5 second
            sendDrive(0, 0);
            Thread.sleep(50);
        }
    }
    
    private void sendDrive(float throttle, float steering) {
        if (driveCommand != null) {
            driveCommand.accept(throttle, steering);
        }
    }
    
    private void setState(State newState) {
        if (state != newState) {
            state = newState;
            System.out.println("📍 Coverage state: " + newState);
            if (onStateChange != null) {
                onStateChange.run();
            }
        }
    }
    
    // === Static Helpers ===
    
    /**
     * Create a boundary by recording current GPS position multiple times.
     * Useful for "walk the perimeter" style boundary definition.
     */
    public static class BoundaryRecorder {
        private final java.util.List<double[]> points = new java.util.ArrayList<>();
        
        public void addPoint(double lat, double lon) {
            points.add(new double[]{lat, lon});
            System.out.printf("📍 Recorded point %d: %.7f, %.7f%n", points.size(), lat, lon);
        }
        
        public int getPointCount() {
            return points.size();
        }
        
        public GpsBoundary finish() {
            if (points.size() < 3) {
                throw new IllegalStateException("Need at least 3 points for a boundary");
            }
            return GpsBoundary.polygon(points);
        }
        
        public GpsBoundary finishAsRectangle() {
            if (points.size() < 2) {
                throw new IllegalStateException("Need at least 2 corner points");
            }
            double[] p1 = points.get(0);
            double[] p2 = points.get(points.size() - 1);
            return GpsBoundary.rectangle(p1[0], p1[1], p2[0], p2[1]);
        }
    }
}

