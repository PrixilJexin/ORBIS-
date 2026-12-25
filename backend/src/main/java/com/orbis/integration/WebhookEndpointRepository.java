package com.orbis.integration;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

interface WebhookEndpointRepository extends TenantRepository<WebhookEndpoint> {
    Optional<WebhookEndpoint> findByIdAndTenantId(UUID id, UUID tenantId);

    List<WebhookEndpoint> findByTenantIdOrderByCreatedAtDesc(UUID tenantId);

    List<WebhookEndpoint> findByTenantIdAndActiveTrue(UUID tenantId);

    long countByTenantId(UUID tenantId);

    @Modifying
    @Query("delete from WebhookEndpoint e where e.id = :id and e.tenantId = :tenantId")
    int deleteScoped(@Param("id") UUID id, @Param("tenantId") UUID tenantId);
}
