package com.orbis.invoice;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.DocumentNumbers;
import com.orbis.identity.UserDirectory;
import com.orbis.invoice.InvoiceDtos.*;
import com.orbis.organization.OrganizationSettings;
import com.orbis.procurement.PurchaseOrderService;
import com.orbis.procurement.PurchaseOrderService.InvoiceableLine;
import com.orbis.procurement.PurchaseOrderService.InvoiceableOrder;
import com.orbis.receiving.GoodsReceiptService;
import com.orbis.supplier.SupplierService;
import com.orbis.tenancy.TenantContext;
import com.orbis.workflow.WorkflowEntity;
import com.orbis.workflow.WorkflowOutcome;
import com.orbis.workflow.WorkflowService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplier invoices and three-way matching (purchase order x goods receipts x invoice).
 * Every invoice line refers to a purchase-order line; the matching compares quantity against what was actually
 * accepted into the warehouse (minus what other invoices already claimed), unit price against the order within
 * the organization's tolerance, tax rate against the order and the supplier's declared total against the sum of lines.
 */
@Service
public class InvoiceService {
    private static final String TYPE = "INVOICE";
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final InvoiceRepository invoices;
    private final InvoiceExceptionRepository exceptions;
    private final InvoiceHistoryRepository history;
    private final PurchaseOrderService orders;
    private final GoodsReceiptService receipts;
    private final SupplierService suppliers;
    private final WorkflowService workflow;
    private final DocumentNumbers numbers;
    private final UserDirectory users;
    private final OrganizationSettings org;
    private final AuditService audit;
    private final com.orbis.notification.NotificationService notifications;
    private final CreditNoteRepository creditNotes;

    public InvoiceService(InvoiceRepository invoices, InvoiceExceptionRepository exceptions, InvoiceHistoryRepository history, PurchaseOrderService orders,
                          GoodsReceiptService receipts, SupplierService suppliers, WorkflowService workflow, DocumentNumbers numbers, UserDirectory users,
                          OrganizationSettings org, AuditService audit, com.orbis.notification.NotificationService notifications,
                          CreditNoteRepository creditNotes) {
        this.invoices = invoices;
        this.exceptions = exceptions;
        this.history = history;
        this.orders = orders;
        this.receipts = receipts;
        this.suppliers = suppliers;
        this.workflow = workflow;
        this.numbers = numbers;
        this.users = users;
        this.org = org;
        this.audit = audit;
        this.notifications = notifications;
        this.creditNotes = creditNotes;
    }

