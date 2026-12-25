package com.orbis.workflow;

import com.orbis.identity.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class WorkflowDtos {
    private WorkflowDtos() {}

    public record StepRequest(@NotNull Role role, @Min(1) @Max(720) int deadlineHours) {}

    public record BandRequest(@NotBlank @Size(max = 100) String name, @NotNull @DecimalMin("0") BigDecimal minAmount,
                              @NotEmpty @Size(max = 6) List<@Valid StepRequest> steps) {}

    public record DefinitionsRequest(@NotNull WorkflowEntity entityType, @NotEmpty @Size(max = 10) List<@Valid BandRequest> bands) {}

    public record BandView(String name, BigDecimal minAmount, List<StepRequest> steps) {}

    public record DefinitionsView(WorkflowEntity entityType, List<BandView> bands) {}

    public record DecisionRequest(@Size(max = 2000) String comment) {}

    public record DelegateRequest(@NotNull UUID userId, @Size(max = 2000) String comment) {}

    public record TaskView(UUID id, int stepNo, Role role, TaskStatus status, UUID delegatedTo, UUID decidedBy, Instant decidedAt, String comment, Instant dueAt) {
        static TaskView of(ApprovalTask t) {
            return new TaskView(t.getId(), t.getStepNo(), t.getRole(), t.getStatus(), t.getDelegatedTo(), t.getDecidedBy(), t.getDecidedAt(), t.getComment(), t.getDueAt());
        }
    }

    public record InstanceView(UUID id, WorkflowEntity entityType, UUID entityId, String entityRef, WorkflowStatus status, UUID submitterId,
                               BigDecimal amount, String currency, String definitionName, Instant createdAt, Instant completedAt, List<TaskView> tasks) {}

    public record InboxItem(UUID taskId, UUID instanceId, WorkflowEntity entityType, UUID entityId, String entityRef, int stepNo, Role role,
                            BigDecimal amount, String currency, UUID submitterId, String submitterName, Instant dueAt, boolean overdue) {}
}
