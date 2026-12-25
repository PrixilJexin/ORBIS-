package com.orbis.inventory;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "stock_level")
public class StockLevel extends TenantOwnedEntity {
    @Column(name = "warehouse_id", nullable = false) private UUID warehouseId;
    @Column(name = "product_id", nullable = false) private UUID productId;
    @Column(nullable = false) private BigDecimal quantity = BigDecimal.ZERO;
    @Column(nullable = false) private BigDecimal reserved = BigDecimal.ZERO;

    protected StockLevel() {}

    void set(BigDecimal quantity, BigDecimal reserved) {
        this.quantity = quantity;
        this.reserved = reserved;
    }

    public BigDecimal available() { return quantity.subtract(reserved); }

    public UUID getWarehouseId() { return warehouseId; }
    public UUID getProductId() { return productId; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getReserved() { return reserved; }
}
