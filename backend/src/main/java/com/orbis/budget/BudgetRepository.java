package com.orbis.budget;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface BudgetRepository extends TenantRepository<Budget> {
    Optional<Budget> findByIdAndTenantId(UUID id, UUID tenantId);

    Optional<Budget> findByTenantIdAndDepartmentKeyAndYear(UUID tenantId, String departmentKey, int year);

    List<Budget> findByTenantIdAndYearOrderByDepartmentKeyAsc(UUID tenantId, int year);

    long deleteByIdAndTenantId(UUID id, UUID tenantId);
}
