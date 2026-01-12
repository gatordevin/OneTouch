/**
 * OneTouchDiagnostic - Comprehensive hardware diagnostic & OTA update sketch
 * for Wiznet W5100S-EVB-Pico2
 * 
 * Features:
 *   - ODrive motor controller diagnostics (voltage, current, errors, axis state)
 *   - Ethernet connectivity & network diagnostics
 *   - System diagnostics (memory, flash, CPU)
 *   - ArduinoOTA for over-the-air firmware updates
 * 
 * Hardware: Wiznet W5100S-EVB-Pico2 (RP2350 + W5100S)
 * Core: earlephilhower/arduino-pico
 * 
 * Part of the OneTouch robotics platform.
 */

#include <SPI.h>
#include <W5100lwIP.h>        // arduino-pico core's native W5100 driver
#include <ArduinoOTA.h>       // Built-in OTA support
#include <ODriveUART.h>
#include <LittleFS.h>
#include <hardware/flash.h>
#include <hardware/watchdog.h>
#include <pico/bootrom.h>
#include <pico/unique_id.h>

// =============================================================================
// CONFIGURATION
// =============================================================================

// --- PIN DEFINITIONS ---
#define ODRIVE_TX_PIN     8
#define ODRIVE_RX_PIN     9
#define STATUS_LED_PIN    LED_BUILTIN

// Ethernet CS pin - W5100S-EVB-Pico2 uses GP17 for the onboard W5100S
#define ETHERNET_CS       17

// --- NETWORK CONFIG ---
byte mac[] = {0xDE, 0xAD, 0xBE, 0xEF, 0xFE, 0xED};

// --- OTA CONFIG ---
#define OTA_HOSTNAME      "onetouch-diag"
#define OTA_PASSWORD      ""  // Empty = no password for easy CLI uploads

// --- FIRMWARE VERSION ---
const char* FIRMWARE_VERSION = "1.0.0";

// --- TIMING ---
#define ODRIVE_TIMEOUT_MS   200
#define NETWORK_TIMEOUT_MS  5000

// =============================================================================
// GLOBAL OBJECTS
// =============================================================================

Wiznet5100lwIP eth(ETHERNET_CS);  // W5100S driver instance
ODriveUART odrive(Serial2);
bool otaInProgress = false;

// Test result tracking
struct TestResults {
  int passed = 0;
  int failed = 0;
  int warnings = 0;
};
TestResults results;

// =============================================================================
// UTILITY FUNCTIONS
// =============================================================================

void blinkLED(int times, int delayMs = 100) {
  for (int i = 0; i < times; i++) {
    digitalWrite(STATUS_LED_PIN, HIGH);
    delay(delayMs);
    digitalWrite(STATUS_LED_PIN, LOW);
    delay(delayMs);
  }
}

void printHeader(const char* title) {
  Serial.println();
  Serial.println("────────────────────────────────────────────────────────────");
  Serial.print("  ");
  Serial.println(title);
  Serial.println("────────────────────────────────────────────────────────────");
}

void printResult(const char* testName, bool passed, const char* detail = nullptr) {
  Serial.print("  [");
  Serial.print(passed ? "PASS" : "FAIL");
  Serial.print("] ");
  Serial.print(testName);
  if (detail) {
    Serial.print(" - ");
    Serial.print(detail);
  }
  Serial.println();
  
  if (passed) results.passed++;
  else results.failed++;
}

void printWarning(const char* testName, const char* detail) {
  Serial.print("  [WARN] ");
  Serial.print(testName);
  Serial.print(" - ");
  Serial.println(detail);
  results.warnings++;
}

void printInfo(const char* label, const char* value) {
  Serial.print("         ");
  Serial.print(label);
  Serial.print(": ");
  Serial.println(value);
}

void printInfo(const char* label, float value, int decimals = 2) {
  Serial.print("         ");
  Serial.print(label);
  Serial.print(": ");
  Serial.println(value, decimals);
}

void printInfo(const char* label, int value) {
  Serial.print("         ");
  Serial.print(label);
  Serial.print(": ");
  Serial.println(value);
}

void printInfo(const char* label, unsigned long value) {
  Serial.print("         ");
  Serial.print(label);
  Serial.print(": ");
  Serial.println(value);
}

// =============================================================================
// ODRIVE DIAGNOSTICS
// =============================================================================

String odriveQuery(const char* command) {
  // Clear input buffer
  while (Serial2.available()) Serial2.read();
  
  Serial2.println(command);
  
  unsigned long start = millis();
  while (!Serial2.available() && (millis() - start) < ODRIVE_TIMEOUT_MS) {
    delay(1);
  }
  
  if (Serial2.available()) {
    return Serial2.readStringUntil('\n');
  }
  return "";
}

