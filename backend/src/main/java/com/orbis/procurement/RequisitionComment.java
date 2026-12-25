package com.orbis.procurement;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.util.UUID;

@Entity
@Table(name = "requisition_comment")
public class RequisitionComment extends TenantOwnedEntity {
    @Column(name = "requisition_id", nullable = false) private UUID requisitionId;
    @Column(name = "user_id", nullable = false) private UUID userId;
    @Column(nullable = false) private String text;

    protected RequisitionComment() {}

    public RequisitionComment(UUID tenantId, UUID requisitionId, UUID userId, String text) {
        super(tenantId);
        this.requisitionId = requisitionId;
        this.userId = userId;
        this.text = text;
    }

    public UUID getUserId() { return userId; }
    public String getText() { return text; }
}
