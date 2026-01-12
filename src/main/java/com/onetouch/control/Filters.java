package com.onetouch.control;

/**
 * Collection of signal filters for sensor data processing.
 * 
 * <h2>Available Filters</h2>
 * <ul>
 *   <li>{@link LowPass} - Smooths noisy signals</li>
 *   <li>{@link HighPass} - Removes DC offset/drift</li>
 *   <li>{@link MovingAverage} - Simple averaging window</li>
 *   <li>{@link ExponentialMovingAverage} - Weighted recent values</li>
 *   <li>{@link MedianFilter} - Removes outliers</li>
 *   <li>{@link SlewRateLimiter} - Limits rate of change</li>
 *   <li>{@link Deadband} - Ignores small values</li>
 *   <li>{@link Clamp} - Limits range</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Chain filters
 * var filter = Filters.chain(
 *     new Filters.Deadband(0.05),
 *     new Filters.LowPass(0.2),
 *     new Filters.Clamp(-1, 1)
 * );
 * 
 * double output = filter.apply(rawInput);
 * }</pre>
 */
public final class Filters {
    
    private Filters() {}
    
    /**
     * Base interface for all filters.
     */
    @FunctionalInterface
    public interface Filter {
        double apply(double input);
        
        default Filter then(Filter next) {
            return input -> next.apply(this.apply(input));
        }
    }
    
    /**
     * Chain multiple filters together.
     */
    public static Filter chain(Filter... filters) {
        return input -> {
            double value = input;
            for (Filter f : filters) {
                value = f.apply(value);
            }
            return value;
        };
    }
    
    // ==================== LOW-PASS FILTER ====================
    
    /**
     * First-order low-pass filter (exponential smoothing).
     * 
     * <p>Higher alpha = less smoothing (faster response).
     * Lower alpha = more smoothing (slower response).
     */
    public static class LowPass implements Filter {
        private final double alpha;
        private double prevOutput = 0;
        private boolean initialized = false;
        
        /**
         * @param alpha Smoothing factor (0-1). Typical: 0.1-0.3
         */
        public LowPass(double alpha) {
            this.alpha = clamp(alpha, 0.001, 1.0);
        }
        
        /**
         * Create from cutoff frequency.
         * @param cutoffHz Cutoff frequency in Hz
         * @param sampleHz Sample rate in Hz
         */
        public static LowPass fromCutoff(double cutoffHz, double sampleHz) {
            double rc = 1.0 / (2.0 * Math.PI * cutoffHz);
            double dt = 1.0 / sampleHz;
            double alpha = dt / (rc + dt);
            return new LowPass(alpha);
        }
        
        @Override
        public double apply(double input) {
            if (!initialized) {
                prevOutput = input;
                initialized = true;
                return input;
            }
            prevOutput = alpha * input + (1 - alpha) * prevOutput;
            return prevOutput;
        }
        
        public void reset() {
            initialized = false;
            prevOutput = 0;
        }
        
        public void reset(double value) {
            prevOutput = value;
            initialized = true;
        }
    }
    
    // ==================== HIGH-PASS FILTER ====================
    
    /**
     * First-order high-pass filter (removes DC offset/drift).
     */
    public static class HighPass implements Filter {
        private final double alpha;
        private double prevInput = 0;
        private double prevOutput = 0;
        private boolean initialized = false;
        
        /**
         * @param alpha Filter coefficient (0-1). Higher = faster response
         */
        public HighPass(double alpha) {
            this.alpha = clamp(alpha, 0.001, 1.0);
        }
        
        @Override
        public double apply(double input) {
            if (!initialized) {
                prevInput = input;
                initialized = true;
                return 0;
            }
            prevOutput = alpha * (prevOutput + input - prevInput);
            prevInput = input;
            return prevOutput;
        }
        
        public void reset() {
            initialized = false;
            prevInput = 0;
            prevOutput = 0;
        }
    }
    
    // ==================== MOVING AVERAGE ====================
    
    /**
     * Simple moving average filter.
     */
    public static class MovingAverage implements Filter {
        private final double[] buffer;
        private int index = 0;
        private double sum = 0;
        private int count = 0;
        
        /**
         * @param windowSize Number of samples to average
         */
        public MovingAverage(int windowSize) {
            this.buffer = new double[windowSize];
        }
        
        @Override
        public double apply(double input) {
            sum -= buffer[index];
            buffer[index] = input;
            sum += input;
            index = (index + 1) % buffer.length;
            count = Math.min(count + 1, buffer.length);
            return sum / count;
        }
        
        public void reset() {
            java.util.Arrays.fill(buffer, 0);
            index = 0;
            sum = 0;
            count = 0;
        }
    }
    
    // ==================== EXPONENTIAL MOVING AVERAGE ====================
    
    /**
     * Exponential moving average (same as LowPass but different interface).
     */
    public static class ExponentialMovingAverage implements Filter {
        private final double alpha;
        private double ema = 0;
        private boolean initialized = false;
        
        /**
         * @param span Equivalent to pandas EMA span. alpha = 2/(span+1)
         */
        public ExponentialMovingAverage(int span) {
            this.alpha = 2.0 / (span + 1);
        }
        
        public ExponentialMovingAverage(double alpha) {
            this.alpha = alpha;
        }
        
        @Override
        public double apply(double input) {
            if (!initialized) {
                ema = input;
                initialized = true;
            } else {
                ema = alpha * input + (1 - alpha) * ema;
            }
            return ema;
        }
        
        public void reset() {
            ema = 0;
            initialized = false;
        }
    }
    
    // ==================== MEDIAN FILTER ====================
    
    /**
     * Median filter for removing outliers/spikes.
     */
    public static class MedianFilter implements Filter {
        private final double[] buffer;
        private final double[] sorted;
        private int index = 0;
        private int count = 0;
        
