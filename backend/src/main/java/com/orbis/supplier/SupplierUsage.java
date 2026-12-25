package com.orbis.supplier;

import java.util.UUID;

/** Implemented by modules that reference suppliers (procurement), so supplier never depends on them. */
public interface SupplierUsage {
    long orderCount(UUID tenantId, UUID supplierId);
    long openOrderCount(UUID tenantId, UUID supplierId);
}
