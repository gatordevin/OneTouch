package com.onetouch.serial;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.nio.charset.StandardCharsets;

/**
 * JSON serializer using Google Gson.
 * 
 * <p>Provides full typed serialization/deserialization for all Java objects,
 * including records, POJOs, and generic types.
 */
public class JsonSerializer implements Serializer<Object> {
    
    private final Gson gson;
    
    public JsonSerializer() {
        this.gson = new GsonBuilder()
            .serializeNulls()
            .create();
    }
    
    public JsonSerializer(Gson gson) {
        this.gson = gson;
    }
    
    @Override
    public byte[] serialize(Object object) {
        return gson.toJson(object).getBytes(StandardCharsets.UTF_8);
    }
    
    @Override
    public Object deserialize(byte[] data) {
        String json = new String(data, StandardCharsets.UTF_8);
        return gson.fromJson(json, Object.class);
    }
    
    /**
     * Deserializes JSON bytes to a specific type.
     */
    public <T> T deserialize(byte[] data, Class<T> type) {
        String json = new String(data, StandardCharsets.UTF_8);
        return gson.fromJson(json, type);
    }
    
    @Override
    public String contentType() {
        return "application/json";
    }
    
    /**
     * Returns the underlying Gson instance.
     */
    public Gson getGson() {
        return gson;
    }
    
    /**
     * Serializes an object to JSON string.
     */
    public String toJson(Object object) {
        return gson.toJson(object);
    }
    
    /**
     * Parses JSON string to an Object.
     */
    public Object parseJson(String json) {
        return gson.fromJson(json, Object.class);
    }
    
    /**
     * Parses JSON string to a specific type.
     */
    public <T> T parseJson(String json, Class<T> type) {
        return gson.fromJson(json, type);
    }
}

