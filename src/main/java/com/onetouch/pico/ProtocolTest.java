package com.onetouch.pico;

import com.onetouch.pico.OneTouchCodec.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Test the binary protocol encoding/decoding.
 * Run: gradlew run -PmainClass=com.onetouch.pico.ProtocolTest
 */
public class ProtocolTest {
    
    public static void main(String[] args) {
        System.out.println("╔════════════════════════════════════════╗");
        System.out.println("║     OneTouch Binary Protocol Test      ║");
        System.out.println("╚════════════════════════════════════════╝");
        System.out.println();
        
        testCommandEncoding();
        testResponseDecoding();
        testTelemetryDecoding();
        testFrameReader();
        
        System.out.println("\n✅ All protocol tests passed!");
    }
    
    static void testCommandEncoding() {
        System.out.println("▸ Testing command encoding...");
        
        var cmd = MotorCommand.create(CommandType.SET_VELOCITY, 1.5f);
        byte[] encoded = OneTouchCodec.encodeCommand(cmd);
        
        // Check frame header
        assert encoded[0] == 0x4F : "Magic byte 1 wrong";
        assert encoded[1] == 0x54 : "Magic byte 2 wrong";
        assert encoded[2] == MessageType.COMMAND.value : "Type wrong";
        assert encoded[3] == OneTouchCodec.FLAG_REQUIRES_ACK : "Flags wrong";
        
        int payloadLen = ((encoded[4] & 0xFF) << 8) | (encoded[5] & 0xFF);
        assert payloadLen == MotorCommand.SIZE : "Payload length wrong: " + payloadLen;
        
        // Check payload
        ByteBuffer buf = ByteBuffer.wrap(encoded, 6, MotorCommand.SIZE);
        buf.order(ByteOrder.LITTLE_ENDIAN);
        
        int commandId = buf.getInt();
        float targetValue = buf.getFloat();
        
        assert commandId == cmd.commandId() : "Command ID mismatch";
        assert Math.abs(targetValue - 1.5f) < 0.001 : "Target value mismatch";
        
        System.out.println("  ✓ Command encoded: " + encoded.length + " bytes");
        System.out.println("    Command ID: " + commandId);
        System.out.println("    Target: " + targetValue);
    }
    
    static void testResponseDecoding() {
        System.out.println("▸ Testing response decoding...");
        
        // Build a response frame like the Pico would send
        ByteBuffer payload = ByteBuffer.allocate(CommandResponse.SIZE);
        payload.order(ByteOrder.LITTLE_ENDIAN);
        payload.putInt(12345);     // correlation_id
        payload.putFloat(1.5f);    // result_value
        payload.putInt(0);         // error_code
        payload.put((byte) 1);     // success
        payload.put((byte) MotorState.RUNNING.value);  // state
        payload.put(new byte[10]); // reserved
        
        byte[] frame = OneTouchCodec.encodeFrame(
            MessageType.RESPONSE, 
            OneTouchCodec.FLAG_NONE, 
            payload.array()
        );
        
        // Decode it
        var decoded = OneTouchCodec.decodeFrame(frame, 0, frame.length);
        assert decoded != null : "Decode returned null";
        assert decoded.type() == MessageType.RESPONSE : "Type wrong";
        
        var response = (CommandResponse) decoded.message();
        assert response.correlationId() == 12345 : "Correlation ID wrong";
        assert response.success() : "Success wrong";
        assert Math.abs(response.resultValue() - 1.5f) < 0.001 : "Result wrong";
        assert response.state() == MotorState.RUNNING : "State wrong";
        
        System.out.println("  ✓ Response decoded");
        System.out.println("    Correlation ID: " + response.correlationId());
        System.out.println("    Success: " + response.success());
        System.out.println("    State: " + response.state());
    }
    
    static void testTelemetryDecoding() {
        System.out.println("▸ Testing telemetry decoding (with topic)...");
        
        // Build a telemetry frame with topic
        String topic = "pico-motor-1/motor/telemetry";
        
        ByteBuffer payload = ByteBuffer.allocate(1 + topic.length() + MotorTelemetry.SIZE);
        payload.order(ByteOrder.LITTLE_ENDIAN);
        
        // Topic
        payload.put((byte) topic.length());
        payload.put(topic.getBytes());
        
        // Telemetry
        payload.putLong(123456789L);  // timestamp
        payload.putFloat(1.234f);      // velocity
        payload.putFloat(5.678f);      // position
        payload.putFloat(0.5f);        // torque
        payload.putFloat(2.3f);        // current
        payload.putFloat(45.0f);       // temperature
        payload.putFloat(48.2f);       // bus_voltage
        payload.putInt(0);             // error_flags
        payload.putInt(100);           // sequence
        payload.put((byte) MotorState.RUNNING.value);
        payload.put((byte) ControlMode.VELOCITY.value);
        payload.put(new byte[2]);      // reserved
        
        byte[] frame = OneTouchCodec.encodeFrame(
            MessageType.TELEMETRY,
            OneTouchCodec.FLAG_NONE,
            payload.array()
        );
        
        // Decode
        var decoded = OneTouchCodec.decodeFrame(frame, 0, frame.length);
        assert decoded != null : "Decode returned null";
        assert decoded.type() == MessageType.TELEMETRY : "Type wrong";
        assert topic.equals(decoded.topic()) : "Topic wrong: " + decoded.topic();
        
        var telem = (MotorTelemetry) decoded.message();
        assert Math.abs(telem.velocity() - 1.234f) < 0.001 : "Velocity wrong";
        assert telem.sequence() == 100 : "Sequence wrong";
        assert telem.state() == MotorState.RUNNING : "State wrong";
        
        System.out.println("  ✓ Telemetry decoded");
        System.out.println("    Topic: " + decoded.topic());
        System.out.println("    Velocity: " + telem.velocity());
        System.out.println("    State: " + telem.state());
    }
    
    static void testFrameReader() {
        System.out.println("▸ Testing streaming frame reader...");
        
        // Create a command frame
        var cmd = MotorCommand.create(CommandType.PING, 0);
        byte[] frame = OneTouchCodec.encodeCommand(cmd);
        
        // Feed it byte by byte (simulates TCP stream)
        var reader = new OneTouchCodec.FrameReader();
        
        for (int i = 0; i < frame.length - 1; i++) {
            boolean ready = reader.feed(frame[i]);
            assert !ready : "Frame ready too early at byte " + i;
        }
        
        boolean ready = reader.feed(frame[frame.length - 1]);
        assert ready : "Frame not ready after last byte";
        assert reader.isReady() : "isReady() false";
        
        var decoded = reader.decode();
        assert decoded != null : "Decode returned null";
        assert decoded.type() == MessageType.COMMAND : "Type wrong";
        
        reader.reset();
        assert !reader.isReady() : "Still ready after reset";
        
        System.out.println("  ✓ Frame reader works correctly");
        System.out.println("    Frame size: " + frame.length + " bytes");
    }
}

