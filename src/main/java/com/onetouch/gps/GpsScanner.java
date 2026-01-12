package com.onetouch.gps;

import com.fazecast.jSerialComm.SerialPort;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;

/**
 * Utility for scanning and discovering GPS devices.
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // List all serial ports
 * List<PortInfo> ports = GpsScanner.listPorts();
 * ports.forEach(System.out::println);
 * 
 * // Find u-blox devices specifically
 * List<PortInfo> ublox = GpsScanner.findUbloxDevices();
 * 
 * // Auto-detect and connect
 * Optional<ZedF9P> gps = GpsScanner.autoConnect();
 * }</pre>
 */
public class GpsScanner {
    
    private static final Logger log = LoggerFactory.getLogger(GpsScanner.class);
    
    private GpsScanner() {} // Utility class
    
    /**
     * Information about a serial port.
     */
    public record PortInfo(
        String portName,
        String description,
        String manufacturer,
        int vendorId,
        int productId,
        boolean isUblox
    ) {
        @Override
        public String toString() {
            return String.format("%s - %s%s", 
                portName, 
                description,
                isUblox ? " [u-blox]" : "");
        }
    }
    
    /**
     * List all available serial ports.
     */
    public static List<PortInfo> listPorts() {
        List<PortInfo> ports = new ArrayList<>();
        
        for (SerialPort port : SerialPort.getCommPorts()) {
            String desc = port.getPortDescription();
            String name = port.getDescriptivePortName();
            
            boolean isUblox = isUbloxDevice(desc, name);
            
            ports.add(new PortInfo(
                port.getSystemPortName(),
                desc != null ? desc : "Unknown",
                name != null ? name : "Unknown",
                0, // VID not always available
                0, // PID not always available
                isUblox
            ));
        }
        
        return ports;
    }
    
    /**
     * Find u-blox GPS devices.
     */
    public static List<PortInfo> findUbloxDevices() {
        return listPorts().stream()
            .filter(PortInfo::isUblox)
            .toList();
    }
    
    /**
     * Get just the port names as strings.
     */
    public static List<String> getPortNames() {
        return Arrays.stream(SerialPort.getCommPorts())
            .map(SerialPort::getSystemPortName)
            .toList();
    }
    
    /**
     * Auto-detect and connect to a ZED-F9P device.
     * 
     * @return Connected GPS device, or empty if none found
     */
    public static Optional<ZedF9P> autoConnect() {
        return autoConnect(null, 0);
    }
    
    /**
     * Auto-detect and connect to a ZED-F9P device with RTK.
     * 
     * @param rtkHost RTK/NTRIP server host
     * @param rtkPort RTK/NTRIP server port
     * @return Connected GPS device, or empty if none found
     */
    public static Optional<ZedF9P> autoConnect(String rtkHost, int rtkPort) {
        List<PortInfo> devices = findUbloxDevices();
        
        if (devices.isEmpty()) {
            log.warn("No u-blox devices found. Available ports:");
            listPorts().forEach(p -> log.warn("  {}", p));
            return Optional.empty();
        }
        
        PortInfo device = devices.get(0);
        log.info("Found u-blox device: {}", device);
        
        try {
            ZedF9P.Builder builder = ZedF9P.onPort(device.portName());
            
            if (rtkHost != null && !rtkHost.isEmpty()) {
                builder.withRtk(rtkHost, rtkPort);
            }
            
            return Optional.of(builder.connect());
        } catch (Exception e) {
            log.error("Failed to connect to {}: {}", device.portName(), e.getMessage());
            return Optional.empty();
        }
    }
    
    /**
     * Print available ports to console.
     */
    public static void printPorts() {
        System.out.println("Available Serial Ports:");
        System.out.println("========================");
        
        List<PortInfo> ports = listPorts();
        if (ports.isEmpty()) {
            System.out.println("  (none found)");
        } else {
            for (PortInfo port : ports) {
                System.out.printf("  %s%n", port);
                System.out.printf("    Manufacturer: %s%n", port.manufacturer());
                System.out.printf("    VID:PID: %04X:%04X%n", port.vendorId(), port.productId());
            }
        }
        
        List<PortInfo> ublox = findUbloxDevices();
        if (!ublox.isEmpty()) {
            System.out.println();
            System.out.println("u-blox Devices Found: " + ublox.size());
            ublox.forEach(p -> System.out.println("  " + p.portName()));
        }
    }
    
    private static boolean isUbloxDevice(String description, String manufacturer) {
        if (description != null) {
            String desc = description.toLowerCase();
            if (desc.contains("u-blox") || desc.contains("ublox") || 
                desc.contains("zed-f9") || desc.contains("zedf9")) {
                return true;
            }
        }
        if (manufacturer != null) {
            String mfr = manufacturer.toLowerCase();
            if (mfr.contains("u-blox") || mfr.contains("ublox")) {
                return true;
            }
        }
        return false;
    }
    
    /**
     * Main method for command-line scanning.
     */
    public static void main(String[] args) {
        printPorts();
    }
}

