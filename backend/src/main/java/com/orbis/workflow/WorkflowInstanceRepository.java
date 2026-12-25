package com.orbis.workflow;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WorkflowInstanceRepository extends TenantRepository<WorkflowInstance> {
    Optional<WorkflowInstance> findByIdAndTenantId(UUID id, UUID tenantId);
    Optional<WorkflowInstance> findFirstByTenantIdAndEntityTypeAndEntityIdAndStatus(UUID tenantId, WorkflowEntity type, UUID entityId, WorkflowStatus status);
    List<WorkflowInstance> findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(UUID tenantId, WorkflowEntity type, UUID entityId);
}
