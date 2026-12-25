package com.orbis.procurement;

import com.orbis.common.BusinessException;
import com.orbis.common.Money;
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
@Table(name = "purchase_requisition")
public class PurchaseRequisition extends TenantOwnedEntity {
    @Column(nullable = false) private String number;
    @Column(name = "requester_id", nullable = false) private UUID requesterId;
    @Column(nullable = false) private String department;
    @Column(nullable = false) private String justification;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private Priority priority;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private RequisitionStatus status = RequisitionStatus.DRAFT;
    @Column(name = "required_date", nullable = false) private LocalDate requiredDate;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(name = "total_estimate", nullable = false) private BigDecimal totalEstimate = BigDecimal.ZERO;
    @Column(name = "rejection_reason") private String rejectionReason;
    @OneToMany(mappedBy = "requisition", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<RequisitionLine> lines = new ArrayList<>();

    protected PurchaseRequisition() {}

    public PurchaseRequisition(UUID tenantId, String number, UUID requesterId, String currency) {
        super(tenantId);
        this.number = number;
        this.requesterId = requesterId;
        this.currency = currency;
    }

    public void apply(String department, Priority priority, LocalDate requiredDate, String justification, List<RequisitionLine.Input> inputs) {
        this.department = department.trim();
        this.priority = priority;
        this.requiredDate = requiredDate;
        this.justification = justification.trim();
        lines.clear();
        int n = 1;
        for (RequisitionLine.Input in : inputs) lines.add(new RequisitionLine(this, n++, in));
        totalEstimate = lines.stream().map(RequisitionLine::lineTotal).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    public void transitionTo(RequisitionStatus target) {
        if (!status.canGoTo(target)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "Requisition cannot move from " + status + " to " + target);
        }
        status = target;
    }

    public void setRejectionReason(String r) { rejectionReason = r; }

    public String getNumber() { return number; }
    public UUID getRequesterId() { return requesterId; }
    public String getDepartment() { return department; }
    public String getJustification() { return justification; }
    public Priority getPriority() { return priority; }
    public RequisitionStatus getStatus() { return status; }
    public LocalDate getRequiredDate() { return requiredDate; }
    public String getCurrency() { return currency; }
    public BigDecimal getTotalEstimate() { return Money.round(totalEstimate); }
    public String getRejectionReason() { return rejectionReason; }
    public List<RequisitionLine> getLines() { return lines; }
}