        /**
         * @param windowSize Must be odd for true median
         */
        public MedianFilter(int windowSize) {
            this.buffer = new double[windowSize];
            this.sorted = new double[windowSize];
        }
        
        @Override
        public double apply(double input) {
            buffer[index] = input;
            index = (index + 1) % buffer.length;
            count = Math.min(count + 1, buffer.length);
            
            // Copy and sort
            System.arraycopy(buffer, 0, sorted, 0, count);
            java.util.Arrays.sort(sorted, 0, count);
            
            return sorted[count / 2];
        }
        
        public void reset() {
            java.util.Arrays.fill(buffer, 0);
            index = 0;
            count = 0;
        }
    }
    
    // ==================== SLEW RATE LIMITER ====================
    
    /**
     * Limits the rate of change of a signal (smooth acceleration).
     */
    public static class SlewRateLimiter implements Filter {
        private final double maxRatePerSec;
        private double prevValue = 0;
        private long prevTime = 0;
        private boolean initialized = false;
        
        /**
         * @param maxRatePerSecond Maximum change per second
         */
        public SlewRateLimiter(double maxRatePerSecond) {
            this.maxRatePerSec = maxRatePerSecond;
        }
        
        @Override
        public double apply(double input) {
            long now = System.nanoTime();
            
            if (!initialized) {
                prevValue = input;
                prevTime = now;
                initialized = true;
                return input;
            }
            
            double dt = (now - prevTime) / 1e9;
            prevTime = now;
            
            double maxChange = maxRatePerSec * dt;
            double change = input - prevValue;
            change = clamp(change, -maxChange, maxChange);
            
            prevValue += change;
            return prevValue;
        }
        
        /**
         * Apply with explicit dt (for testing or when time is managed externally).
         */
        public double apply(double input, double dt) {
            if (!initialized) {
                prevValue = input;
                initialized = true;
                return input;
            }
            
            double maxChange = maxRatePerSec * dt;
            double change = input - prevValue;
            change = clamp(change, -maxChange, maxChange);
            
            prevValue += change;
            return prevValue;
        }
        
        public void reset() {
            prevValue = 0;
            prevTime = 0;
            initialized = false;
        }
        
        public void reset(double value) {
            prevValue = value;
            prevTime = System.nanoTime();
            initialized = true;
        }
    }
    
    // ==================== DEADBAND ====================
    
    /**
     * Ignores small values around zero.
     */
    public static class Deadband implements Filter {
        private final double threshold;
        private final boolean rescale;
        
        /**
         * @param threshold Values with abs < threshold become 0
         */
        public Deadband(double threshold) {
            this(threshold, true);
        }
        
        /**
         * @param threshold Values with abs < threshold become 0
         * @param rescale   If true, rescales output to maintain full range
         */
        public Deadband(double threshold, boolean rescale) {
            this.threshold = Math.abs(threshold);
            this.rescale = rescale;
        }
        
        @Override
        public double apply(double input) {
            if (Math.abs(input) < threshold) {
                return 0;
            }
            if (rescale) {
                double sign = Math.signum(input);
                return sign * (Math.abs(input) - threshold) / (1 - threshold);
            }
            return input;
        }
    }
    
    // ==================== CLAMP ====================
    
    /**
     * Limits value to a range.
     */
    public static class Clamp implements Filter {
        private final double min;
        private final double max;
        
        public Clamp(double min, double max) {
            this.min = min;
            this.max = max;
        }
        
        public static Clamp symmetric(double magnitude) {
            return new Clamp(-magnitude, magnitude);
        }
        
        @Override
        public double apply(double input) {
            return Filters.clamp(input, min, max);
        }
    }
    
    // ==================== DERIVATIVE ====================
    
    /**
     * Calculates derivative (rate of change).
     */
    public static class Derivative implements Filter {
        private double prevValue = 0;
        private long prevTime = 0;
        private boolean initialized = false;
        
        @Override
        public double apply(double input) {
            long now = System.nanoTime();
            
            if (!initialized) {
                prevValue = input;
                prevTime = now;
                initialized = true;
                return 0;
            }
            
            double dt = (now - prevTime) / 1e9;
            prevTime = now;
            
            double derivative = dt > 0 ? (input - prevValue) / dt : 0;
            prevValue = input;
            
            return derivative;
        }
        
        public double apply(double input, double dt) {
            if (!initialized) {
                prevValue = input;
                initialized = true;
                return 0;
            }
            
            double derivative = dt > 0 ? (input - prevValue) / dt : 0;
            prevValue = input;
            
            return derivative;
        }
        
        public void reset() {
            initialized = false;
        }
    }
    
    // ==================== INTEGRATOR ====================
    
    /**
     * Integrates signal over time.
     */
    public static class Integrator implements Filter {
        private double integral = 0;
        private final double min;
        private final double max;
        private long prevTime = 0;
        private boolean initialized = false;
        
        public Integrator() {
            this(Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY);
        }
        
        public Integrator(double min, double max) {
            this.min = min;
            this.max = max;
        }
        
        @Override
        public double apply(double input) {
            long now = System.nanoTime();
            
            if (!initialized) {
                prevTime = now;
                initialized = true;
                return integral;
            }
            
            double dt = (now - prevTime) / 1e9;
            prevTime = now;
            
            integral += input * dt;
            integral = clamp(integral, min, max);
            
            return integral;
        }
        
        public double apply(double input, double dt) {
            integral += input * dt;
            integral = clamp(integral, min, max);
            return integral;
        }
        
        public double get() { return integral; }
        
        public void reset() {
            integral = 0;
            initialized = false;
        }
    }
    
    // ==================== UTILITY ====================
    
    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}



