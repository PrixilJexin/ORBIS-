package com.orbis.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "mfa_recovery_code")
public class MfaRecoveryCode {
    @Id private UUID id;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(name = "code_hash", nullable = false) private String codeHash;
    @Column(name = "used_at") private Instant usedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt = Instant.now();

    protected MfaRecoveryCode() {}

    public MfaRecoveryCode(UUID userId, String codeHash) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.codeHash = codeHash;
    }

    public boolean isUsed() { return usedAt != null; }
    public void markUsed() { usedAt = Instant.now(); }
}
