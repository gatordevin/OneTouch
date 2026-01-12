#include <Arduino.h>
#line 1 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
/*
 * OneTouchBridge - High-Performance Motor Controller Node
 * 
 * Implements the OneTouch messaging protocol for embedded systems.
 * Uses binary serialization for microsecond-level latency.
 * 
 * Architecture (following SPECIFICATION.md):
 * ┌─────────────────────────────────────────────────────────────┐
 * │                    NETWORK LAYER                            │
 * │  ┌─────────────┐  ┌─────────────┐  ┌─────────────────────┐ │
 * │  │ Telemetry   │  │  Command    │  │   Discovery         │ │
 * │  │ TCP:5580    │  │  TCP:5581   │  │   UDP:5670          │ │
 * │  │ (PUB)       │  │  (REQ/REP)  │  │   (Multicast)       │ │
 * │  └─────────────┘  └─────────────┘  └─────────────────────┘ │
 * └─────────────────────────────────────────────────────────────┘
 * 
 * Data Flow:
 *   Telemetry: Motor State → Binary Encode → TCP Publish (lossy, 20Hz)
 *   Commands:  TCP Receive → Binary Decode → Execute → Response
 *   Discovery: UDP Broadcast → Binary Beacon (1Hz)
 * 
 * Hardware: Wiznet W5100S-EVB-Pico2
 */

#include <SPI.h>
#include <W5100lwIP.h>
#include <WiFiUdp.h>
#include <WiFiServer.h>
#include <WiFiClient.h>
#include <ArduinoOTA.h>
#include <ODriveUART.h>
#include <pico/unique_id.h>
#include <hardware/watchdog.h>  // RP2040 hardware watchdog

#include "OneTouch.h"
#include "Stats.h"

using namespace OneTouch;

// ==================== GLOBAL STATS ====================
RunningStats stats;
ODriveOpContext odriveOp;

// Last stats print time
unsigned long lastStatsPrint = 0;
const unsigned long STATS_PRINT_INTERVAL = 30000;  // Print every 30 seconds

// ==================== CONFIGURATION ====================

// Network - MAC will be generated from unique chip ID
byte mac[6];
#define ETHERNET_CS 17

// Node identity - will be generated from unique chip ID
char nodeIdBuffer[32];
const char* NODE_ID = nodeIdBuffer;
const char* SERVICE_TYPE = "motor-controller";

// Generate unique MAC and Node ID from Pico's hardware ID
#line 60 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void generateUniqueIdentifiers();
#line 285 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void setup();
#line 341 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void printBanner();
#line 358 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void initializeEthernet();
#line 389 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void initializeOTA();
#line 415 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void initializeODrive();
#line 479 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void loop();
#line 682 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void logDiagnostics(unsigned long now);
#line 769 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void logNetworkError(const char* context, const char* error);
#line 787 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void logSlowLoopDetailed(unsigned long loopTimeMs);
#line 822 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void logSlowLoop(unsigned long loopTimeMs);
#line 832 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void markNetworkSuccess();
#line 838 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void checkNetworkHealth(unsigned long now);
#line 905 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void checkSafetyWatchdogs(unsigned long now);
#line 923 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void emergencyStopMotor(uint8_t eventType);
#line 955 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void feedODriveWatchdog();
#line 960 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void enableODriveWatchdog();
#line 970 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void disableODriveWatchdog();
#line 977 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void receiveJetsonHeartbeat();
#line 988 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void sendDiscoveryBeacon();
#line 1020 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
int countTelemetryClients();
#line 1030 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void acceptTelemetryClients();
#line 1093 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
bool clientLooksHealthy(WiFiClient& client);
#line 1102 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
size_t tcpWriteNonBlocking(WiFiClient& client, const uint8_t* data, size_t len);
#line 1115 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
size_t tcpWriteWithTimeout(WiFiClient& client, const uint8_t* data, size_t len, unsigned long timeoutMs);
#line 1145 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void publishTelemetry();
#line 1164 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void publishHeartbeat();
#line 1195 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void processCommandChannel();
#line 1392 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void processCommandFrame();
#line 1729 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void sendSuccessResponse(uint32_t correlationId, float resultValue, MotorState state);
#line 1771 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
bool testODriveConnection();
#line 1785 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
String odriveReadWithTimeout(unsigned long timeoutMs);
#line 1817 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
String odriveRead(const char* property);
#line 1827 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
bool odriveWriteWithTimeout(const char* cmd, unsigned long timeoutMs);
#line 1874 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void odriveCommandFast(const char* cmd);
#line 1880 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void odriveCommand(const char* cmd);
#line 2117 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
String odriveQuery(const char* query, unsigned long timeoutMs);
#line 2163 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void readODriveTelemetry();
#line 2329 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void applyHubMotorConfig();
#line 2397 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void checkSerialCommands();
#line 2506 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void printStatus();
#line 2571 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void printHelp();
#line 60 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchBridge\\OneTouchBridge.ino"
void generateUniqueIdentifiers() {
    // Get the unique 64-bit board ID from RP2040
    // This is burned into the flash chip at manufacturing
    pico_unique_board_id_t board_id;
    pico_get_unique_board_id(&board_id);
    uint8_t* id = board_id.id;
    
    // Generate MAC address:
    // - First byte: 0x02 (locally administered, unicast)
    // - Remaining 5 bytes: derived from unique ID
    mac[0] = 0x02;  // Locally administered bit set, unicast
    mac[1] = id[0] ^ id[4];
    mac[2] = id[1] ^ id[5];
    mac[3] = id[2] ^ id[6];
    mac[4] = id[3] ^ id[7];
    mac[5] = id[0] ^ id[1] ^ id[2] ^ id[3];  // Extra mixing
    
    // Generate Node ID: "pico-XXXX" where XXXX is last 4 hex chars of unique ID
    snprintf(nodeIdBuffer, sizeof(nodeIdBuffer), "pico-%02X%02X", id[6], id[7]);
}
const uint8_t VERSION_MAJOR = 2;
const uint8_t VERSION_MINOR = 0;
const uint8_t VERSION_PATCH = 0;

// Ports (following OneTouch spec - separate channels)
const int TELEMETRY_PORT = 5580;  // TCP - PUB (telemetry stream)
const int COMMAND_PORT   = 5581;  // TCP - REQ/REP (commands)
const int DISCOVERY_PORT = 5670;  // UDP multicast (discovery)
// UDP telemetry (non-blocking, preferred)
// NOTE: Must not collide with Jetson ports (5590/5591). Keep near Pico ports.
const int UDP_TELEMETRY_PORT = 5582;

// Discovery multicast (same as ZRE)
IPAddress MULTICAST_GROUP(239, 0, 0, 1);

// ODrive
#define ODRIVE_TX_PIN 8
#define ODRIVE_RX_PIN 9
ODriveUART odrive(Serial2);

// Timing (tuned for performance)
const unsigned long TELEMETRY_INTERVAL_MS = 50;    // 20 Hz telemetry
const unsigned long HEARTBEAT_INTERVAL_MS = 500;   // 2 Hz heartbeat  
const unsigned long BEACON_INTERVAL_MS    = 2000;  // 0.5 Hz discovery (reduced to ease network load)

// Safety Watchdogs
const unsigned long JETSON_HEARTBEAT_TIMEOUT_MS = 750;   // Stop if no heartbeat for 750ms (increased for resilience)
const unsigned long ODRIVE_WATCHDOG_TIMEOUT_MS  = 500;   // ODrive stops if no feed for 500ms
const unsigned long ODRIVE_FEED_INTERVAL_MS     = 100;   // Feed watchdog every 100ms

// ==================== GLOBALS ====================

Wiznet5100lwIP eth(ETHERNET_CS);

// Servers (dual-port architecture)
WiFiServer telemetryServer(TELEMETRY_PORT);  // PUB - TCP telemetry (legacy, NOT USED)
WiFiServer commandServer(COMMAND_PORT);       // REP - receive commands
WiFiUDP udpBeacon;
WiFiUDP udpTelemetry;  // UDP telemetry - never blocks!

// UDP telemetry target (usually the Jetson that holds the command TCP connection)
static IPAddress udpTelemetryTargetIp;
static bool hasUdpTelemetryTarget = false;

// Telemetry clients (PUB subscribers)
// Keep this low - W5500 chip has limited sockets (8 total)
// We need: 1 command, 1-2 telemetry, 1 UDP beacon = ~4 sockets
const int MAX_TELEMETRY_CLIENTS = 2;
WiFiClient telemetryClients[MAX_TELEMETRY_CLIENTS];
int telemetryClientCount = 0;

// Command client (single at a time)
WiFiClient commandClient;
bool hasCommandClient = false;  // Track if we have a valid command client
FrameReader commandFrameReader;
unsigned long lastCommandActivity = 0;
unsigned long lastCommandDataReceived = 0;  // Track actual data reception
const unsigned long COMMAND_CONNECTION_TIMEOUT = 15000;  // 15 seconds (allow for Jetson reconnect cooldown)
const unsigned long COMMAND_IDLE_TIMEOUT = 10000;        // 10 seconds with no data = stale

// Telemetry client activity tracking
unsigned long telemetryClientActivity[MAX_TELEMETRY_CLIENTS] = {0};
const unsigned long TELEMETRY_CONNECTION_TIMEOUT = 10000;  // 10 seconds (reduced from 30)

// Network health tracking
unsigned long lastSuccessfulNetworkOp = 0;  // Track last successful send/receive
unsigned long networkOpsCount = 0;          // Count of successful ops
const unsigned long NETWORK_HEALTH_TIMEOUT = 30000;  // 30s without success = problem

// State
bool odriveConnected = false;
bool otaInProgress = false;
unsigned long bootTime = 0;

// Safety State
unsigned long lastJetsonHeartbeat = 0;
unsigned long lastODriveFeed = 0;
bool safetyEnabled = false;
bool motorAllowed = false;
bool jetsonConnected = false;
bool odriveWatchdogEnabled = false;
float commandedVelocity = 0;
bool motorEngaged = false;  // Track if motor is in closed-loop mode

// ODrive operations state machine is now in Stats.h (odriveOp global)

// Telemetry Data
MotorTelemetry currentTelemetry;
uint32_t telemetrySequence = 0;
uint32_t heartbeatSequence = 0;
uint32_t discoverySequence = 0;

// ODrive Configuration (read on startup, cached)
float odriveVelLimit = 2.0f;       // Default fallback
float odriveCurrentLimit = 30.0f;  // Default fallback
float odriveAccelLimit = 1.0f;     // Default fallback
float odriveDecelLimit = 2.0f;     // Default fallback
bool odriveConfigRead = false;

// Idempotency
IdempotencyGuard idempotencyGuard;

// TX Buffers (reused to avoid allocation)
uint8_t txBuffer[MAX_FRAME_SIZE];

// Timing
unsigned long lastTelemetryTime = 0;
unsigned long lastHeartbeatTime = 0;
unsigned long lastBeaconTime = 0;

// ==================== DIAGNOSTIC STATE (event-based logging) ====================
// Track previous states to detect changes - only log on transitions
struct DiagnosticState {
    // Connection states (log on change)
    bool hadCommandClient = false;
    int lastTelemetryClientCount = 0;
    bool wasJetsonConnected = false;
    bool wasOdriveConnected = false;
    bool wasMotorEngaged = false;
    bool wasSafetyEnabled = false;
    
    // Error tracking
    unsigned long lastWriteErrorTime = 0;
    int writeErrorCount = 0;
    unsigned long lastSocketErrorTime = 0;
    int socketErrorCount = 0;
    
    // Timing anomalies
    unsigned long lastSlowLoopTime = 0;
    int slowLoopCount = 0;
    
    // Network health
    unsigned long lastNetworkIssueTime = 0;
    int networkIssueCount = 0;
    
    // Command tracking
    unsigned long lastCommandTime = 0;
    unsigned long commandCount = 0;
    unsigned long lastHeartbeatRxTime = 0;
    
    // Detailed timing breakdown (for slow loop diagnosis)
    unsigned long lastOdriveTime = 0;      // Time spent on ODrive comms
    unsigned long lastNetworkTime = 0;     // Time spent on network ops
    unsigned long lastCommandProcTime = 0; // Time spent processing commands
    unsigned long maxOdriveTime = 0;
    unsigned long maxNetworkTime = 0;
    unsigned long maxCommandProcTime = 0;
} diag;

// Timing helpers for detailed breakdown
struct LoopTiming {
    unsigned long otaTime = 0;
    unsigned long safetyTime = 0;
    unsigned long networkHealthTime = 0;
    unsigned long telemetryAcceptTime = 0;
    unsigned long commandProcTime = 0;
    unsigned long beaconTime = 0;
    unsigned long heartbeatTime = 0;
    unsigned long odriveReadTime = 0;
    unsigned long telemetryPubTime = 0;
    unsigned long serialCmdTime = 0;
} loopTiming;

// ==================== FORWARD DECLARATIONS ====================

void sendSuccessResponse(uint32_t correlationId, float resultValue, 
                          MotorState state = MotorState::UNKNOWN);
