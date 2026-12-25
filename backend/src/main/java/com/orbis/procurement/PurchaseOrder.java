package com.orbis.procurement;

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
@Table(name = "purchase_order")
public class PurchaseOrder extends TenantOwnedEntity {
    @Column(nullable = false) private String number;
    @Column(name = "supplier_id", nullable = false) private UUID supplierId;
    @Column(name = "requisition_id") private UUID requisitionId;
    @Enumerated(EnumType.STRING) @Column(nullable = false) private PurchaseOrderStatus status = PurchaseOrderStatus.DRAFT;
    @Column(name = "order_date", nullable = false) private LocalDate orderDate;
    @Column(name = "expected_delivery_date") private LocalDate expectedDeliveryDate;
    @Column(name = "delivery_address") private String deliveryAddress;
    @JdbcTypeCode(SqlTypes.CHAR) @Column(nullable = false, length = 3) private String currency;
    @Column(name = "payment_terms") private String paymentTerms;
    private String department;
    @Column(nullable = false) private BigDecimal subtotal = BigDecimal.ZERO;
    @Column(name = "tax_total", nullable = false) private BigDecimal taxTotal = BigDecimal.ZERO;
    @Column(name = "grand_total", nullable = false) private BigDecimal grandTotal = BigDecimal.ZERO;
    @Column(name = "created_by", nullable = false) private UUID createdBy;
    @Column(name = "sent_at") private Instant sentAt;
    @OneToMany(mappedBy = "order", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<PurchaseOrderLine> lines = new ArrayList<>();

    protected PurchaseOrder() {}

    public PurchaseOrder(UUID tenantId, String number, UUID supplierId, UUID createdBy, String currency) {
        super(tenantId);
        this.number = number;
        this.supplierId = supplierId;
        this.createdBy = createdBy;
        this.currency = currency;
    }

    public void apply(LocalDate orderDate, LocalDate expected, String address, String paymentTerms, List<PurchaseOrderLine.Input> inputs) {
        this.orderDate = orderDate;
        this.expectedDeliveryDate = expected;
        this.deliveryAddress = address;
        this.paymentTerms = paymentTerms;
        lines.clear();
        int n = 1;
        for (PurchaseOrderLine.Input in : inputs) lines.add(new PurchaseOrderLine(this, n++, in));
        subtotal = lines.stream().map(PurchaseOrderLine::getLineSubtotal).reduce(BigDecimal.ZERO, BigDecimal::add);
        taxTotal = lines.stream().map(PurchaseOrderLine::getLineTax).reduce(BigDecimal.ZERO, BigDecimal::add);
        grandTotal = subtotal.add(taxTotal);
    }

    public void transitionTo(PurchaseOrderStatus target) {
        if (!status.canGoTo(target)) {
            throw BusinessException.conflict("INVALID_TRANSITION", "Purchase order cannot move from " + status + " to " + target);
        }
        status = target;
        if (target == PurchaseOrderStatus.SENT) sentAt = Instant.now();
    }

    public void linkRequisition(UUID id) { requisitionId = id; }
    public void changeCurrency(String c) { currency = c; }
    public void setDepartment(String d) { department = d == null || d.isBlank() ? null : d.trim(); }
    public String getDepartment() { return department; }
    public void changeSupplier(UUID id) { supplierId = id; }

    public String getNumber() { return number; }
    public UUID getSupplierId() { return supplierId; }
    public UUID getRequisitionId() { return requisitionId; }
    public PurchaseOrderStatus getStatus() { return status; }
    public LocalDate getOrderDate() { return orderDate; }
    public LocalDate getExpectedDeliveryDate() { return expectedDeliveryDate; }
    public String getDeliveryAddress() { return deliveryAddress; }
    public String getCurrency() { return currency; }
    public String getPaymentTerms() { return paymentTerms; }
    public BigDecimal getSubtotal() { return subtotal; }
    public BigDecimal getTaxTotal() { return taxTotal; }
    public BigDecimal getGrandTotal() { return grandTotal; }
    public UUID getCreatedBy() { return createdBy; }
    public Instant getSentAt() { return sentAt; }
    public List<PurchaseOrderLine> getLines() { return lines; }
}
