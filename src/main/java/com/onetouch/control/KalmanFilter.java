package com.onetouch.control;

/**
 * Simple 1D Kalman Filter for sensor fusion and noise reduction.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create filter with process and measurement noise
 * var kalman = new KalmanFilter(0.01, 0.1);
 * 
 * // In sensor loop
 * double filtered = kalman.update(rawSensorValue);
 * 
 * // With velocity estimation
 * var kalmanWithVel = KalmanFilter.withVelocity(0.01, 0.1);
 * kalmanWithVel.update(position, dt);
 * double pos = kalmanWithVel.getPosition();
 * double vel = kalmanWithVel.getVelocity();
 * }</pre>
 * 
 * <h2>Noise Parameters</h2>
 * <ul>
 *   <li><b>Process noise (Q)</b>: How much the system changes unpredictably. 
 *       Higher = trust measurements more, respond faster</li>
 *   <li><b>Measurement noise (R)</b>: How noisy the sensor is. 
 *       Higher = trust predictions more, smoother output</li>
 * </ul>
 */
public class KalmanFilter {
    
    // Noise parameters
    private double processNoise;     // Q - process variance
    private double measurementNoise; // R - measurement variance
    
    // State
    private double estimate;         // x - current estimate
    private double errorCovariance;  // P - estimate uncertainty
    
    // Optional: velocity estimation (2-state)
    private boolean trackVelocity = false;
    private double velocityEstimate = 0;
    private double positionVariance = 1;
    private double velocityVariance = 1;
    private double posVelCovariance = 0;
    
    // ==================== CONSTRUCTORS ====================
    
    /**
     * Create 1D Kalman filter.
     * 
     * @param processNoise     Process variance (Q) - how much state changes randomly
     * @param measurementNoise Measurement variance (R) - sensor noise
     */
    public KalmanFilter(double processNoise, double measurementNoise) {
        this.processNoise = processNoise;
        this.measurementNoise = measurementNoise;
        this.estimate = 0;
        this.errorCovariance = 1;
    }
    
    /**
     * Create filter with initial estimate.
     */
    public KalmanFilter(double processNoise, double measurementNoise, double initialEstimate) {
        this(processNoise, measurementNoise);
        this.estimate = initialEstimate;
    }
    
    /**
     * Create filter that also estimates velocity.
     */
    public static KalmanFilter withVelocity(double processNoise, double measurementNoise) {
        KalmanFilter kf = new KalmanFilter(processNoise, measurementNoise);
        kf.trackVelocity = true;
        return kf;
    }
    
    /**
     * Quick factory for common use cases.
     */
    public static KalmanFilter forSensor(SensorType type) {
        return switch (type) {
            case ENCODER -> new KalmanFilter(0.001, 0.01);    // Low noise encoder
            case IMU_GYRO -> new KalmanFilter(0.01, 0.1);     // Gyroscope
            case IMU_ACCEL -> new KalmanFilter(0.1, 1.0);     // Accelerometer
            case ULTRASONIC -> new KalmanFilter(0.01, 0.5);   // Distance sensor
            case LIDAR -> new KalmanFilter(0.001, 0.05);      // Lidar
            case GPS -> new KalmanFilter(0.1, 2.0);           // GPS position
            case CAMERA -> new KalmanFilter(0.05, 0.3);       // Vision tracking
        };
    }
    
    public enum SensorType {
        ENCODER, IMU_GYRO, IMU_ACCEL, ULTRASONIC, LIDAR, GPS, CAMERA
    }
    
    // ==================== 1D UPDATE ====================
    
    /**
     * Update filter with new measurement.
     * 
     * @param measurement Raw sensor value
     * @return Filtered estimate
     */
    public double update(double measurement) {
        // Predict
        // estimate stays the same (assuming no control input)
        errorCovariance += processNoise;
        
        // Update
        double kalmanGain = errorCovariance / (errorCovariance + measurementNoise);
        estimate = estimate + kalmanGain * (measurement - estimate);
        errorCovariance = (1 - kalmanGain) * errorCovariance;
        
        return estimate;
    }
    
    /**
     * Predict step only (no measurement available).
     */
    public double predict() {
        errorCovariance += processNoise;
        return estimate;
    }
    
    // ==================== 2D (POSITION + VELOCITY) UPDATE ====================
    
    /**
     * Update filter with position measurement, estimating velocity.
     * 
     * @param positionMeasurement Measured position
     * @param dt                  Time step in seconds
     * @return Filtered position
     */
    public double updateWithVelocity(double positionMeasurement, double dt) {
        if (!trackVelocity) {
            return update(positionMeasurement);
        }
        
        // Predict: x = x + v*dt, v = v
        estimate += velocityEstimate * dt;
        
        // Update covariance
        positionVariance += 2 * dt * posVelCovariance + dt * dt * velocityVariance + processNoise;
        posVelCovariance += dt * velocityVariance;
        velocityVariance += processNoise * 0.1; // Velocity process noise
        
        // Update with measurement
        double innovation = positionMeasurement - estimate;
        double innovationCovariance = positionVariance + measurementNoise;
        
        double kPos = positionVariance / innovationCovariance;
        double kVel = posVelCovariance / innovationCovariance;
        
        estimate += kPos * innovation;
        velocityEstimate += kVel * innovation;
        
        positionVariance *= (1 - kPos);
        posVelCovariance *= (1 - kPos);
        velocityVariance -= kVel * posVelCovariance;
        
        return estimate;
    }
    
    // ==================== CONFIGURATION ====================
    
    public KalmanFilter setProcessNoise(double q) {
        this.processNoise = q;
        return this;
    }
    
    public KalmanFilter setMeasurementNoise(double r) {
        this.measurementNoise = r;
        return this;
    }
    
    /**
     * Set initial state estimate.
     */
    public KalmanFilter setInitial(double estimate) {
        this.estimate = estimate;
        return this;
    }
    
    /**
     * Reset filter state.
     */
    public void reset() {
        estimate = 0;
        errorCovariance = 1;
        velocityEstimate = 0;
        positionVariance = 1;
        velocityVariance = 1;
        posVelCovariance = 0;
    }
    
    public void reset(double initialEstimate) {
        reset();
        this.estimate = initialEstimate;
    }
    
    // ==================== GETTERS ====================
    
    public double getEstimate() { return estimate; }
    public double getPosition() { return estimate; }
    public double getVelocity() { return velocityEstimate; }
    public double getUncertainty() { return Math.sqrt(errorCovariance); }
    public double getKalmanGain() { return errorCovariance / (errorCovariance + measurementNoise); }
    
    @Override
    public String toString() {
        return String.format("Kalman(x=%.4f, P=%.4f, K=%.3f)", 
            estimate, errorCovariance, getKalmanGain());
    }
}



