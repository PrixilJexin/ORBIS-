package com.orbis.receiving;

import com.orbis.tenancy.TenantOwnedEntity;
import jakarta.persistence.*;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Entity
@Table(name = "goods_receipt")
public class GoodsReceipt extends TenantOwnedEntity {
    @Column(nullable = false) private String number;
    @Column(name = "purchase_order_id", nullable = false) private UUID purchaseOrderId;
    @Column(name = "warehouse_id", nullable = false) private UUID warehouseId;
    @Column(name = "delivery_note", nullable = false) private String deliveryNote;
    @Column(name = "delivery_note_key", nullable = false) private String deliveryNoteKey;
    @Column(name = "receipt_date", nullable = false) private LocalDate receiptDate;
    private String notes;
    @Column(name = "received_by", nullable = false) private UUID receivedBy;
    @OneToMany(mappedBy = "receipt", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("lineNo")
    private List<GoodsReceiptLine> lines = new ArrayList<>();

    protected GoodsReceipt() {}

    public GoodsReceipt(UUID tenantId, String number, UUID purchaseOrderId, UUID warehouseId, String deliveryNote, LocalDate date, String notes, UUID receivedBy) {
        super(tenantId);
        this.number = number;
        this.purchaseOrderId = purchaseOrderId;
        this.warehouseId = warehouseId;
        this.deliveryNote = deliveryNote.trim();
        this.deliveryNoteKey = keyOf(deliveryNote);
        this.receiptDate = date;
        this.notes = notes;
        this.receivedBy = receivedBy;
    }

    public static String keyOf(String deliveryNote) { return deliveryNote.trim().toLowerCase(); }

    GoodsReceiptLine addLine(UUID poLineId, UUID productId, java.math.BigDecimal received, java.math.BigDecimal damaged, java.math.BigDecimal rejected) {
        GoodsReceiptLine l = new GoodsReceiptLine(this, lines.size() + 1, poLineId, productId, received, damaged, rejected);
        lines.add(l);
        return l;
    }

    public String getNumber() { return number; }
    public UUID getPurchaseOrderId() { return purchaseOrderId; }
    public UUID getWarehouseId() { return warehouseId; }
    public String getDeliveryNote() { return deliveryNote; }
    public LocalDate getReceiptDate() { return receiptDate; }
    public String getNotes() { return notes; }
    public UUID getReceivedBy() { return receivedBy; }
    public List<GoodsReceiptLine> getLines() { return lines; }
}
