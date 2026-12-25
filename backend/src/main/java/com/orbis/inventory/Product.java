package com.orbis.inventory;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "product")
public class Product extends TenantOwnedEntity {
    @Column(nullable = false) private String sku;
    @Column(nullable = false) private String name;
    private String description;
    private String category;
    @Column(nullable = false) private String unit;
    private String barcode;
    @Column(name = "reorder_threshold", nullable = false) private BigDecimal reorderThreshold = BigDecimal.ZERO;
    @Column(name = "preferred_supplier_id") private UUID preferredSupplierId;
    @Column(name = "unit_cost", nullable = false) private BigDecimal unitCost = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private ProductStatus status = ProductStatus.ACTIVE;

    protected Product() {}

    public Product(UUID tenantId, String sku) {
        super(tenantId);
        this.sku = sku;
    }

    public void apply(InventoryDtos.ProductRequest r, UUID supplierId) {
        name = r.name().trim();
        description = r.description();
        category = r.category();
        unit = r.unit().trim();
        barcode = r.barcode() == null || r.barcode().isBlank() ? null : r.barcode().trim();
        reorderThreshold = r.reorderThreshold() == null ? BigDecimal.ZERO : r.reorderThreshold();
        preferredSupplierId = supplierId;
        if (r.unitCost() != null) unitCost = r.unitCost();
    }

    public void setStatus(ProductStatus s) { status = s; }
    /** Valuation is last-purchase-price: updated whenever goods are received. */
    public void setUnitCost(BigDecimal c) { unitCost = c; }

    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getDescription() { return description; }
    public String getCategory() { return category; }
    public String getUnit() { return unit; }
    public String getBarcode() { return barcode; }
    public BigDecimal getReorderThreshold() { return reorderThreshold; }
    public UUID getPreferredSupplierId() { return preferredSupplierId; }
    public BigDecimal getUnitCost() { return unitCost; }
    public ProductStatus getStatus() { return status; }
}
