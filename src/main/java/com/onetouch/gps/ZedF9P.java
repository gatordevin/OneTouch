package com.onetouch.gps;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.fazecast.jSerialComm.SerialPort;
import com.onetouch.gps.ubx.UbxCommands;
import com.onetouch.gps.ubx.UbxMessage;
import com.onetouch.proto.GpsProtos.GpsDeviceState;
import com.onetouch.proto.GpsProtos.GpsFixType;
import com.onetouch.proto.GpsProtos.GpsPosition;
import com.onetouch.proto.GpsProtos.GpsSatellites;
import com.onetouch.proto.GpsProtos.GpsStatus;
import com.onetouch.proto.GpsProtos.SatelliteInfo;

/**
 * ZED-F9P GPS receiver driver.
 * 
 * <p>Supports high-precision RTK positioning via u-blox ZED-F9P module over USB.
 * 
 * <h2>Features</h2>
 * <ul>
 *   <li>USB serial communication</li>
 *   <li>UBX protocol parsing</li>
 *   <li>RTCM3 corrections via NTRIP</li>
 *   <li>High-precision position output</li>
 *   <li>Automatic reconnection</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * ZedF9P gps = ZedF9P.onPort("COM3")
 *     .baudRate(115200)
 *     .withRtk("rtk.example.com", 2101)
 *     .onPosition(pos -> handlePosition(pos))
 *     .connect();
 * }</pre>
 */
public class ZedF9P implements GpsDevice, Runnable {
    
    private static final Logger log = LoggerFactory.getLogger(ZedF9P.class);
    
    // Configuration
    private final String portName;
    private final int baudRate;
    private final String deviceId;
    private final String rtkHost;
    private final int rtkPort;
    
    // Serial port
    private SerialPort serialPort;
    private InputStream input;
    private OutputStream output;
    
    // RTK client
    private Socket rtkSocket;
    private InputStream rtkInput;
    private volatile boolean rtkConnected = false;
    
    // State
    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicReference<GpsDeviceState> state = new AtomicReference<>(GpsDeviceState.GPS_DISCONNECTED);
    private Thread readerThread;
    private Thread rtkThread;
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(
        r -> new Thread(r, "gps-scheduler")
    );
    
    // Message queues
    private final BlockingQueue<UbxMessage> responseQueue = new LinkedBlockingQueue<>();
    private final BlockingQueue<byte[]> outboundQueue = new LinkedBlockingQueue<>();
    
    // Current data
    private final AtomicReference<GpsPosition> currentPosition = new AtomicReference<>();
    private final AtomicReference<GpsSatellites> currentSatellites = new AtomicReference<>();
    
    // Listeners
    private final List<Consumer<GpsPosition>> positionListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<GpsSatellites>> satelliteListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<GpsStatus>> statusListeners = new CopyOnWriteArrayList<>();
    private final List<Consumer<GpsError>> errorListeners = new CopyOnWriteArrayList<>();
    
    // Statistics
    private final AtomicLong messagesReceived = new AtomicLong(0);
    private final AtomicLong parseErrors = new AtomicLong(0);
    private final AtomicLong rtcmMessagesReceived = new AtomicLong(0);
    
    // Pending UBX data for aggregation
    private volatile NavPvtData lastPvt;
    private volatile HpPosEcefData lastEcef;
    private volatile RelPosNedData lastRelPos;
    private volatile List<SignalInfo> lastSignals;
    
    private final int updateRateHz;
    
    private ZedF9P(Builder builder) {
        this.portName = builder.portName;
        this.baudRate = builder.baudRate;
        this.deviceId = builder.deviceId != null ? builder.deviceId : "gps-" + portName;
        this.rtkHost = builder.rtkHost;
        this.rtkPort = builder.rtkPort;
        this.updateRateHz = builder.updateRateHz;
    }
    
    // ==================== BUILDER ====================
    
    public static Builder onPort(String portName) {
        return new Builder(portName);
    }
    
