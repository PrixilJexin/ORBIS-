package com.orbis.invoice;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

/** A discrepancy found by three-way matching. Open exceptions block approval until resolved or overridden with a reason. */
@Entity
@Table(name = "invoice_exception")
public class InvoiceException extends TenantOwnedEntity {
    @Column(name = "invoice_id", nullable = false) private UUID invoiceId;
    @Column(nullable = false) private String code;
    @Column(name = "po_line_id") private UUID poLineId;
    @Column(nullable = false) private String message;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private ExceptionStatus status = ExceptionStatus.OPEN;
    @Column(name = "resolved_by") private UUID resolvedBy;
    @Column(name = "resolution_note") private String resolutionNote;
    @Column(name = "resolved_at") private Instant resolvedAt;

    protected InvoiceException() {}

    InvoiceException(UUID tenantId, UUID invoiceId, String code, UUID poLineId, String message) {
        super(tenantId);
        this.invoiceId = invoiceId;
        this.code = code;
        this.poLineId = poLineId;
        this.message = message;
    }

    String key() { return code + ":" + poLineId; }

    void updateMessage(String m) { this.message = m; }

    void override(UUID by, String note) {
        status = ExceptionStatus.OVERRIDDEN;
        resolvedBy = by;
        resolutionNote = note;
        resolvedAt = Instant.now();
    }

    void autoResolve() {
        status = ExceptionStatus.RESOLVED;
        resolutionNote = "No longer applies after re-matching";
        resolvedAt = Instant.now();
    }

    public UUID getInvoiceId() { return invoiceId; }
    public String getCode() { return code; }
    public UUID getPoLineId() { return poLineId; }
    public String getMessage() { return message; }
    public ExceptionStatus getStatus() { return status; }
    public UUID getResolvedBy() { return resolvedBy; }
    public String getResolutionNote() { return resolutionNote; }
    public Instant getResolvedAt() { return resolvedAt; }
}