void sendErrorResponse(uint32_t correlationId, uint32_t errorCode, 
                        const char* message);
void executeCommand(const MotorCommand& cmd);
void executeSetVelocity(const MotorCommand& cmd);
void executeSetPosition(const MotorCommand& cmd);
String odriveReadWithTimeout(unsigned long timeoutMs = 50);
bool odriveWriteWithTimeout(const char* cmd, unsigned long timeoutMs = 100);
String odriveQuery(const char* query, unsigned long timeoutMs = 25);
void readODriveConfig();
void finalizeErrorReading(uint32_t axisError, uint32_t encoderError, uint32_t motorError);
void serviceODriveOperations(unsigned long now);
void servicePendingEngage(unsigned long now);
void startClearODriveErrors();
bool isClearODriveErrorsDone();
void clearODriveErrorsBlocking();
void printStats(unsigned long now);
// Fast shorthand ODrive commands
bool odriveSetVelocityFast(float velocity);
bool odriveGetFeedback(float* pos, float* vel);
bool odriveClearErrorsFast();
bool odriveSetStateFast(int state);

// ==================== SETUP ====================

// Watchdog state - enabled after boot settles
static bool watchdogEnabled = false;
static unsigned long watchdogEnableTime = 0;
static const unsigned long WATCHDOG_ENABLE_DELAY_MS = 15000;  // Enable 15s after boot

// Serial output control - reduce output when USB not connected to prevent blocking
// This is checked/updated in the main loop
static bool serialConnected = true;  // Assume connected at boot

// Macro to make serial prints non-blocking - skips print if USB not ready
// Use these for high-frequency messages; startup messages can use Serial directly
#define SAFE_PRINT(x) do { if (serialConnected) Serial.print(x); } while(0)
#define SAFE_PRINTLN(x) do { if (serialConnected) Serial.println(x); } while(0)

void setup() {
    Serial.begin(115200);
    Serial.setTimeout(10);  // Short timeout to prevent blocking
    
    // CRITICAL: Set USB Serial to non-blocking mode
    // This prevents the entire system from hanging if USB isn't connected
    // or the host stops reading
    Serial.setDebugOutput(false);  // Disable WiFi debug output through Serial
    
    delay(2000);
    bootTime = millis();
    
    // Check if we rebooted due to watchdog
    if (watchdog_caused_reboot()) {
        Serial.println("\n⚠️ WATCHDOG REBOOT - System was hung and auto-recovered!");
    }
    
    // NOTE: Watchdog is NOT enabled here - it's enabled in loop() after 15 seconds
    // This allows time for OTA updates right after boot
    watchdogEnableTime = millis() + WATCHDOG_ENABLE_DELAY_MS;
    Serial.print("[WATCHDOG] Will be enabled in ");
    Serial.print(WATCHDOG_ENABLE_DELAY_MS / 1000);
    Serial.println(" seconds");
    
    // Generate unique MAC and Node ID from hardware
    generateUniqueIdentifiers();
    
    printBanner();
    
    // Initialize Ethernet
    initializeEthernet();
    
    // Initialize OTA
    initializeOTA();
    
    // Initialize ODrive
    initializeODrive();
    
    // Start servers with optimized settings
    // Telemetry TCP server intentionally NOT started (TCP backpressure can wedge the loop)
    commandServer.begin();
    udpBeacon.begin(DISCOVERY_PORT);
    udpTelemetry.begin(UDP_TELEMETRY_PORT);
    
    // Set Serial2 timeout very short - we use our own timeout handling
    Serial2.setTimeout(5);  // 5ms max wait on Serial2 reads
    
    Serial.println("\n════════════════════════════════════════");
    Serial.println("  ONETOUCH NODE READY");
    Serial.print("  Telemetry (UDP): udp://"); Serial.print(eth.localIP()); Serial.print(":"); Serial.println(UDP_TELEMETRY_PORT);
    Serial.print("  Telemetry (TCP legacy): tcp://"); Serial.print(eth.localIP()); Serial.print(":"); Serial.println(TELEMETRY_PORT);
    Serial.print("  Commands:  tcp://"); Serial.print(eth.localIP()); Serial.print(":"); Serial.println(COMMAND_PORT);
    Serial.print("  Discovery: udp://"); Serial.print(MULTICAST_GROUP); Serial.print(":"); Serial.println(DISCOVERY_PORT);
    Serial.println("════════════════════════════════════════\n");
}

void printBanner() {
    Serial.println("\n\n╔════════════════════════════════════════╗");
    Serial.println("║     OneTouch Motor Controller v2.0     ║");
    Serial.println("║     Binary Protocol • Dual-Port        ║");
    Serial.println("╚════════════════════════════════════════╝");
    Serial.print("Node ID: "); Serial.println(NODE_ID);
    Serial.print("MAC:     ");
    for (int i = 0; i < 6; i++) {
        if (i > 0) Serial.print(":");
        if (mac[i] < 0x10) Serial.print("0");
        Serial.print(mac[i], HEX);
    }
    Serial.println();
    Serial.print("Version: "); Serial.print(VERSION_MAJOR); Serial.print("."); 
    Serial.print(VERSION_MINOR); Serial.print("."); Serial.println(VERSION_PATCH);
}

void initializeEthernet() {
    Serial.print("[ETH] Initializing... ");
    SPI.begin();
    delay(100);
    
    if (!eth.begin(mac)) {
        Serial.println("DHCP FAILED!");
        // Static IP fallback
        IPAddress ip(10, 0, 1, 141);
        IPAddress gateway(10, 0, 1, 1);
        IPAddress subnet(255, 255, 255, 0);
        eth.config(ip, gateway, subnet, gateway);
        
        if (!eth.begin(mac)) {
            Serial.println("ETHERNET FAILED!");
            while (true) delay(1000);
        }
    }
    
    // Wait for link
    Serial.print("waiting for link...");
    unsigned long linkStart = millis();
    while (!eth.connected() && millis() - linkStart < 10000) {
        delay(500);
        Serial.print(".");
    }
    
    Serial.println(eth.connected() ? " OK!" : " NO LINK!");
    Serial.print("[ETH] IP: "); Serial.println(eth.localIP());
}

void initializeOTA() {
    ArduinoOTA.setHostname(NODE_ID);
    ArduinoOTA.onStart([]() {
        otaInProgress = true;
        // Watchdog won't be enabled during OTA since otaInProgress is checked
        Serial.println("\n[OTA] Starting...");
    });
    ArduinoOTA.onEnd([]() {
        otaInProgress = false;
        Serial.println("\n[OTA] Complete! Rebooting...");
    });
    ArduinoOTA.onProgress([](unsigned int progress, unsigned int total) {
        Serial.printf("[OTA] %u%%", (progress * 100) / total);
        // CRITICAL: Feed watchdog during OTA to prevent reboot
        if (watchdogEnabled) {
            watchdog_update();
        }
    });
    ArduinoOTA.onError([](ota_error_t error) {
        otaInProgress = false;
        Serial.printf("\n[OTA] Error: %u\n", error);
    });
    ArduinoOTA.begin();
    Serial.println("[OTA] Ready");
}

void initializeODrive() {
    Serial.print("[ODRIVE] Initializing... ");
    Serial2.setTX(ODRIVE_TX_PIN);
    Serial2.setRX(ODRIVE_RX_PIN);
    Serial2.begin(115200);
    Serial2.setTimeout(50);  // Prevent blocking on ODrive serial
    delay(100);
    odriveConnected = testODriveConnection();
    Serial.println(odriveConnected ? "OK" : "NOT CONNECTED");
    
    // Read ODrive configuration limits if connected
    if (odriveConnected) {
        readODriveConfig();
    }
}

// Read ODrive configuration limits (called once on startup)
void readODriveConfig() {
    Serial.println("[ODRIVE] Reading configuration limits...");
    
    // Read velocity limit
    String val = odriveQuery("r axis0.controller.config.vel_limit");
    val.trim();
    if (val.length() > 0 && (val[0] >= '0' && val[0] <= '9' || val[0] == '-')) {
        odriveVelLimit = val.toFloat();
        Serial.print("   vel_limit: "); Serial.print(odriveVelLimit); Serial.println(" t/s");
    }
    
    // Read current limit
    val = odriveQuery("r axis0.config.motor.current_soft_max");
    val.trim();
    if (val.length() > 0 && (val[0] >= '0' && val[0] <= '9' || val[0] == '-')) {
        odriveCurrentLimit = val.toFloat();
        Serial.print("   current_limit: "); Serial.print(odriveCurrentLimit); Serial.println(" A");
    }
    
    // Read acceleration limit (from trajectory planner)
    val = odriveQuery("r axis0.trap_traj.config.accel_limit");
    val.trim();
    if (val.length() > 0 && (val[0] >= '0' && val[0] <= '9' || val[0] == '-')) {
        odriveAccelLimit = val.toFloat();
        Serial.print("   accel_limit: "); Serial.print(odriveAccelLimit); Serial.println(" t/s²");
    }
    
    // Read deceleration limit
    val = odriveQuery("r axis0.trap_traj.config.decel_limit");
    val.trim();
    if (val.length() > 0 && (val[0] >= '0' && val[0] <= '9' || val[0] == '-')) {
        odriveDecelLimit = val.toFloat();
        Serial.print("   decel_limit: "); Serial.print(odriveDecelLimit); Serial.println(" t/s²");
    }
    
    odriveConfigRead = true;
    Serial.println("[ODRIVE] Config read complete");
}

// ==================== MAIN LOOP ====================

// Loop timing tracking for debugging hangs
static unsigned long loopCount = 0;
static unsigned long lastLoopReport = 0;
static unsigned long maxLoopTime = 0;
static unsigned long lastLoopStart = 0;