float odriveQueryFloat(const char* command) {
  String response = odriveQuery(command);
  if (response.length() > 0) {
    return response.toFloat();
  }
  return -999.0;  // Error value
}

int odriveQueryInt(const char* command) {
  String response = odriveQuery(command);
  if (response.length() > 0) {
    return response.toInt();
  }
  return -999;  // Error value
}

// Helper to decode axis state
const char* getAxisStateName(int state) {
  switch(state) {
    case 0: return "UNDEFINED";
    case 1: return "IDLE";
    case 2: return "STARTUP_SEQUENCE";
    case 3: return "FULL_CALIBRATION_SEQUENCE";
    case 4: return "MOTOR_CALIBRATION";
    case 5: return "ENCODER_INDEX_SEARCH";
    case 6: return "ENCODER_OFFSET_CALIBRATION";
    case 7: return "CLOSED_LOOP_CONTROL";
    case 8: return "LOCKIN_SPIN";
    case 9: return "ENCODER_DIR_FIND";
    case 10: return "HOMING";
    case 11: return "ENCODER_HALL_POLARITY_CAL";
    case 12: return "ENCODER_HALL_PHASE_CAL";
    default: return "UNKNOWN";
  }
}

// Helper to decode control mode
const char* getControlModeName(int mode) {
  switch(mode) {
    case 0: return "VOLTAGE_CONTROL";
    case 1: return "TORQUE_CONTROL";
    case 2: return "VELOCITY_CONTROL";
    case 3: return "POSITION_CONTROL";
    default: return "UNKNOWN";
  }
}

// Helper to decode input mode
const char* getInputModeName(int mode) {
  switch(mode) {
    case 0: return "INACTIVE";
    case 1: return "PASSTHROUGH";
    case 2: return "VEL_RAMP";
    case 3: return "POS_FILTER";
    case 4: return "MIX_CHANNELS";
    case 5: return "TRAP_TRAJ";
    case 6: return "TORQUE_RAMP";
    case 7: return "MIRROR";
    case 8: return "TUNING";
    default: return "UNKNOWN";
  }
}