    // ---------- commands ----------

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public InvoiceView create(InvoiceRequest r) {
        UUID tid = TenantContext.requireTenantId();
        InvoiceableOrder po = orders.invoiceable(r.purchaseOrderId());
        po.requireInvoiceable();
        List<Invoice.LineInput> lines = validate(r, po);
        requireNumberFree(tid, po.supplierId(), r.supplierInvoiceNumber(), null);
        Invoice inv = new Invoice(tid, numbers.yearly(tid, "INV"), po.supplierId(), po.id(), po.currency(), TenantContext.currentUserId());
        inv.apply(r.supplierInvoiceNumber(), r.invoiceDate(), r.dueDate(), r.declaredTotal(), blankToNull(r.notes()), lines);
        invoices.save(inv);
        log(inv, null, InvoiceStatus.DRAFT, "Created");
        audit.record(tid, TenantContext.currentUserId(), "INVOICE_CREATED", "Invoice", inv.getId(), null,
                Map.of("number", inv.getNumber(), "supplierInvoiceNumber", inv.getSupplierInvoiceNumber(), "total", inv.getGrandTotal(), "purchaseOrder", po.number()));
        return view(inv);
    }

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public InvoiceView update(UUID id, InvoiceRequest r) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = load(id);
        if (!inv.getStatus().editable()) throw BusinessException.conflict("NOT_EDITABLE", "An invoice in status " + inv.getStatus() + " can no longer be edited");
        if (!inv.getPurchaseOrderId().equals(r.purchaseOrderId())) throw BusinessException.rule("PO_CHANGE_NOT_ALLOWED", "The purchase order of an invoice cannot be changed");
        InvoiceableOrder po = orders.invoiceable(inv.getPurchaseOrderId());
        po.requireInvoiceable();
        List<Invoice.LineInput> lines = validate(r, po);
        requireNumberFree(tid, po.supplierId(), r.supplierInvoiceNumber(), inv.getId());
        inv.apply(r.supplierInvoiceNumber(), r.invoiceDate(), r.dueDate(), r.declaredTotal(), blankToNull(r.notes()), lines);
        // Content changed: earlier matching results (and any overrides granted for them) no longer apply.
        exceptions.deleteByTenantIdAndInvoiceId(tid, inv.getId());
        if (inv.getStatus() == InvoiceStatus.MATCH_EXCEPTION) {
            inv.transitionTo(InvoiceStatus.DRAFT);
            log(inv, InvoiceStatus.MATCH_EXCEPTION, InvoiceStatus.DRAFT, "Edited after match exceptions; overrides cleared");
        }
        audit.record(tid, TenantContext.currentUserId(), "INVOICE_UPDATED", "Invoice", inv.getId(), null, Map.of("number", inv.getNumber(), "total", inv.getGrandTotal()));
        return view(inv);
    }

    /** Runs three-way matching. Clean invoices go into approval; invoices with discrepancies stop in MATCH_EXCEPTION. */
    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public InvoiceView submit(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = load(id);
        if (!inv.getStatus().editable()) throw BusinessException.conflict("NOT_SUBMITTABLE", "An invoice in status " + inv.getStatus() + " cannot be submitted");
        // Serialize with other invoices (and receipts) of the same order so two invoices cannot both claim the same goods.
        InvoiceableOrder po = orders.lockForInvoicing(inv.getPurchaseOrderId());
        Evaluation ev = evaluate(tid, inv, po);
        reconcile(tid, inv, ev.findings());
        InvoiceStatus from = inv.getStatus();
        long open = exceptions.countByTenantIdAndInvoiceIdAndStatus(tid, inv.getId(), ExceptionStatus.OPEN);
        if (open > 0) {
            if (from == InvoiceStatus.DRAFT) {
                inv.transitionTo(InvoiceStatus.MATCH_EXCEPTION);
                log(inv, from, InvoiceStatus.MATCH_EXCEPTION, open + " match exception(s) found");
            }
            notifications.notifyRole(tid, com.orbis.identity.Role.FINANCE_MANAGER, "INVOICE_EXCEPTION", "Match exceptions: " + inv.getNumber(),
                    "Invoice " + inv.getNumber() + " (" + inv.getSupplierInvoiceNumber() + ") has " + open + " open three-way match exception(s).", "INVOICE", inv.getId());
            audit.record(tid, TenantContext.currentUserId(), "INVOICE_MATCH_EXCEPTIONS", "Invoice", inv.getId(), null, Map.of("number", inv.getNumber(), "open", open));
        } else {
            inv.transitionTo(InvoiceStatus.PENDING_APPROVAL);
            workflow.start(WorkflowEntity.INVOICE, inv.getId(), inv.getNumber(), inv.getGrandTotal(), inv.getCurrency());
            log(inv, from, InvoiceStatus.PENDING_APPROVAL, "Matched and submitted for approval");
            audit.record(tid, TenantContext.currentUserId(), "INVOICE_SUBMITTED", "Invoice", inv.getId(), null, Map.of("number", inv.getNumber(), "total", inv.getGrandTotal()));
        }
        return view(inv);
    }

    /** A finance manager accepts a discrepancy with a written reason; the invoice must then be submitted again. */
    @PreAuthorize("hasAuthority('INVOICE_OVERRIDE')")
    @Transactional
    public InvoiceView overrideException(UUID invoiceId, UUID exceptionId, String note) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = load(invoiceId);
        if (inv.getStatus() != InvoiceStatus.MATCH_EXCEPTION) throw BusinessException.conflict("NOT_IN_EXCEPTION", "The invoice has no open match exceptions");
        if (inv.getCreatedBy().equals(TenantContext.currentUserId()) && org.segregationOfDuties(tid)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SEGREGATION_OF_DUTIES", "You cannot override exceptions on an invoice you created");
        }
        InvoiceException ex = exceptions.findByIdAndTenantIdAndInvoiceId(exceptionId, tid, invoiceId).orElseThrow(() -> BusinessException.notFound("Exception"));
        if (ex.getStatus() != ExceptionStatus.OPEN) throw BusinessException.conflict("NOT_OPEN", "This exception is already " + ex.getStatus());
        ex.override(TenantContext.currentUserId(), note.trim());
        audit.record(tid, TenantContext.currentUserId(), "INVOICE_EXCEPTION_OVERRIDDEN", "Invoice", inv.getId(), null,
                Map.of("code", ex.getCode(), "message", ex.getMessage(), "reason", note.trim()));
        return view(inv);
    }

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InvoiceView decide(UUID id, String action, String comment) {
        Invoice inv = load(id);
        workflow.decideForEntity(WorkflowEntity.INVOICE, inv.getId(), action, comment);
        return view(inv);
    }

    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public InvoiceView pay(UUID id, PaymentRequest r) {
        Invoice inv = load(id);
        if (inv.getStatus() != InvoiceStatus.APPROVED) throw BusinessException.conflict("NOT_PAYABLE", "Only approved invoices can be paid (status is " + inv.getStatus() + ")");
        LocalDate paidAt = r.paidAt() != null ? r.paidAt() : LocalDate.now(ZoneOffset.UTC);
        if (paidAt.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw BusinessException.rule("PAYMENT_DATE_IN_FUTURE", "The payment date cannot be in the future");
        InvoiceStatus from = inv.getStatus();
        inv.markPaid(r.paymentReference().trim(), paidAt);
        log(inv, from, InvoiceStatus.PAID, "Paid, reference " + inv.getPaymentReference());
        audit.record(inv.getTenantId(), TenantContext.currentUserId(), "INVOICE_PAID", "Invoice", inv.getId(), Map.of("status", from.name()),
                Map.of("status", "PAID", "reference", inv.getPaymentReference(), "total", inv.getGrandTotal()));
        return view(inv);
    }

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public InvoiceView cancel(UUID id) {
        Invoice inv = load(id);
        InvoiceStatus from = inv.getStatus();
        if (from == InvoiceStatus.APPROVED || from == InvoiceStatus.PAID) {
            throw BusinessException.conflict("NOT_CANCELLABLE", "An approved invoice cannot be cancelled; book a credit note instead");
        }
        if (from == InvoiceStatus.PENDING_APPROVAL) workflow.cancel(WorkflowEntity.INVOICE, inv.getId());
        inv.transitionTo(InvoiceStatus.CANCELLED);
        log(inv, from, InvoiceStatus.CANCELLED, "Cancelled");
        audit.record(inv.getTenantId(), TenantContext.currentUserId(), "INVOICE_CANCELLED", "Invoice", inv.getId(), Map.of("status", from.name()), Map.of("status", "CANCELLED"));
        return view(inv);
    }

    // ---------- queries ----------

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public InvoiceView get(UUID id) { return view(load(id)); }

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public Page<InvoiceSummary> list(String q, InvoiceStatus status, UUID supplierId, UUID purchaseOrderId, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        Page<Invoice> page = invoices.search(tid, status == null ? "" : status.name(), supplierId == null ? "" : supplierId.toString(),
                purchaseOrderId == null ? "" : purchaseOrderId.toString(), q == null || q.isBlank() ? "" : com.orbis.common.PageRequests.like(q), pageable);
        Map<UUID, String> sup = suppliers.names(page.getContent().stream().map(Invoice::getSupplierId).collect(Collectors.toSet()));
        Map<UUID, String> po = orders.numbers(page.getContent().stream().map(Invoice::getPurchaseOrderId).collect(Collectors.toSet()));
        return page.map(i -> new InvoiceSummary(i.getId(), i.getNumber(), i.getSupplierId(), sup.get(i.getSupplierId()), po.get(i.getPurchaseOrderId()),
                i.getSupplierInvoiceNumber(), i.getInvoiceDate(), i.getDueDate(), i.getCurrency(), i.getGrandTotal(), i.getStatus(), i.getCreatedAt()));
    }

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public List<HistoryView> history(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = load(id);
        List<InvoiceHistoryEntry> list = history.findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(tid, TYPE, inv.getId());
        Map<UUID, String> names = users.names(tid, list.stream().map(InvoiceHistoryEntry::getUserId).collect(Collectors.toSet()));
        return list.stream().map(h -> new HistoryView(h.getFromStatus(), h.getToStatus(), h.getUserId(), names.get(h.getUserId()), h.getComment(), h.getCreatedAt())).toList();
    }

    /** The live three-way comparison; reads only, never changes the invoice. */
    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public MatchView match(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = load(id);
        Evaluation ev = evaluate(tid, inv, orders.invoiceable(inv.getPurchaseOrderId()));
        List<InvoiceException> stored = exceptions.findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(tid, inv.getId());
        Set<String> overridden = stored.stream().filter(e -> e.getStatus() == ExceptionStatus.OVERRIDDEN).map(InvoiceException::key).collect(Collectors.toSet());
        boolean matched = ev.findings().stream().allMatch(f -> overridden.contains(f.key()));
        return new MatchView(inv.getId(), ev.tolerance(), inv.getGrandTotal(), inv.getDeclaredTotal(), matched, ev.lines(), exceptionViews(tid, stored));
    }

    // ---------- attachments support ----------

    @Transactional(readOnly = true)
    public void requireExists(UUID id) { load(id); }

    // ---------- workflow outcomes ----------

    @EventListener
    void onWorkflowOutcome(WorkflowOutcome e) {
        if (e.type() != WorkflowEntity.INVOICE) return;
        Invoice inv = load(e.entityId());
        InvoiceStatus from = inv.getStatus();
        switch (e.kind()) {
            case STEP_APPROVED -> log(inv, from, from, "Approval step completed");
            case APPROVED -> {
                inv.transitionTo(InvoiceStatus.APPROVED);
                log(inv, from, InvoiceStatus.APPROVED, "Approved");
                audit.record(inv.getTenantId(), e.actorId(), "INVOICE_APPROVED", "Invoice", inv.getId(), Map.of("status", from.name()),
                        Map.of("status", "APPROVED", "total", inv.getGrandTotal()));
            }
            case REJECTED -> { inv.transitionTo(InvoiceStatus.DRAFT); log(inv, from, InvoiceStatus.DRAFT, "Approval rejected: " + e.comment()); }
            case INFO_REQUESTED -> { inv.transitionTo(InvoiceStatus.DRAFT); log(inv, from, InvoiceStatus.DRAFT, "More information requested: " + e.comment()); }
        }
    }

    // ---------- matching ----------

    private record Finding(String code, UUID poLineId, String message) {
        String key() { return code + ":" + poLineId; }
    }

    private record Evaluation(BigDecimal tolerance, List<MatchLine> lines, List<Finding> findings) {}

    private Evaluation evaluate(UUID tid, Invoice inv, InvoiceableOrder po) {
        Map<UUID, InvoiceableLine> poLines = po.lines().stream().collect(Collectors.toMap(InvoiceableLine::id, l -> l));
        List<UUID> ids = inv.getLines().stream().map(InvoiceLine::getPoLineId).toList();
        Map<UUID, BigDecimal> received = receipts.acceptedQuantities(ids);
        Map<UUID, BigDecimal> others = new HashMap<>();
        if (!ids.isEmpty()) for (Object[] row : invoices.invoicedByOthers(tid, inv.getId(), ids)) others.put((UUID) row[0], (BigDecimal) row[1]);
        BigDecimal tolerance = org.priceTolerancePercent(tid);

        List<MatchLine> lines = new ArrayList<>();
        List<Finding> findings = new ArrayList<>();
        for (InvoiceLine l : inv.getLines()) {
            InvoiceableLine p = poLines.get(l.getPoLineId());
            BigDecimal rec = received.getOrDefault(l.getPoLineId(), BigDecimal.ZERO);
            BigDecimal other = others.getOrDefault(l.getPoLineId(), BigDecimal.ZERO);
            BigDecimal available = rec.subtract(other);
            BigDecimal variance = variancePercent(p.unitPrice(), l.getUnitPrice());
            boolean priceOk = variance.abs().compareTo(tolerance) <= 0;
            lines.add(new MatchLine(p.id(), p.lineNo(), p.sku(), p.description(), p.ordered(), rec, other, l.getQuantity(), p.unitPrice(), l.getUnitPrice(),
                    variance, priceOk, p.taxRate(), l.getTaxRate()));

            if (rec.signum() <= 0) {
                findings.add(new Finding("NO_RECEIPT", p.id(), "Line " + p.lineNo() + ": no goods have been received for this item"));
            } else if (l.getQuantity().compareTo(available) > 0) {
                findings.add(new Finding("QUANTITY_EXCEEDS_RECEIVED", p.id(), "Line " + p.lineNo() + ": invoiced " + plain(l.getQuantity()) + " but only "
                        + plain(available.max(BigDecimal.ZERO)) + " of the " + plain(rec) + " received are not yet invoiced"));
            }
            if (!priceOk) {
                findings.add(new Finding("PRICE_VARIANCE", p.id(), "Line " + p.lineNo() + ": unit price " + plain(l.getUnitPrice()) + " differs from the order price "
                        + plain(p.unitPrice()) + " by " + variance.setScale(2, RoundingMode.HALF_UP).toPlainString() + "% (tolerance " + tolerance.toPlainString() + "%)"));
            }
            if (l.getTaxRate().compareTo(p.taxRate()) != 0) {
                findings.add(new Finding("TAX_RATE_MISMATCH", p.id(), "Line " + p.lineNo() + ": tax rate " + plain(l.getTaxRate()) + "% differs from the order's "
                        + plain(p.taxRate()) + "%"));
            }
        }
        if (inv.getDeclaredTotal() != null && inv.getDeclaredTotal().compareTo(inv.getGrandTotal()) != 0) {
            findings.add(new Finding("TOTAL_MISMATCH", null, "The invoice states a total of " + inv.getDeclaredTotal().toPlainString() + " but its lines add up to "
                    + inv.getGrandTotal().toPlainString()));
        }
        return new Evaluation(tolerance, lines, findings);
    }

    /** Persists findings idempotently: overrides survive re-matching, exceptions that no longer apply are closed. */
    private void reconcile(UUID tid, Invoice inv, List<Finding> findings) {
        List<InvoiceException> existing = exceptions.findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(tid, inv.getId());
        Map<String, InvoiceException> live = new HashMap<>();
        existing.stream().filter(e -> e.getStatus() != ExceptionStatus.RESOLVED).forEach(e -> live.put(e.key(), e));
        Set<String> found = new HashSet<>();
        for (Finding f : findings) {
            found.add(f.key());
            InvoiceException ex = live.get(f.key());
            if (ex == null) exceptions.save(new InvoiceException(tid, inv.getId(), f.code(), f.poLineId(), f.message()));
            else if (ex.getStatus() == ExceptionStatus.OPEN) ex.updateMessage(f.message());
        }
        live.values().stream().filter(e -> e.getStatus() == ExceptionStatus.OPEN && !found.contains(e.key())).forEach(InvoiceException::autoResolve);
        exceptions.flush();
    }

    private static BigDecimal variancePercent(BigDecimal poPrice, BigDecimal invoicePrice) {
        if (poPrice.signum() == 0) return invoicePrice.signum() == 0 ? BigDecimal.ZERO : HUNDRED;
        return invoicePrice.subtract(poPrice).multiply(HUNDRED).divide(poPrice, 4, RoundingMode.HALF_UP);
    }

    private static String plain(BigDecimal v) { return v.stripTrailingZeros().toPlainString(); }

    // ---------- helpers ----------

    private List<Invoice.LineInput> validate(InvoiceRequest r, InvoiceableOrder po) {
        if (r.dueDate().isBefore(r.invoiceDate())) throw BusinessException.rule("DUE_DATE_BEFORE_INVOICE_DATE", "The due date cannot be before the invoice date");
        if (r.invoiceDate().isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw BusinessException.rule("INVOICE_DATE_IN_FUTURE", "The invoice date cannot be in the future");
        Map<UUID, InvoiceableLine> poLines = po.lines().stream().collect(Collectors.toMap(InvoiceableLine::id, l -> l));
        Set<UUID> seen = new HashSet<>();
        List<Invoice.LineInput> out = new ArrayList<>();
        for (LineRequest l : r.lines()) {
            InvoiceableLine p = poLines.get(l.poLineId());
            if (p == null) throw BusinessException.rule("LINE_NOT_ON_ORDER", "Line " + l.poLineId() + " does not belong to order " + po.number());
            if (!seen.add(l.poLineId())) throw BusinessException.rule("DUPLICATE_LINE", "Order line " + p.lineNo() + " appears twice on the invoice");
            String description = l.description() == null || l.description().isBlank() ? p.description() : l.description().trim();
            out.add(new Invoice.LineInput(l.poLineId(), description, l.quantity(), l.unitPrice(), l.taxRate()));
        }
        return out;
    }

    private void requireNumberFree(UUID tid, UUID supplierId, String supplierInvoiceNumber, UUID selfId) {
        UUID self = selfId == null ? new UUID(0, 0) : selfId;
        if (invoices.existsByTenantIdAndSupplierIdAndSupplierInvoiceKeyAndStatusNotAndIdNot(tid, supplierId, Invoice.keyOf(supplierInvoiceNumber), InvoiceStatus.CANCELLED, self)) {
            throw BusinessException.conflict("DUPLICATE_INVOICE", "This supplier already has an invoice numbered " + supplierInvoiceNumber.trim());
        }
    }

    private Invoice load(UUID id) {
        return invoices.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Invoice"));
    }

    private void log(Invoice inv, InvoiceStatus from, InvoiceStatus to, String comment) {
        history.save(new InvoiceHistoryEntry(inv.getTenantId(), inv.getId(), from == null ? null : from.name(), to.name(), TenantContext.currentUserId(), comment));
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private List<ExceptionView> exceptionViews(UUID tid, List<InvoiceException> list) {
        Map<UUID, String> names = users.names(tid, list.stream().map(InvoiceException::getResolvedBy).filter(Objects::nonNull).collect(Collectors.toSet()));
        return list.stream().map(e -> new ExceptionView(e.getId(), e.getCode(), e.getPoLineId(), e.getMessage(), e.getStatus(), e.getResolvedBy(),
                e.getResolvedBy() == null ? null : names.get(e.getResolvedBy()), e.getResolutionNote(), e.getResolvedAt())).toList();
    }

    private InvoiceView view(Invoice inv) {
        UUID tid = inv.getTenantId();
        InvoiceableOrder po = orders.invoiceable(inv.getPurchaseOrderId());
        Map<UUID, InvoiceableLine> poLines = po.lines().stream().collect(Collectors.toMap(InvoiceableLine::id, l -> l));
        List<InvoiceException> stored = exceptions.findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(tid, inv.getId());
        long open = stored.stream().filter(e -> e.getStatus() == ExceptionStatus.OPEN).count();
        String createdBy = users.names(tid, List.of(inv.getCreatedBy())).get(inv.getCreatedBy());
        BigDecimal credited = creditNotes.approvedTotal(tid, inv.getId());
        List<LineView> lines = inv.getLines().stream().map(l -> {
            InvoiceableLine p = poLines.get(l.getPoLineId());
            return new LineView(l.getId(), l.getLineNo(), l.getPoLineId(), p.lineNo(), p.sku(), l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getTaxRate(),
                    l.getLineSubtotal(), l.getLineTax(), l.getLineTotal());
        }).toList();
        return new InvoiceView(inv.getId(), inv.getNumber(), inv.getSupplierId(), suppliers.names(List.of(inv.getSupplierId())).get(inv.getSupplierId()), po.id(), po.number(),
                inv.getSupplierInvoiceNumber(), inv.getInvoiceDate(), inv.getDueDate(), inv.getCurrency(), inv.getSubtotal(), inv.getTaxTotal(), inv.getGrandTotal(),
                inv.getDeclaredTotal(), inv.getStatus(), inv.getNotes(), inv.getCreatedBy(), createdBy, inv.getPaymentReference(), inv.getPaidAt(), credited,
                inv.getGrandTotal().subtract(credited), open, lines,
                exceptionViews(tid, stored), inv.getCreatedAt());
    }
}
