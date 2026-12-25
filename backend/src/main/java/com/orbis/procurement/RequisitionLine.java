package com.orbis.procurement;

import com.orbis.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "requisition_line")
public class RequisitionLine {
    public record Input(String description, String sku, BigDecimal quantity, String unit, BigDecimal estimatedUnitCost) {}

    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "requisition_id", nullable = false) private PurchaseRequisition requisition;
    @Column(name = "line_no", nullable = false) private int lineNo;
    @Column(nullable = false) private String description;
    private String sku;
    @Column(nullable = false) private BigDecimal quantity;
    @Column(nullable = false) private String unit;
    @Column(name = "estimated_unit_cost", nullable = false) private BigDecimal estimatedUnitCost;

    protected RequisitionLine() {}

    RequisitionLine(PurchaseRequisition r, int lineNo, Input in) {
        this.id = UUID.randomUUID();
        this.tenantId = r.getTenantId();
        this.requisition = r;
        this.lineNo = lineNo;
        this.description = in.description().trim();
        this.sku = in.sku();
        this.quantity = in.quantity();
        this.unit = in.unit();
        this.estimatedUnitCost = in.estimatedUnitCost();
    }

    public BigDecimal lineTotal() { return Money.lineSubtotal(quantity, estimatedUnitCost); }

    public int getLineNo() { return lineNo; }
    public String getDescription() { return description; }
    public String getSku() { return sku; }
    public BigDecimal getQuantity() { return quantity; }
    public String getUnit() { return unit; }
    public BigDecimal getEstimatedUnitCost() { return estimatedUnitCost; }
}
