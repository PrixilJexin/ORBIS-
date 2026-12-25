package com.orbis.invoice;

import com.orbis.common.BusinessException;
import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "invoice")
public class Invoice extends TenantOwnedEntity {
    public record LineInput(UUID poLineId, String category, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate) {}

    @Column(nullable = false) private String number;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    /** Null for an invoice without a purchase order. */
    @Column(name = "purchase_order_id") private UUID purchaseOrderId;
    @Column(name = "supplier_invoice_number", nullable = false) private String supplierInvoiceNumber;
    @Column(name = "supplier_invoice_key", nullable = false) private String supplierInvoiceKey;
    @Column(name = "invoice_date", nullable = false) private LocalDate invoiceDate;
    @Column(name = "due_date", nullable = false) private LocalDate dueDate;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false) private BigDecimal subtotal = BigDecimal.ZERO;
    @Column(name = "tax_total", nullable = false) private BigDecimal taxTotal = BigDecimal.ZERO;
    @Column(name = "grand_total", nullable = false) private BigDecimal grandTotal = BigDecimal.ZERO;
    @Column(name = "declared_total") private BigDecimal declaredTotal;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private InvoiceStatus status = InvoiceStatus.DRAFT;
    private String notes;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "payment_reference") private String paymentReference;
    @Column(name = "paid_at") private LocalDate paidAt;
    /** Budget an invoice without a purchase order is charged to (an order carries its own). */
    private String department;
    @OneToMany(mappedBy = "invoice", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<InvoiceLine> lines = new ArrayList<>();

    protected Invoice() {}

    public Invoice(UUID tenantId, String number, UUID supplierId, UUID purchaseOrderId, String currency, UUID createdBy) {
        super(tenantId);
        this.number = number;
        this.supplierId = supplierId;
        this.purchaseOrderId = purchaseOrderId;
        this.currency = currency;
        this.createdBy = createdBy;
    }

    public static String keyOf(String supplierInvoiceNumber) { return supplierInvoiceNumber.trim().toLowerCase(); }

    /** Replaces header data and lines; totals are sums of per-line rounded amounts. */
    void apply(String supplierInvoiceNumber, LocalDate invoiceDate, LocalDate dueDate, BigDecimal declaredTotal, String notes, List<LineInput> inputs) {
        this.supplierInvoiceNumber = supplierInvoiceNumber.trim();
        this.supplierInvoiceKey = keyOf(supplierInvoiceNumber);
        this.invoiceDate = invoiceDate;
        this.dueDate = dueDate;
        this.declaredTotal = declaredTotal;
        this.notes = notes;
        lines.clear();
        int n = 1;
        for (LineInput in : inputs) lines.add(new InvoiceLine(this, n++, in.poLineId(), in.category(), in.description(), in.quantity(), in.unitPrice(), in.taxRate()));
        subtotal = lines.stream().map(InvoiceLine::getLineSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        taxTotal = lines.stream().map(InvoiceLine::getLineTax).reduce(BigDecimal.ZERO, BigDecimal::add);
        grandTotal = subtotal.add(taxTotal);
    }

    void transitionTo(InvoiceStatus target) {
        if (!status.canGoTo(target)) {
            throw BusinessException.conflict("INVALID_STATUS_TRANSITION", "An invoice in status " + status + " cannot move to " + target);
        }
        status = target;
    }

    void markPaid(String reference, LocalDate date) {
        transitionTo(InvoiceStatus.PAID);
        this.paymentReference = reference;
        this.paidAt = date;
    }

    public String getNumber() { return number; }
    public UUID getSupplierId() { return supplierId; }
    public UUID getPurchaseOrderId() { return purchaseOrderId; }
    public boolean hasPurchaseOrder() { return purchaseOrderId != null; }
    public String getSupplierInvoiceNumber() { return supplierInvoiceNumber; }
    public LocalDate getInvoiceDate() { return invoiceDate; }
    public LocalDate getDueDate() { return dueDate; }
    public String getCurrency() { return currency; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getTaxTotal() { return taxTotal; }
    public BigDecimal getGrandTotal() { return grandTotal; }
    public BigDecimal getDeclaredTotal() { return declaredTotal; }
    public InvoiceStatus getStatus() { return status; }
    public String getNotes() { return notes; }
    public UUID getCreatedBy() { return createdBy; }
    public String getPaymentReference() { return paymentReference; }
    public LocalDate getPaidAt() { return paidAt; }
    public String getDepartment() { return department; }
    void setDepartment(String d) { department = d == null || d.isBlank() ? null : d.trim(); }
    public List<InvoiceLine> getLines() { return lines; }
}