void runODriveTests() {
  printHeader("ODRIVE MOTOR CONTROLLER TESTS");
  
  char strBuf[64];
  
  // =========================================================================
  // COMMUNICATION TEST
  // =========================================================================
  String vbusResponse = odriveQuery("r vbus_voltage");
  bool commOk = vbusResponse.length() > 0;
  printResult("UART Communication", commOk, commOk ? "Response received" : "No response");
  
  if (!commOk) {
    printInfo("Troubleshooting", "Check TX->RX, RX->TX, GND wiring");
    printInfo("Baud Rate", "Ensure ODrive is set to 115200");
    return;
  }
  
  // =========================================================================
  // DEVICE INFORMATION
  // =========================================================================
  Serial.println("\n  --- Device Information ---");
  
  // Firmware Version
  int fwMajor = odriveQueryInt("r fw_version_major");
  int fwMinor = odriveQueryInt("r fw_version_minor");
  int fwRevision = odriveQueryInt("r fw_version_revision");
  if (fwMajor >= 0 && fwMinor >= 0) {
    snprintf(strBuf, sizeof(strBuf), "%d.%d.%d", fwMajor, fwMinor, fwRevision);
    printInfo("Firmware Version", strBuf);
  }
  
  // Hardware Version
  int hwMajor = odriveQueryInt("r hw_version_major");
  int hwMinor = odriveQueryInt("r hw_version_minor");
  int hwVariant = odriveQueryInt("r hw_version_variant");
  if (hwMajor >= 0) {
    snprintf(strBuf, sizeof(strBuf), "%d.%d (variant %d)", hwMajor, hwMinor, hwVariant);
    printInfo("Hardware Version", strBuf);
  }
  
  // Serial Number
  String serialStr = odriveQuery("r serial_number");
  if (serialStr.length() > 0) {
    printInfo("Serial Number", serialStr.c_str());
  }
  
  // Bus Voltage
  float vbus = vbusResponse.toFloat();
  bool vbusOk = (vbus >= 12.0 && vbus <= 56.0);
  snprintf(strBuf, sizeof(strBuf), "%.2fV", vbus);
  printResult("Bus Voltage", vbusOk, strBuf);
  
  if (vbus < 12.0) {
    printWarning("Low Voltage", "Below 12V - check power supply");
  } else if (vbus > 50.0) {
    printWarning("High Voltage", "Above 50V - verify limits");
  }
  
  // Bus Current
  float ibus = odriveQueryFloat("r ibus");
  if (ibus > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.3f A", ibus);
    printInfo("Bus Current", strBuf);
  }
  
  // =========================================================================
  // DEVICE CONFIGURATION
  // =========================================================================
  Serial.println("\n  --- Device Configuration ---");
  
  float brakeRes = odriveQueryFloat("r config.brake_resistance");
  if (brakeRes > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.2f Ohm", brakeRes);
    printInfo("Brake Resistance", strBuf);
  }
  
  float dcBusUndervoltage = odriveQueryFloat("r config.dc_bus_undervoltage_trip_level");
  if (dcBusUndervoltage > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1fV", dcBusUndervoltage);
    printInfo("Undervoltage Trip", strBuf);
  }
  
  float dcBusOvervoltage = odriveQueryFloat("r config.dc_bus_overvoltage_trip_level");
  if (dcBusOvervoltage > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1fV", dcBusOvervoltage);
    printInfo("Overvoltage Trip", strBuf);
  }
  
  float maxRegenCurrent = odriveQueryFloat("r config.max_regen_current");
  if (maxRegenCurrent > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1f A", maxRegenCurrent);
    printInfo("Max Regen Current", strBuf);
  }
  
  // =========================================================================
  // AXIS 0 STATE & ERRORS
  // =========================================================================
  Serial.println("\n  --- Axis 0 Status ---");
  
  // Current State
  int axis0State = odriveQueryInt("r axis0.current_state");
  bool stateOk = axis0State >= 0 && axis0State <= 12;
  printResult("Axis State", stateOk, getAxisStateName(axis0State));
  
  // Procedure Result (last calibration result)
  int procResult = odriveQueryInt("r axis0.procedure_result");
  if (procResult != -999) {
    const char* procResultStr;
    switch(procResult) {
      case 0: procResultStr = "SUCCESS"; break;
      case 1: procResultStr = "BUSY"; break;
      case 2: procResultStr = "CANCELLED"; break;
      default: procResultStr = "FAILED"; break;
    }
    printInfo("Last Procedure", procResultStr);
  }
  
  // All Error Checks
  Serial.println("\n  --- Error Status ---");
  
  // System Error (ODrive S1)
  int systemError = odriveQueryInt("r error");
  bool sysErrorOk = (systemError == 0);
  snprintf(strBuf, sizeof(strBuf), "0x%08X", systemError);
  printResult("System Error", sysErrorOk, sysErrorOk ? "None" : strBuf);
  
  // Axis Error
  int axis0Error = odriveQueryInt("r axis0.error");
  bool axisErrorOk = (axis0Error == 0);
  snprintf(strBuf, sizeof(strBuf), "0x%08X", axis0Error);
  printResult("Axis 0 Error", axisErrorOk, axisErrorOk ? "None" : strBuf);
  
  // Motor Error
  int motorError = odriveQueryInt("r axis0.motor.error");
  bool motorErrorOk = (motorError == 0);
  snprintf(strBuf, sizeof(strBuf), "0x%08X", motorError);
  printResult("Motor Error", motorErrorOk, motorErrorOk ? "None" : strBuf);
  
  // Encoder Error
  int encoderError = odriveQueryInt("r axis0.encoder.error");
  bool encoderErrorOk = (encoderError == 0);
  snprintf(strBuf, sizeof(strBuf), "0x%08X", encoderError);
  printResult("Encoder Error", encoderErrorOk, encoderErrorOk ? "None" : strBuf);
  
  // Controller Error
  int controllerError = odriveQueryInt("r axis0.controller.error");
  bool controllerErrorOk = (controllerError == 0);
  snprintf(strBuf, sizeof(strBuf), "0x%08X", controllerError);
  printResult("Controller Error", controllerErrorOk, controllerErrorOk ? "None" : strBuf);
  
  // =========================================================================
  // MOTOR CONFIGURATION
  // =========================================================================
  Serial.println("\n  --- Motor Configuration ---");
  
  int polePairs = odriveQueryInt("r axis0.motor.config.pole_pairs");
  if (polePairs > 0) {
    snprintf(strBuf, sizeof(strBuf), "%d", polePairs);
    printInfo("Pole Pairs", strBuf);
  }
  
  float currentLim = odriveQueryFloat("r axis0.motor.config.current_lim");
  if (currentLim > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1f A", currentLim);
    printInfo("Current Limit", strBuf);
  }
  
  float currentLimMargin = odriveQueryFloat("r axis0.motor.config.current_lim_margin");
  if (currentLimMargin > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1f A", currentLimMargin);
    printInfo("Current Limit Margin", strBuf);
  }
  
  float torqueConst = odriveQueryFloat("r axis0.motor.config.torque_constant");
  if (torqueConst > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f Nm/A", torqueConst);
    printInfo("Torque Constant", strBuf);
  }
  
  int motorType = odriveQueryInt("r axis0.motor.config.motor_type");
  if (motorType >= 0) {
    const char* motorTypeName;
    switch(motorType) {
      case 0: motorTypeName = "HIGH_CURRENT"; break;
      case 2: motorTypeName = "GIMBAL"; break;
      case 3: motorTypeName = "ACIM"; break;
      default: motorTypeName = "UNKNOWN"; break;
    }
    printInfo("Motor Type", motorTypeName);
  }
  
  // Calibration status
  int motorCalibrated = odriveQueryInt("r axis0.motor.is_calibrated");
  printInfo("Motor Calibrated", motorCalibrated == 1 ? "Yes" : "No");
  
  // =========================================================================
  // ENCODER CONFIGURATION
  // =========================================================================
  Serial.println("\n  --- Encoder Configuration ---");
  
  int encoderMode = odriveQueryInt("r axis0.encoder.config.mode");
  if (encoderMode >= 0) {
    const char* encoderModeName;
    switch(encoderMode) {
      case 0: encoderModeName = "INCREMENTAL"; break;
      case 1: encoderModeName = "HALL"; break;
      case 256: encoderModeName = "SPI_ABS_CUI"; break;
      case 257: encoderModeName = "SPI_ABS_AMS"; break;
      case 258: encoderModeName = "SPI_ABS_AEAT"; break;
      case 259: encoderModeName = "SPI_ABS_RLS"; break;
      case 260: encoderModeName = "SPI_ABS_MA732"; break;
      default: encoderModeName = "OTHER"; break;
    }
    printInfo("Encoder Mode", encoderModeName);
  }
  
  int cpr = odriveQueryInt("r axis0.encoder.config.cpr");
  if (cpr > 0) {
    snprintf(strBuf, sizeof(strBuf), "%d counts/rev", cpr);
    printInfo("CPR", strBuf);
  }
  
  int encoderCalibrated = odriveQueryInt("r axis0.encoder.is_ready");
  printInfo("Encoder Ready", encoderCalibrated == 1 ? "Yes" : "No");
  
  // =========================================================================
  // CONTROLLER CONFIGURATION
  // =========================================================================
  Serial.println("\n  --- Controller Configuration ---");
  
  int controlMode = odriveQueryInt("r axis0.controller.config.control_mode");
  printInfo("Control Mode", getControlModeName(controlMode));
  
  int inputMode = odriveQueryInt("r axis0.controller.config.input_mode");
  printInfo("Input Mode", getInputModeName(inputMode));
  
  float velLimit = odriveQueryFloat("r axis0.controller.config.vel_limit");
  if (velLimit > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.2f turns/s", velLimit);
    printInfo("Velocity Limit", strBuf);
  }
  
  float posGain = odriveQueryFloat("r axis0.controller.config.pos_gain");
  if (posGain > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.2f", posGain);
    printInfo("Position Gain", strBuf);
  }
  
  float velGain = odriveQueryFloat("r axis0.controller.config.vel_gain");
  if (velGain > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f Nm/(turn/s)", velGain);
    printInfo("Velocity Gain", strBuf);
  }
  
  float velIntGain = odriveQueryFloat("r axis0.controller.config.vel_integrator_gain");
  if (velIntGain > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f Nm/(turn/s * s)", velIntGain);
    printInfo("Vel Integrator Gain", strBuf);
  }
  
  // =========================================================================
  // LIVE MEASUREMENTS
  // =========================================================================
  Serial.println("\n  --- Live Measurements ---");
  
  // Temperature
  float fetTemp = odriveQueryFloat("r axis0.motor.fet_thermistor.temperature");
  if (fetTemp > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.1f C", fetTemp);
    printInfo("FET Temperature", strBuf);
    if (fetTemp > 80.0) {
      printWarning("FET Temp High", "Above 80C - reduce load");
    }
  }
  
  float motorTemp = odriveQueryFloat("r axis0.motor.motor_thermistor.temperature");
  if (motorTemp > -900 && motorTemp < 200) {  // Filter invalid readings
    snprintf(strBuf, sizeof(strBuf), "%.1f C", motorTemp);
    printInfo("Motor Temperature", strBuf);
  }
  
  // Current measurements
  float iqSetpoint = odriveQueryFloat("r axis0.motor.current_control.Iq_setpoint");
  if (iqSetpoint > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.3f A", iqSetpoint);
    printInfo("Iq Setpoint", strBuf);
  }
  
  float iqMeasured = odriveQueryFloat("r axis0.motor.current_control.Iq_measured");
  if (iqMeasured > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.3f A", iqMeasured);
    printInfo("Iq Measured", strBuf);
  }
  
  // Position & Velocity
  float posEstimate = odriveQueryFloat("r axis0.encoder.pos_estimate");
  if (posEstimate > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f turns", posEstimate);
    printInfo("Position", strBuf);
  }
  
  float velEstimate = odriveQueryFloat("r axis0.encoder.vel_estimate");
  if (velEstimate > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f turns/s", velEstimate);
    printInfo("Velocity", strBuf);
  }
  
  // Setpoints
  float posSetpoint = odriveQueryFloat("r axis0.controller.pos_setpoint");
  if (posSetpoint > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f turns", posSetpoint);
    printInfo("Pos Setpoint", strBuf);
  }
  
  float velSetpoint = odriveQueryFloat("r axis0.controller.vel_setpoint");
  if (velSetpoint > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f turns/s", velSetpoint);
    printInfo("Vel Setpoint", strBuf);
  }
  
  float torqueSetpoint = odriveQueryFloat("r axis0.controller.torque_setpoint");
  if (torqueSetpoint > -900) {
    snprintf(strBuf, sizeof(strBuf), "%.4f Nm", torqueSetpoint);
    printInfo("Torque Setpoint", strBuf);
  }
}

