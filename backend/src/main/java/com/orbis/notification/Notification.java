package com.orbis.notification;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "notification")
public class Notification extends TenantOwnedEntity {
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(nullable = false) private String type;
    @Column(nullable = false) private String title;
    @Column(nullable = false) private String message;
    @Column(name = "entity_type") private String entityType;
    @Column(name = "entity_id") private UUID entityId;
    @Column(name = "read_at") private Instant readAt;

    protected Notification() {}

    Notification(UUID tenantId, UUID userId, String type, String title, String message, String entityType, UUID entityId) {
        super(tenantId);
        this.userId = userId;
        this.type = type;
        this.title = title;
        this.message = message;
        this.entityType = entityType;
        this.entityId = entityId;
    }

    void markRead() { if (readAt == null) readAt = Instant.now(); }

    public UUID getUserId() { return userId; }
    public String getType() { return type; }
    public String getTitle() { return title; }
    public String getMessage() { return message; }
    public String getEntityType() { return entityType; }
    public UUID getEntityId() { return entityId; }
    public Instant getReadAt() { return readAt; }
}