void loop() {
    unsigned long loopStart = millis();
    
    // Enable watchdog after boot delay (allows time for OTA right after boot)
    if (!watchdogEnabled && !otaInProgress && loopStart > watchdogEnableTime) {
        watchdog_enable(8000, true);  // 8000ms timeout, pause on debug
        watchdogEnabled = true;
        Serial.println("[WATCHDOG] Hardware watchdog now ENABLED (8s timeout)");
    }
    
    // Feed hardware watchdog if enabled
    if (watchdogEnabled) {
        watchdog_update();
    }
    
    // Check USB serial health - mark as disconnected if buffer is backing up
    // This prevents blocking on Serial.print when USB isn't being read
    static unsigned long lastSerialCheck = 0;
    if (loopStart - lastSerialCheck > 500) {  // Check every 500ms
        lastSerialCheck = loopStart;
        int available = Serial.availableForWrite();
        if (available < 32) {
            // Buffer is almost full - USB host isn't reading
            // Mark serial as disconnected to skip future prints
            serialConnected = false;
        } else if (available > 200 && Serial) {
            // Buffer has space and USB is connected - re-enable
            serialConnected = true;
        }
    }
    
    // Detect long loops (potential hangs)
    if (lastLoopStart > 0 && (loopStart - lastLoopStart) > 500) {
        Serial.print("⚠️ [TIMING] Long gap between loops: ");
        Serial.print(loopStart - lastLoopStart);
        Serial.println("ms");
    }
    lastLoopStart = loopStart;
    
    // Critical: Handle OTA first
    unsigned long t0 = millis();
    ArduinoOTA.handle();
    loopTiming.otaTime = millis() - t0;
    if (otaInProgress) return;
    
    unsigned long now = millis();
    unsigned long t1;
    
    // Feed ODrive watchdog (high priority)
    if (now - lastODriveFeed >= ODRIVE_FEED_INTERVAL_MS) {
        t1 = millis();
        feedODriveWatchdog();
        lastODriveFeed = now;
        unsigned long feedTime = millis() - t1;
        loopTiming.odriveReadTime += feedTime;
        stats.trackOdriveTime(feedTime);
    }

    // Progress any pending ODrive operations (state machine, non-blocking)
    t1 = millis();
    serviceODriveOperations(now);
    servicePendingEngage(now);  // Process pending motor engage
    stats.trackOdriveTime(millis() - t1);
    
    // Check safety watchdogs
    t1 = millis();
    checkSafetyWatchdogs(now);
    loopTiming.safetyTime = millis() - t1;
    
    // Network health check (soft reset if stuck)
    t1 = millis();
    checkNetworkHealth(now);
    loopTiming.networkHealthTime = millis() - t1;
    
    // NOTE: TCP telemetry intentionally disabled to avoid loop stalls from backpressure.
    // (No acceptTelemetryClients() here.)
    
    // Process incoming commands
    t1 = millis();
    processCommandChannel();
    yield();
    loopTiming.commandProcTime = millis() - t1;
    stats.trackCommandTime(loopTiming.commandProcTime);
    
    // Send discovery beacon
    if (now - lastBeaconTime >= BEACON_INTERVAL_MS) {
        t1 = millis();
        sendDiscoveryBeacon();
        lastBeaconTime = now;
        loopTiming.beaconTime = millis() - t1;
    }
    
    // Publish heartbeat
    if (now - lastHeartbeatTime >= HEARTBEAT_INTERVAL_MS) {
        t1 = millis();
        publishHeartbeat();
        lastHeartbeatTime = now;
        yield();
        loopTiming.heartbeatTime = millis() - t1;
    }
    
    // Read ODrive telemetry using state machine (one property per call)
    // Read faster when motor is engaged for better feedback
    static unsigned long lastTelemRead = 0;
    unsigned long telemInterval = motorEngaged ? 10 : 25;  // 100Hz when moving, 40Hz idle
    if (now - lastTelemRead >= telemInterval) {
        t1 = millis();
        readODriveTelemetry();
        lastTelemRead = now;
        unsigned long telemTime = millis() - t1;
        loopTiming.odriveReadTime += telemTime;
        stats.trackOdriveTime(telemTime);
    }
    
    // Publish telemetry at normal rate (skip if loop is already slow)
    unsigned long loopElapsed = millis() - loopStart;
    if (now - lastTelemetryTime >= TELEMETRY_INTERVAL_MS && loopElapsed < 50) {
        t1 = millis();
        publishTelemetry();
        lastTelemetryTime = now;
        yield();
        loopTiming.telemetryPubTime = millis() - t1;
    } else if (loopElapsed >= 50) {
        // Loop already took too long - skip telemetry this cycle
        // Don't log - this is expected occasionally and tracked in stats
    }
    
    // Check serial commands (debug)
    t1 = millis();
    checkSerialCommands();
    loopTiming.serialCmdTime = millis() - t1;
    
    // Track loop timing
    unsigned long loopTime = millis() - loopStart;
    unsigned long loopTimeUs = loopTime * 1000;
    
    // Update stats
    stats.loopCount++;
    stats.totalLoopTimeUs += loopTimeUs;
    if (loopTimeUs > stats.maxLoopTimeUs) stats.maxLoopTimeUs = loopTimeUs;
    if (loopTime > 10) stats.slowLoopCount++;
    if (loopTime > 50) stats.verySlowLoopCount++;
    
    if (loopTime > maxLoopTime) maxLoopTime = loopTime;
    loopCount++;
    
    // Log slow loops with detailed breakdown
    if (loopTime > 100) {
        logSlowLoopDetailed(loopTime);
    }
    
    // Track peaks and reset for next loop
    stats.endLoop();
    memset(&loopTiming, 0, sizeof(loopTiming));
    
    // Diagnostic logging (event-based, no spam)
    logDiagnostics(now);
    
    // Print comprehensive stats periodically
    if (now - lastStatsPrint > STATS_PRINT_INTERVAL) {
        printStats(now);
        lastStatsPrint = now;
    }
    
    // Report timing stats periodically (reduced frequency)
    if (now - lastLoopReport > 60000) {  // Every 60 seconds
        Serial.print("[TIMING] Loops: "); Serial.print(loopCount);
        Serial.print(" | Max loop: "); Serial.print(maxLoopTime);
        Serial.print("ms | Heap: "); Serial.print(rp2040.getFreeHeap());
        maxLoopTime = 0;
        lastLoopReport = now;
    }
    
    // Network health check - reboot if network appears dead
    // This catches cases where the W5500 network chip gets into a bad state
    static unsigned long lastNetworkActivity = 0;
    static bool hadNetworkClients = false;
    
    // Track network activity
    if (hasCommandClient || telemetryClientCount > 0) {
        lastNetworkActivity = now;
        hadNetworkClients = true;  // Remember we had clients at some point
    }
    
    // If we HAD clients before but now have none for 60 seconds, reboot
    // This catches the case where network stack died after working
    if (hadNetworkClients && (now - lastNetworkActivity) > 60000) {
        Serial.println("⚠️ NETWORK DEAD - No clients for 60s after having clients, rebooting...");
        delay(100);
        rp2040.reboot();
    }
    
    
    // Yield to background tasks (network stack, etc)
    yield();
}

// Progress ODrive watchdog enable in small steps (no delay())
// Old serviceODriveWatchdogEnable removed - now using serviceODriveOperations()

// ==================== DIAGNOSTIC LOGGING ====================

// Log diagnostic events - only prints on state changes, not spam
void logDiagnostics(unsigned long now) {
    // Command client state change
    bool hasClient = hasCommandClient && commandClient.connected();
    if (hasClient != diag.hadCommandClient) {
        if (hasClient) {
            Serial.print("[DIAG] Command client CONNECTED from ");
            Serial.print(commandClient.remoteIP());
            Serial.print(" at uptime ");
            Serial.print((now - bootTime) / 1000);
            Serial.println("s");
        } else {
            Serial.print("[DIAG] Command client DISCONNECTED after ");
            Serial.print((now - diag.lastCommandTime) / 1000);
            Serial.print("s idle, ");
            Serial.print(diag.commandCount);
            Serial.print(" cmds processed, reason: ");
            if (!hasCommandClient) Serial.println("no client");
            else if (!commandClient.connected()) Serial.println("socket closed");
            else Serial.println("unknown");
            diag.commandCount = 0;
        }
        diag.hadCommandClient = hasClient;
    }
    
    // Telemetry client count change
    if (telemetryClientCount != diag.lastTelemetryClientCount) {
        Serial.print("[DIAG] Telemetry clients: ");
        Serial.print(diag.lastTelemetryClientCount);
        Serial.print(" -> ");
        Serial.println(telemetryClientCount);
        diag.lastTelemetryClientCount = telemetryClientCount;
    }
    
    // Jetson heartbeat state change
    if (jetsonConnected != diag.wasJetsonConnected) {
        if (jetsonConnected) {
            Serial.println("[DIAG] Jetson heartbeat ACTIVE");
        } else {
            unsigned long silentMs = now - lastJetsonHeartbeat;
            Serial.print("[DIAG] Jetson heartbeat LOST (silent ");
            Serial.print(silentMs);
            Serial.println("ms)");
        }
        diag.wasJetsonConnected = jetsonConnected;
    }
    
    // ODrive connection state change
    if (odriveConnected != diag.wasOdriveConnected) {
        Serial.print("[DIAG] ODrive ");
        Serial.println(odriveConnected ? "CONNECTED" : "DISCONNECTED");
        diag.wasOdriveConnected = odriveConnected;
    }
    
    // Motor engage state change
    if (motorEngaged != diag.wasMotorEngaged) {
        Serial.print("[DIAG] Motor ");
        Serial.println(motorEngaged ? "ENGAGED (closed-loop)" : "DISENGAGED (idle)");
        diag.wasMotorEngaged = motorEngaged;
    }
    
    // Safety state change
    if (safetyEnabled != diag.wasSafetyEnabled) {
        Serial.print("[DIAG] Safety ");
        Serial.println(safetyEnabled ? "ENABLED" : "DISABLED");
        diag.wasSafetyEnabled = safetyEnabled;
    }
    
    // Periodic status (every 60 seconds if we have clients)
    static unsigned long lastPeriodicLog = 0;
    if ((hasCommandClient || telemetryClientCount > 0) && (now - lastPeriodicLog > 60000)) {
        lastPeriodicLog = now;
        Serial.print("[DIAG] Status: uptime=");
        Serial.print((now - bootTime) / 1000);
        Serial.print("s cmdClient=");
        Serial.print(hasCommandClient ? "yes" : "no");
        Serial.print(" telClients=");
        Serial.print(telemetryClientCount);
        Serial.print(" heap=");
        Serial.print(rp2040.getFreeHeap());
        Serial.print(" netOps=");
        Serial.print(networkOpsCount);
        Serial.print(" cmds=");
        Serial.println(diag.commandCount);
    }
}

// Log a network error (rate limited to prevent spam)
void logNetworkError(const char* context, const char* error) {
    unsigned long now = millis();
    diag.networkIssueCount++;
    
    // Only log every 5 seconds max for same type of error
    if (now - diag.lastNetworkIssueTime > 5000) {
        diag.lastNetworkIssueTime = now;
        Serial.print("[DIAG] Network error in ");
        Serial.print(context);
        Serial.print(": ");
        Serial.print(error);
        Serial.print(" (count=");
        Serial.print(diag.networkIssueCount);
        Serial.println(")");
    }
}

// Log a slow loop with detailed timing breakdown
void logSlowLoopDetailed(unsigned long loopTimeMs) {
    unsigned long now = millis();
    diag.slowLoopCount++;
    
    // Always log slow loops with full breakdown
    Serial.print("\n[DIAG] === SLOW LOOP: ");
    Serial.print(loopTimeMs);
    Serial.print("ms (count=");
    Serial.print(diag.slowLoopCount);
    Serial.println(") ===");
    
    // Print breakdown of where time was spent
    Serial.print("  OTA:        "); Serial.print(loopTiming.otaTime); Serial.println("ms");
    Serial.print("  Safety:     "); Serial.print(loopTiming.safetyTime); Serial.println("ms");
    Serial.print("  NetHealth:  "); Serial.print(loopTiming.networkHealthTime); Serial.println("ms");
    Serial.print("  TelAccept:  "); Serial.print(loopTiming.telemetryAcceptTime); Serial.println("ms");
    Serial.print("  CmdProc:    "); Serial.print(loopTiming.commandProcTime); Serial.println("ms");
    Serial.print("  Beacon:     "); Serial.print(loopTiming.beaconTime); Serial.println("ms");
    Serial.print("  Heartbeat:  "); Serial.print(loopTiming.heartbeatTime); Serial.println("ms");
    Serial.print("  ODriveRead: "); Serial.print(loopTiming.odriveReadTime); Serial.println("ms");
    Serial.print("  TelPub:     "); Serial.print(loopTiming.telemetryPubTime); Serial.println("ms");
    Serial.print("  SerialCmd:  "); Serial.print(loopTiming.serialCmdTime); Serial.println("ms");
    
    // Calculate unaccounted time (overhead, yield, etc)
    unsigned long accounted = loopTiming.otaTime + loopTiming.safetyTime + 
        loopTiming.networkHealthTime + loopTiming.telemetryAcceptTime +
        loopTiming.commandProcTime + loopTiming.beaconTime + loopTiming.heartbeatTime +
        loopTiming.odriveReadTime + loopTiming.telemetryPubTime + loopTiming.serialCmdTime;
    Serial.print("  Other:      "); Serial.print(loopTimeMs - accounted); Serial.println("ms");
    Serial.println();
    
    diag.lastSlowLoopTime = now;
}

// Original simple version for rate-limited logging
void logSlowLoop(unsigned long loopTimeMs) {
    // Rate limit to prevent spam - only log every 10 seconds
    unsigned long now = millis();
    if (now - diag.lastSlowLoopTime < 10000) return;
    logSlowLoopDetailed(loopTimeMs);
}

// ==================== NETWORK HEALTH ====================

// Call this whenever a network operation succeeds
void markNetworkSuccess() {
    lastSuccessfulNetworkOp = millis();
    networkOpsCount++;
}

// Check network health and reboot if stuck
void checkNetworkHealth(unsigned long now) {
    static int softResetCount = 0;
    static unsigned long lastSoftReset = 0;
    static int linkDownCount = 0;
    
    // Check Ethernet link status (with debouncing to avoid false positives)
    if (!eth.connected()) {
        linkDownCount++;
        if (linkDownCount >= 10) {  // 10 consecutive checks = ~1 second
            Serial.println("\n⚠️ NETWORK: Ethernet link DOWN for 1s - rebooting!");
            delay(100);
            rp2040.reboot();
            return;
        }
    } else {
        linkDownCount = 0;  // Reset counter when link is up
    }
    
    // Only check if we've had clients before (don't reset during initial startup)
    if (networkOpsCount > 0 && lastSuccessfulNetworkOp > 0) {
        unsigned long timeSinceSuccess = now - lastSuccessfulNetworkOp;
        
        if (timeSinceSuccess > NETWORK_HEALTH_TIMEOUT) {
            softResetCount++;
            lastSoftReset = now;
            
            // If we've soft-reset multiple times, do a hard reboot
            if (softResetCount >= 2) {
                Serial.println("\n⚠️ NETWORK: Multiple failures - REBOOTING!");
                delay(100);
                rp2040.reboot();
                return;
            }
            
            Serial.println("\n⚠️ NETWORK: No successful ops for 30s - soft reset");
            
            // Close all client connections to free sockets
            for (int i = 0; i < MAX_TELEMETRY_CLIENTS; i++) {
                if (telemetryClients[i]) {
                    telemetryClients[i].stop();
                    telemetryClients[i] = WiFiClient();
                    telemetryClientActivity[i] = 0;
                }
            }
            if (commandClient) {
                commandClient.stop();
                commandClient = WiFiClient();
                hasCommandClient = false;
                hasUdpTelemetryTarget = false;
            }
            
            // Reset tracking
            telemetryClientCount = 0;
            lastSuccessfulNetworkOp = now;  // Reset timer
            
            Serial.println("   Closed all clients, waiting for reconnect...");
        }
        
        // Reset soft reset count after 2 minutes of healthy operation
        if (softResetCount > 0 && (now - lastSoftReset) > 120000) {
            softResetCount = 0;
        }
    }
}

// ==================== SAFETY SYSTEM ====================

