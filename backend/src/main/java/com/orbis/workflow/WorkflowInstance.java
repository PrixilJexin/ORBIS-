package com.orbis.workflow;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "workflow_instance")
public class WorkflowInstance extends TenantOwnedEntity {
    @Enumerated(EnumType.STRING) @Column(name = "entity_type", nullable = false) private WorkflowEntity entityType;
    @Column(name = "entity_id", nullable = false) private UUID entityId;
    @Column(name = "entity_ref", nullable = false) private String entityRef;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private WorkflowStatus status = WorkflowStatus.PENDING;
    @Column(name = "submitter_id", nullable = false) private UUID submitterId;
    @Column(nullable = false) private BigDecimal amount;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(name = "definition_name", nullable = false) private String definitionName;
    @Column(name = "completed_at") private Instant completedAt;

    protected WorkflowInstance() {}

    public WorkflowInstance(UUID tenantId, WorkflowEntity type, UUID entityId, String ref, UUID submitterId, BigDecimal amount, String currency, String definitionName) {
        super(tenantId);
        this.entityType = type;
        this.entityId = entityId;
        this.entityRef = ref;
        this.submitterId = submitterId;
        this.amount = amount;
        this.currency = currency;
        this.definitionName = definitionName;
    }

    public void complete(WorkflowStatus s) { status = s; completedAt = Instant.now(); }

    public WorkflowEntity getEntityType() { return entityType; }
    public UUID getEntityId() { return entityId; }
    public String getEntityRef() { return entityRef; }
    public WorkflowStatus getStatus() { return status; }
    public UUID getSubmitterId() { return submitterId; }
    public BigDecimal getAmount() { return amount; }
    public String getCurrency() { return currency; }
    public String getDefinitionName() { return definitionName; }
    public Instant getCompletedAt() { return completedAt; }
}
