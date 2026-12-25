package com.orbis.procurement;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.UUID;

public interface HistoryRepository extends TenantRepository<HistoryEntry> {
    List<HistoryEntry> findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(UUID tenantId, String entityType, UUID entityId);
}