void checkSafetyWatchdogs(unsigned long now) {
    if (safetyEnabled) {
        bool wasConnected = jetsonConnected;
        jetsonConnected = (now - lastJetsonHeartbeat) < JETSON_HEARTBEAT_TIMEOUT_MS;
        
        if (wasConnected && !jetsonConnected) {
            Serial.println("\n⚠️ SAFETY: Jetson heartbeat LOST - stopping motor!");
            emergencyStopMotor(0);  // Event type: TIMEOUT
            motorAllowed = false;
        }
        
        motorAllowed = jetsonConnected;
    } else {
        motorAllowed = true;
        jetsonConnected = false;
    }
}

void emergencyStopMotor(uint8_t eventType) {
    float prevVelocity = commandedVelocity;
    stats.emergencyStops++;
    
    // Stop motor immediately - use full commands (known working)
    // Safety critical: we want to try to stop but not hang the system
    odriveWriteWithTimeout("w axis0.controller.input_vel 0", 30);
    odriveWriteWithTimeout("w axis0.requested_state 1", 30);  // IDLE
    commandedVelocity = 0;
    motorEngaged = false;
    
    // Build and send safety event to all telemetry clients
    SafetyEvent event;
    event.init();
    event.timestamp = millis();
    event.event_type = eventType;
    event.motor_stopped = 1;
    event.previous_velocity = prevVelocity;
    
    size_t frameSize = BinaryCodec::encodeWithTopic(txBuffer, sizeof(txBuffer),
        "safety/event", event, Flags::PRIORITY_HIGH);
 
    // UDP safety event to telemetry target (never blocks)
    if (hasUdpTelemetryTarget) {
        udpTelemetry.beginPacket(udpTelemetryTargetIp, UDP_TELEMETRY_PORT);
        udpTelemetry.write(txBuffer, frameSize);
        udpTelemetry.endPacket();
    }
    
    Serial.print("[SAFETY] Emergency stop, type="); Serial.println(eventType);
}

void feedODriveWatchdog() {
    if (!odriveConnected || !odriveWatchdogEnabled) return;
    Serial2.println("u 0");  // Feed watchdog command
}

void enableODriveWatchdog() {
    if (!odriveConnected) return;
    if (odriveWatchdogEnabled) return;
    if (odriveOp.state != ODriveOpState::IDLE) return;  // Already busy
    
    Serial.println("[SAFETY] Enabling ODrive watchdog (async)...");
    odriveOp.watchdogTimeoutSec = ODRIVE_WATCHDOG_TIMEOUT_MS / 1000.0f;
    odriveOp.startOperation(ODriveOpState::WD_ENABLE_CLEAR_ERRORS);
}

void disableODriveWatchdog() {
    if (!odriveConnected) return;
    if (odriveOp.state != ODriveOpState::IDLE) return;  // Already busy
    
    odriveOp.startOperation(ODriveOpState::WD_DISABLE_SEND);
}

void receiveJetsonHeartbeat() {
    lastJetsonHeartbeat = millis();
    if (!jetsonConnected) {
        Serial.println("[SAFETY] Jetson heartbeat received - motor enabled");
    }
    jetsonConnected = true;
    motorAllowed = true;
}

// ==================== DISCOVERY (UDP) ====================

void sendDiscoveryBeacon() {
    DiscoveryBeacon beacon;
    beacon.init();
    
    // Pack IP address as uint32
    IPAddress ip = eth.localIP();
    beacon.ip_address = (ip[0] << 24) | (ip[1] << 16) | (ip[2] << 8) | ip[3];
    beacon.telemetry_port = TELEMETRY_PORT;
    beacon.command_port = COMMAND_PORT;
    beacon.capabilities = odriveConnected ? 0x01 : 0x00;  // Bit 0: ODrive present
    beacon.sequence = discoverySequence++;
    beacon.status = static_cast<uint8_t>(odriveConnected ? NodeStatus::RUNNING : NodeStatus::DEGRADED);
    beacon.odrive_connected = odriveConnected ? 1 : 0;
    beacon.version_major = VERSION_MAJOR;
    beacon.version_minor = VERSION_MINOR;
    beacon.version_patch = VERSION_PATCH;
    
    // Encode with node ID as topic
    size_t frameSize = BinaryCodec::encodeWithTopic(txBuffer, sizeof(txBuffer),
        NODE_ID, beacon);
    
    // Non-blocking UDP send - don't let this block the main loop
    if (udpBeacon.beginPacket(MULTICAST_GROUP, DISCOVERY_PORT)) {
        udpBeacon.write(txBuffer, frameSize);
        udpBeacon.endPacket();
        markNetworkSuccess();  // Track successful network op
    }
    // If beginPacket fails, just skip this beacon - it'll retry next cycle
}

// ==================== TELEMETRY (PUB) ====================

int countTelemetryClients() {
    int count = 0;
    for (int i = 0; i < MAX_TELEMETRY_CLIENTS; i++) {
        if (telemetryClients[i] && telemetryClients[i].connected()) {
            count++;
        }
    }
    return count;
}

void acceptTelemetryClients() {
    unsigned long now = millis();
    
    WiFiClient newClient = telemetryServer.accept();
    if (newClient) {
        // Find empty slot (prefer reusing stale slots)
        for (int i = 0; i < MAX_TELEMETRY_CLIENTS; i++) {
            if (!telemetryClients[i] || !telemetryClients[i].connected()) {
                if (telemetryClients[i]) {
                    telemetryClients[i].stop();  // Clean up old
                }
                telemetryClients[i] = newClient;
                telemetryClients[i].setNoDelay(true);
                telemetryClientActivity[i] = now;
                telemetryClientCount = countTelemetryClients();
                Serial.print("📡 Telemetry subscriber from: ");
                Serial.println(telemetryClients[i].remoteIP());
                
                // Send welcome heartbeat immediately
                publishHeartbeat();
                return;
            }
        }
        // No slot available
        Serial.println("📡 Telemetry slots full - rejecting");
        newClient.stop();
    }
    
    // Clean up disconnected and stale clients
    for (int i = 0; i < MAX_TELEMETRY_CLIENTS; i++) {
        if (telemetryClients[i]) {
            bool shouldClose = false;
            
            if (!telemetryClients[i].connected()) {
                Serial.print("[DIAG] Telemetry client "); Serial.print(i); 
                Serial.print(" DISCONNECTED (socket closed) after ");
                Serial.print((now - telemetryClientActivity[i]) / 1000);
                Serial.println("s");
                shouldClose = true;
            } else if (telemetryClients[i].getWriteError()) {
                Serial.print("[DIAG] Telemetry client "); Serial.print(i); 
                Serial.println(" DISCONNECTED (write error/broken pipe)");
                shouldClose = true;
            } else if (telemetryClientActivity[i] > 0 && 
                       (now - telemetryClientActivity[i]) > TELEMETRY_CONNECTION_TIMEOUT) {
                Serial.print("[DIAG] Telemetry client "); Serial.print(i); 
                Serial.print(" TIMEOUT (no activity "); 
                Serial.print((now - telemetryClientActivity[i]) / 1000);
                Serial.println("s)");
                shouldClose = true;
            }
            
            if (shouldClose) {
                telemetryClients[i].stop();
                telemetryClients[i] = WiFiClient();  // Reset to prevent repeated checks
                telemetryClientActivity[i] = 0;
            }
        }
    }
    telemetryClientCount = countTelemetryClients();
}

// Fast check if client looks healthy - avoids blocking calls
bool clientLooksHealthy(WiFiClient& client) {
    // These checks should be fast and non-blocking
    if (!client) return false;
    if (client.getWriteError()) return false;
    return true;
}

// Non-blocking TCP write - uses only availableForWrite() to avoid blocking
// Returns bytes written, or 0 if would block
size_t tcpWriteNonBlocking(WiFiClient& client, const uint8_t* data, size_t len) {
    if (!clientLooksHealthy(client)) return 0;
    
    // Check available space WITHOUT calling connected() which can block
    int space = client.availableForWrite();
    if (space <= 0) return 0;  // Would block - bail immediately
    
    // Write only what we can fit
    size_t toWrite = min((size_t)space, len);
    return client.write(data, toWrite);
}

// Write with timeout - but give up quickly if buffer is full
size_t tcpWriteWithTimeout(WiFiClient& client, const uint8_t* data, size_t len, unsigned long timeoutMs) {
    if (!clientLooksHealthy(client)) return 0;
    
    unsigned long start = millis();
    size_t written = 0;
    
    // First check: is there ANY space? If not, don't even try
    int initialSpace = client.availableForWrite();
    if (initialSpace <= 0) {
        // Buffer completely full - client is not reading
        return 0;
    }
    
    // Try to write in chunks
    while (written < len && (millis() - start) < timeoutMs) {
        int space = client.availableForWrite();
        if (space > 0) {
            size_t toWrite = min((size_t)space, len - written);
            size_t w = client.write(data + written, toWrite);
            if (w == 0) break;  // Write error
            written += w;
        } else {
            // No more space - stop trying
            break;
        }
        yield();
    }
    return written;
}

void publishTelemetry() {
    // Update telemetry
    currentTelemetry.sequence = telemetrySequence++;
    currentTelemetry.timestamp = millis();
    
    // Encode with topic
    char topic[48];
    snprintf(topic, sizeof(topic), "%s/motor/telemetry", NODE_ID);
    size_t frameSize = BinaryCodec::encodeWithTopic(txBuffer, sizeof(txBuffer),
        topic, currentTelemetry);
    
    // UDP telemetry (never blocks). If we don't have a target yet, skip.
    if (!hasUdpTelemetryTarget) return;
    udpTelemetry.beginPacket(udpTelemetryTargetIp, UDP_TELEMETRY_PORT);
    udpTelemetry.write(txBuffer, frameSize);
    udpTelemetry.endPacket();
    stats.udpTelemetrySent++;
}

void publishHeartbeat() {
    if (!hasUdpTelemetryTarget) return;
    
    Heartbeat hb;
    hb.init();
    hb.timestamp = millis();
    hb.uptime_ms = millis() - bootTime;
    hb.free_heap = rp2040.getFreeHeap();
    hb.sequence = heartbeatSequence++;
    hb.status = static_cast<uint8_t>(odriveConnected ? NodeStatus::RUNNING : NodeStatus::DEGRADED);
    hb.client_count = telemetryClientCount;
    hb.safety_enabled = safetyEnabled ? 1 : 0;
    hb.motor_allowed = motorAllowed ? 1 : 0;
    hb.jetson_connected = jetsonConnected ? 1 : 0;
    hb.odrive_connected = odriveConnected ? 1 : 0;
    hb.commanded_velocity = commandedVelocity;
    
    char topic[48];
    snprintf(topic, sizeof(topic), "%s/system/heartbeat", NODE_ID);
    
    size_t frameSize = BinaryCodec::encodeWithTopic(txBuffer, sizeof(txBuffer),
        topic, hb);
 
    // UDP heartbeat to telemetry target (never blocks)
    udpTelemetry.beginPacket(udpTelemetryTargetIp, UDP_TELEMETRY_PORT);
    udpTelemetry.write(txBuffer, frameSize);
    udpTelemetry.endPacket();
}

// ==================== COMMANDS (REQ/REP) ====================

