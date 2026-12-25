package com.orbis.receiving;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.util.UUID;

/**
 * received = physically delivered; damaged and rejected are subsets of it.
 * Only the accepted quantity (received - damaged - rejected) enters stock and counts toward the order.
 */
@Entity
@Table(name = "goods_receipt_line")
public class GoodsReceiptLine {
    @Id private UUID id;
    @Column(name = "tenant_id", nullable = false, updatable = false) private UUID tenantId;
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "goods_receipt_id", nullable = false) private GoodsReceipt receipt;
    @Column(name = "po_line_id", nullable = false) private UUID poLineId;
    @Column(name = "product_id", nullable = false) private UUID productId;
    @Column(name = "line_no", nullable = false) private int lineNo;
    @Column(name = "received_quantity", nullable = false) private BigDecimal receivedQuantity;
    @Column(name = "damaged_quantity", nullable = false) private BigDecimal damagedQuantity;
    @Column(name = "rejected_quantity", nullable = false) private BigDecimal rejectedQuantity;

    protected GoodsReceiptLine() {}

    GoodsReceiptLine(GoodsReceipt receipt, int lineNo, UUID poLineId, UUID productId, BigDecimal received, BigDecimal damaged, BigDecimal rejected) {
        this.id = UUID.randomUUID();
        this.tenantId = receipt.getTenantId();
        this.receipt = receipt;
        this.lineNo = lineNo;
        this.poLineId = poLineId;
        this.productId = productId;
        this.receivedQuantity = received;
        this.damagedQuantity = damaged;
        this.rejectedQuantity = rejected;
    }

    public BigDecimal accepted() { return receivedQuantity.subtract(damagedQuantity).subtract(rejectedQuantity); }

    public int getLineNo() { return lineNo; }
    public UUID getPoLineId() { return poLineId; }
    public UUID getProductId() { return productId; }
    public BigDecimal getReceivedQuantity() { return receivedQuantity; }
    public BigDecimal getDamagedQuantity() { return damagedQuantity; }
    public BigDecimal getRejectedQuantity() { return rejectedQuantity; }
}
