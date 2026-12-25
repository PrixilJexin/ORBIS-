package com.orbis.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A signed-in device (one refresh-token family). */
@Entity
@Table(name = "user_session")
public class UserSession {
    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(name = "user_agent") private String userAgent;
    @Column(name = "ip_address") private String ipAddress;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();
    @Column(name = "last_used_at", nullable = false) private Instant lastUsedAt = Instant.now();
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "revoked_at") private Instant revokedAt;

    protected UserSession() {}

    UserSession(UUID id, UUID userId, ClientInfo client, Instant expiresAt) {
        this.id = id;
        this.userId = userId;
        this.userAgent = client.userAgent();
        this.ipAddress = client.ipAddress();
        this.expiresAt = expiresAt;
    }

    void touch(ClientInfo client, Instant newExpiry) {
        lastUsedAt = Instant.now();
        expiresAt = newExpiry;
        if (client.userAgent() != null) userAgent = client.userAgent();
        if (client.ipAddress() != null) ipAddress = client.ipAddress();
    }

    public boolean active() { return revokedAt == null && expiresAt.isAfter(Instant.now()); }

    public UUID getId() { return id; }
    public UUID getUserId() { return userId; }
    public String getUserAgent() { return userAgent; }
    public String getIpAddress() { return ipAddress; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