void processCommandChannel() {
    unsigned long now = millis();
    
    // Check for stale command connection - multiple criteria
    if (hasCommandClient) {
        bool shouldClose = false;
        const char* closeReason = "";
        
        // Check if socket reports disconnected
        if (!commandClient.connected()) {
            shouldClose = true;
            closeReason = "socket disconnected";
        }
        
        // Timeout 1: No activity at all for too long
        if (!shouldClose && lastCommandActivity > 0 && 
            (now - lastCommandActivity) > COMMAND_CONNECTION_TIMEOUT) {
            shouldClose = true;
            closeReason = "no activity timeout";
        }
        
        // Timeout 2: Connected but no data received (client may be dead)
        if (!shouldClose && lastCommandDataReceived > 0 && 
            (now - lastCommandDataReceived) > COMMAND_IDLE_TIMEOUT) {
            shouldClose = true;
            closeReason = "no data received (idle)";
        }
        
        // Check for socket errors - getWriteError() indicates broken pipe
        // NOTE: We intentionally do NOT close on getWriteError() here.
        // The flag can be sticky/transient in lwIP/W5100s and can cause reconnect thrash.
        // We rely on connected() + idle timeouts instead.
        
        if (shouldClose) {
            stats.socketDisconnects++;
            Serial.print("[DIAG] Command client CLOSING: ");
            Serial.print(closeReason);
            Serial.print(" (was connected ");
            Serial.print((now - lastCommandActivity) / 1000);
            Serial.print("s, ");
            Serial.print(diag.commandCount);
            Serial.println(" cmds)");
            commandClient.stop();
            commandClient = WiFiClient();
            hasCommandClient = false;  // Mark as no client - prevents spam
            hasUdpTelemetryTarget = false;
            commandFrameReader.reset();
            lastCommandActivity = 0;
            lastCommandDataReceived = 0;
        }
    }
    
    // Accept new command connection (single client)
    // Rate limited to prevent connection storms from overwhelming network stack
    static unsigned long lastCommandClose = 0;
    static unsigned long lastCommandAcceptCheck = 0;
    
    // Only check for new connections every 50ms and at least 200ms after closing old one
    if (now - lastCommandAcceptCheck >= 50 && now - lastCommandClose >= 200) {
        lastCommandAcceptCheck = now;
        WiFiClient newClient = commandServer.accept();
        if (newClient) {
            // If we have an existing client, close it - new connection means old is dead
            if (hasCommandClient) {
                Serial.println("🔄 Closing old command client for new connection");
                commandClient.stop();
                commandClient = WiFiClient();
                lastCommandClose = now;
                yield();
            }
            commandClient = newClient;
            hasCommandClient = true;
            commandClient.setNoDelay(true);  // Disable Nagle for low latency
            commandFrameReader.reset();
            lastCommandActivity = now;
            lastCommandDataReceived = now;
            
            // Flush any stale data in the receive buffer
            while (commandClient.available()) {
                commandClient.read();
            }
            
            // Set UDP telemetry target to the command client (normally the Jetson)
            udpTelemetryTargetIp = commandClient.remoteIP();
            hasUdpTelemetryTarget = true;
            SAFE_PRINT("[UDP] Telemetry target set to "); SAFE_PRINTLN(udpTelemetryTargetIp);
            
            stats.socketReconnects++;
            Serial.print("🎮 Command client connected from: ");
            Serial.println(commandClient.remoteIP());
        }
    }
    
    // Process incoming commands - with backlog protection
    if (hasCommandClient && commandClient.connected()) {
        int available = commandClient.available();
        if (available > 0) {
            lastCommandDataReceived = now;
            unsigned long cmdStart = millis();
            int bytesProcessed = 0;
            int framesProcessed = 0;
            int framesSkipped = 0;
            
            // BACKLOG PROTECTION: If too many bytes queued, we're falling behind
            // Read all frames but only execute the LAST velocity command
            static MotorCommand pendingVelocityCmd;
            static bool hasPendingVelocity = false;
            hasPendingVelocity = false;
            
            // Limit processing time per loop to prevent snowball
            const unsigned long MAX_CMD_PROCESS_TIME = 20;  // 20ms max per loop - remaining processed next loop
            
            while (available-- > 0 && (millis() - cmdStart) < MAX_CMD_PROCESS_TIME) {
                uint8_t byte = commandClient.read();
                bytesProcessed++;
                lastCommandActivity = now;
                
                if (commandFrameReader.feed(byte)) {
                    // Complete frame received
                    stats.commandsReceived++;
                    
                    // Decode once, then apply backlog policy
                    MotorCommand cmd;
                    bool decoded = BinaryCodec::decode(commandFrameReader.getFrame(),
                                                       commandFrameReader.getFrameSize(), &cmd);
                    if (decoded) {
                        if (cmd.command_type == static_cast<uint8_t>(CommandType::SET_VELOCITY)) {
                            // Keep only the latest velocity command
                            if (hasPendingVelocity) {
                                stats.commandsDropped++;  // Dropping previous pending velocity
                            }
                            pendingVelocityCmd = cmd;
                            hasPendingVelocity = true;
                            framesSkipped++;
                        } else {
                            // Execute immediately (includes responses + idempotency)
                            executeCommand(cmd);
                        }
                    } else {
                        // Bad frame - respond once (best-effort)
                        stats.commandErrors++;
                        sendErrorResponse(0, 2, "Decode failed");
                    }
                    
                    commandFrameReader.reset();
                    framesProcessed++;
                }
                
                // Yield periodically
                if (bytesProcessed % 64 == 0) yield();
            }
            
            // Track TCP bytes received
            stats.tcpBytesReceived += bytesProcessed;
            
            // Process the LAST velocity command only (discard intermediate ones)
            if (hasPendingVelocity) {
                unsigned long frameStart = millis();
                executeCommand(pendingVelocityCmd);
                unsigned long frameTime = millis() - frameStart;
                
                if (frameTime > 50) {
                    Serial.print("[DIAG] Velocity cmd took ");
                    Serial.print(frameTime);
                    Serial.println("ms");
                }
                
                // Only log significant backlogs (>5 dropped)
                if (framesSkipped > 5) {
                    Serial.print("[DIAG] Dropped ");
                    Serial.print(framesSkipped - 1);
                    Serial.println(" stale velocity cmds");
                }
            }
            
            // Only log large backlogs (>500 bytes indicates real problem)
            int remaining = commandClient.available();
            if (remaining > 500) {
                Serial.print("[DIAG] Large command backlog: ");
                Serial.print(remaining);
                Serial.println(" bytes");
            }
            
            // Log batch stats only on slow batches
            // Only log large/slow batches that indicate problems
            unsigned long totalTime = millis() - cmdStart;
            if (totalTime > 100 || framesProcessed > 15) {
                Serial.print("[DIAG] Large cmd batch: ");
                Serial.print(framesProcessed);
                Serial.print(" frames in ");
                Serial.print(totalTime);
                Serial.println("ms");
            }
        }
    }
}

void processCommandFrame() {
    MessageType type = commandFrameReader.getType();
    
    if (type != MessageType::COMMAND) {
        Serial.print("[CMD] Unexpected message type: ");
        Serial.println(static_cast<int>(type));
        sendErrorResponse(0, 1, "Invalid message type");
        return;
    }
    
    // Decode command
    MotorCommand cmd;
    if (!BinaryCodec::decode(commandFrameReader.getFrame(), 
                              commandFrameReader.getFrameSize(), &cmd)) {
        sendErrorResponse(0, 2, "Decode failed");
        return;
    }
    
    // NOTE: Only HEARTBEAT command updates the safety timestamp!
    // Other commands (like GET_STATE) should NOT reset the watchdog.
    // This allows proper testing of heartbeat timeout.
    
    // Idempotency check
    if (cmd.command_id != 0 && !idempotencyGuard.tryProcess(cmd.command_id)) {
        // Duplicate command - send cached response
        Serial.print("[CMD] Duplicate: "); Serial.println(cmd.command_id);
        sendSuccessResponse(cmd.command_id, 0);
        return;
    }
    
    // Execute command
    executeCommand(cmd);
}

void executeCommand(const MotorCommand& cmd) {
    CommandType cmdType = static_cast<CommandType>(cmd.command_type);
    
    // Track stats
    stats.commandsExecuted++;
    diag.commandCount++;
    diag.lastCommandTime = millis();
    
    // Track heartbeats specifically
    if (cmdType == CommandType::HEARTBEAT) {
        stats.heartbeatsReceived++;
        diag.lastHeartbeatRxTime = millis();
    }
    
    // Only log non-heartbeat, non-velocity commands (reduce spam)
    if (cmdType != CommandType::HEARTBEAT && cmdType != CommandType::SET_VELOCITY) {
        Serial.print("[CMD] type="); Serial.print(static_cast<int>(cmdType));
        Serial.print(" val="); Serial.println(cmd.target_value);
    }
    
    switch (cmdType) {
        case CommandType::SET_VELOCITY:
            executeSetVelocity(cmd);
            break;
            
        case CommandType::SET_POSITION:
            executeSetPosition(cmd);
            break;
            
        case CommandType::STOP:
            odriveWriteWithTimeout("w axis0.requested_state 1", 30);  // IDLE, fast timeout
            commandedVelocity = 0;
            motorEngaged = false;
            sendSuccessResponse(cmd.command_id, 0, MotorState::IDLE);
            break;
            
        case CommandType::HOLD:
            odriveWriteWithTimeout("w axis0.controller.config.control_mode 2", 30);
            odriveWriteWithTimeout("w axis0.controller.input_vel 0", 30);
            odriveWriteWithTimeout("w axis0.requested_state 8", 30);
            commandedVelocity = 0;
            sendSuccessResponse(cmd.command_id, 0, MotorState::RUNNING);
            break;
            
        case CommandType::ESTOP:
            emergencyStopMotor(2);  // Event type: ERROR
            sendSuccessResponse(cmd.command_id, 0, MotorState::ESTOP);
            break;
            
        case CommandType::CLEAR_ERROR:
            clearODriveErrorsBlocking();
            sendSuccessResponse(cmd.command_id, 0);
            break;
            
        case CommandType::CALIBRATE:
            // ODrive S1/Pro: clear errors first, then request calibration
            clearODriveErrorsBlocking();
            odriveCommand("w axis0.requested_state 3");  // FULL_CALIBRATION_SEQUENCE
            sendSuccessResponse(cmd.command_id, 0, MotorState::CALIBRATING);
            break;
            
        case CommandType::GET_STATE:
            readODriveTelemetry();
            sendSuccessResponse(cmd.command_id, currentTelemetry.velocity,
                static_cast<MotorState>(currentTelemetry.state));
            break;
            
        case CommandType::ENABLE_SAFETY:
            safetyEnabled = true;
            lastJetsonHeartbeat = millis();
            enableODriveWatchdog();
            sendSuccessResponse(cmd.command_id, JETSON_HEARTBEAT_TIMEOUT_MS);
            Serial.println("[SAFETY] Enabled");
            break;
            
        case CommandType::DISABLE_SAFETY:
            safetyEnabled = false;
            motorAllowed = true;
            disableODriveWatchdog();
            sendSuccessResponse(cmd.command_id, 0);
            Serial.println("[SAFETY] Disabled");
            break;
            
        case CommandType::HEARTBEAT:
            receiveJetsonHeartbeat();
            sendSuccessResponse(cmd.command_id, motorAllowed ? 1.0f : 0.0f);
            break;
            
        case CommandType::PING:
            sendSuccessResponse(cmd.command_id, millis() / 1000.0f);
            break;
            
        case CommandType::APPLY_CONFIG:
            applyHubMotorConfig();
            sendSuccessResponse(cmd.command_id, 0);
            break;
            
        case CommandType::SAVE_CONFIG:
            odriveCommand("ss");
            sendSuccessResponse(cmd.command_id, 0);
            break;
            
        case CommandType::REBOOT:
            sendSuccessResponse(cmd.command_id, 0);
            delay(100);
            rp2040.reboot();
            break;
            
        default:
            sendErrorResponse(cmd.command_id, 100, "Unknown command");
            break;
    }
}

// Track engage failures for recovery
static unsigned long lastEngageAttempt = 0;
static int engageFailCount = 0;
static const int ENGAGE_FAIL_THRESHOLD = 3;  // After 3 failures, do full error clear
static const unsigned long ENGAGE_COOLDOWN_MS = 200;  // Min time between engage attempts

// Async engage state machine
enum class EngageState : uint8_t {
    IDLE = 0,
    CLEAR_ERRORS,
    SEND_ENGAGE,
    WAIT_ENGAGE,
    SET_VELOCITY,
    FAILED
};
static EngageState engageState = EngageState::IDLE;
static float pendingEngageVelocity = 0;
static unsigned long engageStateStart = 0;
static int engageWaitCount = 0;

void executeSetVelocity(const MotorCommand& cmd) {
    float vel = cmd.target_value;
    
    // Motor control commands update heartbeat (represents active control)
    if (safetyEnabled) {
        receiveJetsonHeartbeat();
    }
    
    // Safety check
    if (safetyEnabled && !motorAllowed) {
        stats.commandErrors++;
        sendErrorResponse(cmd.command_id, 10, "Safety block");
        return;
    }
    
    // Zero velocity -> disengage motor (go to IDLE)
    if (abs(vel) < 0.01) {
        if (motorEngaged) {
            // Set velocity to 0 first, then go to IDLE
            odriveWriteWithTimeout("w axis0.controller.input_vel 0", 20);
            odriveWriteWithTimeout("w axis0.requested_state 1", 20);  // IDLE - releases motor
            motorEngaged = false;
            Serial.println("[MOTOR] Disengaged");
        }
        engageState = EngageState::IDLE;
        commandedVelocity = 0;
        engageFailCount = 0;
        sendSuccessResponse(cmd.command_id, 0, MotorState::IDLE);
        return;
    }
    
    // FAST PATH: If already engaged, just update velocity
    if (motorEngaged) {
        char velCmd[48];
        snprintf(velCmd, sizeof(velCmd), "w axis0.controller.input_vel %.4f", vel);
        odriveWriteWithTimeout(velCmd, 20);
        commandedVelocity = vel;
        sendSuccessResponse(cmd.command_id, vel, MotorState::RUNNING);
        return;
    }
    
    // ENGAGE PATH: Queue engage, don't block command processing
    pendingEngageVelocity = vel;
    
    // Start engage state machine if idle
    if (engageState == EngageState::IDLE) {
        engageState = EngageState::CLEAR_ERRORS;
        engageStateStart = millis();
    }
    
    // ACK immediately - engage happens async
    sendSuccessResponse(cmd.command_id, vel, MotorState::IDLE);
}