    public static class Builder {
        private final String portName;
        private int baudRate = 115200;
        private String deviceId;
        private String rtkHost;
        private int rtkPort = 2101;
        private int updateRateHz = 10;  // Default 10 Hz
        
        private Builder(String portName) {
            this.portName = portName;
        }
        
        public Builder baudRate(int baudRate) {
            this.baudRate = baudRate;
            return this;
        }
        
        public Builder deviceId(String deviceId) {
            this.deviceId = deviceId;
            return this;
        }
        
        /**
         * Set GPS update rate in Hz.
         * ZED-F9P supports: 1-25 Hz (single GNSS) or 1-10 Hz (multi-GNSS/RTK)
         */
        public Builder updateRate(int hz) {
            this.updateRateHz = Math.max(1, Math.min(25, hz));
            return this;
        }
        
        public Builder withRtk(String host, int port) {
            this.rtkHost = host;
            this.rtkPort = port;
            return this;
        }
        
        public ZedF9P build() {
            return new ZedF9P(this);
        }
        
        public ZedF9P connect() {
            ZedF9P device = build();
            device.connect();
            return device;
        }
    }
    
    // ==================== CONNECTION ====================
    
    public void connect() {
        if (running.get()) {
            log.warn("GPS already running");
            return;
        }
        
        setState(GpsDeviceState.GPS_CONNECTING);
        log.info("Connecting to ZED-F9P on {} at {} baud", portName, baudRate);
        
        try {
            // Find and open serial port
            serialPort = SerialPort.getCommPort(portName);
            serialPort.setBaudRate(baudRate);
            serialPort.setNumDataBits(8);
            serialPort.setNumStopBits(1);
            serialPort.setParity(SerialPort.NO_PARITY);
            serialPort.setComPortTimeouts(SerialPort.TIMEOUT_READ_SEMI_BLOCKING, 100, 0);
            
            if (!serialPort.openPort()) {
                throw new IOException("Failed to open port: " + portName + 
                    " - check permissions (user must be in 'dialout' group on Linux)");
            }
            
            input = serialPort.getInputStream();
            output = serialPort.getOutputStream();
            
            running.set(true);
            
            // Start reader thread
            readerThread = new Thread(this, "gps-reader");
            readerThread.setDaemon(true);
            readerThread.start();
            
            // Configure receiver
            setState(GpsDeviceState.GPS_CONFIGURING);
            configureReceiver();
            
            // Connect RTK if configured
            if (rtkHost != null) {
                connectRtk();
            }
            
            setState(GpsDeviceState.GPS_RUNNING);
            log.info("✓ ZED-F9P connected on {}", portName);
            
        } catch (Exception e) {
            log.error("Failed to connect to GPS", e);
            setState(GpsDeviceState.GPS_ERROR);
            notifyError(GpsError.connectionFailed("Failed to connect: " + e.getMessage(), e));
            disconnect();
            // Re-throw so caller knows connection failed
            throw new RuntimeException("GPS connection failed: " + e.getMessage(), e);
        }
    }
    
    private void connectRtk() {
        rtkThread = new Thread(() -> {
            while (running.get()) {
                try {
                    if (!rtkConnected) {
                        log.info("Connecting to RTK server {}:{}", rtkHost, rtkPort);
                        rtkSocket = new Socket(rtkHost, rtkPort);
                        rtkSocket.setSoTimeout(5000);
                        rtkInput = rtkSocket.getInputStream();
                        rtkConnected = true;
                        log.info("✓ RTK connected to {}:{}", rtkHost, rtkPort);
                    }
                    
                    // Read RTCM data and forward to GPS
                    byte[] buffer = new byte[1024];
                    int bytesRead = rtkInput.read(buffer);
                    if (bytesRead > 0) {
                        byte[] rtcmData = Arrays.copyOf(buffer, bytesRead);
                        outboundQueue.offer(rtcmData);
                        rtcmMessagesReceived.incrementAndGet();
                    }
                    
                } catch (Exception e) {
                    if (rtkConnected) {
                        log.warn("RTK connection lost: {}", e.getMessage());
                        rtkConnected = false;
                        notifyError(new GpsError(GpsError.ErrorType.RTK_DISCONNECTED, 
                            "RTK connection lost", e));
                    }
                    closeRtk();
                    
                    // Wait before retry
                    try {
                        Thread.sleep(5000);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        break;
                    }
                }
            }
        }, "gps-rtk");
        rtkThread.setDaemon(true);
        rtkThread.start();
    }
    
