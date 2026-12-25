package com.orbis.identity;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.EnumSet;
import java.util.Set;
import java.util.UUID;

@Entity
@Table(name = "app_user")
public class AppUser {
    @Id private UUID id;
    @Column(name = "tenant_id") private UUID tenantId;
    @Column(nullable = false) private String email;
    @Column(name = "password_hash", nullable = false) private String passwordHash;
    @Column(name = "full_name", nullable = false) private String fullName;
    private String department;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private UserStatus status = UserStatus.ACTIVE;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "user_role", joinColumns = @JoinColumn(name = "user_id"))
    @Column(name = "role") @Enumerated(EnumType.STRING)
    private Set<Role> roles = EnumSet.noneOf(Role.class);
    @Column(name = "email_verified_at") private Instant emailVerifiedAt;
    @Column(name = "notify_email", nullable = false) private boolean notifyEmail = true;
    @Column(name = "mfa_secret_enc") private String mfaSecretEnc;
    @Column(name = "mfa_pending_secret_enc") private String mfaPendingSecretEnc;
    @Column(name = "mfa_enabled_at") private Instant mfaEnabledAt;
    @Column(name = "mfa_last_step") private Long mfaLastStep;
    @Column(name = "erased_at") private Instant erasedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;
    @Version private Long version;

    protected AppUser() {}

    public AppUser(UUID tenantId, String email, String passwordHash, String fullName, Set<Role> roles) {
        this.id = UUID.randomUUID();
        this.tenantId = tenantId;
        this.email = email.trim().toLowerCase();
        this.passwordHash = passwordHash;
        this.fullName = fullName;
        this.roles = EnumSet.copyOf(roles);
    }

    @PrePersist void onCreate() { createdAt = updatedAt = Instant.now(); }
    @PreUpdate void onUpdate() { updatedAt = Instant.now(); }

    public UUID getId() { return id; }
    public UUID getTenantId() { return tenantId; }
    public String getEmail() { return email; }
    public String getPasswordHash() { return passwordHash; }
    public String getFullName() { return fullName; }
    public String getDepartment() { return department; }
    public UserStatus getStatus() { return status; }
    public Set<Role> getRoles() { return roles; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getEmailVerifiedAt() { return emailVerifiedAt; }
    public boolean isNotifyEmail() { return notifyEmail; }
    public void markEmailVerified() { if (emailVerifiedAt == null) emailVerifiedAt = Instant.now(); }
    public void setNotifyEmail(boolean b) { this.notifyEmail = b; }
    public boolean isMfaEnabled() { return mfaEnabledAt != null; }
    public String getMfaSecretEnc() { return mfaSecretEnc; }
    public String getMfaPendingSecretEnc() { return mfaPendingSecretEnc; }
    public Long getMfaLastStep() { return mfaLastStep; }
    public void setMfaPendingSecretEnc(String s) { this.mfaPendingSecretEnc = s; }
    public void setMfaLastStep(long step) { this.mfaLastStep = step; }
    public void enableMfa(String secretEnc, long step) { mfaSecretEnc = secretEnc; mfaPendingSecretEnc = null; mfaEnabledAt = Instant.now(); mfaLastStep = step; }
    public void disableMfa() { mfaSecretEnc = null; mfaPendingSecretEnc = null; mfaEnabledAt = null; mfaLastStep = null; }
    public void setPasswordHash(String h) { this.passwordHash = h; }
    public void setStatus(UserStatus s) { this.status = s; }
    public void setRoles(Set<Role> r) { this.roles = EnumSet.copyOf(r); }
    public void setDepartment(String d) { this.department = d; }
    public Instant getErasedAt() { return erasedAt; }

    /** Removes everything that identifies the person; the account row stays because records refer to it. */
    public void erase(String unusablePasswordHash) {
        String tag = id.toString().substring(0, 8);
        fullName = "Former user " + tag;
        email = "erased-" + id + "@erased.invalid";
        department = null;
        passwordHash = unusablePasswordHash;
        disableMfa();
        notifyEmail = false;
        status = UserStatus.DISABLED;
        erasedAt = Instant.now();
    }
}
