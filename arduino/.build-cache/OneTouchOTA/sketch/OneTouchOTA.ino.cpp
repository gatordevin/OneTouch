#include <Arduino.h>
#line 1 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchOTA\\OneTouchOTA.ino"
/**
 * OneTouchOTA - Minimal OTA Update Example for W5100S-EVB-Pico2
 * 
 * This sketch enables Over-The-Air firmware updates using the built-in
 * ArduinoOTA library with the arduino-pico core's native W5100 driver.
 * 
 * Hardware: Wiznet W5100S-EVB-Pico2 (RP2350 + W5100S)
 * Core: earlephilhower/arduino-pico
 * 
 * Usage:
 *   1. Upload this sketch via USB (first time only)
 *   2. Open Serial Monitor to see the assigned IP
 *   3. In Arduino IDE: Tools > Port > Select "onetouch-pico at <IP>" (Network Port)
 *   4. Upload new sketches - they'll go over the network!
 * 
 * NOTE: This uses the core's built-in lwIP W5100 driver, NOT the external
 *       Ethernet library. If you have conflicts, remove or rename:
 *       Documents/Arduino/libraries/Ethernet
 */

#include <SPI.h>
#include <W5100lwIP.h>     // arduino-pico core's native W5100 driver
#include <ArduinoOTA.h>

// --- CONFIGURATION ---
#define ETHERNET_CS     17         // W5100S chip select pin
#define ETHERNET_INT    21         // W5100S interrupt pin (optional)
#define STATUS_LED      LED_BUILTIN
#define OTA_PASSWORD    "" // No password for easy CLI uploads (set to "onetouch" for security)

// Network config
byte mac[] = {0xDE, 0xAD, 0xBE, 0xEF, 0xFE, 0xED};

// Version tracking (increment this with each update to verify OTA works)
const char* FIRMWARE_VERSION = "1.0.0";

// --- HARDWARE ---
Wiznet5100lwIP eth(ETHERNET_CS);   // W5100S driver instance

// --- STATE ---
bool ethernetConnected = false;
bool otaInProgress = false;

