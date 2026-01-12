package com.onetouch.robot;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Responder;
import com.onetouch.core.TopicRegistry;
import com.onetouch.discovery.Discovery;
import com.onetouch.proto.DriveState;

/**
 * Main service that runs on the Jetson.
 * 
 * <p>This is the entry point for the robot service. It:
 * <ul>
 *   <li>Loads configuration from file</li>
 *   <li>Creates motor controllers and sensors</li>
 *   <li>Publishes status and telemetry topics</li>
 *   <li>Handles discovery for auto-detection</li>
 *   <li>Responds to remote commands</li>
 *   <li>Runs forever with health monitoring</li>
 * </ul>
 * 
 * <p>Run with:
 * <pre>
 * java -jar onetouch-robot.jar [--config /path/to/config]
 * java -jar onetouch-robot.jar --mock  # For testing without hardware
 * </pre>
 */
public class JetsonService {
    
    private static final Logger log = LoggerFactory.getLogger(JetsonService.class);
    
    private static final String DEFAULT_CONFIG = "/opt/onetouch/config/onetouch.conf";
    private static final String BANNER = """
        
         ██████╗ ███╗   ██╗███████╗████████╗ ██████╗ ██╗   ██╗ ██████╗██╗  ██╗
        ██╔═══██╗████╗  ██║██╔════╝╚══██╔══╝██╔═══██╗██║   ██║██╔════╝██║  ██║
        ██║   ██║██╔██╗ ██║█████╗     ██║   ██║   ██║██║   ██║██║     ███████║
        ██║   ██║██║╚██╗██║██╔══╝     ██║   ██║   ██║██║   ██║██║     ██╔══██║
        ╚██████╔╝██║ ╚████║███████╗   ██║   ╚██████╔╝╚██████╔╝╚██████╗██║  ██║
         ╚═════╝ ╚═╝  ╚═══╝╚══════╝   ╚═╝    ╚═════╝  ╚═════╝  ╚═════╝╚═╝  ╚═╝
                                                              Jetson Robot Service
        """;
    
    // Configuration
    private final ServiceConfig config;
    private final boolean mockMode;
    
    // Core context
    private final OneTouchContext ctx;
    
    // Components
    private DriveRobot driveRobot;
    private Discovery discovery;
    private Publisher statusPublisher;
    private Responder commandResponder;
    private TopicRegistry topics;
    
    // Status
    private final Instant startTime = Instant.now();
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final ScheduledExecutorService statusLoop;
    
    // Stats
    private long commandsReceived = 0;
    private long telemetryPublished = 0;
    private long errors = 0;
    
