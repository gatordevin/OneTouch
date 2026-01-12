package com.onetouch.hardware;

import com.onetouch.core.OneTouchContext;
import com.onetouch.core.Publisher;
import com.onetouch.core.Subscriber;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Manager for hardware devices and their messaging integration.
 */
public final class DeviceManager {
    
    private static final Logger log = LoggerFactory.getLogger(DeviceManager.class);
    
    private final OneTouchContext ctx;
    private final Map<String, Device> devices = new ConcurrentHashMap<>();
    private final List<Consumer<DeviceEvent>> healthListeners = new ArrayList<>();
    
    private DeviceManager(OneTouchContext ctx) {
        this.ctx = ctx;
    }
    
    public static DeviceManager create(OneTouchContext ctx) {
        return new DeviceManager(ctx);
    }
    
    /**
     * Registers a device instance.
     */
    public <T extends Device> void register(T device) {
        devices.put(device.getId(), device);
        log.info("Registered {} device: {} ({})", device.getType(), device.getName(), device.getId());
    }
    
    /**
     * Returns a device by ID.
     */
    @SuppressWarnings("unchecked")
    public <T extends Device> Optional<T> get(String id, Class<T> type) {
        Device device = devices.get(id);
        if (device != null && type.isInstance(device)) {
            return Optional.of((T) device);
        }
        return Optional.empty();
    }
    
    /**
     * Initializes all registered devices.
     */
    public void initializeAll() {
        devices.values().forEach(device -> {
            try {
                device.initialize();
            } catch (DeviceException e) {
                log.error("Failed to initialize device {}: {}", device.getId(), e.getMessage());
            }
        });
    }
    
    /**
     * Shuts down all devices.
     */
    public void shutdownAll() {
        devices.values().forEach(Device::shutdown);
    }
    
    /**
     * Creates a telemetry publisher for a device.
     */
    public Publisher createTelemetryPublisher(String topic) {
        return ctx.publisher(topic);
    }
    
    /**
     * Creates a command subscriber for a device.
     */
    public Subscriber createCommandSubscriber(String topic) {
        return ctx.subscriber(topic);
    }
    
    public List<Device> getAllDevices() {
        return new ArrayList<>(devices.values());
    }
    
    public record DeviceEvent(String deviceId, Device.DeviceState state) {}
}