// Async engage state machine - called every loop, takes <20ms per step
void servicePendingEngage(unsigned long now) {
    if (engageState == EngageState::IDLE) return;
    if (motorEngaged) {
        engageState = EngageState::IDLE;
        return;
    }
    
    switch (engageState) {
        case EngageState::CLEAR_ERRORS:
            // After too many failures, do full clear
            if (engageFailCount >= ENGAGE_FAIL_THRESHOLD) {
                Serial.println("[MOTOR] Multiple failures - full error clear");
                clearODriveErrorsBlocking();
                engageFailCount = 0;
            } else {
                odriveWriteWithTimeout("w axis0.clear_errors 0", 15);
            }
            engageState = EngageState::SEND_ENGAGE;
            engageStateStart = now;
            break;
            
        case EngageState::SEND_ENGAGE:
            odriveWriteWithTimeout("w axis0.requested_state 8", 15);
            engageState = EngageState::WAIT_ENGAGE;
            engageStateStart = now;
            engageWaitCount = 0;
            break;
            
        case EngageState::WAIT_ENGAGE: {
            // Poll state - ODrive needs ~30-50ms to transition
            // Check every 10ms, up to 10 times (100ms total)
            if (now - engageStateStart < 10) return;  // Wait at least 10ms between polls
            engageStateStart = now;
            engageWaitCount++;
            
            String stateStr = odriveQuery("r axis0.current_state", 15);
            int state = stateStr.toInt();
            
            if (state == 8) {
                // Success!
                engageState = EngageState::SET_VELOCITY;
            } else if (engageWaitCount >= 10) {
                // Timeout - failed
                engageState = EngageState::FAILED;
            }
            // else: keep waiting
            break;
        }
            
        case EngageState::SET_VELOCITY: {
            // Use full command path (known working)
            char velCmd[48];
            snprintf(velCmd, sizeof(velCmd), "w axis0.controller.input_vel %.4f", pendingEngageVelocity);
            odriveWriteWithTimeout(velCmd, 20);
            
            motorEngaged = true;
            commandedVelocity = pendingEngageVelocity;
            engageFailCount = 0;
            stats.motorEngages++;
            Serial.println("[MOTOR] Engaged");
            engageState = EngageState::IDLE;
            break;
        }
            
        case EngageState::FAILED: {
            engageFailCount++;
            stats.motorEngageFails++;
            
            if (engageFailCount <= 3 || engageFailCount % 5 == 0) {
                // Try different error property names (varies by firmware)
                String errStr = odriveQuery("r axis0.active_errors", 15);
                if (errStr.indexOf("invalid") >= 0) {
                    errStr = odriveQuery("r axis0.disarm_reason", 15);
                }
                Serial.print("[MOTOR] Engage failed #");
                Serial.print(engageFailCount);
                Serial.print(" err=");
                Serial.println(errStr);
            }
            
            // Reset to try again with next velocity command
            engageState = EngageState::IDLE;
            lastEngageAttempt = now;  // Apply cooldown
            break;
        }
            
        default:
            engageState = EngageState::IDLE;
            break;
    }
}

void executeSetPosition(const MotorCommand& cmd) {
    float pos = cmd.target_value;
    
    // Motor control commands update heartbeat (represents active control)
    if (safetyEnabled) {
        receiveJetsonHeartbeat();
    }
    
    if (safetyEnabled && !motorAllowed) {
        sendErrorResponse(cmd.command_id, 10, "Safety block");
        return;
    }
    
    odriveCommand("w axis0.controller.config.control_mode 3");  // POSITION
    char posCmd[64];
    snprintf(posCmd, sizeof(posCmd), "w axis0.controller.input_pos %.4f", pos);
    odriveCommand(posCmd);
    odriveCommand("w axis0.requested_state 8");
    
    sendSuccessResponse(cmd.command_id, pos, MotorState::RUNNING);
}

void sendSuccessResponse(uint32_t correlationId, float resultValue, 
                          MotorState state) {
    CommandResponse resp;
    resp.init();
    resp.correlation_id = correlationId;
    resp.success = 1;
    resp.error_code = 0;
    resp.result_value = resultValue;
    resp.state = static_cast<uint8_t>(state);
    
    size_t frameSize = BinaryCodec::encode(txBuffer, sizeof(txBuffer), resp);
    
    if (hasCommandClient && commandClient.connected() && !commandClient.getWriteError()) {
        // Non-blocking write with 15ms timeout for command responses
        size_t written = tcpWriteWithTimeout(commandClient, txBuffer, frameSize, 15);
        if (written == frameSize) {
            markNetworkSuccess();
        }
    }
}

void sendErrorResponse(uint32_t correlationId, uint32_t errorCode, 
                        const char* message) {
    CommandResponse resp;
    resp.init();
    resp.correlation_id = correlationId;
    resp.success = 0;
    resp.error_code = errorCode;
    resp.state = static_cast<uint8_t>(MotorState::ERROR);
    
    size_t frameSize = BinaryCodec::encode(txBuffer, sizeof(txBuffer), resp);
    
    if (hasCommandClient && commandClient.connected() && !commandClient.getWriteError()) {
        // Non-blocking write with timeout
        tcpWriteWithTimeout(commandClient, txBuffer, frameSize, 15);
    }
    
    SAFE_PRINT("[ERR] "); SAFE_PRINT(errorCode); SAFE_PRINT(": "); SAFE_PRINTLN(message);
}

// ==================== ODRIVE COMMUNICATION ====================

bool testODriveConnection() {
    while (Serial2.available()) Serial2.read();
    Serial2.println("r vbus_voltage");
    delay(30);
    String response = odriveReadWithTimeout(50);
    if (response.length() > 0) {
        float voltage = response.toFloat();
        return voltage > 0;
    }
    return false;
}

// Read with timeout to prevent blocking
// Uses char buffer to avoid heap fragmentation, and yields to keep network alive
String odriveReadWithTimeout(unsigned long timeoutMs) {
    static char buffer[64];  // Static buffer to avoid heap allocation
    int idx = 0;
    unsigned long start = millis();
    unsigned long lastYield = start;
    
    while (millis() - start < timeoutMs) {
        // CRITICAL: Yield periodically to let network stack and OTA process
        if (millis() - lastYield >= 5) {
            yield();  // Give time to background tasks
            lastYield = millis();
        }
        
        if (Serial2.available()) {
            char c = Serial2.read();
            if (c == '\n') {
                buffer[idx] = '\0';
                return String(buffer);
            }
            if (idx < sizeof(buffer) - 1) {
                buffer[idx++] = c;
            }
        }
    }
    
    buffer[idx] = '\0';
    
    // Timeout - return whatever we got (may be partial)
    // Don't spam logs - this is rare and expected occasionally
    return String(buffer);
}

String odriveRead(const char* property) {
    while (Serial2.available()) Serial2.read();
    Serial2.print("r ");
    Serial2.println(property);
    delay(20);
    return odriveReadWithTimeout(50);
}

// Fast command - no delay, for streaming velocity updates
// Non-blocking serial write with timeout - prevents hanging when ODrive stops reading
bool odriveWriteWithTimeout(const char* cmd, unsigned long timeoutMs) {
    if (!odriveConnected) return false;
    
    stats.odriveWritesSent++;
    size_t len = strlen(cmd);
    unsigned long start = millis();
    size_t written = 0;
    
    while (written < len && (millis() - start) < timeoutMs) {
        int space = Serial2.availableForWrite();
        if (space > 0) {
            size_t toWrite = min((size_t)space, len - written);
            written += Serial2.write(cmd + written, toWrite);
        } else {
            yield();  // Keep network alive while waiting
        }
        
        // Feed watchdog during long writes
        if (millis() - start > 50) {
            rp2040.wdt_reset();
        }
    }
    
    // Send newline
    if (written == len) {
        unsigned long nlStart = millis();
        while (Serial2.availableForWrite() < 1 && (millis() - nlStart) < 50) {
            yield();
        }
        if (Serial2.availableForWrite() > 0) {
            Serial2.write('\n');
            return true;
        }
    }
    
    stats.odriveWritesTimeout++;
    if (written < len) {
        Serial.print("[ODRIVE] Write timeout! Only wrote ");
        Serial.print(written);
        Serial.print("/");
        Serial.print(len);
        Serial.println(" bytes");
        return false;
    }
    return true;
}

void odriveCommandFast(const char* cmd) {
    if (!odriveConnected) return;
    odriveWriteWithTimeout(cmd, 50);  // 50ms timeout for fast commands
}

// Slow command - with delay, for state changes that need to settle
void odriveCommand(const char* cmd) {
    if (!odriveConnected) return;
    while (Serial2.available()) Serial2.read();
    odriveWriteWithTimeout(cmd, 50);  // 50ms timeout, no delay
    yield();
}

// ==================== OPTIMIZED SHORTHAND COMMANDS ====================
// These use ODrive's shorthand ASCII protocol which is much faster
// See: https://docs.odriverobotics.com/v/latest/manual/ascii-protocol.html

// Set velocity - use full property path (known working) for now
// TODO: Test shorthand "v 0 <vel>" format later
bool odriveSetVelocityFast(float velocity) {
    if (!odriveConnected) return false;
    char cmd[48];
    // Use full property path - known to work
    snprintf(cmd, sizeof(cmd), "w axis0.controller.input_vel %.4f", velocity);
    
    // Debug: log when setting to 0
    if (abs(velocity) < 0.01) {
        Serial.print("[ODRIVE] Stop cmd: '"); Serial.print(cmd); Serial.println("'");
    }
    
    return odriveWriteWithTimeout(cmd, 20);
}

// Get position and velocity in ONE query using "f 0" - returns both!
bool odriveGetFeedback(float* pos, float* vel) {
    if (!odriveConnected) return false;
    
    // Flush input
    while (Serial2.available()) Serial2.read();
    
    // Send shorthand feedback command
    if (!odriveWriteWithTimeout("f 0", 10)) return false;
    
    // Read response "pos vel\n"
    String response = odriveReadWithTimeout(25);
    if (response.length() == 0) return false;
    
    int spacePos = response.indexOf(' ');
    if (spacePos < 0) return false;
    
    *pos = response.substring(0, spacePos).toFloat();
    *vel = response.substring(spacePos + 1).toFloat();
    return true;
}

// Clear all errors with single "sc" command
bool odriveClearErrorsFast() {
    if (!odriveConnected) return false;
    return odriveWriteWithTimeout("sc", 15);
}

// Set axis state using shorthand
bool odriveSetStateFast(int state) {
    if (!odriveConnected) return false;
    char cmd[16];
    snprintf(cmd, sizeof(cmd), "w axis0.requested_state %d", state);
    return odriveWriteWithTimeout(cmd, 15);
}

// NON-BLOCKING: Start clear errors operation
void startClearODriveErrors() {
    if (odriveOp.state != ODriveOpState::IDLE) return;  // Already busy
    odriveOp.startOperation(ODriveOpState::CLEAR_IDLE);
}

// NON-BLOCKING: Check if clear errors is complete
bool isClearODriveErrorsDone() {
    return odriveOp.state == ODriveOpState::IDLE && odriveOp.operationComplete;
}

// BLOCKING version (only for setup, not hot path)
void clearODriveErrorsBlocking() {
    odriveWriteWithTimeout("w axis0.requested_state 1", 30);
    // Use clear_errors command (works on most firmware versions)
    odriveWriteWithTimeout("w axis0.clear_errors 1", 30);
    Serial.println("[ODRIVE] Errors cleared");
}

// ==================== ODRIVE STATE MACHINE SERVICE ====================
// Call this every loop - it advances ODrive operations one step at a time
// Each step takes <5ms, never blocks

