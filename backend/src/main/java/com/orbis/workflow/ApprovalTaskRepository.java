package com.orbis.workflow;

import com.orbis.identity.Role;
import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ApprovalTaskRepository extends TenantRepository<ApprovalTask> {
    Optional<ApprovalTask> findByIdAndTenantId(UUID id, UUID tenantId);
    List<ApprovalTask> findByTenantIdAndInstanceIdOrderByStepNoAsc(UUID tenantId, UUID instanceId);
    List<ApprovalTask> findByTenantIdAndInstanceIdInOrderByStepNoAsc(UUID tenantId, Collection<UUID> instanceIds);

    @Query("""
        select t from ApprovalTask t where t.tenantId = :tenantId and t.status = com.orbis.workflow.TaskStatus.PENDING
          and (t.role in :roles or t.delegatedTo = :userId) order by t.createdAt""")
    List<ApprovalTask> inbox(@Param("tenantId") UUID tenantId, @Param("roles") Collection<Role> roles, @Param("userId") UUID userId);
}
