package com.orbis.receiving;

import com.orbis.tenancy.TenantRepository;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface GoodsReceiptRepository extends TenantRepository<GoodsReceipt> {
    Optional<GoodsReceipt> findByIdAndTenantId(UUID id, UUID tenantId);
    boolean existsByTenantIdAndPurchaseOrderIdAndDeliveryNoteKey(UUID tenantId, UUID purchaseOrderId, String deliveryNoteKey);

    @Query("""
        select r from GoodsReceipt r where r.tenantId = :tenantId
          and (:po = '' or cast(r.purchaseOrderId as string) = :po)
          and (:warehouse = '' or cast(r.warehouseId as string) = :warehouse)""")
    Page<GoodsReceipt> search(@Param("tenantId") UUID tenantId, @Param("po") String po, @Param("warehouse") String warehouse, Pageable pageable);

    /** Accepted quantity already received per purchase-order line. */
    @Query("""
        select l.poLineId, coalesce(sum(l.receivedQuantity - l.damagedQuantity - l.rejectedQuantity), 0)
        from GoodsReceiptLine l where l.tenantId = :tenantId and l.poLineId in :poLineIds group by l.poLineId""")
    List<Object[]> acceptedByPoLine(@Param("tenantId") UUID tenantId, @Param("poLineIds") Collection<UUID> poLineIds);
}