void serviceODriveOperations(unsigned long now) {
    if (odriveOp.state == ODriveOpState::IDLE) return;
    
    // Check if we need to wait before next step
    if (!odriveOp.waitComplete(now)) return;
    
    switch (odriveOp.state) {
        // ===== CLEAR ERRORS SEQUENCE =====
        case ODriveOpState::CLEAR_IDLE:
            odriveWriteWithTimeout("w axis0.requested_state 1", 20);
            odriveOp.advanceTo(ODriveOpState::CLEAR_WAIT_IDLE, 15);
            break;
            
        case ODriveOpState::CLEAR_WAIT_IDLE:
            // Use clear_errors command (works on newer firmware)
            odriveWriteWithTimeout("w axis0.clear_errors 1", 20);
            odriveOp.advanceTo(ODriveOpState::CLEAR_DONE, 10);
            break;
            
        // Skip unused intermediate states - go straight to done
        case ODriveOpState::CLEAR_AXIS:
        case ODriveOpState::CLEAR_ENCODER:
        case ODriveOpState::CLEAR_MOTOR:
            odriveOp.advanceTo(ODriveOpState::CLEAR_DONE, 1);
            break;
            
        case ODriveOpState::CLEAR_DONE:
            Serial.println("[ODRIVE] Errors cleared (async)");
            odriveOp.complete(true);
            break;
            
        // ===== WATCHDOG ENABLE SEQUENCE =====
        case ODriveOpState::WD_ENABLE_CLEAR_ERRORS:
            startClearODriveErrors();
            odriveOp.advanceTo(ODriveOpState::WD_ENABLE_WAIT_CLEAR, 5);
            break;
            
        case ODriveOpState::WD_ENABLE_WAIT_CLEAR:
            // Wait for clear to complete (check every 5ms)
            if (isClearODriveErrorsDone()) {
                char cmd[64];
                snprintf(cmd, sizeof(cmd), "w axis0.config.watchdog_timeout %.3f", odriveOp.watchdogTimeoutSec);
                odriveWriteWithTimeout(cmd, 30);
                odriveOp.advanceTo(ODriveOpState::WD_ENABLE_SET_TIMEOUT, 15);
            } else {
                odriveOp.advanceTo(ODriveOpState::WD_ENABLE_WAIT_CLEAR, 5);  // Keep waiting
            }
            break;
            
        case ODriveOpState::WD_ENABLE_SET_TIMEOUT:
            odriveWriteWithTimeout("u 0", 20);  // Feed before enable
            odriveOp.advanceTo(ODriveOpState::WD_ENABLE_FEED1, 10);
            break;
            
        case ODriveOpState::WD_ENABLE_FEED1:
            odriveWriteWithTimeout("w axis0.config.enable_watchdog 1", 30);
            odriveOp.advanceTo(ODriveOpState::WD_ENABLE_SET_ENABLE, 15);
            break;
            
        case ODriveOpState::WD_ENABLE_SET_ENABLE:
            odriveWriteWithTimeout("u 0", 20);  // Feed after enable
            odriveOp.advanceTo(ODriveOpState::WD_ENABLE_DONE, 5);
            break;
            
        case ODriveOpState::WD_ENABLE_DONE:
            odriveWatchdogEnabled = true;
            Serial.print("[SAFETY] ODrive watchdog ENABLED: ");
            Serial.print((int)(odriveOp.watchdogTimeoutSec * 1000)); Serial.println("ms (async)");
            odriveOp.complete(true);
            break;
            
        // ===== WATCHDOG DISABLE =====
        case ODriveOpState::WD_DISABLE_SEND:
            odriveWriteWithTimeout("w axis0.config.enable_watchdog 0", 30);
            odriveOp.advanceTo(ODriveOpState::WD_DISABLE_DONE, 10);
            break;
            
        case ODriveOpState::WD_DISABLE_DONE:
            odriveWatchdogEnabled = false;
            Serial.println("[SAFETY] ODrive watchdog DISABLED (async)");
            odriveOp.complete(true);
            break;
            
        // ===== MOTOR ENGAGE SEQUENCE =====
        case ODriveOpState::ENGAGE_CLEAR:
            odriveWriteWithTimeout("w axis0.clear_errors 0", 30);
            odriveOp.advanceTo(ODriveOpState::ENGAGE_WAIT_CLEAR, 10);
            break;
            
        case ODriveOpState::ENGAGE_WAIT_CLEAR:
            odriveWriteWithTimeout("w axis0.requested_state 8", 30);  // CLOSED_LOOP_CONTROL
            odriveOp.advanceTo(ODriveOpState::ENGAGE_REQUEST_STATE, 25);
            break;
            
        case ODriveOpState::ENGAGE_REQUEST_STATE:
            // Check state
            {
                String stateStr = odriveQuery("r axis0.current_state", 25);
                int state = stateStr.toInt();
                if (state == 8) {
                    // Success - set velocity
                    char velCmd[64];
                    snprintf(velCmd, sizeof(velCmd), "w axis0.controller.input_vel %.4f", odriveOp.targetVelocity);
                    odriveWriteWithTimeout(velCmd, 30);
                    odriveOp.advanceTo(ODriveOpState::ENGAGE_DONE, 0);
                } else {
                    // Failed
                    odriveOp.advanceTo(ODriveOpState::ENGAGE_FAILED, 0);
                }
            }
            break;
            
        case ODriveOpState::ENGAGE_DONE:
            motorEngaged = true;
            commandedVelocity = odriveOp.targetVelocity;
            stats.motorEngages++;
            sendSuccessResponse(odriveOp.commandId, odriveOp.targetVelocity, MotorState::RUNNING);
            Serial.println("[MOTOR] Engaged (async)");
            odriveOp.complete(true);
            break;
            
        case ODriveOpState::ENGAGE_FAILED: {
            motorEngaged = false;
            stats.motorEngageFails++;
            
            // Read error (try different property names for firmware compatibility)
            String errStr = odriveQuery("r axis0.active_errors", 25);
            if (errStr.indexOf("invalid") >= 0) {
                errStr = odriveQuery("r axis0.disarm_reason", 25);
            }
            uint32_t err = strtoul(errStr.c_str(), NULL, 10);
            currentTelemetry.error_flags = err;
            currentTelemetry.state = static_cast<uint8_t>(MotorState::ERROR);
            
            Serial.print("[MOTOR] Engage failed (async), error=0x");
            Serial.println(err, HEX);
            
            sendErrorResponse(odriveOp.commandId, 20, "Engage failed");
            odriveOp.complete(false);
            break;
        }
            
        default:
            // Unknown state - reset
            odriveOp.complete(false);
            break;
    }
}

// Helper: Send ODrive command and read response with timeout
// Returns empty string on timeout, prevents blocking
String odriveQuery(const char* query, unsigned long timeoutMs) {
    unsigned long start = millis();
    stats.odriveQueriesSent++;
    
    while (Serial2.available()) Serial2.read();  // Flush input
    
    // Use non-blocking write
    if (!odriveWriteWithTimeout(query, 50)) {
        stats.odriveWritesTimeout++;
        return "";
    }
    
    yield();
    // No delay() - use polling in odriveReadWithTimeout
    String result = odriveReadWithTimeout(timeoutMs);
    
    if (result.length() == 0) {
        stats.odriveQueriesTimeout++;
    }
    
    // Log slow queries
    unsigned long queryTime = millis() - start;
    if (queryTime > 50) {
        Serial.print("[ODRIVE] Slow query '"); Serial.print(query);
        Serial.print("' took "); Serial.print(queryTime); Serial.println("ms");
    }
    return result;
}

// State machine for non-blocking ODrive telemetry reads
// Reads ONE value per call to keep main loop responsive
enum class TelemetryReadPhase : uint8_t {
    VELOCITY,       // Always read - most important
    STATE,          // Always read  
    AXIS_ERROR,     // Always read
    ENCODER_ERROR,  // Only if needed
    MOTOR_ERROR,    // Only if needed
    VOLTAGE,        // Every Nth cycle
    DONE
};

static TelemetryReadPhase telemPhase = TelemetryReadPhase::VELOCITY;
static uint32_t pendingAxisError = 0;
static int telemCycleCount = 0;
static int consecutiveFailures = 0;

void readODriveTelemetry() {
    if (!odriveConnected) {
        static unsigned long lastCheck = 0;
        if (millis() - lastCheck > 2000) {
            odriveConnected = testODriveConnection();
            lastCheck = millis();
            if (odriveConnected) {
                Serial.println("[ODRIVE] Reconnected!");
                consecutiveFailures = 0;
                readODriveConfig();  // Re-read config on reconnect
            }
        }
        return;
    }
    
    String val;
    
    // Read ONE value per call based on current phase
    switch (telemPhase) {
        case TelemetryReadPhase::VELOCITY:
            // Use full property path - known to work
            val = odriveQuery("r axis0.pos_vel_mapper.vel", 25);
            val.trim();
            if (val.length() > 0 && (val[0] >= '0' && val[0] <= '9' || val[0] == '-')) {
                currentTelemetry.velocity = val.toFloat();
                consecutiveFailures = 0;
            } else {
                consecutiveFailures++;
            }
            telemPhase = TelemetryReadPhase::STATE;
            break;
            
        case TelemetryReadPhase::STATE:
            val = odriveQuery("r axis0.current_state", 25);
            val.trim();
            if (val.length() > 0 && val[0] >= '0' && val[0] <= '9') {
                int state = val.toInt();
                switch (state) {
                    case 1: currentTelemetry.state = static_cast<uint8_t>(MotorState::IDLE); break;
                    case 3: case 4: case 6: case 11: case 12:
                        currentTelemetry.state = static_cast<uint8_t>(MotorState::CALIBRATING); break;
                    case 8: currentTelemetry.state = static_cast<uint8_t>(MotorState::RUNNING); break;
                    default: currentTelemetry.state = static_cast<uint8_t>(MotorState::UNKNOWN); break;
                }
            }
            telemPhase = TelemetryReadPhase::AXIS_ERROR;
            break;
            
        case TelemetryReadPhase::AXIS_ERROR:
            // Try active_errors first (newer firmware), fall back to disarm_reason
            val = odriveQuery("r axis0.active_errors", 25);
            val.trim();
            if (val.indexOf("invalid") >= 0) {
                val = odriveQuery("r axis0.disarm_reason", 25);
                val.trim();
            }
            if (val.length() > 0 && val[0] >= '0' && val[0] <= '9') {
                pendingAxisError = strtoul(val.c_str(), NULL, 10);
            } else {
                pendingAxisError = 0;
            }
            
            // Decide next phase based on error flags
            if (pendingAxisError & 0x0010) {
                telemPhase = TelemetryReadPhase::ENCODER_ERROR;
            } else if (pendingAxisError & 0x0040) {
                telemPhase = TelemetryReadPhase::MOTOR_ERROR;
            } else {
                // No sub-errors to read, finalize
                finalizeErrorReading(pendingAxisError, 0, 0);
                telemPhase = TelemetryReadPhase::VOLTAGE;
            }
            break;
            
        case TelemetryReadPhase::ENCODER_ERROR: {
            uint32_t encoderError = 0;
            val = odriveQuery("r axis0.encoder0.error", 25);
            val.trim();
            if (val.length() > 0 && val[0] >= '0' && val[0] <= '9') {
                encoderError = strtoul(val.c_str(), NULL, 10);
            }
            
            if (pendingAxisError & 0x0040) {
                telemPhase = TelemetryReadPhase::MOTOR_ERROR;
            } else {
                finalizeErrorReading(pendingAxisError, encoderError, 0);
                telemPhase = TelemetryReadPhase::VOLTAGE;
            }
            break;
        }
            
        case TelemetryReadPhase::MOTOR_ERROR: {
            uint32_t motorError = 0;
            val = odriveQuery("r axis0.motor.error", 25);
            val.trim();
            if (val.length() > 0 && val[0] >= '0' && val[0] <= '9') {
                motorError = strtoul(val.c_str(), NULL, 10);
            }
            finalizeErrorReading(pendingAxisError, 0, motorError);
            telemPhase = TelemetryReadPhase::VOLTAGE;
            break;
        }
            
        case TelemetryReadPhase::VOLTAGE:
            // Only read voltage every 5 cycles to reduce load
            telemCycleCount++;
            if (telemCycleCount % 5 == 0) {
                val = odriveQuery("r vbus_voltage", 25);
                val.trim();
                if (val.length() > 0 && val[0] >= '0' && val[0] <= '9') {
                    currentTelemetry.bus_voltage = val.toFloat();
                }
            }
            telemPhase = TelemetryReadPhase::DONE;
            break;
            
        case TelemetryReadPhase::DONE:
            // Cycle complete, restart
            telemPhase = TelemetryReadPhase::VELOCITY;
            break;
    }
    
    // Detect ODrive communication problems
    if (consecutiveFailures > 10) {
        Serial.println("[ODRIVE] Too many failures, marking disconnected");
        odriveConnected = false;
        consecutiveFailures = 0;
    }
    
    // Always include static data
    currentTelemetry.control_mode = static_cast<uint8_t>(ControlMode::VELOCITY);
    currentTelemetry.vel_limit = odriveVelLimit;
    currentTelemetry.current_limit = odriveCurrentLimit;
    currentTelemetry.accel_limit = odriveAccelLimit;
    currentTelemetry.decel_limit = odriveDecelLimit;
}

void finalizeErrorReading(uint32_t axisError, uint32_t encoderError, uint32_t motorError) {
    // Pack errors
    currentTelemetry.error_flags = (axisError & 0xFFFF) | 
                                   ((encoderError & 0xFF) << 16) |
                                   ((motorError & 0xFF) << 24);
    
    // Only set ERROR state if there's a real error (ignore ERROR_NONE = 0x01)
    static uint32_t lastLoggedError = 0;
    if (axisError > 1) {
        currentTelemetry.state = static_cast<uint8_t>(MotorState::ERROR);
        if (currentTelemetry.error_flags != lastLoggedError) {
            Serial.print("[ODRIVE ERROR] axis=0x");
            Serial.print(axisError, HEX);
            if (encoderError) { Serial.print(" enc=0x"); Serial.print(encoderError, HEX); }
            if (motorError) { Serial.print(" motor=0x"); Serial.print(motorError, HEX); }
            Serial.println();
            lastLoggedError = currentTelemetry.error_flags;
        }
    } else {
        currentTelemetry.error_flags = 0;
        if (lastLoggedError != 0) {
            Serial.println("[ODRIVE] Errors cleared");
            lastLoggedError = 0;
        }
    }
}

// ==================== ODRIVE CONFIGURATION ====================

