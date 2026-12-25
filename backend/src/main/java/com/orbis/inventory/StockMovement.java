package com.orbis.inventory;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

/** Append-only ledger entry (a database trigger rejects UPDATE and DELETE). */
@Entity
@Table(name = "stock_movement")
public class StockMovement extends TenantOwnedEntity {
    @Column(name = "warehouse_id", nullable = false, updatable = false) private UUID warehouseId;
    @Column(name = "product_id", nullable = false, updatable = false) private UUID productId;
    @Enumerated(EnumType.STRING) @Column(nullable = false, updatable = false) private MovementType type;
    @Column(name = "quantity_delta", nullable = false, updatable = false) private BigDecimal quantityDelta;
    @Column(name = "reserved_delta", nullable = false, updatable = false) private BigDecimal reservedDelta;
    @Column(name = "quantity_after", nullable = false, updatable = false) private BigDecimal quantityAfter;
    @Column(name = "reserved_after", nullable = false, updatable = false) private BigDecimal reservedAfter;
    @Column(name = "unit_cost", updatable = false) private BigDecimal unitCost;
    @Column(name = "reference_type", updatable = false) private String referenceType;
    @Column(name = "reference_id", updatable = false) private UUID referenceId;
    @Column(updatable = false) private String reason;
    @Column(name = "user_id", nullable = false, updatable = false) private UUID userId;

    protected StockMovement() {}

    StockMovement(UUID tenantId, UUID warehouseId, UUID productId, MovementType type, BigDecimal qtyDelta, BigDecimal resDelta,
                  BigDecimal qtyAfter, BigDecimal resAfter, BigDecimal unitCost, String refType, UUID refId, String reason, UUID userId) {
        super(tenantId);
        this.warehouseId = warehouseId;
        this.productId = productId;
        this.type = type;
        this.quantityDelta = qtyDelta;
        this.reservedDelta = resDelta;
        this.quantityAfter = qtyAfter;
        this.reservedAfter = resAfter;
        this.unitCost = unitCost;
        this.referenceType = refType;
        this.referenceId = refId;
        this.reason = reason;
        this.userId = userId;
    }

    public UUID getWarehouseId() { return warehouseId; }
    public UUID getProductId() { return productId; }
    public MovementType getType() { return type; }
    public BigDecimal getQuantityDelta() { return quantityDelta; }
    public BigDecimal getReservedDelta() { return reservedDelta; }
    public BigDecimal getQuantityAfter() { return quantityAfter; }
    public BigDecimal getReservedAfter() { return reservedAfter; }
    public BigDecimal getUnitCost() { return unitCost; }
    public String getReferenceType() { return referenceType; }
    public UUID getReferenceId() { return referenceId; }
    public String getReason() { return reason; }
    public UUID getUserId() { return userId; }
}
