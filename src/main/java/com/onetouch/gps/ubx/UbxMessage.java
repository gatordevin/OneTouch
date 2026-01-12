package com.onetouch.gps.ubx;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * UBX protocol message for u-blox GPS receivers.
 * 
 * <p>UBX message format:
 * <pre>
 * [SYNC1][SYNC2][CLASS][ID][LEN_L][LEN_H][PAYLOAD...][CK_A][CK_B]
 *  0xB5   0x62   1 byte 1b  2 bytes LE   N bytes     2 bytes
 * </pre>
 */
public class UbxMessage {
    
    public static final byte SYNC1 = (byte) 0xB5;
    public static final byte SYNC2 = (byte) 0x62;
    
    private final byte msgClass;
    private final byte msgId;
    private final byte[] payload;
    private final byte[] checksum;
    
    public UbxMessage(byte msgClass, byte msgId, byte[] payload) {
        this.msgClass = msgClass;
        this.msgId = msgId;
        this.payload = payload != null ? payload : new byte[0];
        this.checksum = calculateChecksum(msgClass, msgId, this.payload);
    }
    
    public UbxMessage(byte[] command, byte[] payload, byte[] checksum) {
        this.msgClass = command[0];
        this.msgId = command[1];
        this.payload = payload != null ? payload : new byte[0];
        this.checksum = checksum;
    }
    
    public byte getMsgClass() { return msgClass; }
    public byte getMsgId() { return msgId; }
    public byte[] getCommand() { return new byte[]{msgClass, msgId}; }
    public byte[] getPayload() { return payload; }
    public byte[] getChecksum() { return checksum; }
    public int getPayloadLength() { return payload.length; }
    
    /**
     * Get payload as a little-endian ByteBuffer.
     */
    public ByteBuffer getPayloadBuffer() {
        return ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
    }
    
    /**
     * Serialize to byte array for transmission.
     */
    public byte[] toBytes() {
        byte[] result = new byte[8 + payload.length];
        result[0] = SYNC1;
        result[1] = SYNC2;
        result[2] = msgClass;
        result[3] = msgId;
        result[4] = (byte) (payload.length & 0xFF);
        result[5] = (byte) ((payload.length >> 8) & 0xFF);
        System.arraycopy(payload, 0, result, 6, payload.length);
        result[6 + payload.length] = checksum[0];
        result[7 + payload.length] = checksum[1];
        return result;
    }
    
    /**
     * Verify checksum is valid.
     */
    public boolean isValid() {
        byte[] expected = calculateChecksum(msgClass, msgId, payload);
        return Arrays.equals(expected, checksum);
    }
    
    /**
     * Check if this is an ACK message for a specific command.
     */
    public boolean isAckFor(byte[] command) {
        if (msgClass != UbxCommands.ACK_ACK[0]) return false;
        if (msgId == UbxCommands.ACK_ACK[1]) {
            return payload.length >= 2 && payload[0] == command[0] && payload[1] == command[1];
        }
        return false;
    }
    
    /**
     * Check if this is a NAK message for a specific command.
     */
    public boolean isNakFor(byte[] command) {
        if (msgClass != UbxCommands.ACK_ACK[0]) return false;
        if (msgId == UbxCommands.ACK_NAK[1]) {
            return payload.length >= 2 && payload[0] == command[0] && payload[1] == command[1];
        }
        return false;
    }
    
    /**
     * Calculate UBX checksum (Fletcher-8).
     */
    public static byte[] calculateChecksum(byte msgClass, byte msgId, byte[] payload) {
        int ckA = 0, ckB = 0;
        
        ckA = (ckA + (msgClass & 0xFF)) & 0xFF;
        ckB = (ckB + ckA) & 0xFF;
        
        ckA = (ckA + (msgId & 0xFF)) & 0xFF;
        ckB = (ckB + ckA) & 0xFF;
        
        int len = payload.length;
        ckA = (ckA + (len & 0xFF)) & 0xFF;
        ckB = (ckB + ckA) & 0xFF;
        ckA = (ckA + ((len >> 8) & 0xFF)) & 0xFF;
        ckB = (ckB + ckA) & 0xFF;
        
        for (byte b : payload) {
            ckA = (ckA + (b & 0xFF)) & 0xFF;
            ckB = (ckB + ckA) & 0xFF;
        }
        
        return new byte[]{(byte) ckA, (byte) ckB};
    }
    
    @Override
    public String toString() {
        return String.format("UBX[%02X-%02X, %d bytes]", msgClass & 0xFF, msgId & 0xFF, payload.length);
    }
}


