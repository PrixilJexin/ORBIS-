package com.orbis.procurement;

import com.orbis.supplier.SupplierUsage;
import java.util.UUID;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Tells the supplier module whether a supplier is referenced by orders (keeps supplier independent of procurement). */
@Component
class PurchaseOrderStats implements SupplierUsage {
    private final PurchaseOrderRepository orders;

    PurchaseOrderStats(PurchaseOrderRepository orders) { this.orders = orders; }

    @Override @Transactional(readOnly = true)
    public long orderCount(UUID tenantId, UUID supplierId) { return orders.countByTenantIdAndSupplierId(tenantId, supplierId); }

    @Override @Transactional(readOnly = true)
    public long openOrderCount(UUID tenantId, UUID supplierId) {
        return orders.countByTenantIdAndSupplierIdAndStatusIn(tenantId, supplierId, PurchaseOrderStatus.OPEN);
    }
}
