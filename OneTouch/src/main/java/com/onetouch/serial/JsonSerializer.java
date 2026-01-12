package com.onetouch.serial;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.ArrayList;

/**
 * Lightweight JSON serializer without external dependencies.
 * 
 * <p>For production use with complex objects, consider using
 * Protobuf (recommended) or adding Jackson/Gson dependencies.
 * 
 * <p>This implementation handles basic types:
 * - Strings, Numbers, Booleans, null
 * - Maps (as JSON objects)
 * - Lists/Arrays (as JSON arrays)
 */
public class JsonSerializer implements Serializer<Object> {
    
    @Override
    public byte[] serialize(Object object) {
        return toJson(object).getBytes(StandardCharsets.UTF_8);
    }
    
    @Override
    public Object deserialize(byte[] data) {
        String json = new String(data, StandardCharsets.UTF_8);
        return parseJson(json.trim());
    }
    
    @Override
    public String contentType() {
        return "application/json";
    }
    
    /**
     * Converts an object to JSON string.
     */
    public String toJson(Object obj) {
        if (obj == null) return "null";
        if (obj instanceof String s) return "\"" + escape(s) + "\"";
        if (obj instanceof Number || obj instanceof Boolean) return obj.toString();
        if (obj instanceof Map<?, ?> map) return mapToJson(map);
        if (obj instanceof List<?> list) return listToJson(list);
        if (obj.getClass().isArray()) return arrayToJson((Object[]) obj);
        return "\"" + escape(obj.toString()) + "\"";
    }
    
    private String mapToJson(Map<?, ?> map) {
        StringBuilder sb = new StringBuilder("{");
        boolean first = true;
        for (var entry : map.entrySet()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("\"").append(escape(entry.getKey().toString())).append("\":");
            sb.append(toJson(entry.getValue()));
        }
        return sb.append("}").toString();
    }
    
    private String listToJson(List<?> list) {
        StringBuilder sb = new StringBuilder("[");
        boolean first = true;
        for (Object item : list) {
            if (!first) sb.append(",");
            first = false;
            sb.append(toJson(item));
        }
        return sb.append("]").toString();
    }
    
    private String arrayToJson(Object[] arr) {
        return listToJson(List.of(arr));
    }
    
    private String escape(String s) {
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }
    
    /**
     * Parses a JSON string to an object.
     */
    public Object parseJson(String json) {
        return new JsonParser(json).parse();
    }
    
    // Simple recursive descent parser
    private static class JsonParser {
        private final String json;
        private int pos = 0;
        
        JsonParser(String json) {
            this.json = json;
        }
        
        Object parse() {
            skipWhitespace();
            return parseValue();
        }
        
        private Object parseValue() {
            skipWhitespace();
            if (pos >= json.length()) return null;
            
            char c = json.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't', 'f' -> parseBoolean();
                case 'n' -> parseNull();
                default -> parseNumber();
            };
        }
        
        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // skip '{'
            skipWhitespace();
            
            if (json.charAt(pos) == '}') {
                pos++;
                return map;
            }
            
            while (pos < json.length()) {
                skipWhitespace();
                String key = parseString();
                skipWhitespace();
                pos++; // skip ':'
                Object value = parseValue();
                map.put(key, value);
                skipWhitespace();
                if (json.charAt(pos) == '}') {
                    pos++;
                    break;
                }
                pos++; // skip ','
            }
            return map;
        }
        
        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // skip '['
            skipWhitespace();
            
            if (json.charAt(pos) == ']') {
                pos++;
                return list;
            }
            
            while (pos < json.length()) {
                list.add(parseValue());
                skipWhitespace();
                if (json.charAt(pos) == ']') {
                    pos++;
                    break;
                }
                pos++; // skip ','
            }
            return list;
        }
        
        private String parseString() {
            pos++; // skip opening quote
            StringBuilder sb = new StringBuilder();
            while (pos < json.length()) {
                char c = json.charAt(pos++);
                if (c == '"') break;
                if (c == '\\' && pos < json.length()) {
                    char next = json.charAt(pos++);
                    switch (next) {
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        default -> sb.append(next);
                    }
                } else {
                    sb.append(c);
                }
            }
            return sb.toString();
        }
        
        private Boolean parseBoolean() {
            if (json.startsWith("true", pos)) {
                pos += 4;
                return true;
            }
            pos += 5;
            return false;
        }
        
        private Object parseNull() {
            pos += 4;
            return null;
        }
        
        private Number parseNumber() {
            int start = pos;
            while (pos < json.length() && "0123456789.-+eE".indexOf(json.charAt(pos)) >= 0) {
                pos++;
            }
            String num = json.substring(start, pos);
            if (num.contains(".") || num.contains("e") || num.contains("E")) {
                return Double.parseDouble(num);
            }
            return Long.parseLong(num);
        }
        
        private void skipWhitespace() {
            while (pos < json.length() && Character.isWhitespace(json.charAt(pos))) {
                pos++;
            }
        }
    }
}

