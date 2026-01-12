package com.onetouch.gps;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.TopicRegistry;
import com.onetouch.proto.GpsProtos.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Publishes GPS data over ZeroMQ topics.
 * 
 * <p>Integrates a {@link GpsDevice} with the OneTouch messaging system,
 * publishing position and satellite data to topics that can be subscribed to
 * by other components.
 * 
 * <h2>Published Topics</h2>
 * <ul>
 *   <li>{@code gps/position} - GpsPosition messages at ~5 Hz</li>
 *   <li>{@code gps/satellites} - GpsSatellites messages at ~1 Hz</li>
 *   <li>{@code gps/status} - GpsStatus messages on state changes</li>
 * </ul>
 * 
 * <h2>Usage</h2>
 * <pre>{@code
 * // Create GPS device
 * ZedF9P gps = ZedF9P.onPort("COM3")
 *     .withRtk("rtk.example.com", 2101)
 *     .connect();
 * 
 * // Create publisher
 * GpsPublisher publisher = GpsPublisher.create(ctx, gps)
 *     .port(5590)
 *     .start();
 * 
 * // Topics registered automatically
 * // gps/position, gps/satellites, gps/status
 * }</pre>
 */
public class GpsPublisher implements AutoCloseable {
    
    private static final Logger log = LoggerFactory.getLogger(GpsPublisher.class);
    
    private final OneTouchContext ctx;
    private final GpsDevice gps;
    private final int port;
    private final TopicRegistry topics;
    
    private Publisher publisher;
    private final AtomicBoolean running = new AtomicBoolean(false);
    
    // Statistics
    private long positionsPublished = 0;
    private long satellitesPublished = 0;
    private long statusPublished = 0;
    
    private GpsPublisher(OneTouchContext ctx, GpsDevice gps, int port) {
        this.ctx = ctx;
        this.gps = gps;
        this.port = port;
        this.topics = new TopicRegistry(gps.getId());
        
        // Register topics
        topics.register("gps/position", "proto:GpsPosition,rate:5");
        topics.register("gps/satellites", "proto:GpsSatellites,rate:1");
        topics.register("gps/status", "proto:GpsStatus,rate:event");
    }
    
    // ==================== BUILDER ====================
    
    public static Builder create(OneTouchContext ctx, GpsDevice gps) {
        return new Builder(ctx, gps);
    }
    
    public static class Builder {
        private final OneTouchContext ctx;
        private final GpsDevice gps;
        private int port = 5590;
        
        private Builder(OneTouchContext ctx, GpsDevice gps) {
            this.ctx = ctx;
            this.gps = gps;
        }
        
        public Builder port(int port) {
            this.port = port;
            return this;
        }
        
        public GpsPublisher build() {
            return new GpsPublisher(ctx, gps, port);
        }
        
        public GpsPublisher start() {
            GpsPublisher pub = build();
            pub.start();
            return pub;
        }
    }
    
    // ==================== LIFECYCLE ====================
    
    public void start() {
        if (running.getAndSet(true)) {
            log.warn("GpsPublisher already running");
            return;
        }
        
        log.info("Starting GPS publisher on port {}...", port);
        
        // Create ZMQ publisher
        publisher = ctx.publisher("gps")
            .bind("tcp://*:" + port);
        
        // Register listeners on the GPS device
        gps.onPosition(this::publishPosition);
        gps.onSatellites(this::publishSatellites);
        gps.onStatusChange(this::publishStatus);
        
        log.info("✓ GPS publisher started");
        log.info("  Position topic:   {}", topics.topic("gps/position"));
        log.info("  Satellites topic: {}", topics.topic("gps/satellites"));
        log.info("  Status topic:     {}", topics.topic("gps/status"));
    }
    
    public void stop() {
        if (!running.getAndSet(false)) return;
        
        log.info("Stopping GPS publisher...");
        // Publisher is closed with context
        log.info("GPS publisher stopped. Published: {} positions, {} sat updates, {} status",
            positionsPublished, satellitesPublished, statusPublished);
    }
    
    @Override
    public void close() {
        stop();
    }
    
    // ==================== PUBLISHING ====================
    
    private void publishPosition(GpsPosition position) {
        if (!running.get()) return;
        
        try {
            String topic = topics.topic("gps/position");
            publisher.send(topic, position.toByteArray());
            positionsPublished++;
        } catch (Exception e) {
            log.warn("Failed to publish position: {}", e.getMessage());
        }
    }
    
    private void publishSatellites(GpsSatellites satellites) {
        if (!running.get()) return;
        
        try {
            String topic = topics.topic("gps/satellites");
            publisher.send(topic, satellites.toByteArray());
            satellitesPublished++;
        } catch (Exception e) {
            log.warn("Failed to publish satellites: {}", e.getMessage());
        }
    }
    
    private void publishStatus(GpsStatus status) {
        if (!running.get()) return;
        
        try {
            String topic = topics.topic("gps/status");
            publisher.send(topic, status.toByteArray());
            statusPublished++;
            
            log.info("GPS Status: {} ({})", status.getState(), 
                status.getRtkConnected() ? "RTK connected" : "no RTK");
        } catch (Exception e) {
            log.warn("Failed to publish status: {}", e.getMessage());
        }
    }
    
    // ==================== ACCESSORS ====================
    
    public TopicRegistry getTopics() {
        return topics;
    }
    
    public int getPort() {
        return port;
    }
    
    public long getPositionsPublished() {
        return positionsPublished;
    }
    
    public long getSatellitesPublished() {
        return satellitesPublished;
    }
    
    public GpsDevice getDevice() {
        return gps;
    }
    
    public boolean isRunning() {
        return running.get();
    }
}

