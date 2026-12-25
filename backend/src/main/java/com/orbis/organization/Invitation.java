package com.orbis.organization;

import com.orbis.identity.Role;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "invitation")
public class Invitation {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false) private UUID tenantId;
    @Column(nullable = false) private String email;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Role role;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(name = "token_hash", nullable = false) private String tokenHash;
    @Column(name = "invited_by", nullable = false) private UUID invitedBy;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "accepted_at") private Instant acceptedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();

    protected Invitation() {}

    public Invitation(UUID tenantId, String email, Role role, String tokenHash, UUID invitedBy, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.email = email.trim().toLowerCase();
        this.role = role;
        this.tokenHash = tokenHash;
        this.invitedBy = invitedBy;
        this.expiresAt = expiresAt;
    }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getEmail() { return email; }
    public Role getRole() { return role; }
    public Instant getExpiresAt() { return expiresAt; }
    public boolean isAccepted() { return acceptedAt != null; }
    public void markAccepted() { acceptedAt = Instant.now(); }
}
