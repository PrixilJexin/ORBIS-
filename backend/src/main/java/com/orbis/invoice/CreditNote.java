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

/** A supplier's credit against an approved or paid invoice. Lines refer to invoice lines and keep the invoice's tax rate. */
@Entity
@Table(name = "credit_note")
public class CreditNote extends TenantOwnedEntity {
    public enum Reason { PRICE_CORRECTION, RETURN, DAMAGED, OTHER }
    public record LineInput(UUID invoiceLineId, String description, BigDecimal quantity, BigDecimal unitPrice, BigDecimal taxRate) {}

    @Column(nullable = false) private String number;
    @Column(name = "invoice_id", nullable = false) private UUID invoiceId;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "purchase_order_id", nullable = false) private UUID purchaseOrderId;
    @Column(name = "supplier_credit_number", nullable = false) private String supplierCreditNumber;
    @Column(name = "supplier_credit_key", nullable = false) private String supplierCreditKey;
    @Column(name = "credit_date", nullable = false) private LocalDate creditDate;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Reason reason;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false) private BigDecimal subtotal = BigDecimal.ZERO;
    @Column(name = "tax_total", nullable = false) private BigDecimal taxTotal = BigDecimal.ZERO;
    @Column(name = "grand_total", nullable = false) private BigDecimal grandTotal = BigDecimal.ZERO;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private CreditNoteStatus status = CreditNoteStatus.DRAFT;
    private String notes;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "decided_by") private UUID decidedBy;
    @Column(name = "decision_comment") private String decisionComment;
    @Column(name = "settlement_reference") private String settlementReference;
    @Column(name = "settled_at") private LocalDate settledAt;
    @OneToMany(mappedBy = "creditNote", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<CreditNoteLine> lines = new ArrayList<>();

    protected CreditNote() {}

    CreditNote(UUID tenantId, String number, Invoice invoice, UUID createdBy) {
        super(tenantId);
        this.number = number;
        this.invoiceId = invoice.getId();
        this.supplierId = invoice.getSupplierId();
        this.purchaseOrderId = invoice.getPurchaseOrderId();
        this.currency = invoice.getCurrency();
        this.createdBy = createdBy;
    }

    static String keyOf(String supplierCreditNumber) { return supplierCreditNumber.trim().toLowerCase(); }

    void apply(String supplierCreditNumber, LocalDate creditDate, Reason reason, String notes, List<LineInput> inputs) {
        this.supplierCreditNumber = supplierCreditNumber.trim();
        this.supplierCreditKey = keyOf(supplierCreditNumber);
        this.creditDate = creditDate;
        this.reason = reason;
        this.notes = notes;
        lines.clear();
        int n = 1;
        for (LineInput in : inputs) lines.add(new CreditNoteLine(this, n++, in.invoiceLineId(), in.description(), in.quantity(), in.unitPrice(), in.taxRate()));
        subtotal = lines.stream().map(CreditNoteLine::getLineSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        taxTotal = lines.stream().map(CreditNoteLine::getLineTax).reduce(BigDecimal.ZERO, BigDecimal::add);
        grandTotal = subtotal.add(taxTotal);
    }

    void transitionTo(CreditNoteStatus target) {
        if (!status.canGoTo(target)) {
            throw BusinessException.conflict("INVALID_STATUS_TRANSITION", "A credit note in status " + status + " cannot move to " + target);
        }
        status = target;
    }

    void decide(CreditNoteStatus target, UUID by, String comment) {
        transitionTo(target);
        this.decidedBy = by;
        this.decisionComment = comment;
    }

    void settle(String reference, LocalDate date) {
        transitionTo(CreditNoteStatus.SETTLED);
        this.settlementReference = reference;
        this.settledAt = date;
    }

    public String getNumber() { return number; }
    public UUID getInvoiceId() { return invoiceId; }
    public UUID getSupplierId() { return supplierId; }
    public UUID getPurchaseOrderId() { return purchaseOrderId; }
    public String getSupplierCreditNumber() { return supplierCreditNumber; }
    public LocalDate getCreditDate() { return creditDate; }
    public Reason getReason() { return reason; }
    public String getCurrency() { return currency; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getTaxTotal() { return taxTotal; }
    public BigDecimal getGrandTotal() { return grandTotal; }
    public CreditNoteStatus getStatus() { return status; }
    public String getNotes() { return notes; }
    public UUID getCreatedBy() { return createdBy; }
    public UUID getDecidedBy() { return decidedBy; }
    public String getDecisionComment() { return decisionComment; }
    public String getSettlementReference() { return settlementReference; }
    public LocalDate getSettledAt() { return settledAt; }
    public List<CreditNoteLine> getLines() { return lines; }
}