void applyHubMotorConfig() {
    Serial.println("\n[CONFIG] Applying hub motor configuration...");
    
    if (!odriveConnected) {
        Serial.println("[ERROR] ODrive not connected!");
        return;
    }
    
    // System config
    odriveCommand("w config.enable_uart_a 1");
    odriveCommand("w config.uart_a_baudrate 115200");
    odriveCommand("w config.dc_bus_undervoltage_trip_level 34.0");
    odriveCommand("w config.dc_bus_overvoltage_trip_level 44.0");
    odriveCommand("w config.dc_max_positive_current 60.0");
    odriveCommand("w config.dc_max_negative_current -20.0");
    
    // Motor config
    odriveCommand("w axis0.config.motor.motor_type 0");
    odriveCommand("w axis0.config.motor.pole_pairs 10");
    odriveCommand("w axis0.config.motor.torque_constant 0.306");
    odriveCommand("w axis0.config.motor.current_soft_max 30.0");
    odriveCommand("w axis0.config.motor.current_hard_max 35.0");
    odriveCommand("w axis0.config.motor.calibration_current 10.0");
    odriveCommand("w axis0.config.motor.resistance_calib_max_voltage 10.0");
    odriveCommand("w axis0.config.motor.current_control_bandwidth 1000.0");
    
    // Controller config
    odriveCommand("w axis0.controller.config.control_mode 2");
    odriveCommand("w axis0.controller.config.input_mode 2");
    odriveCommand("w axis0.controller.config.pos_gain 30.0");
    odriveCommand("w axis0.controller.config.vel_gain 6.5");
    odriveCommand("w axis0.controller.config.vel_integrator_gain 0.2");
    odriveCommand("w axis0.controller.config.vel_integrator_limit 1.0");
    odriveCommand("w axis0.controller.config.vel_limit 2.1");
    odriveCommand("w axis0.controller.config.vel_limit_tolerance 1.1");
    odriveCommand("w axis0.controller.config.vel_ramp_rate 1000.0");
    odriveCommand("w axis0.controller.config.enable_vel_limit 1");
    odriveCommand("w axis0.controller.config.enable_overspeed_error 1");
    
    // Hall encoder
    odriveCommand("w hall_encoder0.config.enabled 1");
    odriveCommand("w axis0.config.load_encoder 8");
    odriveCommand("w axis0.config.commutation_encoder 8");
    odriveCommand("w axis0.config.encoder_bandwidth 100.0");
    odriveCommand("w axis0.config.commutation_encoder_bandwidth 100.0");
    
    // Mapper
    odriveCommand("w axis0.pos_vel_mapper.config.scale 0.22222222222");
    odriveCommand("w axis0.commutation_mapper.config.scale 10.0");
    odriveCommand("w axis0.commutation_mapper.config.circular 1");
    
    // Trajectory
    odriveCommand("w axis0.trap_traj.config.vel_limit 2.1");
    odriveCommand("w axis0.trap_traj.config.accel_limit 0.5");
    odriveCommand("w axis0.trap_traj.config.decel_limit 2.1");
    
    // Calibration
    odriveCommand("w axis0.config.calibration_lockin.current 20.0");
    odriveCommand("w axis0.config.calibration_lockin.ramp_time 0.4");
    odriveCommand("w axis0.config.calibration_lockin.ramp_distance 0.5");
    odriveCommand("w axis0.config.startup_motor_calibration 0");
    odriveCommand("w axis0.config.startup_closed_loop_control 0");
    
    Serial.println("[CONFIG] Complete!");
}

// ==================== SERIAL COMMANDS (DEBUG) ====================

void checkSerialCommands() {
    if (!Serial.available()) return;
    
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    String cmdLower = cmd;
    cmdLower.toLowerCase();
    
    if (cmdLower == "status") {
        printStatus();
    } else if (cmdLower == "help") {
        printHelp();
    } else if (cmdLower.startsWith("vel ")) {
        float vel = cmdLower.substring(4).toFloat();
        MotorCommand mcmd;
        mcmd.init();
        mcmd.command_type = static_cast<uint8_t>(CommandType::SET_VELOCITY);
        mcmd.target_value = vel;
        executeCommand(mcmd);
    } else if (cmdLower == "idle" || cmdLower == "stop") {
        MotorCommand mcmd;
        mcmd.init();
        mcmd.command_type = static_cast<uint8_t>(CommandType::STOP);
        executeCommand(mcmd);
    } else if (cmdLower == "config") {
        applyHubMotorConfig();
    } else if (cmdLower == "calibrate") {
        MotorCommand mcmd;
        mcmd.init();
        mcmd.command_type = static_cast<uint8_t>(CommandType::CALIBRATE);
        executeCommand(mcmd);
    } else if (cmdLower == "save") {
        odriveCommand("ss");
        Serial.println("Configuration saved");
    } else if (cmdLower == "clearerrors") {
        clearODriveErrorsBlocking();
        Serial.println("Errors cleared");
    } else if (cmdLower == "safety on") {
        safetyEnabled = true;
        lastJetsonHeartbeat = millis();
        enableODriveWatchdog();
        Serial.println("Safety ENABLED");
    } else if (cmdLower == "safety off") {
        safetyEnabled = false;
        motorAllowed = true;
        disableODriveWatchdog();
        Serial.println("Safety DISABLED");
    } else if (cmdLower == "reboot") {
        rp2040.reboot();
    } else if (cmdLower.startsWith("r ") || cmdLower.startsWith("w ")) {
        while (Serial2.available()) Serial2.read();
        Serial2.println(cmd);
        delay(50);
        Serial.print("ODrive> ");
        // Use timeout read instead of blocking readStringUntil
        String response = odriveReadWithTimeout(100);
        if (response.length() > 0) {
            Serial.println(response);
        } else {
            Serial.println("(no response)");
        }
    }
}

void printStats(unsigned long now) {
    Serial.println("\n═══════════════ RUNNING STATS ═══════════════");
    
    // Timing
    float avgLoopMs = stats.loopCount > 0 ? (stats.totalLoopTimeUs / stats.loopCount) / 1000.0f : 0;
    Serial.print("Loops: "); Serial.print(stats.loopCount);
    Serial.print(" | Avg: "); Serial.print(avgLoopMs, 2); Serial.print("ms");
    Serial.print(" | Max: "); Serial.print(stats.maxLoopTimeUs / 1000); Serial.print("ms");
    Serial.print(" | Slow(>10ms): "); Serial.print(stats.slowLoopCount);
    Serial.print(" | VSlow(>50ms): "); Serial.println(stats.verySlowLoopCount);
    
    // Commands
    Serial.print("Commands: rx="); Serial.print(stats.commandsReceived);
    Serial.print(" exec="); Serial.print(stats.commandsExecuted);
    Serial.print(" drop="); Serial.print(stats.commandsDropped);
    Serial.print(" err="); Serial.print(stats.commandErrors);
    Serial.print(" hb="); Serial.println(stats.heartbeatsReceived);
    
    // Network
    Serial.print("Network: udpTx="); Serial.print(stats.udpTelemetrySent);
    Serial.print(" tcpRx="); Serial.print(stats.tcpBytesReceived);
    Serial.print(" tcpTx="); Serial.print(stats.tcpBytesSent);
    Serial.print(" disconn="); Serial.print(stats.socketDisconnects);
    Serial.print(" reconn="); Serial.println(stats.socketReconnects);
    
    // ODrive
    Serial.print("ODrive: queries="); Serial.print(stats.odriveQueriesSent);
    Serial.print(" timeout="); Serial.print(stats.odriveQueriesTimeout);
    Serial.print(" writes="); Serial.print(stats.odriveWritesSent);
    Serial.print(" wtimeout="); Serial.println(stats.odriveWritesTimeout);
    
    Serial.print("Motor: engages="); Serial.print(stats.motorEngages);
    Serial.print(" fails="); Serial.print(stats.motorEngageFails);
    Serial.print(" estops="); Serial.println(stats.emergencyStops);
    
    // Peak subsystem times per loop (since last stats print)
    Serial.print("Peak/loop(ms): odrive="); Serial.print(stats.peakOdriveMs);
    Serial.print(" cmd="); Serial.println(stats.peakCommandMs);
    
    Serial.println("══════════════════════════════════════════════");
    
    // Reset periodic stats
    stats.resetPeriodic();
}

void printStatus() {
    unsigned long now = millis();
    Serial.println("\n════════════════ STATUS ════════════════");
    Serial.print("Node ID:       "); Serial.println(NODE_ID);
    Serial.print("IP Address:    "); Serial.println(eth.localIP());
    Serial.print("Uptime:        "); Serial.print((now - bootTime) / 1000); Serial.println(" sec");
    Serial.print("Free Heap:     "); Serial.print(rp2040.getFreeHeap()); Serial.println(" bytes");
    Serial.print("Eth Link:      "); Serial.println(eth.connected() ? "UP" : "DOWN");
    
    Serial.println("\n─── Network Connections ───");
    Serial.print("Command client:  ");
    if (hasCommandClient && commandClient.connected()) {
        Serial.print("CONNECTED from "); Serial.print(commandClient.remoteIP());
        Serial.print(" ("); Serial.print((now - lastCommandActivity) / 1000); Serial.println("s ago)");
    } else {
        Serial.println("NONE");
    }
    Serial.print("Telemetry clients: "); Serial.println(telemetryClientCount);
    for (int i = 0; i < MAX_TELEMETRY_CLIENTS; i++) {
        if (telemetryClients[i] && telemetryClients[i].connected()) {
            Serial.print("  ["); Serial.print(i); Serial.print("] ");
            Serial.print(telemetryClients[i].remoteIP());
            Serial.print(" ("); Serial.print((now - telemetryClientActivity[i]) / 1000); Serial.println("s ago)");
        }
    }
    
    Serial.println("\n─── Diagnostics ───");
    Serial.print("Network ops:     "); Serial.println(networkOpsCount);
    Serial.print("Commands recv:   "); Serial.println(diag.commandCount);
    Serial.print("Slow loops:      "); Serial.println(diag.slowLoopCount);
    Serial.print("Network issues:  "); Serial.println(diag.networkIssueCount);
    Serial.print("Last cmd:        ");
    if (diag.lastCommandTime > 0) {
        Serial.print((now - diag.lastCommandTime) / 1000); Serial.println("s ago");
    } else {
        Serial.println("never");
    }
    Serial.print("Last heartbeat:  ");
    if (diag.lastHeartbeatRxTime > 0) {
        Serial.print((now - diag.lastHeartbeatRxTime) / 1000); Serial.println("s ago");
    } else {
        Serial.println("never");
    }
    
    Serial.println("\n─── ODrive ───");
    Serial.print("Connected:     "); Serial.println(odriveConnected ? "YES" : "NO");
    Serial.print("Motor engaged: "); Serial.println(motorEngaged ? "YES" : "NO");
    if (odriveConnected) {
        Serial.print("Bus Voltage:   "); Serial.print(currentTelemetry.bus_voltage, 1); Serial.println(" V");
        Serial.print("Velocity:      "); Serial.print(currentTelemetry.velocity, 3); Serial.println(" t/s");
        Serial.print("Commanded:     "); Serial.print(commandedVelocity, 3); Serial.println(" t/s");
        Serial.print("Error flags:   0x"); Serial.println(currentTelemetry.error_flags, HEX);
    }
    
    Serial.println("\n─── Safety ───");
    Serial.print("Enabled:       "); Serial.println(safetyEnabled ? "YES" : "NO");
    Serial.print("Motor allowed: "); Serial.println(motorAllowed ? "YES" : "NO");
    Serial.print("Jetson conn:   "); Serial.println(jetsonConnected ? "YES" : "NO");
    if (safetyEnabled) {
        Serial.print("Jetson HB age: "); Serial.print(now - lastJetsonHeartbeat);
        Serial.print("/"); Serial.print(JETSON_HEARTBEAT_TIMEOUT_MS); Serial.println(" ms");
    }
    Serial.println("════════════════════════════════════════\n");
}

void printHelp() {
    Serial.println("\n╔════════════════════════════════════════╗");
    Serial.println("║     OneTouch Bridge Commands           ║");
    Serial.println("╚════════════════════════════════════════╝");
    
    Serial.println("\n=== Motor Control ===");
    Serial.println("  vel <n>     - Set velocity (turns/sec)");
    Serial.println("  idle/stop   - Stop motor (coast)");
    Serial.println("  calibrate   - Run calibration");
    
    Serial.println("\n=== Configuration ===");
    Serial.println("  config      - Apply hub motor config");
    Serial.println("  save        - Save to ODrive flash");
    Serial.println("  clearerrors - Clear all errors");
    
    Serial.println("\n=== Safety ===");
    Serial.println("  safety on   - Enable safety system");
    Serial.println("  safety off  - Disable safety");
    
    Serial.println("\n=== System ===");
    Serial.println("  status      - Show status");
    Serial.println("  reboot      - Reboot Pico");
    Serial.println("  r <prop>    - Read ODrive property");
    Serial.println("  w <p> <v>   - Write ODrive property");
    Serial.println();
}

