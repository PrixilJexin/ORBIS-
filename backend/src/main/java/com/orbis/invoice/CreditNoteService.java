package com.orbis.invoice;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.DocumentNumbers;
import com.orbis.identity.Role;
import com.orbis.identity.UserDirectory;
import com.orbis.invoice.CreditNoteDtos.*;
import com.orbis.invoice.InvoiceDtos.HistoryView;
import com.orbis.notification.NotificationService;
import com.orbis.organization.OrganizationSettings;
import com.orbis.supplier.SupplierService;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Supplier credit notes against approved or paid invoices. A credit note is purely financial: it lowers what the
 * organization owes (or gets back) and never changes three-way matching quantities. The net amount credited per
 * invoice line, over all credit notes that are in approval, approved or settled, can never exceed that line's net amount.
 * Credit notes are approved in one step by a finance manager (INVOICE_OVERRIDE); with segregation of duties that
 * cannot be the person who entered it.
 */
@Service
public class CreditNoteService {
    private static final String TYPE = "CREDIT_NOTE";

    private final CreditNoteRepository notes;
    private final InvoiceRepository invoices;
    private final InvoiceHistoryRepository history;
    private final SupplierService suppliers;
    private final DocumentNumbers numbers;
    private final UserDirectory users;
    private final OrganizationSettings org;
    private final AuditService audit;
    private final NotificationService notifications;

    public CreditNoteService(CreditNoteRepository notes, InvoiceRepository invoices, InvoiceHistoryRepository history, SupplierService suppliers,
                             DocumentNumbers numbers, UserDirectory users, OrganizationSettings org, AuditService audit, NotificationService notifications) {
        this.notes = notes;
        this.invoices = invoices;
        this.history = history;
        this.suppliers = suppliers;
        this.numbers = numbers;
        this.users = users;
        this.org = org;
        this.audit = audit;
        this.notifications = notifications;
    }