// =============================================================================
// ETHERNET / NETWORK DIAGNOSTICS
// =============================================================================

void runEthernetTests() {
  printHeader("ETHERNET / NETWORK TESTS");
  
  // Note: Ethernet is initialized in setup() for OTA support
  // Here we just report the current status
  
  // Test 1: Connection Status
  bool connected = eth.connected();
  printResult("Ethernet Status", connected, connected ? "Connected" : "Not connected");
  
  if (!connected) {
    printInfo("Troubleshooting", "Check cable and run full reboot");
    return;
  }
  
  // Network Info
  IPAddress ip = eth.localIP();
  IPAddress subnet = eth.subnetMask();
  IPAddress gateway = eth.gatewayIP();
  
  char ipStr[16];
  snprintf(ipStr, sizeof(ipStr), "%d.%d.%d.%d", ip[0], ip[1], ip[2], ip[3]);
  printInfo("IP Address", ipStr);
  
  snprintf(ipStr, sizeof(ipStr), "%d.%d.%d.%d", subnet[0], subnet[1], subnet[2], subnet[3]);
  printInfo("Subnet Mask", ipStr);
  
  snprintf(ipStr, sizeof(ipStr), "%d.%d.%d.%d", gateway[0], gateway[1], gateway[2], gateway[3]);
  printInfo("Gateway", ipStr);
  
  // Test 2: Gateway Connectivity (pseudo-ping via TCP)
  Serial.print("  [....] Testing gateway connectivity...\r");
  bool gatewayOk = false;
  char connStr[32];
  unsigned long connStart, connTime;
  
  {
    WiFiClient testClient;  // lwIP client - scoped to ensure cleanup
    connStart = millis();
    if (testClient.connect(gateway, 80)) {
      gatewayOk = true;
      testClient.stop();
    }
    connTime = millis() - connStart;
  }  // testClient destructor called here
  delay(100);  // Give stack time to clean up socket
  
  snprintf(connStr, sizeof(connStr), "Response in %lums", connTime);
  printResult("Gateway Reachable", gatewayOk, gatewayOk ? connStr : "Connection failed");
  
  // Test 3: External Connectivity
  Serial.print("  [....] Testing external connectivity...\r");
  IPAddress cloudflare(1, 1, 1, 1);
  bool extOk = false;
  
  {
    WiFiClient extClient;  // Scoped to ensure cleanup
    connStart = millis();
    extOk = extClient.connect(cloudflare, 80);
    connTime = millis() - connStart;
    if (extOk) {
      extClient.stop();
    }
  }  // extClient destructor called here
  delay(100);  // Give stack time to clean up socket
  
  if (extOk) {
    snprintf(connStr, sizeof(connStr), "1.1.1.1 reached in %lums", connTime);
    printResult("External Connectivity", true, connStr);
  } else {
    printResult("External Connectivity", false, "Cannot reach internet (1.1.1.1)");
  }
  
  // OTA Info
  printInfo("OTA Hostname", OTA_HOSTNAME);
  printInfo("OTA Status", "Enabled");
}

