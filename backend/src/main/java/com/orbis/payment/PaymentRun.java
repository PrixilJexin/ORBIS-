package com.orbis.payment;

import com.orbis.common.BusinessException;
import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

@Entity
@Table(name = "payment_run")
public class PaymentRun extends TenantOwnedEntity {
    public enum Status { DRAFT, CONFIRMED, CANCELLED }

    @Column(nullable = false) private String number;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Status status = Status.DRAFT;
    @Column(name = "execution_date", nullable = false) private LocalDate executionDate;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(nullable = false) private BigDecimal total;
    @Column(name = "item_count", nullable = false) private int itemCount;
    @Column(name = "debtor_name", nullable = false) private String debtorName;
    @Column(name = "debtor_iban", nullable = false) private String debtorIban;
    @Column(name = "debtor_bic") private String debtorBic;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "confirmed_by") private UUID confirmedBy;
    @Column(name = "confirmed_at") private Instant confirmedAt;
    @Column(name = "exported_at") private Instant exportedAt;
    @OneToMany(mappedBy = "run", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("endToEndId")
    private List<PaymentRunItem> items = new ArrayList<>();

    protected PaymentRun() {}

    PaymentRun(UUID tenantId, String number, LocalDate executionDate, String currency, String debtorName, String debtorIban, String debtorBic, UUID createdBy) {
        super(tenantId);
        this.number = number;
        this.executionDate = executionDate;
        this.currency = currency;
        this.debtorName = debtorName;
        this.debtorIban = debtorIban;
        this.debtorBic = debtorBic;
        this.createdBy = createdBy;
    }

    void add(PaymentRunItem item) {
        items.add(item);
        itemCount = items.size();
        total = items.stream().map(PaymentRunItem::getAmount).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    void confirm(UUID by) {
        requireDraft();
        status = Status.CONFIRMED;
        confirmedBy = by;
        confirmedAt = Instant.now();
    }

    void cancel() {
        requireDraft();
        status = Status.CANCELLED;
        items.forEach(PaymentRunItem::release);
    }

    void exported() { if (exportedAt == null) exportedAt = Instant.now(); }

    void requireDraft() {
        if (status != Status.DRAFT) throw BusinessException.conflict("NOT_DRAFT", "Payment run " + number + " is already " + status);
    }

    public String getNumber() { return number; }
    public Status getStatus() { return status; }
    public LocalDate getExecutionDate() { return executionDate; }
    public String getCurrency() { return currency; }
    public BigDecimal getTotal() { return total; }
    public int getItemCount() { return itemCount; }
    public String getDebtorName() { return debtorName; }
    public String getDebtorIban() { return debtorIban; }
    public String getDebtorBic() { return debtorBic; }
    public UUID getCreatedBy() { return createdBy; }
    public UUID getConfirmedBy() { return confirmedBy; }
    public Instant getConfirmedAt() { return confirmedAt; }
    public Instant getExportedAt() { return exportedAt; }
    public List<PaymentRunItem> getItems() { return items; }
}