    private void closeRtk() {
        rtkConnected = false;
        try {
            if (rtkInput != null) rtkInput.close();
            if (rtkSocket != null) rtkSocket.close();
        } catch (IOException ignored) {}
        rtkInput = null;
        rtkSocket = null;
    }
    
    @Override
    public void disconnect() {
        if (!running.getAndSet(false)) return;
        
        log.info("Disconnecting GPS...");
        
        scheduler.shutdown();
        closeRtk();
        
        try {
            if (readerThread != null) {
                readerThread.interrupt();
                readerThread.join(1000);
            }
            if (rtkThread != null) {
                rtkThread.interrupt();
                rtkThread.join(1000);
            }
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        }
        
        try {
            if (input != null) input.close();
            if (output != null) output.close();
            if (serialPort != null) serialPort.closePort();
        } catch (IOException ignored) {}
        
        setState(GpsDeviceState.GPS_DISCONNECTED);
        log.info("GPS disconnected");
    }
    
    // ==================== CONFIGURATION ====================
    
    private void configureReceiver() {
        log.debug("Configuring receiver at {} Hz...", updateRateHz);
        
        // Disable NMEA output
        disableNmea();
        
        // Set update rate (period in ms = 1000 / Hz)
        int periodMs = 1000 / updateRateHz;
        sendUbx(new UbxMessage(UbxCommands.CFG_RATE[0], UbxCommands.CFG_RATE[1],
            UbxCommands.navRatePayload(periodMs)));
        
        // Enable required UBX messages
        enableMessage(UbxCommands.NAV_PVT, 1);      // Position/Velocity/Time
        enableMessage(UbxCommands.NAV_HPPOSECEF, 1); // High-precision ECEF
        enableMessage(UbxCommands.NAV_RELPOSNED, 1); // Relative position NED
        enableMessage(UbxCommands.NAV_SIG, 5);       // Signal info (every 5th epoch)
        
        log.info("Receiver configured: {} Hz ({} ms period)", updateRateHz, periodMs);
    }
    
    private void disableNmea() {
        byte[][] nmeaIds = {
            {(byte) 0xF0, 0x00}, // GGA
            {(byte) 0xF0, 0x01}, // GLL
            {(byte) 0xF0, 0x02}, // GSA
            {(byte) 0xF0, 0x03}, // GSV
            {(byte) 0xF0, 0x04}, // RMC
            {(byte) 0xF0, 0x05}, // VTG
        };
        
        for (byte[] id : nmeaIds) {
            sendUbx(new UbxMessage(UbxCommands.CFG_MSG[0], UbxCommands.CFG_MSG[1],
                UbxCommands.msgRatePayload(id[0], id[1], 0)));
        }
    }
    
    private void enableMessage(byte[] msgId, int rate) {
        sendUbx(new UbxMessage(UbxCommands.CFG_MSG[0], UbxCommands.CFG_MSG[1],
            UbxCommands.msgRatePayload(msgId[0], msgId[1], rate)));
    }
    
    // ==================== MAIN LOOP ====================
    
