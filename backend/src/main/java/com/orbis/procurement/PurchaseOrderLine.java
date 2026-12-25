package com.orbis.procurement;

import com.orbis.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "po_line")
public class PurchaseOrderLine {
    public record Input(String description, String sku, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate) {}

    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "purchase_order_id", nullable = false) private PurchaseOrder order;
    @Column(name = "line_no", nullable = false) private int lineNo;
    @Column(nullable = false) private String description;
    private String sku;
    @Column(nullable = false) private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false) private BigDecimal unitPrice;
    @Column(name = "tax_rate", nullable = false) private BigDecimal taxRate;
    @Column(name = "line_subtotal", nullable = false) private BigDecimal lineSubtotal;
    @Column(name = "line_tax", nullable = false) private BigDecimal lineTax;
    @Column(name = "line_total", nullable = false) private BigDecimal lineTotal;

    protected PurchaseOrderLine() {}

    PurchaseOrderLine(PurchaseOrder po, int lineNo, Input in) {
        this.id = UUID.randomUUID();
        this.tenantId = po.getTenantId();
        this.order = po;
        this.lineNo = lineNo;
        this.description = in.description().trim();
        this.sku = in.sku();
        this.quantity = in.quantity();
        this.unitPrice = in.unitPrice();
        this.taxRate = in.taxRate();
        this.lineSubtotal = Money.lineSubtotal(quantity, unitPrice);
        this.lineTax = Money.lineTax(lineSubtotal, taxRate);
        this.lineTotal = lineSubtotal.add(lineTax);
    }

    public UUID getId() { return id; }
    public int getLineNo() { return lineNo; }
    public String getDescription() { return description; }
    public String getSku() { return sku; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getTaxRate() { return taxRate; }
    public BigDecimal getLineSubtotal() { return lineSubtotal; }
    public BigDecimal getLineTax() { return lineTax; }
    public BigDecimal getLineTotal() { return lineTotal; }
}
