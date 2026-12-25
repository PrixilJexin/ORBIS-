package com.orbis.receiving;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.DocumentNumbers;
import com.orbis.identity.UserDirectory;
import com.orbis.inventory.InventoryDtos.ProductRef;
import com.orbis.inventory.ProductService;
import com.orbis.inventory.StockService;
import com.orbis.inventory.Warehouse;
import com.orbis.inventory.WarehouseService;
import com.orbis.procurement.PurchaseOrderService;
import com.orbis.procurement.PurchaseOrderService.ReceivableLine;
import com.orbis.procurement.PurchaseOrderService.ReceivableOrder;
import com.orbis.receiving.ReceivingDtos.*;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GoodsReceiptService {
    private final GoodsReceiptRepository receipts;
    private final PurchaseOrderService orders;
    private final StockService stock;
    private final ProductService products;
    private final WarehouseService warehouses;
    private final DocumentNumbers numbers;
    private final UserDirectory users;
    private final AuditService audit;

    public GoodsReceiptService(GoodsReceiptRepository receipts, PurchaseOrderService orders, StockService stock, ProductService products,
                               WarehouseService warehouses, DocumentNumbers numbers, UserDirectory users, AuditService audit) {
        this.receipts = receipts;
        this.orders = orders;
        this.stock = stock;
        this.products = products;
        this.warehouses = warehouses;
        this.numbers = numbers;
        this.users = users;
        this.audit = audit;
    }

    /**
     * One transaction: lock the order, validate every line, write the receipt, post stock movements and advance the order status.
     * Any failure rolls back all of it, so a receipt can never exist without its inventory movements (and vice versa).
     */
    @PreAuthorize("hasAuthority('GOODS_RECEIVE')")
    @Transactional
    public ReceiptView receive(ReceiptRequest r) {
        UUID tid = TenantContext.requireTenantId();
        ReceivableOrder po = orders.lockForReceiving(r.purchaseOrderId());
        Warehouse wh = warehouses.requireActive(tid, r.warehouseId());
        if (receipts.existsByTenantIdAndPurchaseOrderIdAndDeliveryNoteKey(tid, po.id(), GoodsReceipt.keyOf(r.deliveryNote()))) {
            throw BusinessException.conflict("DUPLICATE_RECEIPT", "Delivery note '" + r.deliveryNote().trim() + "' was already received for " + po.number());
        }

        Map<UUID, ReceivableLine> poLines = po.lines().stream().collect(Collectors.toMap(ReceivableLine::id, l -> l));
        Map<UUID, BigDecimal> already = acceptedSoFar(tid, poLines.keySet());
        Set<UUID> seen = new HashSet<>();
        Map<UUID, BigDecimal> acceptedNow = new HashMap<>();
        Map<UUID, ProductRef> productsByLine = new HashMap<>();

        for (ReceiptLineRequest l : r.lines()) {
            ReceivableLine pl = poLines.get(l.poLineId());
            if (pl == null) throw BusinessException.rule("LINE_NOT_ON_ORDER", "Line " + l.poLineId() + " does not belong to " + po.number());
            if (!seen.add(l.poLineId())) throw BusinessException.rule("DUPLICATE_LINE", "Line " + pl.lineNo() + " appears twice in the receipt");
            if (l.damagedQuantity().add(l.rejectedQuantity()).compareTo(l.receivedQuantity()) > 0) {
                throw BusinessException.rule("DAMAGED_EXCEEDS_RECEIVED", "Line " + pl.lineNo() + ": damaged + rejected exceeds the received quantity");
            }
            BigDecimal accepted = l.receivedQuantity().subtract(l.damagedQuantity()).subtract(l.rejectedQuantity());
            BigDecimal total = already.getOrDefault(l.poLineId(), BigDecimal.ZERO).add(accepted);
            if (total.compareTo(pl.ordered()) > 0) {
                throw BusinessException.rule("OVER_RECEIPT", "Line " + pl.lineNo() + ": receiving " + accepted.stripTrailingZeros().toPlainString()
                        + " would exceed the ordered " + pl.ordered().stripTrailingZeros().toPlainString() + " (already received "
                        + already.getOrDefault(l.poLineId(), BigDecimal.ZERO).stripTrailingZeros().toPlainString() + ")");
            }
            ProductRef p = products.findBySku(pl.sku()).orElseThrow(() -> BusinessException.rule("PRODUCT_NOT_FOUND",
                    "Line " + pl.lineNo() + " has no catalogue product for SKU '" + pl.sku() + "'"));
            productsByLine.put(l.poLineId(), p);
            acceptedNow.put(l.poLineId(), accepted);
        }

        GoodsReceipt gr = new GoodsReceipt(tid, numbers.yearly(tid, "GR"), po.id(), wh.getId(), r.deliveryNote(),
                r.receiptDate() == null ? LocalDate.now(ZoneOffset.UTC) : r.receiptDate(), r.notes(), TenantContext.currentUserId());
        for (ReceiptLineRequest l : r.lines()) {
            gr.addLine(l.poLineId(), productsByLine.get(l.poLineId()).id(), l.receivedQuantity(), l.damagedQuantity(), l.rejectedQuantity());
        }
        receipts.save(gr);

        for (ReceiptLineRequest l : r.lines()) {
            BigDecimal accepted = acceptedNow.get(l.poLineId());
            if (accepted.signum() > 0) {
                stock.receive(tid, wh.getId(), productsByLine.get(l.poLineId()).id(), accepted, poLines.get(l.poLineId()).unitPrice(), gr.getId(),
                        gr.getNumber() + " / " + gr.getDeliveryNote());
            }
        }

        boolean complete = po.lines().stream().allMatch(pl ->
                already.getOrDefault(pl.id(), BigDecimal.ZERO).add(acceptedNow.getOrDefault(pl.id(), BigDecimal.ZERO)).compareTo(pl.ordered()) >= 0);
        orders.recordReceiving(po.id(), complete);

        audit.record(tid, TenantContext.currentUserId(), "GOODS_RECEIVED", "GoodsReceipt", gr.getId(), null,
                Map.of("number", gr.getNumber(), "purchaseOrder", po.number(), "warehouse", wh.getCode(), "deliveryNote", gr.getDeliveryNote(),
                        "complete", complete));
        return view(gr, po.number(), complete ? "FULLY_RECEIVED" : "PARTIALLY_RECEIVED", poLines);
    }

    @PreAuthorize("hasAuthority('GOODS_READ')")
    @Transactional(readOnly = true)
    public ExpectedItems expected(UUID purchaseOrderId) {
        UUID tid = TenantContext.requireTenantId();
        ReceivableOrder po = orders.receivable(purchaseOrderId);
        Map<UUID, BigDecimal> already = acceptedSoFar(tid, po.lines().stream().map(ReceivableLine::id).collect(Collectors.toSet()));
        List<ExpectedLine> lines = po.lines().stream().map(l -> {
            BigDecimal got = already.getOrDefault(l.id(), BigDecimal.ZERO);
            return new ExpectedLine(l.id(), l.lineNo(), l.sku(), l.description(), l.ordered(), got, l.ordered().subtract(got).max(BigDecimal.ZERO));
        }).toList();
        boolean receivable = po.status().name().equals("SENT") || po.status().name().equals("PARTIALLY_RECEIVED");
        return new ExpectedItems(po.id(), po.number(), po.status().name(), receivable, lines);
    }

    @PreAuthorize("hasAuthority('GOODS_READ')")
    @Transactional(readOnly = true)
    public ReceiptView get(UUID id) {
        GoodsReceipt gr = load(id);
        ReceivableOrder po = orders.receivable(gr.getPurchaseOrderId());
        return view(gr, po.number(), po.status().name(), po.lines().stream().collect(Collectors.toMap(ReceivableLine::id, l -> l)));
    }

    @PreAuthorize("hasAuthority('GOODS_READ')")
    @Transactional(readOnly = true)
    public Page<ReceiptSummary> list(UUID purchaseOrderId, UUID warehouseId, Pageable pageable) {
        return receipts.search(TenantContext.requireTenantId(), purchaseOrderId == null ? "" : purchaseOrderId.toString(),
                warehouseId == null ? "" : warehouseId.toString(), pageable)
                .map(g -> new ReceiptSummary(g.getId(), g.getNumber(), g.getPurchaseOrderId(), g.getDeliveryNote(), g.getReceiptDate(), g.getCreatedAt()));
    }

    /** Accepted (received minus damaged and rejected) quantity per purchase-order line; lines never received are absent. */
    @Transactional(readOnly = true)
    public Map<UUID, BigDecimal> acceptedQuantities(Collection<UUID> poLineIds) {
        return acceptedSoFar(TenantContext.requireTenantId(), poLineIds);
    }

    private Map<UUID, BigDecimal> acceptedSoFar(UUID tid, Collection<UUID> poLineIds) {
        Map<UUID, BigDecimal> out = new HashMap<>();
        if (!poLineIds.isEmpty()) for (Object[] row : receipts.acceptedByPoLine(tid, poLineIds)) out.put((UUID) row[0], (BigDecimal) row[1]);
        return out;
    }

    /** For the attachment module: throws 404 unless the receipt exists in this tenant. */
    @Transactional(readOnly = true)
    public void requireExists(UUID id) { load(id); }

    private GoodsReceipt load(UUID id) {
        return receipts.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Goods receipt"));
    }

    private ReceiptView view(GoodsReceipt gr, String poNumber, String poStatus, Map<UUID, ReceivableLine> poLines) {
        UUID tid = gr.getTenantId();
        Warehouse wh = warehouses.byIds(tid, List.of(gr.getWarehouseId())).get(gr.getWarehouseId());
        String by = users.names(tid, List.of(gr.getReceivedBy())).get(gr.getReceivedBy());
        List<ReceiptLineView> lines = gr.getLines().stream().map(l -> {
            ReceivableLine pl = poLines.get(l.getPoLineId());
            return new ReceiptLineView(l.getLineNo(), l.getPoLineId(), l.getProductId(), pl == null ? null : pl.sku(), pl == null ? null : pl.description(),
                    l.getReceivedQuantity(), l.getDamagedQuantity(), l.getRejectedQuantity(), l.accepted());
        }).toList();
        return new ReceiptView(gr.getId(), gr.getNumber(), gr.getPurchaseOrderId(), poNumber, gr.getWarehouseId(), wh.getCode(), gr.getDeliveryNote(),
                gr.getReceiptDate(), gr.getNotes(), gr.getReceivedBy(), by, poStatus, lines, gr.getCreatedAt());
    }
}