    @Override
    public void run() {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        
        while (running.get()) {
            try {
                // Send any queued data (RTCM, commands)
                byte[] toSend;
                while ((toSend = outboundQueue.poll()) != null) {
                    output.write(toSend);
                }
                
                // Read available data
                if (input.available() > 0) {
                    int b = input.read();
                    if (b == -1) {
                        throw new IOException("End of stream");
                    }
                    
                    if (b == (UbxMessage.SYNC1 & 0xFF)) {
                        // Potential UBX message
                        handleUbxSync(b);
                    } else if (b == 0xD3) {
                        // Potential RTCM message (shouldn't normally receive these)
                        handleRtcmSync(b);
                    }
                    // Skip other bytes (NMEA, garbage)
                }
                
                Thread.sleep(1);
                
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (IOException e) {
                if (running.get()) {
                    log.error("GPS read error: {}", e.getMessage());
                    notifyError(GpsError.connectionLost(e.getMessage()));
                    // Try to reconnect
                    reconnect();
                }
            } catch (Exception e) {
                log.error("Unexpected error in GPS reader", e);
                parseErrors.incrementAndGet();
            }
        }
    }
    
    private void handleUbxSync(int firstByte) throws IOException {
        // Check for second sync byte
        int b = input.read();
        if (b != (UbxMessage.SYNC2 & 0xFF)) return;
        
        // Read class and ID
        int msgClass = input.read();
        int msgId = input.read();
        if (msgClass == -1 || msgId == -1) return;
        
        // Read length (little-endian)
        int lenL = input.read();
        int lenH = input.read();
        if (lenL == -1 || lenH == -1) return;
        int length = (lenL & 0xFF) | ((lenH & 0xFF) << 8);
        
        if (length > 8192) {
            log.warn("UBX message too long: {}", length);
            return;
        }
        
        // Read payload
        byte[] payload = new byte[length];
        int totalRead = 0;
        long startTime = System.currentTimeMillis();
        while (totalRead < length) {
            if (System.currentTimeMillis() - startTime > 1000) {
                throw new IOException("Timeout reading UBX payload");
            }
            int available = input.available();
            if (available > 0) {
                int toRead = Math.min(available, length - totalRead);
                int read = input.read(payload, totalRead, toRead);
                if (read == -1) throw new IOException("End of stream");
                totalRead += read;
            } else {
                try { Thread.sleep(1); } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        }
        
        // Read checksum
        int ckA = input.read();
        int ckB = input.read();
        if (ckA == -1 || ckB == -1) return;
        
        UbxMessage msg = new UbxMessage(
            new byte[]{(byte) msgClass, (byte) msgId},
            payload,
            new byte[]{(byte) ckA, (byte) ckB}
        );
        
        if (!msg.isValid()) {
            log.trace("Invalid checksum for UBX message");
            parseErrors.incrementAndGet();
            return;
        }
        
        messagesReceived.incrementAndGet();
        processUbxMessage(msg);
    }
    
    private void handleRtcmSync(int firstByte) throws IOException {
        // We generally don't receive RTCM from the GPS, but handle it anyway
        // Read next 2 bytes for length
        int b1 = input.read();
        int b2 = input.read();
        if (b1 == -1 || b2 == -1) return;
        
        int length = ((b1 & 0x03) << 8) | (b2 & 0xFF);
        if (length > 1024) return;
        
        // Skip the message
        input.skip(length + 3); // payload + CRC
    }
    
    // ==================== MESSAGE PROCESSING ====================
    
    private void processUbxMessage(UbxMessage msg) {
        byte[] cmd = msg.getCommand();
        
        // NAV-PVT
        if (Arrays.equals(cmd, UbxCommands.NAV_PVT)) {
            lastPvt = parseNavPvt(msg);
            aggregatePosition();
        }
        // NAV-HPPOSECEF
        else if (Arrays.equals(cmd, UbxCommands.NAV_HPPOSECEF)) {
            lastEcef = parseHpPosEcef(msg);
            aggregatePosition();
        }
        // NAV-RELPOSNED
        else if (Arrays.equals(cmd, UbxCommands.NAV_RELPOSNED)) {
            lastRelPos = parseRelPosNed(msg);
            aggregatePosition();
        }
        // NAV-SIG
        else if (Arrays.equals(cmd, UbxCommands.NAV_SIG)) {
            lastSignals = parseNavSig(msg);
            aggregateSatellites();
        }
        // ACK/NAK
        else if (cmd[0] == UbxCommands.ACK_ACK[0]) {
            responseQueue.offer(msg);
        }
    }
    
    private void aggregatePosition() {
        if (lastPvt == null) return;
        
        long timestamp = System.currentTimeMillis();
        
        GpsPosition.Builder builder = GpsPosition.newBuilder()
            .setDeviceId(deviceId)
            .setTimestamp(timestamp)
            .setLatitude(lastPvt.lat)
            .setLongitude(lastPvt.lon)
            .setAltitude(lastPvt.height / 1000.0)           // mm -> meters
            .setVelNorth(lastPvt.velN)                     // mm/s (proto is int32)
            .setVelEast(lastPvt.velE)                      // mm/s (proto is int32)
            .setVelDown(lastPvt.velD)                      // mm/s (proto is int32)
            .setGroundSpeed(lastPvt.gSpeed / 1000.0f)      // mm/s -> m/s (proto is float)
            .setHeadingMotion((float) lastPvt.headMot)
            .setHeadingVehicle((float) lastPvt.headVeh)
            .setHeadingAccuracy((float) lastPvt.headAcc)
            .setHorizontalAccuracy(lastPvt.hAcc / 1000.0f)  // mm -> meters
            .setVerticalAccuracy(lastPvt.vAcc / 1000.0f)    // mm -> meters
            .setSatellitesUsed(lastPvt.numSV)
            .setPdop((float) lastPvt.pDOP)
            .setFixType(mapFixType(lastPvt.fixType, lastPvt.flags))
            .setRtkConnected(rtkConnected);
        
        if (lastEcef != null) {
            builder.setEcefX(lastEcef.x)
                   .setEcefY(lastEcef.y)
                   .setEcefZ(lastEcef.z);
        }
        
        if (lastRelPos != null) {
            builder.setEnuEast(lastRelPos.relPosE)
                   .setEnuNorth(lastRelPos.relPosN)
                   .setEnuUp(-lastRelPos.relPosD);
        }
        
        if (lastSignals != null) {
            float avgStrength = (float) lastSignals.stream()
                .mapToInt(s -> s.cno)
                .average()
                .orElse(0);
            int withCorrections = (int) lastSignals.stream()
                .filter(s -> s.hasCorrections)
                .count();
            builder.setAverageSignalStrength(avgStrength)
                   .setSatsWithCorrections(withCorrections);
        }
        
        GpsPosition position = builder.build();
        currentPosition.set(position);
        
        // Notify listeners
        for (Consumer<GpsPosition> listener : positionListeners) {
            try {
                listener.accept(position);
            } catch (Exception e) {
                log.warn("Position listener error", e);
            }
        }
    }
    
    private void aggregateSatellites() {
        if (lastSignals == null) return;
        
        List<SatelliteInfo> satInfos = lastSignals.stream()
            .map(s -> SatelliteInfo.newBuilder()
                .setGnssId(s.gnssId)
                .setSvId(s.svId)
                .setSignalStrength(s.cno)
                .setElevation(0) // Not available in NAV-SIG
                .setAzimuth(0)
                .setUsedInSolution(s.usedInSolution)
                .setHasCorrections(s.hasCorrections)
                .build())
            .toList();
        
        GpsSatellites sats = GpsSatellites.newBuilder()
            .setDeviceId(deviceId)
            .setTimestamp(System.currentTimeMillis())
            .addAllSatellites(satInfos)
            .build();
        
        currentSatellites.set(sats);
        
        for (Consumer<GpsSatellites> listener : satelliteListeners) {
            try {
                listener.accept(sats);
            } catch (Exception e) {
                log.warn("Satellite listener error", e);
            }
        }
    }
    
    // ==================== PARSING ====================
    
    private NavPvtData parseNavPvt(UbxMessage msg) {
        ByteBuffer buf = msg.getPayloadBuffer();
        NavPvtData data = new NavPvtData();
        
        data.iTOW = buf.getInt() & 0xFFFFFFFFL;
        data.year = buf.getShort() & 0xFFFF;
        data.month = buf.get() & 0xFF;
        data.day = buf.get() & 0xFF;
        data.hour = buf.get() & 0xFF;
        data.min = buf.get() & 0xFF;
        data.sec = buf.get() & 0xFF;
        data.valid = buf.get() & 0xFF;
        data.tAcc = buf.getInt() & 0xFFFFFFFFL;
        data.nano = buf.getInt();
        data.fixType = buf.get() & 0xFF;
        data.flags = buf.get() & 0xFF;
        data.flags2 = buf.get() & 0xFF;
        data.numSV = buf.get() & 0xFF;
        data.lon = buf.getInt() * 1e-7;
        data.lat = buf.getInt() * 1e-7;
        data.height = buf.getInt();
        data.hMSL = buf.getInt();
        data.hAcc = buf.getInt() & 0xFFFFFFFFL;
        data.vAcc = buf.getInt() & 0xFFFFFFFFL;
        data.velN = buf.getInt();
        data.velE = buf.getInt();
        data.velD = buf.getInt();
        data.gSpeed = buf.getInt();
        data.headMot = buf.getInt() * 1e-5;
        data.sAcc = buf.getInt() & 0xFFFFFFFFL;
        data.headAcc = buf.getInt() * 1e-5;
        data.pDOP = buf.getShort() * 0.01;
        data.flags3 = buf.get() & 0xFF;
        buf.position(buf.position() + 5); // reserved
        data.headVeh = buf.getInt() * 1e-5;
        
        return data;
    }
    
    private HpPosEcefData parseHpPosEcef(UbxMessage msg) {
        ByteBuffer buf = msg.getPayloadBuffer();
        HpPosEcefData data = new HpPosEcefData();
        
        buf.position(4); // Skip version and reserved
        data.iTOW = buf.getInt() & 0xFFFFFFFFL;
        data.x = buf.getInt();
        data.y = buf.getInt();
        data.z = buf.getInt();
        
        byte xHp = buf.get();
        byte yHp = buf.get();
        byte zHp = buf.get();
        
        // Combine standard and high-precision parts
        data.x += xHp / 100.0;
        data.y += yHp / 100.0;
        data.z += zHp / 100.0;
        
        buf.get(); // reserved
        data.accuracy = buf.getInt() / 10.0; // 0.1mm to cm
        
        return data;
    }
    
    private RelPosNedData parseRelPosNed(UbxMessage msg) {
        ByteBuffer buf = msg.getPayloadBuffer();
        RelPosNedData data = new RelPosNedData();
        
        buf.position(4); // Skip version and reserved
        data.iTOW = buf.getInt();
        data.refStationId = buf.getShort() & 0xFFFF;
        data.relPosN = buf.getInt();
        data.relPosE = buf.getInt();
        data.relPosD = buf.getInt();
        data.relPosLength = buf.getInt();
        data.relPosHeading = buf.getInt() * 1e-5;
        
        buf.position(32);
        byte hpN = buf.get();
        byte hpE = buf.get();
        byte hpD = buf.get();
        byte hpLength = buf.get();
        
        // Combine high-precision parts (0.1mm resolution)
        data.relPosN += hpN / 10.0;
        data.relPosE += hpE / 10.0;
        data.relPosD += hpD / 10.0;
        data.relPosLength += hpLength / 10.0;
        
        data.accN = buf.getInt() / 10.0;
        data.accE = buf.getInt() / 10.0;
        data.accD = buf.getInt() / 10.0;
        data.accLength = buf.getInt() / 10.0;
        data.accHeading = buf.getInt() * 1e-5;
        
        buf.position(60);
        data.flags = buf.getInt();
        
        return data;
    }
    
    private List<SignalInfo> parseNavSig(UbxMessage msg) {
        ByteBuffer buf = msg.getPayloadBuffer();
        List<SignalInfo> signals = new ArrayList<>();
        
        buf.getInt(); // iTOW
        buf.get();    // version
        int numSigs = buf.get() & 0xFF;
        buf.getShort(); // reserved
        
        for (int i = 0; i < numSigs; i++) {
            SignalInfo sig = new SignalInfo();
            sig.gnssId = buf.get() & 0xFF;
            sig.svId = buf.get() & 0xFF;
            sig.sigId = buf.get() & 0xFF;
            sig.freqId = buf.get() & 0xFF;
            buf.getShort(); // prRes
            sig.cno = buf.get() & 0xFF;
            sig.qualityInd = buf.get() & 0xFF;
            sig.corrSource = buf.get() & 0xFF;
            buf.get(); // ionoModel
            int sigFlags = buf.getShort() & 0xFFFF;
            buf.getInt(); // reserved
            
            sig.usedInSolution = (sigFlags & 0x08) != 0;
            sig.hasCorrections = sig.corrSource >= 3 && sig.corrSource <= 5;
            
            signals.add(sig);
        }
        
        return signals;
    }
    
    private GpsFixType mapFixType(int fixType, int flags) {
        boolean gnssFixOK = (flags & 0x01) != 0;
        boolean diffSoln = (flags & 0x02) != 0;
        int carrSoln = (flags >> 6) & 0x03;
        
        if (fixType == 0) return GpsFixType.FIX_NONE;
        if (fixType == 1) return GpsFixType.FIX_DEAD_RECKONING;
        if (fixType == 2) return GpsFixType.FIX_2D;
        if (fixType == 5) return GpsFixType.FIX_TIME_ONLY;
        
        if (fixType == 3 || fixType == 4) {
            if (!gnssFixOK) return GpsFixType.FIX_3D;
            if (carrSoln == 2) return GpsFixType.FIX_RTK_FIXED;
            if (carrSoln == 1) return GpsFixType.FIX_RTK_FLOAT;
            if (diffSoln) return GpsFixType.FIX_3D_DGNSS;
            return GpsFixType.FIX_3D;
        }
        
        return GpsFixType.FIX_NONE;
    }
    
    // ==================== DATA CLASSES ====================
    
    private static class NavPvtData {
        long iTOW;
        int year, month, day, hour, min, sec;
        int valid;
        long tAcc;
        int nano;
        int fixType, flags, flags2, flags3;
        int numSV;
        double lon, lat;
        int height, hMSL;
        long hAcc, vAcc;
        int velN, velE, velD, gSpeed;
        double headMot, headAcc, headVeh;
        long sAcc;
        double pDOP;
    }
    
    private static class HpPosEcefData {
        long iTOW;
        double x, y, z;
        double accuracy;
    }
    
    private static class RelPosNedData {
        int iTOW;
        int refStationId;
        double relPosN, relPosE, relPosD;
        double relPosLength, relPosHeading;
        double accN, accE, accD, accLength, accHeading;
        int flags;
    }
    
    private static class SignalInfo {
        int gnssId, svId, sigId, freqId;
        int cno, qualityInd, corrSource;
        boolean usedInSolution, hasCorrections;
    }
    
    // ==================== COMMUNICATION ====================
    
    private void sendUbx(UbxMessage msg) {
        outboundQueue.offer(msg.toBytes());
    }
    
    private UbxMessage sendAndWait(UbxMessage msg, long timeoutMs) {
        sendUbx(msg);
        try {
            long deadline = System.currentTimeMillis() + timeoutMs;
            while (System.currentTimeMillis() < deadline) {
                UbxMessage response = responseQueue.poll(50, TimeUnit.MILLISECONDS);
                if (response != null) {
                    if (response.isAckFor(msg.getCommand()) || response.isNakFor(msg.getCommand())) {
                        return response;
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return null;
    }
    
    private void reconnect() {
        disconnect();
        try {
            Thread.sleep(2000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        connect();
    }
    
    // ==================== STATE ====================
    
    private void setState(GpsDeviceState newState) {
        GpsDeviceState oldState = state.getAndSet(newState);
        if (oldState != newState) {
            GpsStatus status = getStatus();
            for (Consumer<GpsStatus> listener : statusListeners) {
                try {
                    listener.accept(status);
                } catch (Exception e) {
                    log.warn("Status listener error", e);
                }
            }
        }
    }
    
    private void notifyError(GpsError error) {
        log.warn("GPS Error: {} - {}", error.type(), error.message());
        for (Consumer<GpsError> listener : errorListeners) {
            try {
                listener.accept(error);
            } catch (Exception e) {
                log.warn("Error listener error", e);
            }
        }
    }
    
    // ==================== GpsDevice INTERFACE ====================
    
    @Override
    public String getId() {
        return deviceId;
    }
    
    @Override
    public Optional<GpsPosition> getPosition() {
        return Optional.ofNullable(currentPosition.get());
    }
    
    @Override
    public Optional<GpsSatellites> getSatellites() {
        return Optional.ofNullable(currentSatellites.get());
    }
    
    @Override
    public GpsStatus getStatus() {
        return GpsStatus.newBuilder()
            .setDeviceId(deviceId)
            .setTimestamp(System.currentTimeMillis())
            .setState(state.get())
            .setPort(portName)
            .setBaudRate(baudRate)
            .setMessagesReceived((int) messagesReceived.get())
            .setParseErrors((int) parseErrors.get())
            .setRtcmMessagesReceived((int) rtcmMessagesReceived.get())
            .setRtkServer(rtkHost != null ? rtkHost : "")
            .setRtkConnected(rtkConnected)
            .build();
    }
    
    @Override
    public boolean isConnected() {
        return running.get() && state.get() == GpsDeviceState.GPS_RUNNING;
    }
    
    @Override
    public boolean hasRtkFix() {
        GpsPosition pos = currentPosition.get();
        if (pos == null) return false;
        return pos.getFixType() == GpsFixType.FIX_RTK_FIXED ||
               pos.getFixType() == GpsFixType.FIX_RTK_FLOAT;
    }
    
    @Override
    public GpsFixType getFixType() {
        GpsPosition pos = currentPosition.get();
        return pos != null ? pos.getFixType() : GpsFixType.FIX_NONE;
    }
    
    @Override
    public GpsDevice onPosition(Consumer<GpsPosition> listener) {
        positionListeners.add(listener);
        return this;
    }
    
    @Override
    public GpsDevice onSatellites(Consumer<GpsSatellites> listener) {
        satelliteListeners.add(listener);
        return this;
    }
    
    @Override
    public GpsDevice onStatusChange(Consumer<GpsStatus> listener) {
        statusListeners.add(listener);
        return this;
    }
    
    @Override
    public GpsDevice onError(Consumer<GpsError> listener) {
        errorListeners.add(listener);
        return this;
    }
    
    // ==================== UTILITY ====================
    
    /**
     * List available serial ports.
     */
    public static List<String> listPorts() {
        return Arrays.stream(SerialPort.getCommPorts())
            .map(SerialPort::getSystemPortName)
            .toList();
    }
    
    /**
     * Find ZED-F9P devices by scanning ports.
     */
    public static List<String> findDevices() {
        List<String> found = new ArrayList<>();
        for (SerialPort port : SerialPort.getCommPorts()) {
            String desc = port.getPortDescription().toLowerCase();
            if (desc.contains("u-blox") || desc.contains("ublox") || desc.contains("zed")) {
                found.add(port.getSystemPortName());
            }
        }
        return found;
    }
}

