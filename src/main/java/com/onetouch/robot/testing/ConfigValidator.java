package com.onetouch.robot.testing;

import com.onetouch.robot.DriveConfig;
import com.onetouch.robot.DriveRobot;

import java.util.ArrayList;
import java.util.List;

/**
 * Validates DriveConfig settings before deployment.
 * 
 * Checks:
 *   - Physical parameters are realistic
 *   - Speed limits are safe
 *   - Network settings are valid
 *   - Control loop rate is appropriate
 * 
 * Run:
 *   ./gradlew run -PmainClass=com.onetouch.robot.testing.ConfigValidator
 */
public class ConfigValidator {
    
    private final List<String> errors = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private final List<String> info = new ArrayList<>();
    
    public static void main(String[] args) {
        System.out.println("╔══════════════════════════════════════════════════════════════╗");
        System.out.println("║              Configuration Validator                         ║");
        System.out.println("╚══════════════════════════════════════════════════════════════╝");
        System.out.println();
        
        // Validate a sample config
        DriveConfig config = DriveConfig.create("test-robot")
            .trackWidth(0.4f)
            .wheelRadius(0.08f)
            .maxWheelRps(10f)
            .maxLinearSpeed(2.0f)
            .maxAngularSpeed(3.0f)
            .leftArduino("192.168.1.101", 5000)
            .rightArduino("192.168.1.102", 5000)
            .controlLoopHz(50)
            .build();
        
        ConfigValidator validator = new ConfigValidator();
        validator.validate(config);
        validator.printResults();
        
        // Also validate presets
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println("Validating Wheel Presets");
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        
        for (DriveRobot.WheelPreset preset : DriveRobot.WheelPreset.values()) {
            ConfigValidator presetValidator = new ConfigValidator();
            DriveConfig presetConfig = DriveConfig.create(preset.name())
                .trackWidth(preset.trackWidth)
                .wheelRadius(preset.wheelRadius)
                .build();
            presetValidator.validatePhysical(presetConfig);
            
            if (presetValidator.errors.isEmpty() && presetValidator.warnings.isEmpty()) {
                System.out.printf("  ✅ %s (track=%.2fm, radius=%.3fm)%n", 
                    preset.name(), preset.trackWidth, preset.wheelRadius);
            } else {
                System.out.printf("  ❌ %s: %s%n", preset.name(), 
                    presetValidator.errors.isEmpty() ? presetValidator.warnings.get(0) : presetValidator.errors.get(0));
            }
        }
    }
    
    public void validate(DriveConfig config) {
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println("Configuration: " + config.name());
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        
        validatePhysical(config);
        validateSpeeds(config);
        validateNetwork(config);
        validateControl(config);
        validateKinematics(config);
    }
    
    private void validatePhysical(DriveConfig config) {
        System.out.println("\n[Physical Parameters]");
        
        // Track width
        float trackWidth = config.trackWidth();
        System.out.printf("  Track width: %.3f m%n", trackWidth);
        if (trackWidth < 0.1f) {
            error("Track width too small (< 10cm)");
        } else if (trackWidth < 0.2f) {
            warn("Track width is small - robot may be unstable");
        } else if (trackWidth > 2.0f) {
            warn("Track width very large (> 2m) - is this correct?");
        } else {
            info("Track width OK");
        }
        
        // Wheel radius
        float wheelRadius = config.wheelRadius();
        System.out.printf("  Wheel radius: %.3f m (diameter: %.3f m / %.1f in)%n", 
            wheelRadius, wheelRadius * 2, wheelRadius * 2 * 39.37f);
        if (wheelRadius < 0.02f) {
            error("Wheel radius too small (< 2cm)");
        } else if (wheelRadius < 0.04f) {
            warn("Small wheels - may struggle on rough terrain");
        } else if (wheelRadius > 0.3f) {
            warn("Large wheels (> 30cm radius) - is this correct?");
        } else {
            info("Wheel radius OK");
        }
        
        // Wheel to track ratio
        float ratio = wheelRadius / trackWidth;
        System.out.printf("  Wheel/Track ratio: %.2f%n", ratio);
        if (ratio > 0.5f) {
            warn("Wheels large relative to track - unusual geometry");
        }
        
        // Gear ratio
        float gearRatio = config.gearRatio();
        System.out.printf("  Gear ratio: %.2f:1%n", gearRatio);
        if (gearRatio < 0.1f || gearRatio > 100f) {
            error("Gear ratio seems unrealistic");
        } else if (gearRatio != 1.0f) {
            info("Using geared motor (ratio " + gearRatio + ":1)");
        }
    }
    
    private void validateSpeeds(DriveConfig config) {
        System.out.println("\n[Speed Limits]");
        
        float maxLinear = config.maxLinearSpeed();
        float maxAngular = config.maxAngularSpeed();
        float maxWheelRps = config.maxWheelRps();
        
        System.out.printf("  Max linear: %.2f m/s (%.1f km/h)%n", maxLinear, maxLinear * 3.6f);
        System.out.printf("  Max angular: %.2f rad/s (%.1f deg/s)%n", maxAngular, Math.toDegrees(maxAngular));
        System.out.printf("  Max wheel RPS: %.1f (%.0f RPM)%n", maxWheelRps, maxWheelRps * 60);
        
        if (maxLinear > 5.0f) {
            warn("Max linear speed very high (> 5 m/s = 18 km/h)");
        } else if (maxLinear > 2.0f) {
            info("Fast robot - ensure safety systems are in place");
        }
        
        if (maxAngular > 6.28f) {
            warn("Angular speed > 1 revolution/sec - may be hard to control");
        }
        
        // Check if wheel RPS supports max linear speed
        float wheelCircumference = 2 * (float)Math.PI * config.wheelRadius();
        float requiredRps = maxLinear / wheelCircumference * config.gearRatio();
        System.out.printf("  Required wheel RPS for max linear: %.1f%n", requiredRps);
        
        if (requiredRps > maxWheelRps) {
            warn(String.format("Max wheel RPS (%.1f) may limit linear speed to %.2f m/s", 
                maxWheelRps, maxWheelRps / config.gearRatio() * wheelCircumference));
        } else {
            info("Wheel RPS sufficient for max linear speed");
        }
    }
    
