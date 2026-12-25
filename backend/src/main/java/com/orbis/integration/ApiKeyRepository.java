package com.orbis.integration;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

interface ApiKeyRepository extends TenantRepository<ApiKey> {
    Optional<ApiKey> findByIdAndTenantId(UUID id, UUID tenantId);

    List<ApiKey> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);
}