    public JetsonService(ServiceConfig config, boolean mockMode) {
        this.config = config;
        this.mockMode = mockMode;
        this.ctx = OneTouchContext.create();
        this.statusLoop = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "status-loop");
            t.setDaemon(true);
            return t;
        });
    }
    
    /**
     * Start the service.
     */
    public void start() {
        if (!running.compareAndSet(false, true)) {
            log.warn("Service already running");
            return;
        }
        
        log.info("Starting OneTouch Jetson Service...");
        log.info("Robot name: {}", config.robotName);
        log.info("Mode: {}", mockMode ? "MOCK (no hardware)" : "PRODUCTION");
        
        try {
            // 1. Create drive robot
            createDriveRobot();
            
            // 2. Setup status publisher
            setupStatusPublisher();
            
            // 3. Setup topic registry
            setupTopicRegistry();
            
            // 4. Setup discovery (advertises topics)
            setupDiscovery();
            
            // 5. Start status reporting loop
            startStatusLoop();
            
            // 6. Setup shutdown hook
            Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "shutdown-hook"));
            
            log.info("");
            log.info("==========================================");
            log.info("  {} Service READY", config.robotName);
            log.info("==========================================");
            log.info("  Telemetry: tcp://*:{}", config.telemetryPort);
            log.info("  Commands:  tcp://*:{}", config.commandPort);
            log.info("  Status:    tcp://*:{}", config.statusPort);
            log.info("  Discovery: UDP {}", config.discoveryPort);
            log.info("==========================================");
            log.info("");
            
        } catch (Exception e) {
            log.error("Failed to start service", e);
            running.set(false);
            throw new RuntimeException("Service startup failed", e);
        }
    }
    
    private void createDriveRobot() {
        log.info("Creating drive robot...");
        
        // Build the robot - same config, just toggle mock mode
        driveRobot = DriveRobot.connect(config.leftArduinoHost, config.rightArduinoHost)
            .name(config.robotName)
            .ports(config.leftArduinoPort, config.rightArduinoPort)
            .wheels(config.trackWidth, config.wheelRadius)
            .maxSpeed(config.maxLinearVelocity, config.maxAngularVelocity)
            .controlHz(config.controlLoopHz)
            .telemetryPort(config.telemetryPort)
            .commandPort(config.commandPort)
            .mock(mockMode)  // Enable mock mode if requested
            .go();
        
        if (mockMode) {
            log.info("Drive robot created in MOCK mode (no hardware)");
        } else {
            log.info("Drive robot connected to Arduinos: {}:{}, {}:{}", 
                config.leftArduinoHost, config.leftArduinoPort,
                config.rightArduinoHost, config.rightArduinoPort);
        }
        
        // Add telemetry callback for stats
        driveRobot.onTelemetry(t -> {
            telemetryPublished++;
            if (t.getState() == DriveState.DRIVE_ERROR) {
                errors++;
            }
        });
    }
    
    private void setupStatusPublisher() {
        log.info("Setting up status publisher on port {}...", config.statusPort);
        
        statusPublisher = ctx.publisher("status")
            .bind(String.format("tcp://*:%d", config.statusPort));
    }
    
    private void setupTopicRegistry() {
        // Register all topics this robot publishes
        // Topics are automatically prefixed with robot ID
        topics = new TopicRegistry(config.robotName);
        
        // Core telemetry
        topics.register("telemetry", "proto:DriveTelemetry,rate:50");
        topics.register("status", "type:json,rate:0.1");
        
        // Motor topics (for future expansion)
        topics.register("motor/left/feedback", "proto:WheelFeedback,rate:50");
        topics.register("motor/right/feedback", "proto:WheelFeedback,rate:50");
        
        // Add more as needed:
        // topics.register("sensor/imu", "proto:ImuData,rate:100");
        // topics.register("sensor/camera/detections", "type:json,rate:10");
        
        log.info("📋 Registered {} topics under '{}'", topics.all().size(), config.robotName);
    }
    
    private void setupDiscovery() {
        log.info("Setting up discovery on port {}...", config.discoveryPort);
        
        discovery = Discovery.create(ctx, config.robotName)
            .port(config.discoveryPort)
            .header("service", "drive-robot")
            .header("version", "1.0.0")
            .header("telemetry-port", String.valueOf(config.telemetryPort))
            .header("command-port", String.valueOf(config.commandPort))
            .header("status-port", String.valueOf(config.statusPort))
            .header("mock-mode", String.valueOf(mockMode))
            .header("topics", topics.toHeaderValue())  // Advertise all topics
            .onPeerEnter(peer -> {
                log.info("Peer discovered: {} at {}", peer.name(), peer.address());
            })
            .onPeerExit(peer -> {
                log.info("Peer lost: {}", peer.name());
            })
            .start();
    }
    
    private void startStatusLoop() {
        // Print status every 10 seconds
        statusLoop.scheduleAtFixedRate(() -> {
            try {
                printStatus();
                publishStatus();
            } catch (Exception e) {
                log.error("Status loop error", e);
            }
        }, 10, 10, TimeUnit.SECONDS);
    }
    
    private void printStatus() {
        Duration uptime = Duration.between(startTime, Instant.now());
        String uptimeStr = String.format("%dd %02d:%02d:%02d",
            uptime.toDays(),
            uptime.toHoursPart(),
            uptime.toMinutesPart(),
            uptime.toSecondsPart());
        
        String state = driveRobot.isEstopped() ? "E-STOP" :
                       driveRobot.isEnabled() ? "ENABLED" : "DISABLED";
        
        var pos = driveRobot.getState()
            .map(s -> String.format("(%.2f, %.2f) %.1f°", s.x(), s.y(), Math.toDegrees(s.theta())))
            .orElse("(unknown)");
        
        log.info("STATUS | {} | Uptime: {} | Pos: {} | Cmds: {} | Telem: {} | Errors: {} | Peers: {}",
            state, uptimeStr, pos, commandsReceived, telemetryPublished, errors,
            discovery.getPeers().size());
    }
    
    private void publishStatus() {
        Duration uptime = Duration.between(startTime, Instant.now());
        
        String json = String.format(
            "{\"robot\":\"%s\",\"uptime_sec\":%d,\"state\":\"%s\",\"enabled\":%b,\"estop\":%b," +
            "\"commands\":%d,\"telemetry\":%d,\"errors\":%d,\"peers\":%d,\"mock\":%b}",
            config.robotName,
            uptime.toSeconds(),
            driveRobot.isEstopped() ? "ESTOP" : driveRobot.isEnabled() ? "RUNNING" : "IDLE",
            driveRobot.isEnabled(),
            driveRobot.isEstopped(),
            commandsReceived,
            telemetryPublished,
            errors,
            discovery.getPeers().size(),
            mockMode
        );
        
        statusPublisher.send("status", json.getBytes());
    }
    
    /**
     * Run the service (blocks forever).
     */
    public void run() {
        while (running.get()) {
            try {
                Thread.sleep(1000);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
    
    /**
     * Shutdown the service gracefully.
     */
    public void shutdown() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        
        log.info("Shutting down OneTouch Jetson Service...");
        
        statusLoop.shutdown();
        
        if (driveRobot != null) {
            driveRobot.stop();
            driveRobot.close();
        }
        
        if (discovery != null) {
            discovery.close();
        }
        
        ctx.close();
        
        log.info("Goodbye!");
    }
    
    // ==================== MAIN ====================
    
    public static void main(String[] args) {
        System.out.println(BANNER);
        
        // Parse arguments
        String configPath = DEFAULT_CONFIG;
        boolean mockMode = false;
        
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--config", "-c" -> {
                    if (i + 1 < args.length) configPath = args[++i];
                }
                case "--mock", "-m" -> mockMode = true;
                case "--help", "-h" -> {
                    printHelp();
                    return;
                }
            }
        }
        
        // Load configuration
        ServiceConfig config;
        if (Files.exists(Path.of(configPath))) {
            log.info("Loading config from: {}", configPath);
            config = ServiceConfig.load(configPath);
        } else {
            log.warn("Config not found at {}, using defaults", configPath);
            config = ServiceConfig.defaults();
        }
        
        // Create and run service
        JetsonService service = new JetsonService(config, mockMode);
        service.start();
        service.run();
    }
    
    private static void printHelp() {
        System.out.println("""
            OneTouch Jetson Robot Service
            
            Usage: java -jar onetouch-robot.jar [options]
            
            Options:
              --config, -c <path>   Path to config file (default: /opt/onetouch/config/onetouch.conf)
              --mock, -m            Run in mock mode (no hardware)
              --help, -h            Show this help
            
            Examples:
              java -jar onetouch-robot.jar                      # Production mode
              java -jar onetouch-robot.jar --mock               # Test without hardware
              java -jar onetouch-robot.jar -c /etc/robot.conf   # Custom config
            """);
    }
    
    // ==================== CONFIG ====================
    
    /**
     * Service configuration loaded from file.
     */
    public static class ServiceConfig {
        public String robotName = "jetson-robot";
        
        // Arduino connections
        public String leftArduinoHost = "192.168.1.101";
        public int leftArduinoPort = 5000;
        public String rightArduinoHost = "192.168.1.102";
        public int rightArduinoPort = 5001;
        
        // Network ports
        public int telemetryPort = 5580;
        public int commandPort = 5581;
        public int statusPort = 5582;
        public int discoveryPort = 5670;
        public int aiServerPort = 5570;
        
        // Wheel config
        public float trackWidth = 0.4f;
        public float wheelRadius = 0.08f;
        
        // Speed limits
        public float maxLinearVelocity = 1.5f;
        public float maxAngularVelocity = 2.0f;
        
        // Control
        public int controlLoopHz = 50;
        
        // SLAM
        public boolean slamEnabled = false;
        public String slamHost = "localhost";
        public int slamPosePort = 5700;
        
        public static ServiceConfig defaults() {
            return new ServiceConfig();
        }
        
        public static ServiceConfig load(String path) {
            ServiceConfig config = new ServiceConfig();
            Properties props = new Properties();
            
            try (FileInputStream fis = new FileInputStream(path)) {
                props.load(fis);
                
                config.robotName = props.getProperty("ROBOT_NAME", config.robotName);
                
                config.leftArduinoHost = props.getProperty("LEFT_ARDUINO_HOST", config.leftArduinoHost);
                config.leftArduinoPort = Integer.parseInt(props.getProperty("LEFT_ARDUINO_PORT", String.valueOf(config.leftArduinoPort)));
                config.rightArduinoHost = props.getProperty("RIGHT_ARDUINO_HOST", config.rightArduinoHost);
                config.rightArduinoPort = Integer.parseInt(props.getProperty("RIGHT_ARDUINO_PORT", String.valueOf(config.rightArduinoPort)));
                
                config.telemetryPort = Integer.parseInt(props.getProperty("TELEMETRY_PORT", String.valueOf(config.telemetryPort)));
                config.commandPort = Integer.parseInt(props.getProperty("COMMAND_PORT", String.valueOf(config.commandPort)));
                config.statusPort = Integer.parseInt(props.getProperty("STATUS_PORT", "5582"));
                config.discoveryPort = Integer.parseInt(props.getProperty("DISCOVERY_PORT", String.valueOf(config.discoveryPort)));
                config.aiServerPort = Integer.parseInt(props.getProperty("AI_SERVER_PORT", String.valueOf(config.aiServerPort)));
                
                config.trackWidth = Float.parseFloat(props.getProperty("TRACK_WIDTH", String.valueOf(config.trackWidth)));
                config.wheelRadius = Float.parseFloat(props.getProperty("WHEEL_RADIUS", String.valueOf(config.wheelRadius)));
                
                config.maxLinearVelocity = Float.parseFloat(props.getProperty("MAX_LINEAR_VELOCITY", String.valueOf(config.maxLinearVelocity)));
                config.maxAngularVelocity = Float.parseFloat(props.getProperty("MAX_ANGULAR_VELOCITY", String.valueOf(config.maxAngularVelocity)));
                
                config.controlLoopHz = Integer.parseInt(props.getProperty("CONTROL_LOOP_HZ", String.valueOf(config.controlLoopHz)));
                
                config.slamEnabled = Boolean.parseBoolean(props.getProperty("SLAM_ENABLED", String.valueOf(config.slamEnabled)));
                config.slamHost = props.getProperty("SLAM_HOST", config.slamHost);
                config.slamPosePort = Integer.parseInt(props.getProperty("SLAM_POSE_PORT", String.valueOf(config.slamPosePort)));
                
            } catch (IOException e) {
                log.error("Failed to load config from {}: {}", path, e.getMessage());
            }
            
            return config;
        }
    }
}

