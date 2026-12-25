package com.orbis.inventory;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface WarehouseRepository extends TenantRepository<Warehouse> {
    Optional<Warehouse> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndCodeIgnoreCase(UUID tenantId, String code);
    List<Warehouse> findByTenantIdOrderByCodeAsc(UUID tenantId);
    List<Warehouse> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);
}