// =============================================================================
// SYSTEM DIAGNOSTICS
// =============================================================================

void runSystemTests() {
  printHeader("SYSTEM DIAGNOSTICS");
  
  // Firmware Version
  printInfo("Firmware Version", FIRMWARE_VERSION);
  
  // Test 1: Free Memory
  // Note: On RP2040, we check heap
  extern char __StackLimit, __bss_end__;
  size_t totalHeap = &__StackLimit - &__bss_end__;
  size_t freeHeap = rp2040.getFreeHeap();
  
  bool memOk = (freeHeap > 10000);  // At least 10KB free
  char memStr[64];
  snprintf(memStr, sizeof(memStr), "%u bytes free / %u total", freeHeap, totalHeap);
  printResult("Heap Memory", memOk, memStr);
  
  if (!memOk) {
    printWarning("Low Memory", "Less than 10KB heap available");
  }
  
  // Test 2: Flash Info
  uint32_t flashSize = PICO_FLASH_SIZE_BYTES;
  char flashStr[32];
  snprintf(flashStr, sizeof(flashStr), "%lu MB", flashSize / (1024 * 1024));
  printInfo("Flash Size", flashStr);
  
  // Test 3: LittleFS
  bool fsOk = LittleFS.begin();
  printResult("LittleFS", fsOk, fsOk ? "Mounted" : "Mount failed");
  
  if (fsOk) {
    // Try to create and delete a test file to verify FS is working
    File testFile = LittleFS.open("/test.tmp", "w");
    if (testFile) {
      testFile.println("test");
      testFile.close();
      LittleFS.remove("/test.tmp");
      printInfo("FS Write Test", "OK");
    } else {
      printWarning("FS Write Test", "Could not create test file");
    }
  }
  
  // Test 4: CPU Info (RP2350 for Pico 2)
  #if defined(ARDUINO_ARCH_RP2040) && defined(PICO_RP2350)
    printInfo("CPU", "RP2350 Dual-Core Cortex-M33");
    printInfo("Clock Speed", "150 MHz");
  #else
    printInfo("CPU", "RP2040 Dual-Core Cortex-M0+");
    printInfo("Clock Speed", "133 MHz");
  #endif
  printInfo("Core 0 Running", "Yes");
  printInfo("Core 1 Available", "Yes");
  
  // Test 5: Watchdog status
  bool wdtCausedReset = watchdog_caused_reboot();
  if (wdtCausedReset) {
    printWarning("Last Reset", "Caused by watchdog timeout");
  } else {
    printInfo("Last Reset", "Normal boot");
  }
  
  // Test 6: Unique Board ID
  pico_unique_board_id_t boardId;
  pico_get_unique_board_id(&boardId);
  char idStr[32];
  snprintf(idStr, sizeof(idStr), "%02X%02X%02X%02X%02X%02X%02X%02X",
           boardId.id[0], boardId.id[1], boardId.id[2], boardId.id[3],
           boardId.id[4], boardId.id[5], boardId.id[6], boardId.id[7]);
  printInfo("Board ID", idStr);
  
  // Uptime
  unsigned long uptime = millis() / 1000;
  snprintf(memStr, sizeof(memStr), "%lu seconds", uptime);
  printInfo("Uptime", memStr);
}

