package com.orbis.workflow;

import com.orbis.identity.Role;
import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.Duration;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "approval_task")
public class ApprovalTask extends TenantOwnedEntity {
    @Column(name = "instance_id", nullable = false) private UUID instanceId;
    @Column(name = "step_no", nullable = false) private int stepNo;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Role role;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private TaskStatus status;
    @Column(name = "delegated_to") private UUID delegatedTo;
    @Column(name = "decided_by") private UUID decidedBy;
    @Column(name = "decided_at") private Instant decidedAt;
    private String comment;
    @Column(name = "deadline_hours", nullable = false) private int deadlineHours;
    @Column(name = "due_at") private Instant dueAt;

    protected ApprovalTask() {}

    public ApprovalTask(UUID tenantId, UUID instanceId, int stepNo, Role role, int deadlineHours, boolean active) {
        super(tenantId);
        this.instanceId = instanceId;
        this.stepNo = stepNo;
        this.role = role;
        this.deadlineHours = deadlineHours;
        this.status = TaskStatus.WAITING;
        if (active) activate();
    }

    public void activate() {
        status = TaskStatus.PENDING;
        dueAt = Instant.now().plus(Duration.ofHours(deadlineHours));
    }

    public void decide(TaskStatus s, UUID by, String comment) {
        status = s;
        decidedBy = by;
        decidedAt = Instant.now();
        this.comment = comment;
    }

    public void cancel() { status = TaskStatus.CANCELLED; }
    public void delegateTo(UUID user) { delegatedTo = user; }

    public UUID getInstanceId() { return instanceId; }
    public int getStepNo() { return stepNo; }
    public Role getRole() { return role; }
    public TaskStatus getStatus() { return status; }
    public UUID getDelegatedTo() { return delegatedTo; }
    public UUID getDecidedBy() { return decidedBy; }
    public Instant getDecidedAt() { return decidedAt; }
    public String getComment() { return comment; }
    public Instant getDueAt() { return dueAt; }
}
