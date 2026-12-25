package com.orbis.workflow;

import java.util.UUID;

/** Published synchronously (same transaction) so the owning module updates its entity status atomically. */
public record WorkflowOutcome(WorkflowEntity type, UUID entityId, Kind kind, String comment, UUID actorId) {
    public enum Kind { STEP_APPROVED, APPROVED, REJECTED, INFO_REQUESTED }
}