// =============================================================================
// SERIAL COMMANDS
// =============================================================================

void checkSerialCommands() {
  if (Serial.available()) {
    String cmd = Serial.readStringUntil('\n');
    cmd.trim();
    
    // Store original for ODrive passthrough (preserve case)
    String originalCmd = cmd;
    cmd.toLowerCase();
    
    if (cmd == "reboot" || cmd == "reset") {
      Serial.println("Rebooting...");
      delay(500);
      watchdog_enable(100, false);
      while (true);
    } else if (cmd == "bootsel") {
      Serial.println("Entering BOOTSEL mode...");
      delay(500);
      reset_usb_boot(0, 0);
    } else if (cmd == "test" || cmd == "diag") {
      runAllTests();
    } else if (cmd == "odrive") {
      runODriveTests();
    } else if (cmd == "ethernet" || cmd == "net") {
      runEthernetTests();
    } else if (cmd == "system" || cmd == "sys") {
      runSystemTests();
    } else if (cmd == "clearerrors" || cmd == "clear") {
      Serial.println("Clearing ODrive errors...");
      odriveQuery("w axis0.error 0");
      odriveQuery("w axis0.motor.error 0");
      odriveQuery("w axis0.encoder.error 0");
      odriveQuery("w axis0.controller.error 0");
      Serial.println("Errors cleared. Run 'odrive' to verify.");
    } else if (cmd == "idle") {
      Serial.println("Setting ODrive to IDLE state...");
      odriveQuery("w axis0.requested_state 1");
      Serial.println("Done.");
    } else if (cmd == "calibrate" || cmd == "cal") {
      Serial.println("Starting full calibration sequence...");
      Serial.println("WARNING: Motor will move!");
      odriveQuery("w axis0.requested_state 3");
      Serial.println("Calibration started. Run 'odrive' to check status.");
    } else if (cmd == "closedloop" || cmd == "enable") {
      Serial.println("Entering closed-loop control...");
      odriveQuery("w axis0.requested_state 8");
      Serial.println("Done. Run 'odrive' to verify state.");
    } else if (cmd == "save") {
      Serial.println("Saving ODrive configuration...");
      odriveQuery("ss");  // save_configuration shorthand
      Serial.println("Configuration saved to ODrive.");
    } else if (cmd == "odrvreset") {
      Serial.println("Rebooting ODrive...");
      odriveQuery("sr");  // reboot shorthand
      Serial.println("ODrive reboot command sent.");
    } else if (cmd == "help") {
      printSerialHelp();
    } else if (cmd == "version") {
      Serial.print("Firmware: ");
      Serial.println(FIRMWARE_VERSION);
    } else if (cmd.startsWith("r ") || cmd.startsWith("w ")) {
      // Pass raw ODrive ASCII commands through
      Serial.print("ODrive> ");
      String response = odriveQuery(originalCmd.c_str());
      if (response.length() > 0) {
        Serial.println(response);
      } else {
        Serial.println("(no response)");
      }
    } else if (cmd.length() > 0) {
      Serial.print("Unknown command: ");
      Serial.println(cmd);
      Serial.println("Type 'help' for available commands.");
    }
  }
}

