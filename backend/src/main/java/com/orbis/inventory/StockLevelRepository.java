package com.orbis.inventory;

import com.orbis.tenancy.TenantRepository;
import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface StockLevelRepository extends TenantRepository<StockLevel> {
    /** Row lock: concurrent stock changes on the same (warehouse, product) serialize here. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from StockLevel s where s.tenantId = :tenantId and s.warehouseId = :warehouseId and s.productId = :productId")
    Optional<StockLevel> lockLevel(@Param("tenantId") UUID tenantId, @Param("warehouseId") UUID warehouseId, @Param("productId") UUID productId);

    @Query("""
        select s from StockLevel s where s.tenantId = :tenantId
          and (:warehouse = '' or cast(s.warehouseId as string) = :warehouse)
          and (:product = '' or cast(s.productId as string) = :product)""")
    Page<StockLevel> search(@Param("tenantId") UUID tenantId, @Param("warehouse") String warehouse, @Param("product") String product, Pageable pageable);
}