#line 44 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchOTA\\OneTouchOTA.ino"
void setup();
#line 234 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchOTA\\OneTouchOTA.ino"
void loop();
#line 44 "C:\\Users\\gator\\Documents\\Develop\\OneTouch\\arduino\\OneTouchOTA\\OneTouchOTA.ino"
void setup() {
  // Initialize LED
  pinMode(STATUS_LED, OUTPUT);
  digitalWrite(STATUS_LED, HIGH);  // LED on during setup
  
  // Serial for debugging
  Serial.begin(115200);
  delay(2000);  // Wait for serial
  
  Serial.println();
  Serial.println("================================================");
  Serial.println("   OneTouch OTA Example (arduino-pico core)");
  Serial.print("   Firmware Version: ");
  Serial.println(FIRMWARE_VERSION);
  Serial.println("================================================");
  Serial.println();
  
  // Initialize SPI for W5100S
  SPI.begin();
  
  // Set up the W5100S with MAC address
  // setSPI() not needed for default SPI pins on W5100S-EVB-Pico2
  
  Serial.print("Starting Ethernet with DHCP...");
  
  // Start Ethernet with DHCP
  if (!eth.begin(mac)) {
    Serial.println(" FAILED!");
    Serial.println("ERROR: Could not start Ethernet.");
    Serial.println("Check W5100S connections and cable.");
    
    // Blink LED rapidly to indicate error
    while (true) {
      digitalWrite(STATUS_LED, !digitalRead(STATUS_LED));
      delay(100);
    }
  }
  
  // Wait for link and DHCP
  Serial.println(" waiting for IP...");
  
  unsigned long startTime = millis();
  while (!eth.connected() && millis() - startTime < 30000) {
    delay(500);
    Serial.print(".");
  }
  
  if (!eth.connected()) {
    Serial.println();
    Serial.println("ERROR: No network connection after 30 seconds.");
    while (true) {
      digitalWrite(STATUS_LED, !digitalRead(STATUS_LED));
      delay(200);
    }
  }
  
  ethernetConnected = true;
  Serial.println(" OK!");
  
  // Print network info
  Serial.println();
  Serial.println("Network Configuration:");
  Serial.print("  IP Address:  ");
  Serial.println(eth.localIP());
  Serial.print("  Subnet Mask: ");
  Serial.println(eth.subnetMask());
  Serial.print("  Gateway:     ");
  Serial.println(eth.gatewayIP());
  Serial.println();
  
  // =========================================================
  // ARDUINO OTA SETUP
  // =========================================================
  
  // Set hostname (appears in Arduino IDE port selection)
  ArduinoOTA.setHostname("onetouch-pico");
  
  // Set password (optional but recommended)
  if (strlen(OTA_PASSWORD) > 0) {
    ArduinoOTA.setPassword(OTA_PASSWORD);
    Serial.println("OTA Password: Enabled");
  } else {
    Serial.println("OTA Password: Disabled (not recommended)");
  }
  
  // Callback: OTA Start
  ArduinoOTA.onStart([]() {
    otaInProgress = true;
    String type = ArduinoOTA.getCommand() == U_FLASH ? "sketch" : "filesystem";
    Serial.println();
    Serial.println("================================================");
    Serial.println("   OTA UPDATE STARTING");
    Serial.print("   Type: ");
    Serial.println(type);
    Serial.println("================================================");
    Serial.println();
    
    digitalWrite(STATUS_LED, LOW);
  });
  
  // Callback: OTA End
  ArduinoOTA.onEnd([]() {
    otaInProgress = false;
    Serial.println();
    Serial.println("================================================");
    Serial.println("   OTA UPDATE COMPLETE!");
    Serial.println("   Rebooting...");
    Serial.println("================================================");
    Serial.println();
    
    // Flash LED to indicate success
    for (int i = 0; i < 5; i++) {
      digitalWrite(STATUS_LED, HIGH);
      delay(100);
      digitalWrite(STATUS_LED, LOW);
      delay(100);
    }
  });
  
  // Callback: OTA Progress
  ArduinoOTA.onProgress([](unsigned int progress, unsigned int total) {
    static int lastPercent = -1;
    int percent = (progress * 100) / total;
    
    if (percent != lastPercent && percent % 10 == 0) {
      Serial.printf("  Progress: %u%%\n", percent);
      lastPercent = percent;
      digitalWrite(STATUS_LED, !digitalRead(STATUS_LED));
    }
  });
  
  // Callback: OTA Error
  ArduinoOTA.onError([](ota_error_t error) {
    otaInProgress = false;
    Serial.println();
    Serial.print("OTA ERROR: ");
    
    switch (error) {
      case OTA_AUTH_ERROR:
        Serial.println("Authentication failed");
        break;
      case OTA_BEGIN_ERROR:
        Serial.println("Begin failed");
        break;
      case OTA_CONNECT_ERROR:
        Serial.println("Connection failed");
        break;
      case OTA_RECEIVE_ERROR:
        Serial.println("Receive failed");
        break;
      case OTA_END_ERROR:
        Serial.println("End failed");
        break;
      default:
        Serial.println("Unknown error");
    }
    
    for (int i = 0; i < 10; i++) {
      digitalWrite(STATUS_LED, HIGH);
      delay(50);
      digitalWrite(STATUS_LED, LOW);
      delay(50);
    }
  });
  
  // Start OTA service
  ArduinoOTA.begin();
  
  Serial.println();
  Serial.println("================================================");
  Serial.println("  OTA READY!");
  Serial.println("================================================");
  Serial.println();
  Serial.println("To upload via OTA:");
  Serial.println("  1. Arduino IDE: Tools > Port");
  Serial.print("  2. Select: onetouch-pico at ");
  Serial.println(eth.localIP());
  Serial.println("  3. Upload your sketch normally");
  if (strlen(OTA_PASSWORD) > 0) {
    Serial.print("  4. Enter password: ");
    Serial.println(OTA_PASSWORD);
  }
  Serial.println();
  Serial.println("================================================");
  
  digitalWrite(STATUS_LED, LOW);
}

unsigned long lastHeartbeat = 0;

void loop() {
  // CRITICAL: Must call this regularly for OTA to work!
  ArduinoOTA.handle();
  
  // Heartbeat LED (slow blink when idle, skip during OTA)
  if (!otaInProgress && millis() - lastHeartbeat > 2000) {
    lastHeartbeat = millis();
    digitalWrite(STATUS_LED, HIGH);
    delay(50);
    digitalWrite(STATUS_LED, LOW);
    
    // Print status periodically
    static int heartbeatCount = 0;
    if (++heartbeatCount % 30 == 0) {
      Serial.print("[");
      Serial.print(millis() / 1000);
      Serial.print("s] Waiting for OTA... IP: ");
      Serial.println(eth.localIP());
    }
  }
  
  // Check for serial commands
  if (Serial.available()) {
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    cmd.toLowerCase();
    
    if (cmd == "ip" || cmd == "status") {
      Serial.print("IP: ");
      Serial.println(eth.localIP());
      Serial.print("Version: ");
      Serial.println(FIRMWARE_VERSION);
      Serial.print("Connected: ");
      Serial.println(eth.connected() ? "Yes" : "No");
    } else if (cmd == "help") {
      Serial.println("Commands: ip, status, help");
    }
  }
}

