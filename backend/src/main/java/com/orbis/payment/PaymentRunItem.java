package com.orbis.payment;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

/** One credit transfer of a run; bank data is frozen when the run is created, so the file always says what was reviewed. */
@Entity
@Table(name = "payment_run_item")
public class PaymentRunItem {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "run_id", nullable = false) private PaymentRun run;
    @Column(name = "invoice_id", nullable = false) private UUID invoiceId;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(nullable = false) private BigDecimal amount;
    @Column(name = "end_to_end_id", nullable = false) private String endToEndId;
    @Column(nullable = false) private String remittance;
    @Column(name = "creditor_name", nullable = false) private String creditorName;
    @Column(name = "creditor_iban", nullable = false) private String creditorIban;
    @Column(name = "creditor_bic") private String creditorBic;
    @Column(nullable = false) private boolean active = true;

    protected PaymentRunItem() {}

    PaymentRunItem(PaymentRun run, UUID invoiceId, UUID supplierId, BigDecimal amount, String endToEndId, String remittance,
                   String creditorName, String creditorIban, String creditorBic) {
        this.id = UUID.randomUUID();
        this.tenantId = run.getTenantId();
        this.run = run;
        this.invoiceId = invoiceId;
        this.supplierId = supplierId;
        this.amount = amount;
        this.endToEndId = endToEndId;
        this.remittance = remittance;
        this.creditorName = creditorName;
        this.creditorIban = creditorIban;
        this.creditorBic = creditorBic;
    }

    void release() { active = false; }

    public UUID getId() { return id; }
    public UUID getInvoiceId() { return invoiceId; }
    public UUID getSupplierId() { return supplierId; }
    public BigDecimal getAmount() { return amount; }
    public String getEndToEndId() { return endToEndId; }
    public String getRemittance() { return remittance; }
    public String getCreditorName() { return creditorName; }
    public String getCreditorIban() { return creditorIban; }
    public String getCreditorBic() { return creditorBic; }
    public boolean isActive() { return active; }
}