void printSerialHelp() {
  Serial.println();
  Serial.println("=== Diagnostic Commands ===");
  Serial.println("  test, diag    - Run all diagnostic tests");
  Serial.println("  odrive        - Run ODrive tests only");
  Serial.println("  ethernet, net - Run Ethernet tests only");
  Serial.println("  system, sys   - Run system tests only");
  Serial.println();
  Serial.println("=== ODrive Commands ===");
  Serial.println("  clearerrors   - Clear all ODrive errors");
  Serial.println("  idle          - Set ODrive to IDLE state");
  Serial.println("  calibrate     - Start full calibration (motor will move!)");
  Serial.println("  closedloop    - Enter closed-loop control");
  Serial.println("  save          - Save ODrive configuration");
  Serial.println("  odrvreset     - Reboot ODrive");
  Serial.println("  r <property>  - Read ODrive property (e.g., r vbus_voltage)");
  Serial.println("  w <prop> <val>- Write ODrive property (e.g., w axis0.requested_state 1)");
  Serial.println();
  Serial.println("=== System Commands ===");
  Serial.println("  version       - Show firmware version");
  Serial.println("  reboot        - Restart this device");
  Serial.println("  bootsel       - Enter USB bootloader mode");
  Serial.println("  help          - Show this help");
  Serial.println();
  Serial.println("=== OTA Updates ===");
  Serial.print("  Push updates via: arduino-deploy.bat push pico1 diag");
  Serial.println();
  Serial.print("  OTA Hostname: ");
  Serial.println(OTA_HOSTNAME);
  Serial.println();
}

// =============================================================================
// MAIN TEST RUNNER
// =============================================================================

void runAllTests() {
  // Reset counters
  results.passed = 0;
  results.failed = 0;
  results.warnings = 0;
  
  Serial.println();
  Serial.println("╔══════════════════════════════════════════════════════════════╗");
  Serial.println("║         ONETOUCH HARDWARE DIAGNOSTIC SUITE                   ║");
  Serial.print("║         Firmware Version: ");
  Serial.print(FIRMWARE_VERSION);
  for (int i = strlen(FIRMWARE_VERSION); i < 34; i++) Serial.print(" ");
  Serial.println("║");
  Serial.println("╚══════════════════════════════════════════════════════════════╝");
  
  // Run all test suites
  runODriveTests();
  runEthernetTests();
  runSystemTests();
  
  // Summary
  printHeader("TEST SUMMARY");
  
  char summaryStr[32];
  snprintf(summaryStr, sizeof(summaryStr), "%d passed, %d failed, %d warnings",
           results.passed, results.failed, results.warnings);
  
  Serial.print("  Results: ");
  Serial.println(summaryStr);
  Serial.println();
  
  if (results.failed == 0) {
    Serial.println("  *** ALL TESTS PASSED ***");
    blinkLED(3, 200);  // Success blink
  } else {
    Serial.println("  *** SOME TESTS FAILED ***");
    blinkLED(10, 100);  // Failure rapid blink
  }
  
  Serial.println();
  Serial.println("Type 'help' for available commands.");
  Serial.println();
}

// =============================================================================
// SETUP & LOOP
// =============================================================================

