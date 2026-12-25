package com.orbis.integration;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "webhook_endpoint")
public class WebhookEndpoint extends TenantOwnedEntity {
    @Column(nullable = false) private String url;
    private String description;
    @Column(name = "secret_encrypted", nullable = false) private String secretEncrypted;
    @Column(nullable = false) private String events;
    @Column(nullable = false) private boolean active = true;
    @Column(name = "created_by", nullable = false, updatable = false) private UUID createdBy;

    protected WebhookEndpoint() {}

    WebhookEndpoint(UUID tenantId, String url, String description, String secretEncrypted, List<String> events, UUID createdBy) {
        super(tenantId);
        this.url = url;
        this.description = description;
        this.secretEncrypted = secretEncrypted;
        this.events = String.join(",", events);
        this.createdBy = createdBy;
    }

    void update(String url, String description, List<String> events, boolean active) {
        this.url = url;
        this.description = description;
        this.events = String.join(",", events);
        this.active = active;
    }

    void replaceSecret(String encrypted) { this.secretEncrypted = encrypted; }

    public String getUrl() { return url; }
    public String getDescription() { return description; }
    public String getSecretEncrypted() { return secretEncrypted; }
    public List<String> getEvents() { return events.isBlank() ? List.of() : Arrays.asList(events.split(",")); }
    public boolean isActive() { return active; }
}
