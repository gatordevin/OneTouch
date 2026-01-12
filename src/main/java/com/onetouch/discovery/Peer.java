package com.onetouch.discovery;

import java.time.Instant;
import java.util.Map;
import java.util.Set;

/**
 * Represents a discovered peer node in the network.
 */
public record Peer(
    String id,
    String name,
    String address,
    int port,
    Map<String, String> headers,
    Set<String> groups,
    Instant connectedAt,
    Instant lastSeen
) {
    /**
     * Returns the TCP endpoint for connecting to this peer.
     */
    public String getEndpoint() {
        return Endpoints.tcp(address, port);
    }
    
    /**
     * Returns the duration since the peer was last seen.
     */
    public java.time.Duration getTimeSinceLastSeen() {
        return java.time.Duration.between(lastSeen, Instant.now());
    }
    
    /**
     * Returns a specific header value.
     */
    public String getHeader(String key) {
        return headers.get(key);
    }
    
    /**
     * Checks if the peer is in a specific group.
     */
    public boolean isInGroup(String group) {
        return groups.contains(group);
    }
    
    /**
     * Creates a copy with updated lastSeen time.
     */
    public Peer withLastSeen(Instant time) {
        return new Peer(id, name, address, port, headers, groups, connectedAt, time);
    }
    
    /**
     * Creates a copy with updated groups.
     */
    public Peer withGroups(Set<String> newGroups) {
        return new Peer(id, name, address, port, headers, newGroups, connectedAt, lastSeen);
    }
}

