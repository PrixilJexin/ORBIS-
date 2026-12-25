package com.orbis.workflow;

import com.orbis.tenancy.TenantRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public interface WorkflowDefinitionRepository extends TenantRepository<WorkflowDefinition> {
    List<WorkflowDefinition> findByTenantIdAndEntityTypeOrderByMinAmountAsc(UUID tenantId, WorkflowEntity type);
    List<WorkflowDefinition> findByTenantIdAndEntityTypeAndMinAmountLessThanEqualOrderByMinAmountDesc(UUID tenantId, WorkflowEntity type, BigDecimal amount);
    void deleteByTenantIdAndEntityType(UUID tenantId, WorkflowEntity type);
    void flush();
}
