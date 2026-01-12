package com.onetouch.control;

/**
 * Reusable PID Controller with anti-windup and derivative filtering.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Position control
 * var pid = new PIDController(1.0, 0.1, 0.05)
 *     .setOutputLimits(-1.0, 1.0)
 *     .setIntegralLimits(-0.5, 0.5);
 * 
 * // In control loop
 * double output = pid.calculate(setpoint, measurement, dt);
 * 
 * // Velocity control (no D term needed typically)
 * var velPid = PIDController.velocityController(0.5, 0.1);
 * }</pre>
 * 
 * <h2>Features</h2>
 * <ul>
 *   <li>Anti-windup with integral clamping</li>
 *   <li>Derivative on measurement (avoids derivative kick)</li>
 *   <li>Optional low-pass filter on derivative</li>
 *   <li>Continuous input wrapping (for angles)</li>
 *   <li>Feed-forward support</li>
 * </ul>
 */
public class PIDController {
    
    // Gains
    private double kP;
    private double kI;
    private double kD;
    private double kF;  // Feed-forward
    
    // Limits
    private double minOutput = Double.NEGATIVE_INFINITY;
    private double maxOutput = Double.POSITIVE_INFINITY;
    private double minIntegral = Double.NEGATIVE_INFINITY;
    private double maxIntegral = Double.POSITIVE_INFINITY;
    
    // State
    private double integral = 0;
    private double prevError = 0;
    private double prevMeasurement = 0;
    private boolean firstRun = true;
    
    // Options
    private boolean derivativeOnMeasurement = true;  // Avoid derivative kick
    private double derivativeFilterAlpha = 0.1;      // Low-pass on derivative (0 = disabled)
    private double filteredDerivative = 0;
    
    // Continuous input (for angles)
    private boolean continuous = false;
    private double inputMin = -Math.PI;
    private double inputMax = Math.PI;
    
    // Tolerance for "at setpoint" check
    private double tolerance = 0;
    private double velocityTolerance = Double.POSITIVE_INFINITY;
    
    // ==================== CONSTRUCTORS ====================
    
    public PIDController(double kP, double kI, double kD) {
        this.kP = kP;
        this.kI = kI;
        this.kD = kD;
        this.kF = 0;
    }
    
    public PIDController(double kP, double kI, double kD, double kF) {
        this.kP = kP;
        this.kI = kI;
        this.kD = kD;
        this.kF = kF;
    }
    
    /**
     * Create a velocity controller (typically just P + I).
     */
    public static PIDController velocityController(double kP, double kI) {
        return new PIDController(kP, kI, 0);
    }
    
    /**
     * Create a position controller (P + D, light I).
     */
    public static PIDController positionController(double kP, double kD) {
        return new PIDController(kP, 0.01, kD);
    }
    
    /**
     * Create a heading controller for angles with continuous input.
     */
    public static PIDController headingController(double kP, double kD) {
        return new PIDController(kP, 0, kD)
            .setContinuous(-Math.PI, Math.PI);
    }
    
    // ==================== CONFIGURATION ====================
    
    public PIDController setGains(double kP, double kI, double kD) {
        this.kP = kP;
        this.kI = kI;
        this.kD = kD;
        return this;
    }
    
    public PIDController setP(double kP) { this.kP = kP; return this; }
    public PIDController setI(double kI) { this.kI = kI; return this; }
    public PIDController setD(double kD) { this.kD = kD; return this; }
    public PIDController setF(double kF) { this.kF = kF; return this; }
    
    public PIDController setOutputLimits(double min, double max) {
        this.minOutput = min;
        this.maxOutput = max;
        return this;
    }
    
    public PIDController setIntegralLimits(double min, double max) {
        this.minIntegral = min;
        this.maxIntegral = max;
        return this;
    }
    
    /**
     * Enable continuous input for angles (wraps error).
     */
    public PIDController setContinuous(double min, double max) {
        this.continuous = true;
        this.inputMin = min;
        this.inputMax = max;
        return this;
    }
    
