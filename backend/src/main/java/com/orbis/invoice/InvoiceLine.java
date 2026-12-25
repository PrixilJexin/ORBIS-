package com.orbis.invoice;

import com.orbis.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "invoice_line")
public class InvoiceLine {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "invoice_id", nullable = false) private Invoice invoice;
    @Column(name = "line_no", nullable = false) private int lineNo;
    @Column(name = "po_line_id") private UUID poLineId;
    private String category;
    @Column(nullable = false) private String description;
    @Column(nullable = false) private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false) private BigDecimal unitPrice;
    @Column(name = "tax_rate", nullable = false) private BigDecimal taxRate;
    @Column(name = "line_subtotal", nullable = false) private BigDecimal lineSubtotal;
    @Column(name = "line_tax", nullable = false) private BigDecimal lineTax;
    @Column(name = "line_total", nullable = false) private BigDecimal lineTotal;

    protected InvoiceLine() {}

    InvoiceLine(Invoice invoice, int lineNo, UUID poLineId, String category, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate) {
        this.id = UUID.randomUUID();
        this.tenantId = invoice.getTenantId();
        this.invoice = invoice;
        this.lineNo = lineNo;
        this.poLineId = poLineId;
        this.category = category;
        this.description = description;
        this.quantity = quantity;
        this.unitPrice = unitPrice;
        this.taxRate = taxRate;
        this.lineSubtotal = Money.lineSubtotal(quantity, unitPrice);
        this.lineTax = Money.lineTax(lineSubtotal, taxRate);
        this.lineTotal = lineSubtotal.add(lineTax);
    }

    public UUID getId() { return id; }
    public int getLineNo() { return lineNo; }
    public UUID getPoLineId() { return poLineId; }
    public String getCategory() { return category; }
    public String getDescription() { return description; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getTaxRate() { return taxRate; }
    public BigDecimal getLineSubtotal() { return lineSubtotal; }
    public BigDecimal getLineTax() { return lineTax; }
    public BigDecimal getLineTotal() { return lineTotal; }
}
