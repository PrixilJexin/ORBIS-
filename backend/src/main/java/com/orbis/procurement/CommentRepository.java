package com.orbis.procurement;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.UUID;

public interface CommentRepository extends TenantRepository<RequisitionComment> {
    List<RequisitionComment> findByTenantIdAndRequisitionIdOrderByCreatedAtAsc(UUID tenantId, UUID requisitionId);
}
