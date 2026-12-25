package com.orbis.inventory;

import com.orbis.tenancy.TenantRepository;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockMovementRepository extends TenantRepository<StockMovement> {
    @Query("""
        select m from StockMovement m where m.tenantId = :tenantId
          and (:warehouse = '' or cast(m.warehouseId as string) = :warehouse)
          and (:product = '' or cast(m.productId as string) = :product)
          and (:type = '' or cast(m.type as string) = :type)""")
    Page<StockMovement> search(@Param("tenantId") UUID tenantId, @Param("warehouse") String warehouse, @Param("product") String product,
                               @Param("type") String type, Pageable pageable);

    List<StockMovement> findTop20ByTenantIdOrderByCreatedAtDesc(UUID tenantId);
    long countByTenantIdAndProductId(UUID tenantId, UUID productId);
}
