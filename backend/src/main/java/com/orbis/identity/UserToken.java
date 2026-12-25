package com.orbis.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "user_token")
public class UserToken {
    public enum Purpose { PASSWORD_RESET, EMAIL_VERIFY, MFA_CHALLENGE }

    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Purpose purpose;
    @Column(name = "token_hash", nullable = false) private String tokenHash;
    @Column(name = "expires_at", nullable = false) private Instant expiresAt;
    @Column(name = "used_at") private Instant usedAt;
    @Column(nullable = false) private int attempts;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();

    protected UserToken() {}

    public UserToken(UUID userId, Purpose purpose, String tokenHash, Instant expiresAt) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.purpose = purpose;
        this.tokenHash = tokenHash;
        this.expiresAt = expiresAt;
    }

    public UUID getUserId() { return userId; }
    public Purpose getPurpose() { return purpose; }
    public boolean usable() { return usedAt == null && expiresAt.isAfter(Instant.now()); }
    public void markUsed() { usedAt = Instant.now(); }
    /** Counts a failed attempt; returns the total. */
    public int failedAttempt() { return ++attempts; }
}
