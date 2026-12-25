package com.orbis.invoice;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.UUID;

interface InvoiceHistoryRepository extends TenantRepository<InvoiceHistoryEntry> {
    List<InvoiceHistoryEntry> findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(UUID tenantId, String entityType, UUID entityId);
}
