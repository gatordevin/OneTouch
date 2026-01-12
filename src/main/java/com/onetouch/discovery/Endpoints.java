package com.onetouch.discovery;

import java.nio.file.Path;

/**
 * Utility class for generating ZeroMQ endpoint strings.
 * 
 * <p>Supported transports:
 * <ul>
 *   <li><b>TCP</b> - Network communication (most common)</li>
 *   <li><b>IPC</b> - Inter-process on same machine (Unix/Named Pipes)</li>
 *   <li><b>INPROC</b> - In-process, between threads</li>
 *   <li><b>PGM/EPGM</b> - Multicast (requires special setup)</li>
 * </ul>
 * 
 * <p>Usage:
 * <pre>{@code
 * String endpoint = Endpoints.tcp(5555);           // "tcp://*:5555"
 * String endpoint = Endpoints.tcp("192.168.1.10", 5555);
 * String endpoint = Endpoints.ipc("motors");       // "ipc:///tmp/motors.ipc"
 * String endpoint = Endpoints.inproc("pipeline");  // "inproc://pipeline"
 * }</pre>
 */
public final class Endpoints {
    
    private Endpoints() {} // Utility class
    
    // ==================== TCP ====================
    
    /**
     * Creates a TCP endpoint that binds to all interfaces.
     * 
     * @param port Port number
     * @return "tcp://*:{port}"
     */
    public static String tcp(int port) {
        return "tcp://*:" + port;
    }
    
    /**
     * Creates a TCP endpoint with specific host.
     * 
     * @param host Hostname or IP address
     * @param port Port number
     * @return "tcp://{host}:{port}"
     */
    public static String tcp(String host, int port) {
        return "tcp://" + host + ":" + port;
    }
    
    /**
     * Creates a TCP endpoint for localhost only.
     * 
     * @param port Port number
     * @return "tcp://127.0.0.1:{port}"
     */
    public static String tcpLocal(int port) {
        return "tcp://127.0.0.1:" + port;
    }
    
    /**
     * Creates a TCP endpoint for any IPv6 interface.
     * 
     * @param port Port number
     * @return "tcp://[::]::{port}"
     */
    public static String tcp6(int port) {
        return "tcp://[::]:" + port;
    }
    
    // ==================== IPC ====================
    