    /**
     * Use derivative on measurement instead of error (avoids derivative kick).
     */
    public PIDController setDerivativeOnMeasurement(boolean enable) {
        this.derivativeOnMeasurement = enable;
        return this;
    }
    
    /**
     * Set derivative low-pass filter coefficient (0 = disabled, 0.1-0.3 typical).
     */
    public PIDController setDerivativeFilter(double alpha) {
        this.derivativeFilterAlpha = alpha;
        return this;
    }
    
    /**
     * Set tolerance for atSetpoint() check.
     */
    public PIDController setTolerance(double positionTolerance) {
        this.tolerance = positionTolerance;
        return this;
    }
    
    public PIDController setTolerance(double positionTolerance, double velocityTolerance) {
        this.tolerance = positionTolerance;
        this.velocityTolerance = velocityTolerance;
        return this;
    }
    
    // ==================== CALCULATION ====================
    
    /**
     * Calculate PID output.
     * 
     * @param setpoint    Desired value
     * @param measurement Current value
     * @param dt          Time step in seconds
     * @return Control output
     */
    public double calculate(double setpoint, double measurement, double dt) {
        if (dt <= 0) return 0;
        
        // Calculate error
        double error = setpoint - measurement;
        
        // Handle continuous input (wrap angle)
        if (continuous) {
            error = wrapError(error);
        }
        
        // Proportional term
        double pTerm = kP * error;
        
        // Integral term with anti-windup
        integral += error * dt;
        integral = clamp(integral, minIntegral, maxIntegral);
        double iTerm = kI * integral;
        
        // Derivative term
        double dTerm;
        if (firstRun) {
            dTerm = 0;
            firstRun = false;
        } else if (derivativeOnMeasurement) {
            // Derivative on measurement avoids derivative kick
            double derivative = -(measurement - prevMeasurement) / dt;
            if (derivativeFilterAlpha > 0) {
                filteredDerivative = derivativeFilterAlpha * derivative 
                    + (1 - derivativeFilterAlpha) * filteredDerivative;
                dTerm = kD * filteredDerivative;
            } else {
                dTerm = kD * derivative;
            }
        } else {
            double derivative = (error - prevError) / dt;
            dTerm = kD * derivative;
        }
        
        // Feed-forward term
        double fTerm = kF * setpoint;
        
        // Total output
        double output = pTerm + iTerm + dTerm + fTerm;
        output = clamp(output, minOutput, maxOutput);
        
        // Save state
        prevError = error;
        prevMeasurement = measurement;
        
        return output;
    }
    
    /**
     * Simplified calculate assuming constant dt.
     */
    public double calculate(double setpoint, double measurement) {
        return calculate(setpoint, measurement, 0.02); // Assume 50Hz
    }
    
    /**
     * Check if at setpoint within tolerance.
     */
    public boolean atSetpoint() {
        return Math.abs(prevError) <= tolerance;
    }
    
    /**
     * Reset controller state.
     */
    public void reset() {
        integral = 0;
        prevError = 0;
        prevMeasurement = 0;
        filteredDerivative = 0;
        firstRun = true;
    }
    
    // ==================== GETTERS ====================
    
    public double getError() { return prevError; }
    public double getIntegral() { return integral; }
    public double getP() { return kP; }
    public double getI() { return kI; }
    public double getD() { return kD; }
    public double getF() { return kF; }
    
    // ==================== HELPERS ====================
    
    private double wrapError(double error) {
        double range = inputMax - inputMin;
        while (error > range / 2) error -= range;
        while (error < -range / 2) error += range;
        return error;
    }
    
    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
    
    @Override
    public String toString() {
        return String.format("PID(%.3f, %.3f, %.3f, %.3f) err=%.4f int=%.4f", 
            kP, kI, kD, kF, prevError, integral);
    }
}



