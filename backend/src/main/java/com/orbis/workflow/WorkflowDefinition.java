package com.orbis.workflow;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/** An approval band: applies to amounts >= minAmount (up to the next band's minAmount). */
@Entity
@Table(name = "workflow_definition")
public class WorkflowDefinition extends TenantOwnedEntity {
    @Enumerated(EnumType.STRING) @Column(name = "entity_type", nullable = false) private WorkflowEntity entityType;
    @Column(nullable = false) private String name;
    @Column(name = "min_amount", nullable = false) private BigDecimal minAmount;
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(name = "workflow_step_def", joinColumns = @JoinColumn(name = "definition_id"))
    @OrderColumn(name = "step_no")
    private List<StepDef> steps = new ArrayList<>();

    protected WorkflowDefinition() {}

    public WorkflowDefinition(UUID tenantId, WorkflowEntity type, String name, BigDecimal minAmount, List<StepDef> steps) {
        super(tenantId);
        this.entityType = type;
        this.name = name;
        this.minAmount = minAmount;
        this.steps = new ArrayList<>(steps);
    }

    public WorkflowEntity getEntityType() { return entityType; }
    public String getName() { return name; }
    public BigDecimal getMinAmount() { return minAmount; }
    public List<StepDef> getSteps() { return steps; }
}
