package com.onetouch.gps.ubx;

/**
 * UBX protocol command constants for u-blox GPS receivers.
 */
public final class UbxCommands {
    
    private UbxCommands() {} // Utility class
    
    // ==================== SYNC HEADER ====================
    public static final byte[] HEADER = {(byte) 0xB5, (byte) 0x62};
    
    // ==================== ACK CLASS (0x05) ====================
    public static final byte[] ACK_ACK = {0x05, 0x01};  // Message acknowledged
    public static final byte[] ACK_NAK = {0x05, 0x00};  // Message not acknowledged
    
    // ==================== CFG CLASS (0x06) ====================
    public static final byte[] CFG_MSG = {0x06, 0x01};      // Message rate config
    public static final byte[] CFG_RATE = {0x06, 0x08};     // Navigation rate
    public static final byte[] CFG_VALSET = {0x06, (byte) 0x8A}; // Set config values
    public static final byte[] CFG_VALGET = {0x06, (byte) 0x8B}; // Get config values
    public static final byte[] CFG_TIMEMODE3 = {0x06, 0x71}; // Time mode (survey-in/fixed)
    
    // ==================== NAV CLASS (0x01) ====================
    public static final byte[] NAV_PVT = {0x01, 0x07};       // Position/Velocity/Time
    public static final byte[] NAV_HPPOSECEF = {0x01, 0x13}; // High-precision ECEF position
    public static final byte[] NAV_HPPOSLLH = {0x01, 0x14};  // High-precision LLH position
    public static final byte[] NAV_RELPOSNED = {0x01, 0x3C}; // Relative position NED
    public static final byte[] NAV_SAT = {0x01, 0x35};       // Satellite info
    public static final byte[] NAV_SIG = {0x01, 0x43};       // Signal info
    public static final byte[] NAV_STATUS = {0x01, 0x03};    // Receiver status
    public static final byte[] NAV_POSLLH = {0x01, 0x02};    // Position LLH
    public static final byte[] NAV_VELNED = {0x01, 0x12};    // Velocity NED
    
    // ==================== RXM CLASS (0x02) ====================
    public static final byte[] RXM_RAWX = {0x02, 0x15};      // Raw measurements
    
    // ==================== CONFIG KEY IDs ====================
    // Message output rates on USB
    public static final byte[] CFG_ID_POSLLH_USB = {0x20, (byte) 0x91, 0x00, 0x29};
    public static final byte[] CFG_ID_NAVSTATUS_USB = {0x20, (byte) 0x91, 0x00, 0x1C};
    public static final byte[] CFG_ID_NAVPVT_USB = {0x20, (byte) 0x91, 0x00, 0x07};
    
    // ==================== RTCM MESSAGE IDs ====================
    public static final int RTCM_1005 = 1005;  // Stationary RTK reference station ARP
    public static final int RTCM_1074 = 1074;  // GPS MSM4
    public static final int RTCM_1077 = 1077;  // GPS MSM7
    public static final int RTCM_1084 = 1084;  // GLONASS MSM4
    public static final int RTCM_1087 = 1087;  // GLONASS MSM7
    public static final int RTCM_1094 = 1094;  // Galileo MSM4
    public static final int RTCM_1097 = 1097;  // Galileo MSM7
    public static final int RTCM_1124 = 1124;  // BeiDou MSM4
    public static final int RTCM_1127 = 1127;  // BeiDou MSM7
    public static final int RTCM_1230 = 1230;  // GLONASS code-phase biases
    public static final int RTCM_4072 = 4072;  // u-blox proprietary reference station PVT
    
    // ==================== GNSS IDs ====================
    public static final int GNSS_GPS = 0;
    public static final int GNSS_SBAS = 1;
    public static final int GNSS_GALILEO = 2;
    public static final int GNSS_BEIDOU = 3;
    public static final int GNSS_IMES = 4;
    public static final int GNSS_QZSS = 5;
    public static final int GNSS_GLONASS = 6;
    
    // ==================== FIX TYPES ====================
    public static final int FIX_NONE = 0;
    public static final int FIX_DEAD_RECKONING = 1;
    public static final int FIX_2D = 2;
    public static final int FIX_3D = 3;
    public static final int FIX_GNSS_DR = 4;  // GNSS + dead reckoning
    public static final int FIX_TIME_ONLY = 5;
    
    // ==================== CARRIER SOLUTION ====================
    public static final int CARR_NO_RTK = 0;
    public static final int CARR_RTK_FLOAT = 1;
    public static final int CARR_RTK_FIXED = 2;
    
    // ==================== HELPER METHODS ====================
    
    /**
     * Create payload to enable/disable a message on USB at specified rate.
     * 
     * @param msgClass Message class
     * @param msgId Message ID
     * @param usbRate Rate on USB (0=off, 1=every epoch, etc.)
     */
    public static byte[] msgRatePayload(byte msgClass, byte msgId, int usbRate) {
        return new byte[]{
            msgClass, msgId,
            0, 0,               // I2C, UART1
            (byte) usbRate,     // USB
            (byte) usbRate,     // UART2
            0, 0                // SPI, reserved
        };
    }
    
    /**
     * Create payload for navigation rate configuration.
     * 
     * @param measurementPeriodMs Measurement period in ms (e.g., 200 for 5 Hz)
     */
    public static byte[] navRatePayload(int measurementPeriodMs) {
        return new byte[]{
            (byte) (measurementPeriodMs & 0xFF),
            (byte) ((measurementPeriodMs >> 8) & 0xFF),
            1, 0,  // navRate = 1 (calculate nav for every measurement)
            1, 0   // timeRef = 1 (GPS time)
        };
    }
}


