package com.orbis.procurement;

import com.orbis.tenancy.TenantRepository;
import java.math.BigDecimal;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface PurchaseOrderRepository extends TenantRepository<PurchaseOrder> {
    Optional<PurchaseOrder> findByIdAndTenantId(UUID id, UUID tenantId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PurchaseOrder p where p.id = :id and p.tenantId = :tenantId")
    Optional<PurchaseOrder> lockByIdAndTenantId(@Param("id") UUID id, @Param("tenantId") UUID tenantId);

    @Query("""
        select p from PurchaseOrder p where p.tenantId = :tenantId
          and (:status = '' or cast(p.status as string) = :status)
          and (:supplier = '' or cast(p.supplierId as string) = :supplier)
          and (:q = '' or lower(p.number) like :q escape '!')""")
    Page<PurchaseOrder> search(@Param("tenantId") UUID tenantId, @Param("status") String status, @Param("supplier") String supplier,
                               @Param("q") String q, Pageable pageable);

    List<PurchaseOrder> findByTenantIdAndIdIn(UUID tenantId, Collection<UUID> ids);

    long countByTenantIdAndSupplierId(UUID tenantId, UUID supplierId);
    long countByTenantIdAndSupplierIdAndStatusIn(UUID tenantId, UUID supplierId, Collection<PurchaseOrderStatus> statuses);
    List<PurchaseOrder> findTop10ByTenantIdAndSupplierIdOrderByCreatedAtDesc(UUID tenantId, UUID supplierId);

    @Query("select coalesce(sum(p.grandTotal), 0) from PurchaseOrder p where p.tenantId = :tenantId and p.supplierId = :supplierId and p.status in :statuses")
    BigDecimal sumGrandTotal(@Param("tenantId") UUID tenantId, @Param("supplierId") UUID supplierId, @Param("statuses") Collection<PurchaseOrderStatus> statuses);
}