void setupOTA() {
  // Set hostname (appears in Arduino IDE port selection)
  ArduinoOTA.setHostname(OTA_HOSTNAME);
  
  // Set password if configured
  if (strlen(OTA_PASSWORD) > 0) {
    ArduinoOTA.setPassword(OTA_PASSWORD);
  }
  
  // OTA callbacks
  ArduinoOTA.onStart([]() {
    otaInProgress = true;
    Serial.println();
    Serial.println("========================================");
    Serial.println("  OTA UPDATE STARTING...");
    Serial.println("========================================");
  });
  
  ArduinoOTA.onEnd([]() {
    otaInProgress = false;
    Serial.println();
    Serial.println("========================================");
    Serial.println("  OTA UPDATE COMPLETE! Rebooting...");
    Serial.println("========================================");
  });
  
  ArduinoOTA.onProgress([](unsigned int progress, unsigned int total) {
    static int lastPercent = -1;
    int percent = (progress * 100) / total;
    if (percent != lastPercent && percent % 10 == 0) {
      Serial.printf("  OTA Progress: %u%%\n", percent);
      lastPercent = percent;
      digitalWrite(STATUS_LED_PIN, !digitalRead(STATUS_LED_PIN));
    }
  });
  
  ArduinoOTA.onError([](ota_error_t error) {
    otaInProgress = false;
    Serial.print("OTA Error: ");
    switch (error) {
      case OTA_AUTH_ERROR: Serial.println("Auth Failed"); break;
      case OTA_BEGIN_ERROR: Serial.println("Begin Failed"); break;
      case OTA_CONNECT_ERROR: Serial.println("Connect Failed"); break;
      case OTA_RECEIVE_ERROR: Serial.println("Receive Failed"); break;
      case OTA_END_ERROR: Serial.println("End Failed"); break;
      default: Serial.println("Unknown"); break;
    }
  });
  
  ArduinoOTA.begin();
}

void setup() {
  // Initialize LED
  pinMode(STATUS_LED_PIN, OUTPUT);
  digitalWrite(STATUS_LED_PIN, HIGH);  // LED on during setup
  
  // USB Serial (for debugging)
  Serial.begin(115200);
  
  // Wait for serial with timeout
  unsigned long serialWait = millis();
  while (!Serial && (millis() - serialWait) < 3000) {
    blinkLED(1, 100);
  }
  
  Serial.println();
  Serial.println("========================================");
  Serial.println("  OneTouch Diagnostic System");
  Serial.print("  Firmware: ");
  Serial.println(FIRMWARE_VERSION);
  Serial.println("========================================");
  Serial.println();
  
  // Initialize ODrive UART
  Serial2.setTX(ODRIVE_TX_PIN);
  Serial2.setRX(ODRIVE_RX_PIN);
  Serial2.begin(115200);
  
  // Initialize Ethernet for OTA
  Serial.print("Starting Ethernet...");
  SPI.begin();
  
  if (!eth.begin(mac)) {
    Serial.println(" FAILED!");
    Serial.println("WARNING: Ethernet not available. OTA disabled.");
  } else {
    // Wait for connection
    unsigned long startTime = millis();
    while (!eth.connected() && millis() - startTime < 15000) {
      delay(500);
      Serial.print(".");
    }
    
    if (eth.connected()) {
      Serial.println(" OK!");
      Serial.print("  IP Address: ");
      Serial.println(eth.localIP());
      
      // Setup OTA
      setupOTA();
      Serial.print("  OTA Hostname: ");
      Serial.println(OTA_HOSTNAME);
      Serial.println("  OTA: Ready for updates!");
    } else {
      Serial.println(" No connection.");
      Serial.println("WARNING: OTA disabled (no network).");
    }
  }
  
  Serial.println();
  
  // LED off = setup complete
  digitalWrite(STATUS_LED_PIN, LOW);
  
  // Print ready message (tests can be run manually with 'test' command)
  Serial.println();
  Serial.println("========================================");
  Serial.println("  READY!");
  if (eth.connected()) {
    Serial.print("  OTA: ");
    Serial.println(eth.localIP());
  }
  Serial.println("  Type 'help' for commands");
  Serial.println("  Type 'test' to run diagnostics");
  Serial.println("========================================");
  Serial.println();
}

void loop() {
  // CRITICAL: Handle OTA updates - must ALWAYS be called!
  ArduinoOTA.handle();
  
  // Skip other processing during OTA to ensure smooth update
  if (otaInProgress) {
    return;
  }
  
  // Check for serial commands
  checkSerialCommands();
  
  // Small delay to prevent tight loop
  delay(10);
}

