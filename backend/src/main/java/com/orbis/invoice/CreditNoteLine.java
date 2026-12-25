package com.orbis.invoice;

import com.orbis.common.Money;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

@Entity
@Table(name = "credit_note_line")
public class CreditNoteLine {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "credit_note_id", nullable = false) private CreditNote creditNote;
    @Column(name = "line_no", nullable = false) private int lineNo;
    @Column(name = "invoice_line_id", nullable = false) private UUID invoiceLineId;
    @Column(nullable = false) private String description;
    @Column(nullable = false) private BigDecimal quantity;
    @Column(name = "unit_price", nullable = false) private BigDecimal unitPrice;
    @Column(name = "tax_rate", nullable = false) private BigDecimal taxRate;
    @Column(name = "line_subtotal", nullable = false) private BigDecimal lineSubtotal;
    @Column(name = "line_tax", nullable = false) private BigDecimal lineTax;
    @Column(name = "line_total", nullable = false) private BigDecimal lineTotal;

    protected CreditNoteLine() {}

    CreditNoteLine(CreditNote note, int lineNo, UUID invoiceLineId, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate) {
        this.id = UUID.randomUUID();
        this.tenantId = note.getTenantId();
        this.creditNote = note;
        this.lineNo = lineNo;
        this.invoiceLineId = invoiceLineId;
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
    public UUID getInvoiceLineId() { return invoiceLineId; }
    public String getDescription() { return description; }
    public BigDecimal getQuantity() { return quantity; }
    public BigDecimal getUnitPrice() { return unitPrice; }
    public BigDecimal getTaxRate() { return taxRate; }
    public BigDecimal getLineSubtotal() { return lineSubtotal; }
    public BigDecimal getLineTax() { return lineTax; }
    public BigDecimal getLineTotal() { return lineTotal; }
}
