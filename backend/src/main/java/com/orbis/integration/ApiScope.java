package com.orbis.integration;

import java.util.Set;

/** What an API key may read. Scopes map onto the same permissions that protect the services for human users. */
public enum ApiScope {
    PURCHASE_ORDERS_READ(Set.of("PO_READ")),
    SUPPLIERS_READ(Set.of("SUPPLIER_READ")),
    INVENTORY_READ(Set.of("STOCK_READ", "PRODUCT_READ", "WAREHOUSE_READ")),
    INVOICES_READ(Set.of("INVOICE_READ"));

    private final Set<String> permissions;

    ApiScope(Set<String> permissions) { this.permissions = permissions; }

    public Set<String> permissions() { return permissions; }
}
