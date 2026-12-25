package com.orbis.procurement;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.util.UUID;

/** Status change log for requisitions and purchase orders (who moved what from where to where, and why). */
@Entity
@Table(name = "status_history")
public class HistoryEntry extends TenantOwnedEntity {
    @Column(name = "entity_type", nullable = false) private String entityType;
    @Column(name = "entity_id", nullable = false) private UUID entityId;
    @Column(name = "from_status") private String fromStatus;
    @Column(name = "to_status", nullable = false) private String toStatus;
    @Column(name = "user_id", nullable = false) private UUID userId;
    private String comment;

    protected HistoryEntry() {}

    public HistoryEntry(UUID tenantId, String entityType, UUID entityId, String from, String to, UUID userId, String comment) {
        super(tenantId);
        this.entityType = entityType;
        this.entityId = entityId;
        this.fromStatus = from;
        this.toStatus = to;
        this.userId = userId;
        this.comment = comment;
    }

    public String getFromStatus() { return fromStatus; }
    public String getToStatus() { return toStatus; }
    public UUID getUserId() { return userId; }
    public String getComment() { return comment; }
}
