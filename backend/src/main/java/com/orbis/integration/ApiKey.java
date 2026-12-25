package com.orbis.integration;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "api_key")
public class ApiKey extends TenantOwnedEntity {
    @Column(nullable = false) private String name;
    @Column(name = "key_prefix", nullable = false, updatable = false) private String keyPrefix;
    @Column(name = "key_hash", nullable = false, updatable = false) private String keyHash;
    @Column(nullable = false) private String scopes;
    @Column(name = "created_by", nullable = false, updatable = false) private UUID createdBy;
    @Column(name = "expires_at") private Instant expiresAt;
    @Column(name = "last_used_at") private Instant lastUsedAt;
    @Column(name = "revoked_at") private Instant revokedAt;

    protected ApiKey() {}

    ApiKey(UUID tenantId, String name, String keyPrefix, String keyHash, String scopes, UUID createdBy, Instant expiresAt) {
        super(tenantId);
        this.name = name;
        this.keyPrefix = keyPrefix;
        this.keyHash = keyHash;
        this.scopes = scopes;
        this.createdBy = createdBy;
        this.expiresAt = expiresAt;
    }

    void revoke() { if (revokedAt == null) revokedAt = Instant.now(); }

    public String getName() { return name; }
    public String getKeyPrefix() { return keyPrefix; }
    public String getScopes() { return scopes; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getExpiresAt() { return expiresAt; }
    public Instant getLastUsedAt() { return lastUsedAt; }
    public Instant getRevokedAt() { return revokedAt; }
}
