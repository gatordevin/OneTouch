package com.onetouch;

import com.onetouch.core.*;
import com.onetouch.reliable.IdempotencyGuard;
import com.onetouch.serial.BinarySerializer;
import com.onetouch.serial.JsonSerializer;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OneTouchTest {

    @Test
    void testContextCreation() {
        try (var ctx = OneTouch.context()) {
            assertNotNull(ctx);
        }
    }

    @Test
    void testMessageCreation() {
        var msg = Message.create("test-topic", "Hello World");
        
        assertNotNull(msg.id());
        assertEquals("test-topic", msg.topic());
        assertEquals("Hello World", msg.payloadAsString());
        assertTrue(msg.timestamp() > 0);
    }

    @Test
    void testIdempotencyGuard() {
        var guard = new IdempotencyGuard(100);
        
        String id1 = OneTouch.newId();
        String id2 = OneTouch.newId();
        
        // First time - not duplicate
        assertFalse(guard.isDuplicate(id1));
        guard.markProcessed(id1);
        
        // Second time - is duplicate
        assertTrue(guard.isDuplicate(id1));
        
        // Different ID - not duplicate
        assertFalse(guard.isDuplicate(id2));
        
        // tryProcess combines check and mark
        assertTrue(guard.tryProcess(id2)); // First time
        assertFalse(guard.tryProcess(id2)); // Second time
    }

    @Test
    void testBinarySerializer() {
        var serializer = new BinarySerializer();
        
        // Test primitives
        assertEquals(42, serializer.deserialize(serializer.serialize(42)));
        assertEquals(3.14, serializer.deserialize(serializer.serialize(3.14)));
        assertEquals("hello", serializer.deserialize(serializer.serialize("hello")));
        assertEquals(true, serializer.deserialize(serializer.serialize(true)));
        assertNull(serializer.deserialize(serializer.serialize(null)));
    }

    @Test
    void testBinarySerializerDoubles() {
        double[] values = {1.0, 2.5, -3.7};
        byte[] packed = BinarySerializer.packDoubles(values);
        double[] unpacked = BinarySerializer.unpackDoubles(packed);
        
        assertArrayEquals(values, unpacked, 0.001);
    }

    @Test
    void testJsonSerializer() {
        var json = new JsonSerializer();
        
        // Test round-trip
        var map = Map.of("name", "test", "value", 123L);
        String jsonStr = json.toJson(map);
        
        assertTrue(jsonStr.contains("\"name\""));
        assertTrue(jsonStr.contains("\"test\""));
        assertTrue(jsonStr.contains("123"));
        
        @SuppressWarnings("unchecked")
        var parsed = (Map<String, Object>) json.parseJson(jsonStr);
        assertEquals("test", parsed.get("name"));
        assertEquals(123L, parsed.get("value"));
    }

    @Test
    void testPubSubLocalhost() throws Exception {
        try (var ctx = OneTouch.context()) {
            AtomicReference<String> received = new AtomicReference<>();
            
            // Publisher
            var pub = ctx.publisher("test")
                .bind("tcp://127.0.0.1:15555");
            
            // Subscriber
            ctx.subscriber("test")
                .connect("tcp://127.0.0.1:15555")
                .onMessage(msg -> received.set(msg.payloadAsString()));
            
            // Wait for connection
            Thread.sleep(100);
            
            // Publish
            pub.send("test", "hello-world");
            
            // Wait for delivery
            Thread.sleep(100);
            
            assertEquals("hello-world", received.get());
        }
    }

    @Test
    void testPushPullLocalhost() throws Exception {
        try (var ctx = OneTouch.context()) {
            AtomicReference<String> received = new AtomicReference<>();
            
            // Pusher
            var pusher = ctx.pusher("pipeline")
                .bind("tcp://127.0.0.1:15556");
            
            // Puller
            ctx.puller("pipeline")
                .connect("tcp://127.0.0.1:15556")
                .onStringTask(received::set);
            
            // Wait for connection
            Thread.sleep(100);
            
            // Push
            pusher.send("task-123");
            
            // Wait for delivery
            Thread.sleep(100);
            
            assertEquals("task-123", received.get());
        }
    }
}