    /**
     * Creates an IPC endpoint with the given name.
     * Uses platform-appropriate path.
     * 
     * @param name Socket name
     * @return "ipc:///tmp/{name}.ipc" (Unix) or "ipc://{name}" (Windows)
     */
    public static String ipc(String name) {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) {
            // Windows uses named pipes (no path prefix)
            return "ipc://" + name;
        } else {
            // Unix uses file paths
            return "ipc:///tmp/" + name + ".ipc";
        }
    }
    
    /**
     * Creates an IPC endpoint with explicit path.
     * 
     * @param path Full path to the IPC socket file
     * @return "ipc://{path}"
     */
    public static String ipc(Path path) {
        return "ipc://" + path.toAbsolutePath();
    }
    
    // ==================== INPROC ====================
    
    /**
     * Creates an in-process endpoint.
     * Only works between threads in the same process.
     * 
     * @param name Unique name within the process
     * @return "inproc://{name}"
     */
    public static String inproc(String name) {
        return "inproc://" + name;
    }
    
    // ==================== MULTICAST (PGM) ====================
    
    /**
     * Creates a PGM multicast endpoint.
     * Requires special OS/network configuration.
     * 
     * @param interfaceName Network interface (e.g., "eth0" or IP)
     * @param multicastGroup Multicast group address
     * @param port Port number
     * @return "pgm://{interface};{group}:{port}"
     */
    public static String pgm(String interfaceName, String multicastGroup, int port) {
        return "pgm://" + interfaceName + ";" + multicastGroup + ":" + port;
    }
    
    /**
     * Creates an EPGM (encapsulated PGM) multicast endpoint.
     * Works over UDP, more compatible than raw PGM.
     * 
     * @param interfaceName Network interface
     * @param multicastGroup Multicast group address
     * @param port Port number
     * @return "epgm://{interface};{group}:{port}"
     */
    public static String epgm(String interfaceName, String multicastGroup, int port) {
        return "epgm://" + interfaceName + ";" + multicastGroup + ":" + port;
    }
    
    // ==================== PARSING ====================
    
    /**
     * Parses an endpoint string into its components.
     * 
     * @param endpoint The endpoint string
     * @return Parsed endpoint info
     */
    public static EndpointInfo parse(String endpoint) {
        if (endpoint == null || !endpoint.contains("://")) {
            throw new IllegalArgumentException("Invalid endpoint format: " + endpoint);
        }
        
        String[] parts = endpoint.split("://", 2);
        Transport transport = Transport.fromString(parts[0]);
        String remainder = parts[1];
        
        String host = null;
        int port = 0;
        String path = null;
        
        switch (transport) {
            case TCP -> {
                // tcp://host:port or tcp://*:port
                int colonIdx = remainder.lastIndexOf(':');
                if (colonIdx > 0) {
                    host = remainder.substring(0, colonIdx);
                    port = Integer.parseInt(remainder.substring(colonIdx + 1));
                } else {
                    host = remainder;
                }
            }
            case IPC -> {
                path = remainder;
            }
            case INPROC -> {
                path = remainder;
            }
            case PGM, EPGM -> {
                // pgm://interface;group:port
                int semiIdx = remainder.indexOf(';');
                int colonIdx = remainder.lastIndexOf(':');
                if (semiIdx > 0 && colonIdx > semiIdx) {
                    host = remainder.substring(0, colonIdx);
                    port = Integer.parseInt(remainder.substring(colonIdx + 1));
                }
            }
        }
        
        return new EndpointInfo(transport, host, port, path);
    }
    
    /**
     * Validates that an endpoint string is well-formed.
     * 
     * @param endpoint The endpoint to validate
     * @return true if valid
     */
    public static boolean isValid(String endpoint) {
        try {
            parse(endpoint);
            return true;
        } catch (Exception e) {
            return false;
        }
    }
    
    /**
     * Converts a bind endpoint to a connect endpoint.
     * e.g., "tcp://*:5555" → "tcp://localhost:5555"
     * 
     * @param bindEndpoint The bind endpoint
     * @return Connect-compatible endpoint
     */
    public static String toConnectEndpoint(String bindEndpoint) {
        if (bindEndpoint.contains("*")) {
            return bindEndpoint.replace("*", "localhost");
        }
        if (bindEndpoint.contains("[::]")) {
            return bindEndpoint.replace("[::]", "[::1]");
        }
        if (bindEndpoint.contains("0.0.0.0")) {
            return bindEndpoint.replace("0.0.0.0", "127.0.0.1");
        }
        return bindEndpoint;
    }
    
    /**
     * Transport protocol types.
     */
    public enum Transport {
        TCP,
        IPC,
        INPROC,
        PGM,
        EPGM;
        
        public static Transport fromString(String s) {
            return switch (s.toLowerCase()) {
                case "tcp" -> TCP;
                case "ipc" -> IPC;
                case "inproc" -> INPROC;
                case "pgm" -> PGM;
                case "epgm" -> EPGM;
                default -> throw new IllegalArgumentException("Unknown transport: " + s);
            };
        }
    }
    
    /**
     * Parsed endpoint information.
     */
    public record EndpointInfo(
        Transport transport,
        String host,
        int port,
        String path
    ) {
        public boolean isTcp() {
            return transport == Transport.TCP;
        }
        
        public boolean isLocal() {
            return transport == Transport.IPC || transport == Transport.INPROC;
        }
        
        public boolean isMulticast() {
            return transport == Transport.PGM || transport == Transport.EPGM;
        }
    }
}

