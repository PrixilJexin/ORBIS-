package com.orbis.procurement;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.DocumentNumbers;
import com.orbis.identity.UserDirectory;
import com.orbis.organization.OrganizationSettings;
import com.orbis.procurement.ProcurementDtos.*;
import com.orbis.supplier.SupplierDtos.SupplierRef;
import com.orbis.supplier.SupplierService;
import com.orbis.tenancy.TenantContext;
import com.orbis.workflow.WorkflowEntity;
import com.orbis.workflow.WorkflowOutcome;
import com.orbis.workflow.WorkflowService;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.orbis.common.PageRequests;

@Service
public class PurchaseOrderService {
    private static final String TYPE = "PURCHASE_ORDER";

    private final PurchaseOrderRepository orders;
    private final HistoryRepository history;
    private final RequisitionService requisitions;
    private final SupplierService suppliers;
    private final DocumentNumbers numbers;
    private final OrganizationSettings org;
    private final UserDirectory users;
    private final WorkflowService workflow;
    private final AuditService audit;
    private final com.orbis.budget.BudgetService budgets;

    public PurchaseOrderService(PurchaseOrderRepository orders, HistoryRepository history, RequisitionService requisitions, SupplierService suppliers,
                                DocumentNumbers numbers, OrganizationSettings org, UserDirectory users, WorkflowService workflow, AuditService audit,
                                com.orbis.budget.BudgetService budgets) {
        this.budgets = budgets;
        this.orders = orders;
        this.history = history;
        this.requisitions = requisitions;
        this.suppliers = suppliers;
        this.numbers = numbers;
        this.org = org;
        this.users = users;
        this.workflow = workflow;
        this.audit = audit;
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView create(PurchaseOrderRequest r) {
        UUID tid = TenantContext.requireTenantId();
        SupplierRef s = suppliers.requireActive(r.supplierId());
        PurchaseOrder po = new PurchaseOrder(tid, numbers.yearly(tid, "PO"), s.id(), TenantContext.currentUserId(), r.currency() != null ? r.currency() : org.profile(tid).currency());
        po.apply(r.orderDate() == null ? LocalDate.now(ZoneOffset.UTC) : r.orderDate(), r.expectedDeliveryDate(), r.deliveryAddress(),
                r.paymentTerms() != null ? r.paymentTerms() : s.paymentTerms(), lineInputs(r));
        po.setDepartment(r.department());
        orders.save(po);
        log(po, null, PurchaseOrderStatus.DRAFT, "Created");
        audit.record(tid, TenantContext.currentUserId(), "PURCHASE_ORDER_CREATED", "PurchaseOrder", po.getId(), null,
                Map.of("number", po.getNumber(), "supplier", s.code(), "total", po.getGrandTotal()));
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView createFromRequisition(UUID requisitionId, ConvertRequest r) {
        UUID tid = TenantContext.requireTenantId();
        PurchaseRequisition pr = requisitions.requireApproved(requisitionId);
        SupplierRef s = suppliers.requireActive(r.supplierId());
        PurchaseOrder po = new PurchaseOrder(tid, numbers.yearly(tid, "PO"), s.id(), TenantContext.currentUserId(), pr.getCurrency());
        List<PurchaseOrderLine.Input> lines = pr.getLines().stream().map(l ->
                new PurchaseOrderLine.Input(l.getDescription(), l.getSku(), l.getQuantity(), l.getEstimatedUnitCost(), r.taxRate())).toList();
        po.apply(LocalDate.now(ZoneOffset.UTC), r.expectedDeliveryDate() != null ? r.expectedDeliveryDate() : pr.getRequiredDate(), r.deliveryAddress(),
                r.paymentTerms() != null ? r.paymentTerms() : s.paymentTerms(), lines);
        po.linkRequisition(pr.getId());
        po.setDepartment(pr.getDepartment());
        orders.save(po);
        requisitions.markConverted(pr, po.getNumber());
        log(po, null, PurchaseOrderStatus.DRAFT, "Created from " + pr.getNumber());
        audit.record(tid, TenantContext.currentUserId(), "PURCHASE_ORDER_CREATED", "PurchaseOrder", po.getId(), null,
                Map.of("number", po.getNumber(), "requisition", pr.getNumber(), "total", po.getGrandTotal()));
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView update(UUID id, PurchaseOrderRequest r) {
        PurchaseOrder po = load(id);
        if (po.getStatus() != PurchaseOrderStatus.DRAFT) throw BusinessException.conflict("NOT_EDITABLE", "Only draft purchase orders can be edited");
        SupplierRef s = suppliers.requireActive(r.supplierId());
        po.changeSupplier(s.id());
        if (r.currency() != null) po.changeCurrency(r.currency());
        po.apply(r.orderDate() == null ? po.getOrderDate() : r.orderDate(), r.expectedDeliveryDate(), r.deliveryAddress(),
                r.paymentTerms() != null ? r.paymentTerms() : s.paymentTerms(), lineInputs(r));
        if (po.getRequisitionId() == null || r.department() != null) po.setDepartment(r.department());
        audit.record(po.getTenantId(), TenantContext.currentUserId(), "PURCHASE_ORDER_UPDATED", "PurchaseOrder", id, null,
                Map.of("number", po.getNumber(), "total", po.getGrandTotal()));
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView submit(UUID id) {
        PurchaseOrder po = load(id);
        suppliers.requireActive(po.getSupplierId());
        PurchaseOrderStatus from = po.getStatus();
        var budget = budgets.checkSubmission(po.getDepartment(), po.getOrderDate(), po.getGrandTotal(), po.getCurrency(), "PURCHASE_ORDER", po.getId(), po.getNumber());
        po.transitionTo(PurchaseOrderStatus.PENDING_APPROVAL);
        workflow.start(WorkflowEntity.PURCHASE_ORDER, po.getId(), po.getNumber(), po.getGrandTotal(), po.getCurrency());
        log(po, from, PurchaseOrderStatus.PENDING_APPROVAL, budget != null && budget.overBudget()
                ? "Submitted for approval (over the " + budget.department() + " budget: " + budget.remaining().max(java.math.BigDecimal.ZERO).toPlainString() + " left)"
                : "Submitted for approval");
        audit.record(po.getTenantId(), TenantContext.currentUserId(), "PURCHASE_ORDER_SUBMITTED", "PurchaseOrder", id, null,
                Map.of("number", po.getNumber(), "total", po.getGrandTotal()));
        return view(po);
    }

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public PurchaseOrderView decide(UUID id, String action, String comment) {
        PurchaseOrder po = load(id);
        workflow.decideForEntity(WorkflowEntity.PURCHASE_ORDER, po.getId(), action, comment);
        return view(po);
    }

    /** Records that the order has been transmitted to the supplier. */
    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView send(UUID id) {
        PurchaseOrder po = load(id);
        suppliers.requireActive(po.getSupplierId());
        transition(po, PurchaseOrderStatus.SENT, "Sent to supplier", "PURCHASE_ORDER_SENT");
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView cancel(UUID id) {
        PurchaseOrder po = load(id);
        transition(po, PurchaseOrderStatus.CANCELLED, "Cancelled", "PURCHASE_ORDER_CANCELLED");
        workflow.cancel(WorkflowEntity.PURCHASE_ORDER, id);
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_WRITE')")
    @Transactional
    public PurchaseOrderView close(UUID id) {
        PurchaseOrder po = load(id);
        transition(po, PurchaseOrderStatus.CLOSED, "Closed", "PURCHASE_ORDER_CLOSED");
        return view(po);
    }

    @PreAuthorize("hasAuthority('PO_READ')")
    @Transactional(readOnly = true)
    public PurchaseOrderView get(UUID id) { return view(load(id)); }

    @PreAuthorize("hasAuthority('PO_READ')")
    @Transactional(readOnly = true)
    public Page<PurchaseOrderSummary> list(String q, PurchaseOrderStatus status, UUID supplierId, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        Page<PurchaseOrder> page = orders.search(tid, status == null ? "" : status.name(), supplierId == null ? "" : supplierId.toString(), PageRequests.like(q), pageable);
        return summaries(page);
    }

    @PreAuthorize("hasAuthority('PO_READ')")
    @Transactional(readOnly = true)
    public List<HistoryView> history(UUID id) {
        PurchaseOrder po = load(id);
        List<HistoryEntry> list = history.findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(po.getTenantId(), TYPE, id);
        Map<UUID, String> names = users.names(po.getTenantId(), list.stream().map(HistoryEntry::getUserId).collect(Collectors.toSet()));
        return list.stream().map(h -> new HistoryView(h.getFromStatus(), h.getToStatus(), h.getUserId(), names.get(h.getUserId()), h.getComment(), h.getCreatedAt())).toList();
    }

    @PreAuthorize("hasAuthority('PO_READ')")
    @Transactional(readOnly = true)
    public byte[] pdf(UUID id) {
        PurchaseOrder po = load(id);
        return PurchaseOrderPdf.render(po, suppliers.require(po.getSupplierId()), org.profile(po.getTenantId()).legalName());
    }

    @PreAuthorize("hasAuthority('PO_READ') and hasAuthority('SUPPLIER_READ')")
    @Transactional(readOnly = true)
    public SupplierPurchaseHistory supplierHistory(UUID supplierId) {
        UUID tid = TenantContext.requireTenantId();
        suppliers.require(supplierId);
        List<PurchaseOrder> recent = orders.findTop10ByTenantIdAndSupplierIdOrderByCreatedAtDesc(tid, supplierId);
        Map<UUID, String> names = suppliers.names(List.of(supplierId));
        return new SupplierPurchaseHistory(supplierId, orders.countByTenantIdAndSupplierId(tid, supplierId),
                orders.countByTenantIdAndSupplierIdAndStatusIn(tid, supplierId, PurchaseOrderStatus.OPEN),
                orders.sumGrandTotal(tid, supplierId, PurchaseOrderStatus.COMMITTED),
                recent.stream().map(p -> summary(p, names)).toList());
    }

    @EventListener
    void onWorkflowOutcome(WorkflowOutcome e) {
        if (e.type() != WorkflowEntity.PURCHASE_ORDER) return;
        PurchaseOrder po = load(e.entityId());
        PurchaseOrderStatus from = po.getStatus();
        switch (e.kind()) {
            case STEP_APPROVED -> log(po, from, from, "Approval step completed");
            case APPROVED -> {
                po.transitionTo(PurchaseOrderStatus.APPROVED);
                log(po, from, po.getStatus(), "Approved");
                audit.record(po.getTenantId(), e.actorId(), "PURCHASE_ORDER_APPROVED", "PurchaseOrder", po.getId(),
                        Map.of("status", from.name()), Map.of("status", "APPROVED", "total", po.getGrandTotal()));
            }
            case REJECTED -> { po.transitionTo(PurchaseOrderStatus.DRAFT); log(po, from, po.getStatus(), "Approval rejected: " + e.comment()); }
            case INFO_REQUESTED -> { po.transitionTo(PurchaseOrderStatus.DRAFT); log(po, from, po.getStatus(), "More information requested: " + e.comment()); }
        }
    }

    // ---------- receiving API (callers authorize their own use case) ----------

    public record ReceivableLine(UUID id, int lineNo, String sku, String description, java.math.BigDecimal ordered, java.math.BigDecimal unitPrice) {}
    public record ReceivableOrder(UUID id, String number, UUID supplierId, PurchaseOrderStatus status, List<ReceivableLine> lines) {}

    /** Read-only view of what can be received (no lock). */
    @Transactional(readOnly = true)
    public ReceivableOrder receivable(UUID id) { return toReceivable(load(id)); }

    /** Locks the order row so concurrent receipts on one order serialize; the order must be SENT or PARTIALLY_RECEIVED. */
    @Transactional
    public ReceivableOrder lockForReceiving(UUID id) {
        PurchaseOrder po = orders.lockByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Purchase order"));
        if (po.getStatus() != PurchaseOrderStatus.SENT && po.getStatus() != PurchaseOrderStatus.PARTIALLY_RECEIVED) {
            throw BusinessException.conflict("NOT_RECEIVABLE", "Goods can only be received against a SENT or PARTIALLY_RECEIVED order (status is " + po.getStatus() + ")");
        }
        return toReceivable(po);
    }

    @Transactional
    public void recordReceiving(UUID id, boolean complete) {
        PurchaseOrder po = load(id);
        PurchaseOrderStatus from = po.getStatus();
        PurchaseOrderStatus to = complete ? PurchaseOrderStatus.FULLY_RECEIVED : PurchaseOrderStatus.PARTIALLY_RECEIVED;
        po.transitionTo(to);
        log(po, from, to, complete ? "All ordered goods received" : "Goods partially received");
    }

    // ---------- invoicing API (callers authorize their own use case) ----------

    public record InvoiceableLine(UUID id, int lineNo, String sku, String description, java.math.BigDecimal ordered, java.math.BigDecimal unitPrice, java.math.BigDecimal taxRate) {}
    public record InvoiceableOrder(UUID id, String number, UUID supplierId, String currency, PurchaseOrderStatus status, List<InvoiceableLine> lines) {
        /** An order can be invoiced once it has been sent to the supplier (and was not cancelled). */
        public boolean canBeInvoiced() { return INVOICEABLE.contains(status); }
        public void requireInvoiceable() {
            if (!canBeInvoiced()) throw BusinessException.conflict("NOT_INVOICEABLE", "Only orders that were sent to the supplier can be invoiced (status is " + status + ")");
        }
    }

    private static final Set<PurchaseOrderStatus> INVOICEABLE = java.util.EnumSet.of(PurchaseOrderStatus.SENT, PurchaseOrderStatus.PARTIALLY_RECEIVED,
            PurchaseOrderStatus.FULLY_RECEIVED, PurchaseOrderStatus.CLOSED);

    /** Read-only view of an order for matching; check {@link InvoiceableOrder#requireInvoiceable()} before creating invoices. */
    @Transactional(readOnly = true)
    public InvoiceableOrder invoiceable(UUID id) { return toInvoiceable(load(id)); }

    /** Same, but locks the order row so concurrent matching/invoicing of one order serializes. */
    @Transactional
    public InvoiceableOrder lockForInvoicing(UUID id) {
        InvoiceableOrder o = toInvoiceable(orders.lockByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Purchase order")));
        o.requireInvoiceable();
        return o;
    }

    @Transactional(readOnly = true)
    public Map<UUID, String> numbers(Collection<UUID> ids) {
        if (ids.isEmpty()) return Map.of();
        return orders.findByTenantIdAndIdIn(TenantContext.requireTenantId(), ids).stream().collect(Collectors.toMap(PurchaseOrder::getId, PurchaseOrder::getNumber));
    }

    private static InvoiceableOrder toInvoiceable(PurchaseOrder po) {
        return new InvoiceableOrder(po.getId(), po.getNumber(), po.getSupplierId(), po.getCurrency(), po.getStatus(),
                po.getLines().stream().map(l -> new InvoiceableLine(l.getId(), l.getLineNo(), l.getSku(), l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getTaxRate())).toList());
    }

    private static ReceivableOrder toReceivable(PurchaseOrder po) {
        return new ReceivableOrder(po.getId(), po.getNumber(), po.getSupplierId(), po.getStatus(),
                po.getLines().stream().map(l -> new ReceivableLine(l.getId(), l.getLineNo(), l.getSku(), l.getDescription(), l.getQuantity(), l.getUnitPrice())).toList());
    }

    // ---------- helpers ----------

    private void transition(PurchaseOrder po, PurchaseOrderStatus target, String comment, String auditAction) {
        PurchaseOrderStatus from = po.getStatus();
        po.transitionTo(target);
        log(po, from, target, comment);
        audit.record(po.getTenantId(), TenantContext.currentUserId(), auditAction, "PurchaseOrder", po.getId(),
                Map.of("status", from.name()), Map.of("status", target.name()));
    }

    private PurchaseOrder load(UUID id) {
        return orders.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Purchase order"));
    }

    private void log(PurchaseOrder po, PurchaseOrderStatus from, PurchaseOrderStatus to, String comment) {
        history.save(new HistoryEntry(po.getTenantId(), TYPE, po.getId(), from == null ? null : from.name(), to.name(), TenantContext.currentUserId(), comment));
    }

    private static List<PurchaseOrderLine.Input> lineInputs(PurchaseOrderRequest r) {
        return r.lines().stream().map(l -> new PurchaseOrderLine.Input(l.description(), l.sku(), l.quantity(), l.unitPrice(), l.taxRate())).toList();
    }

    private Page<PurchaseOrderSummary> summaries(Page<PurchaseOrder> page) {
        Map<UUID, String> names = suppliers.names(page.getContent().stream().map(PurchaseOrder::getSupplierId).collect(Collectors.toSet()));
        return page.map(p -> summary(p, names));
    }

    private static PurchaseOrderSummary summary(PurchaseOrder p, Map<UUID, String> names) {
        return new PurchaseOrderSummary(p.getId(), p.getNumber(), p.getSupplierId(), names.get(p.getSupplierId()), p.getStatus(), p.getOrderDate(),
                p.getExpectedDeliveryDate(), p.getGrandTotal(), p.getCurrency());
    }

    private PurchaseOrderView view(PurchaseOrder p) {
        String supplier = suppliers.names(List.of(p.getSupplierId())).get(p.getSupplierId());
        return new PurchaseOrderView(p.getId(), p.getNumber(), p.getSupplierId(), supplier, p.getRequisitionId(), p.getStatus(), p.getOrderDate(),
                p.getExpectedDeliveryDate(), p.getDeliveryAddress(), p.getCurrency(), p.getPaymentTerms(), p.getSubtotal(), p.getTaxTotal(), p.getGrandTotal(),
                p.getCreatedBy(), p.getSentAt(),
                p.getLines().stream().map(l -> new PoLineView(l.getId(), l.getLineNo(), l.getDescription(), l.getSku(), l.getQuantity(), l.getUnitPrice(), l.getTaxRate(),
                        l.getLineSubtotal(), l.getLineTax(), l.getLineTotal())).toList(), p.getCreatedAt(), p.getUpdatedAt(), p.getDepartment());
    }
}