    // ---------- commands ----------

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public CreditNoteView create(CreditNoteRequest r) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = lockInvoice(r.invoiceId());
        requireCreditable(inv);
        List<CreditNote.LineInput> lines = validate(r, inv, null);
        requireNumberFree(tid, inv.getSupplierId(), r.supplierCreditNumber(), null);
        CreditNote cn = new CreditNote(tid, numbers.yearly(tid, "CN"), inv, TenantContext.currentUserId());
        cn.apply(r.supplierCreditNumber(), r.creditDate(), r.reason(), blankToNull(r.notes()), lines);
        notes.save(cn);
        log(cn, null, CreditNoteStatus.DRAFT, "Created");
        audit.record(tid, TenantContext.currentUserId(), "CREDIT_NOTE_CREATED", "CreditNote", cn.getId(), null,
                Map.of("number", cn.getNumber(), "invoice", inv.getNumber(), "supplierCreditNumber", cn.getSupplierCreditNumber(), "total", cn.getGrandTotal()));
        return view(cn);
    }

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public CreditNoteView update(UUID id, CreditNoteRequest r) {
        UUID tid = TenantContext.requireTenantId();
        CreditNote cn = load(id);
        if (cn.getStatus() != CreditNoteStatus.DRAFT) throw BusinessException.conflict("NOT_EDITABLE", "A credit note in status " + cn.getStatus() + " can no longer be edited");
        if (!cn.getInvoiceId().equals(r.invoiceId())) throw BusinessException.rule("INVOICE_CHANGE_NOT_ALLOWED", "The invoice of a credit note cannot be changed");
        Invoice inv = lockInvoice(cn.getInvoiceId());
        List<CreditNote.LineInput> lines = validate(r, inv, cn.getId());
        requireNumberFree(tid, inv.getSupplierId(), r.supplierCreditNumber(), cn.getId());
        cn.apply(r.supplierCreditNumber(), r.creditDate(), r.reason(), blankToNull(r.notes()), lines);
        audit.record(tid, TenantContext.currentUserId(), "CREDIT_NOTE_UPDATED", "CreditNote", cn.getId(), null, Map.of("number", cn.getNumber(), "total", cn.getGrandTotal()));
        return view(cn);
    }

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public CreditNoteView submit(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        CreditNote cn = load(id);
        if (cn.getStatus() != CreditNoteStatus.DRAFT) throw BusinessException.conflict("NOT_SUBMITTABLE", "A credit note in status " + cn.getStatus() + " cannot be submitted");
        // Lock the invoice so two credit notes submitted at once cannot together exceed what was invoiced.
        Invoice inv = lockInvoice(cn.getInvoiceId());
        requireCreditable(inv);
        requireWithinRemaining(tid, inv, cn.getId(), cn.getLines().stream()
                .collect(Collectors.toMap(CreditNoteLine::getInvoiceLineId, CreditNoteLine::getLineSubtotal, BigDecimal::add)));
        cn.transitionTo(CreditNoteStatus.PENDING_APPROVAL);
        log(cn, CreditNoteStatus.DRAFT, CreditNoteStatus.PENDING_APPROVAL, "Submitted for approval");
        notifications.notifyRole(tid, Role.FINANCE_MANAGER, "CREDIT_NOTE_APPROVAL", "Credit note to approve: " + cn.getNumber(),
                "Credit note " + cn.getNumber() + " (" + cn.getSupplierCreditNumber() + ") of " + cn.getGrandTotal().toPlainString() + " " + cn.getCurrency()
                        + " against invoice " + inv.getNumber() + " is waiting for approval.", TYPE, cn.getId());
        audit.record(tid, TenantContext.currentUserId(), "CREDIT_NOTE_SUBMITTED", "CreditNote", cn.getId(), null, Map.of("number", cn.getNumber(), "total", cn.getGrandTotal()));
        return view(cn);
    }

    /** approve: PENDING_APPROVAL to APPROVED; reject: back to DRAFT with the reason. */
    @PreAuthorize("hasAuthority('INVOICE_OVERRIDE')")
    @Transactional
    public CreditNoteView decide(UUID id, boolean approve, String comment) {
        UUID tid = TenantContext.requireTenantId();
        UUID me = TenantContext.currentUserId();
        CreditNote cn = load(id);
        if (cn.getStatus() != CreditNoteStatus.PENDING_APPROVAL) throw BusinessException.conflict("NOT_PENDING", "The credit note is not waiting for approval (status is " + cn.getStatus() + ")");
        if (cn.getCreatedBy().equals(me) && org.segregationOfDuties(tid)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "SEGREGATION_OF_DUTIES", "You cannot decide on a credit note you entered");
        }
        String c = blankToNull(comment);
        if (!approve && c == null) throw BusinessException.rule("COMMENT_REQUIRED", "Give a reason when rejecting a credit note");
        CreditNoteStatus target = approve ? CreditNoteStatus.APPROVED : CreditNoteStatus.DRAFT;
        cn.decide(target, me, c);
        log(cn, CreditNoteStatus.PENDING_APPROVAL, target, approve ? (c == null ? "Approved" : "Approved: " + c) : "Rejected: " + c);
        audit.record(tid, me, approve ? "CREDIT_NOTE_APPROVED" : "CREDIT_NOTE_REJECTED", "CreditNote", cn.getId(), Map.of("status", "PENDING_APPROVAL"),
                c == null ? Map.of("status", target.name()) : Map.of("status", target.name(), "comment", c));
        notifications.notifyUser(tid, cn.getCreatedBy(), approve ? "CREDIT_NOTE_APPROVED" : "CREDIT_NOTE_REJECTED",
                "Credit note " + cn.getNumber() + (approve ? " approved" : " rejected"),
                approve ? "Credit note " + cn.getNumber() + " was approved." : "Credit note " + cn.getNumber() + " was rejected: " + c, TYPE, cn.getId());
        return view(cn);
    }

    /** Records that the credit was received as a refund or offset against a payment. */
    @PreAuthorize("hasAuthority('INVOICE_PAY')")
    @Transactional
    public CreditNoteView settle(UUID id, SettleRequest r) {
        CreditNote cn = load(id);
        if (cn.getStatus() != CreditNoteStatus.APPROVED) throw BusinessException.conflict("NOT_SETTLEABLE", "Only approved credit notes can be settled (status is " + cn.getStatus() + ")");
        LocalDate at = r.settledAt() != null ? r.settledAt() : LocalDate.now(ZoneOffset.UTC);
        if (at.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw BusinessException.rule("SETTLEMENT_DATE_IN_FUTURE", "The settlement date cannot be in the future");
        cn.settle(r.settlementReference().trim(), at);
        log(cn, CreditNoteStatus.APPROVED, CreditNoteStatus.SETTLED, "Settled, reference " + cn.getSettlementReference());
        audit.record(cn.getTenantId(), TenantContext.currentUserId(), "CREDIT_NOTE_SETTLED", "CreditNote", cn.getId(), Map.of("status", "APPROVED"),
                Map.of("status", "SETTLED", "reference", cn.getSettlementReference(), "total", cn.getGrandTotal()));
        return view(cn);
    }

    @PreAuthorize("hasAuthority('INVOICE_WRITE')")
    @Transactional
    public CreditNoteView cancel(UUID id) {
        CreditNote cn = load(id);
        CreditNoteStatus from = cn.getStatus();
        if (from == CreditNoteStatus.APPROVED || from == CreditNoteStatus.SETTLED) {
            throw BusinessException.conflict("NOT_CANCELLABLE", "An approved credit note cannot be cancelled");
        }
        cn.transitionTo(CreditNoteStatus.CANCELLED);
        log(cn, from, CreditNoteStatus.CANCELLED, "Cancelled");
        audit.record(cn.getTenantId(), TenantContext.currentUserId(), "CREDIT_NOTE_CANCELLED", "CreditNote", cn.getId(), Map.of("status", from.name()), Map.of("status", "CANCELLED"));
        return view(cn);
    }

    // ---------- queries ----------

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public CreditNoteView get(UUID id) { return view(load(id)); }

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public Page<CreditNoteSummary> list(String q, CreditNoteStatus status, UUID supplierId, UUID invoiceId, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        Page<CreditNote> page = notes.search(tid, status == null ? "" : status.name(), supplierId == null ? "" : supplierId.toString(),
                invoiceId == null ? "" : invoiceId.toString(), q == null || q.isBlank() ? "" : com.orbis.common.PageRequests.like(q), pageable);
        Map<UUID, String> sup = suppliers.names(page.getContent().stream().map(CreditNote::getSupplierId).collect(Collectors.toSet()));
        Map<UUID, String> inv = invoiceNumbers(tid, page.getContent().stream().map(CreditNote::getInvoiceId).collect(Collectors.toSet()));
        return page.map(c -> new CreditNoteSummary(c.getId(), c.getNumber(), c.getInvoiceId(), inv.get(c.getInvoiceId()), c.getSupplierId(), sup.get(c.getSupplierId()),
                c.getSupplierCreditNumber(), c.getCreditDate(), c.getReason(), c.getCurrency(), c.getGrandTotal(), c.getStatus(), c.getCreatedAt()));
    }

    /** Per invoice line: what is invoiced, what is already credited and what can still be credited. */
    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public List<CreditableLine> creditable(UUID invoiceId) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = invoices.findByIdAndTenantId(invoiceId, tid).orElseThrow(() -> BusinessException.notFound("Invoice"));
        Map<UUID, BigDecimal> credited = credited(tid, inv.getId(), null);
        return inv.getLines().stream().map(l -> {
            BigDecimal c = credited.getOrDefault(l.getId(), BigDecimal.ZERO);
            return new CreditableLine(l.getId(), l.getLineNo(), l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getTaxRate(), l.getLineSubtotal(), c,
                    l.getLineSubtotal().subtract(c).max(BigDecimal.ZERO));
        }).toList();
    }

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public List<CreditNoteSummary> forInvoice(UUID invoiceId) {
        UUID tid = TenantContext.requireTenantId();
        Invoice inv = invoices.findByIdAndTenantId(invoiceId, tid).orElseThrow(() -> BusinessException.notFound("Invoice"));
        String sup = suppliers.names(List.of(inv.getSupplierId())).get(inv.getSupplierId());
        return notes.findByTenantIdAndInvoiceIdOrderByCreatedAtAsc(tid, inv.getId()).stream()
                .map(c -> new CreditNoteSummary(c.getId(), c.getNumber(), c.getInvoiceId(), inv.getNumber(), c.getSupplierId(), sup, c.getSupplierCreditNumber(),
                        c.getCreditDate(), c.getReason(), c.getCurrency(), c.getGrandTotal(), c.getStatus(), c.getCreatedAt())).toList();
    }

    @PreAuthorize("hasAuthority('INVOICE_READ')")
    @Transactional(readOnly = true)
    public List<HistoryView> history(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        CreditNote cn = load(id);
        List<InvoiceHistoryEntry> list = history.findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(tid, TYPE, cn.getId());
        Map<UUID, String> names = users.names(tid, list.stream().map(InvoiceHistoryEntry::getUserId).collect(Collectors.toSet()));
        return list.stream().map(h -> new HistoryView(h.getFromStatus(), h.getToStatus(), h.getUserId(), names.get(h.getUserId()), h.getComment(), h.getCreatedAt())).toList();
    }

    /** Approved and settled credit on an invoice (shown on the invoice as credited / net payable). */
    @Transactional(readOnly = true)
    public BigDecimal approvedCredit(UUID tenantId, UUID invoiceId) { return notes.approvedTotal(tenantId, invoiceId); }

    // ---------- helpers ----------

    private static void requireCreditable(Invoice inv) {
        if (inv.getStatus() != InvoiceStatus.APPROVED && inv.getStatus() != InvoiceStatus.PAID) {
            throw BusinessException.conflict("INVOICE_NOT_CREDITABLE", "Credit notes can only be booked against approved or paid invoices (status is " + inv.getStatus() + ")");
        }
    }

    private List<CreditNote.LineInput> validate(CreditNoteRequest r, Invoice inv, UUID self) {
        if (r.creditDate().isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1))) throw BusinessException.rule("CREDIT_DATE_IN_FUTURE", "The credit date cannot be in the future");
        if (r.creditDate().isBefore(inv.getInvoiceDate())) throw BusinessException.rule("CREDIT_DATE_BEFORE_INVOICE", "The credit date cannot be before the invoice date");
        Map<UUID, InvoiceLine> invLines = inv.getLines().stream().collect(Collectors.toMap(InvoiceLine::getId, l -> l));
        Set<UUID> seen = new HashSet<>();
        List<CreditNote.LineInput> out = new ArrayList<>();
        Map<UUID, BigDecimal> requested = new HashMap<>();
        for (CreditLineRequest l : r.lines()) {
            InvoiceLine il = invLines.get(l.invoiceLineId());
            if (il == null) throw BusinessException.rule("LINE_NOT_ON_INVOICE", "Line " + l.invoiceLineId() + " does not belong to invoice " + inv.getNumber());
            if (!seen.add(l.invoiceLineId())) throw BusinessException.rule("DUPLICATE_LINE", "Invoice line " + il.getLineNo() + " appears twice on the credit note");
            if (l.quantity().compareTo(il.getQuantity()) > 0) {
                throw BusinessException.rule("QUANTITY_EXCEEDS_INVOICE", "Line " + il.getLineNo() + ": cannot credit " + plain(l.quantity()) + ", only " + plain(il.getQuantity()) + " were invoiced");
            }
            if (l.unitPrice().compareTo(il.getUnitPrice()) > 0) {
                throw BusinessException.rule("PRICE_EXCEEDS_INVOICE", "Line " + il.getLineNo() + ": the credited unit price cannot be higher than the invoiced " + plain(il.getUnitPrice()));
            }
            String description = l.description() == null || l.description().isBlank() ? il.getDescription() : l.description().trim();
            CreditNote.LineInput in = new CreditNote.LineInput(il.getId(), description, l.quantity(), l.unitPrice(), il.getTaxRate());
            out.add(in);
            requested.put(il.getId(), com.orbis.common.Money.lineSubtotal(l.quantity(), l.unitPrice()));
        }
        requireWithinRemaining(TenantContext.requireTenantId(), inv, self, requested);
        return out;
    }

    private void requireWithinRemaining(UUID tid, Invoice inv, UUID self, Map<UUID, BigDecimal> requested) {
        Map<UUID, BigDecimal> credited = credited(tid, inv.getId(), self);
        for (InvoiceLine il : inv.getLines()) {
            BigDecimal want = requested.get(il.getId());
            if (want == null) continue;
            BigDecimal remaining = il.getLineSubtotal().subtract(credited.getOrDefault(il.getId(), BigDecimal.ZERO));
            if (want.compareTo(remaining) > 0) {
                throw BusinessException.rule("CREDIT_EXCEEDS_INVOICE", "Line " + il.getLineNo() + ": " + plain(want) + " would exceed what can still be credited ("
                        + plain(remaining.max(BigDecimal.ZERO)) + " " + inv.getCurrency() + " before tax)");
            }
        }
    }

    private Map<UUID, BigDecimal> credited(UUID tid, UUID invoiceId, UUID self) {
        Map<UUID, BigDecimal> m = new HashMap<>();
        for (Object[] row : notes.creditedByOthers(tid, invoiceId, self == null ? new UUID(0, 0) : self, CreditNoteStatus.COUNTING)) {
            m.put((UUID) row[0], (BigDecimal) row[1]);
        }
        return m;
    }

    private void requireNumberFree(UUID tid, UUID supplierId, String number, UUID selfId) {
        if (notes.existsByTenantIdAndSupplierIdAndSupplierCreditKeyAndStatusNotAndIdNot(tid, supplierId, CreditNote.keyOf(number), CreditNoteStatus.CANCELLED,
                selfId == null ? new UUID(0, 0) : selfId)) {
            throw BusinessException.conflict("DUPLICATE_CREDIT_NOTE", "This supplier already has a credit note numbered " + number.trim());
        }
    }

    private Invoice lockInvoice(UUID id) {
        return invoices.lockByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Invoice"));
    }

    private CreditNote load(UUID id) {
        return notes.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Credit note"));
    }

    private Map<UUID, String> invoiceNumbers(UUID tid, Set<UUID> ids) {
        Map<UUID, String> m = new HashMap<>();
        for (UUID id : ids) invoices.findByIdAndTenantId(id, tid).ifPresent(i -> m.put(id, i.getNumber()));
        return m;
    }

    private void log(CreditNote cn, CreditNoteStatus from, CreditNoteStatus to, String comment) {
        history.save(new InvoiceHistoryEntry(cn.getTenantId(), TYPE, cn.getId(), from == null ? null : from.name(), to.name(), TenantContext.currentUserId(), comment));
    }

    private static String plain(BigDecimal v) { return v.stripTrailingZeros().toPlainString(); }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }

    private CreditNoteView view(CreditNote cn) {
        UUID tid = cn.getTenantId();
        Invoice inv = invoices.findByIdAndTenantId(cn.getInvoiceId(), tid).orElseThrow();
        Map<UUID, Integer> lineNos = inv.getLines().stream().collect(Collectors.toMap(InvoiceLine::getId, InvoiceLine::getLineNo));
        Set<UUID> people = new HashSet<>();
        people.add(cn.getCreatedBy());
        if (cn.getDecidedBy() != null) people.add(cn.getDecidedBy());
        Map<UUID, String> names = users.names(tid, people);
        List<CreditLineView> lines = cn.getLines().stream().map(l -> new CreditLineView(l.getId(), l.getLineNo(), l.getInvoiceLineId(), lineNos.getOrDefault(l.getInvoiceLineId(), 0),
                l.getDescription(), l.getQuantity(), l.getUnitPrice(), l.getTaxRate(), l.getLineSubtotal(), l.getLineTax(), l.getLineTotal())).toList();
        return new CreditNoteView(cn.getId(), cn.getNumber(), inv.getId(), inv.getNumber(), cn.getSupplierId(), suppliers.names(List.of(cn.getSupplierId())).get(cn.getSupplierId()),
                cn.getSupplierCreditNumber(), cn.getCreditDate(), cn.getReason(), cn.getCurrency(), cn.getSubtotal(), cn.getTaxTotal(), cn.getGrandTotal(), cn.getStatus(),
                cn.getNotes(), cn.getCreatedBy(), names.get(cn.getCreatedBy()), cn.getDecidedBy(), cn.getDecidedBy() == null ? null : names.get(cn.getDecidedBy()),
                cn.getDecisionComment(), cn.getSettlementReference(), cn.getSettledAt(), lines, cn.getCreatedAt());
    }
}