    private void validateNetwork(DriveConfig config) {
        System.out.println("\n[Network Settings]");
        
        String leftHost = config.leftArduinoHost();
        String rightHost = config.rightArduinoHost();
        int leftPort = config.leftArduinoPort();
        int rightPort = config.rightArduinoPort();
        
        System.out.printf("  Left Arduino: %s:%d%n", leftHost, leftPort);
        System.out.printf("  Right Arduino: %s:%d%n", rightHost, rightPort);
        System.out.printf("  Command port: %d%n", config.commandPort());
        System.out.printf("  Telemetry port: %d%n", config.telemetryPort());
        
        // Check for localhost
        if (leftHost.equals("localhost") || leftHost.equals("127.0.0.1")) {
            info("Left Arduino on localhost (testing mode)");
        }
        if (rightHost.equals("localhost") || rightHost.equals("127.0.0.1")) {
            info("Right Arduino on localhost (testing mode)");
        }
        
        // Check for same host different port (testing)
        if (leftHost.equals(rightHost) && leftPort != rightPort) {
            info("Same host, different ports (localhost testing mode)");
        }
        
        // Check for same host same port (error)
        if (leftHost.equals(rightHost) && leftPort == rightPort) {
            error("Left and right Arduino have same address - will conflict!");
        }
        
        // Port range check
        if (leftPort < 1024 || rightPort < 1024) {
            warn("Using privileged port (< 1024) - may need root");
        }
        
        // Timeout
        long timeout = config.commandTimeout().toMillis();
        System.out.printf("  Command timeout: %d ms%n", timeout);
        if (timeout < 10) {
            error("Timeout too short (< 10ms)");
        } else if (timeout > 500) {
            warn("Timeout long (> 500ms) - may feel sluggish");
        } else {
            info("Timeout OK");
        }
    }
    
    private void validateControl(DriveConfig config) {
        System.out.println("\n[Control Loop]");
        
        int hz = config.controlLoopHz();
        System.out.printf("  Loop rate: %d Hz (%.1f ms period)%n", hz, 1000.0 / hz);
        
        if (hz < 10) {
            error("Control rate too slow (< 10Hz)");
        } else if (hz < 30) {
            warn("Control rate low - may feel laggy");
        } else if (hz > 200) {
            warn("Control rate very high - may stress network");
        } else {
            info("Control rate OK");
        }
        
        // Check timeout vs control period
        long timeout = config.commandTimeout().toMillis();
        long period = 1000 / hz;
        if (timeout > period) {
            warn(String.format("Timeout (%dms) > control period (%dms) - commands may queue", timeout, period));
        }
    }
    
    private void validateKinematics(DriveConfig config) {
        System.out.println("\n[Kinematics Check]");
        
        // Test forward
        float[] fwd = config.velocityToWheelRps(1.0f, 0);
        System.out.printf("  1 m/s forward → L=%.2f R=%.2f RPS%n", fwd[0], fwd[1]);
        if (Math.abs(fwd[0] - fwd[1]) > 0.01f) {
            error("Forward motion should have equal wheel speeds");
        }
        
        // Test turn
        float[] turn = config.velocityToWheelRps(0, 1.0f);
        System.out.printf("  1 rad/s turn → L=%.2f R=%.2f RPS%n", turn[0], turn[1]);
        if (Math.abs(turn[0] + turn[1]) > 0.01f) {
            error("Turn in place should have opposite wheel speeds");
        }
        
        // Roundtrip
        float[] back = config.wheelRpsToVelocity(fwd[0], fwd[1]);
        if (Math.abs(back[0] - 1.0f) > 0.01f || Math.abs(back[1]) > 0.01f) {
            error("Kinematics roundtrip failed");
        } else {
            info("Kinematics roundtrip OK");
        }
    }
    
    private void error(String msg) {
        errors.add(msg);
        System.out.println("    ❌ " + msg);
    }
    
    private void warn(String msg) {
        warnings.add(msg);
        System.out.println("    ⚠️ " + msg);
    }
    
    private void info(String msg) {
        info.add(msg);
        System.out.println("    ✅ " + msg);
    }
    
    private void printResults() {
        System.out.println("\n━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.println("Summary");
        System.out.println("━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━━");
        System.out.printf("  Errors:   %d%n", errors.size());
        System.out.printf("  Warnings: %d%n", warnings.size());
        System.out.printf("  Passed:   %d%n", info.size());
        
        if (errors.isEmpty() && warnings.isEmpty()) {
            System.out.println("\n✅ Configuration looks good!");
        } else if (errors.isEmpty()) {
            System.out.println("\n⚠️ Configuration OK with warnings");
        } else {
            System.out.println("\n❌ Configuration has errors - fix before deploying");
        }
    }
}



