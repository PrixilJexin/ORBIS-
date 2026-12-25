package com.orbis.procurement;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.common.DocumentNumbers;
import com.orbis.common.PageRequests;
import com.orbis.identity.Permission;
import com.orbis.identity.Role;
import com.orbis.identity.UserDirectory;
import com.orbis.organization.OrganizationSettings;
import com.orbis.procurement.ProcurementDtos.*;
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
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class RequisitionService {
    private static final String TYPE = "REQUISITION";

    private final RequisitionRepository requisitions;
    private final CommentRepository comments;
    private final HistoryRepository history;
    private final DocumentNumbers numbers;
    private final OrganizationSettings org;
    private final UserDirectory users;
    private final WorkflowService workflow;
    private final AuditService audit;
    private final com.orbis.budget.BudgetService budgets;

    public RequisitionService(RequisitionRepository requisitions, CommentRepository comments, HistoryRepository history, DocumentNumbers numbers,
                              OrganizationSettings org, UserDirectory users, WorkflowService workflow, AuditService audit, com.orbis.budget.BudgetService budgets) {
        this.budgets = budgets;
        this.requisitions = requisitions;
        this.comments = comments;
        this.history = history;
        this.numbers = numbers;
        this.org = org;
        this.users = users;
        this.workflow = workflow;
        this.audit = audit;
    }

    @PreAuthorize("hasAuthority('REQ_CREATE')")
    @Transactional
    public RequisitionView create(RequisitionRequest r) {
        UUID tid = TenantContext.requireTenantId();
        validateDate(r);
        PurchaseRequisition pr = new PurchaseRequisition(tid, numbers.yearly(tid, "PR"), TenantContext.currentUserId(), org.profile(tid).currency());
        pr.apply(r.department(), r.priority(), r.requiredDate(), r.justification(), inputs(r));
        requisitions.save(pr);
        log(pr, null, RequisitionStatus.DRAFT, "Created");
        audit.record(tid, TenantContext.currentUserId(), "REQUISITION_CREATED", "PurchaseRequisition", pr.getId(), null,
                Map.of("number", pr.getNumber(), "total", pr.getTotalEstimate()));
        return view(pr);
    }

    @PreAuthorize("hasAuthority('REQ_CREATE')")
    @Transactional
    public RequisitionView update(UUID id, RequisitionRequest r) {
        PurchaseRequisition pr = loadOwn(id);
        if (pr.getStatus() != RequisitionStatus.DRAFT) throw BusinessException.conflict("NOT_EDITABLE", "Only draft requisitions can be edited");
        validateDate(r);
        pr.apply(r.department(), r.priority(), r.requiredDate(), r.justification(), inputs(r));
        return view(pr);
    }

    @PreAuthorize("hasAuthority('REQ_CREATE')")
    @Transactional
    public RequisitionView submit(UUID id) {
        PurchaseRequisition pr = loadOwn(id);
        RequisitionStatus from = pr.getStatus();
        var budget = budgets.checkSubmission(pr.getDepartment(), java.time.LocalDate.now(java.time.ZoneOffset.UTC), pr.getTotalEstimate(), pr.getCurrency(),
                "REQUISITION", pr.getId(), pr.getNumber());
        pr.transitionTo(RequisitionStatus.SUBMITTED);
        pr.setRejectionReason(null);
        workflow.start(WorkflowEntity.REQUISITION, pr.getId(), pr.getNumber(), pr.getTotalEstimate(), pr.getCurrency());
        log(pr, from, RequisitionStatus.SUBMITTED, budget != null && budget.overBudget()
                ? "Submitted for approval (over the " + budget.department() + " budget: " + budget.remaining().max(java.math.BigDecimal.ZERO).toPlainString() + " left)"
                : "Submitted for approval");
        audit.record(pr.getTenantId(), TenantContext.currentUserId(), "REQUISITION_SUBMITTED", "PurchaseRequisition", id, null,
                Map.of("number", pr.getNumber(), "total", pr.getTotalEstimate()));
        return view(pr);
    }

    @PreAuthorize("hasAuthority('REQ_CREATE')")
    @Transactional
    public RequisitionView cancel(UUID id) {
        PurchaseRequisition pr = loadVisible(id);
        UUID me = TenantContext.currentUserId();
        if (!pr.getRequesterId().equals(me) && !TenantContext.principal().roles().contains(Role.ORG_OWNER)) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only the requester or an owner can cancel");
        }
        RequisitionStatus from = pr.getStatus();
        pr.transitionTo(RequisitionStatus.CANCELLED);
        workflow.cancel(WorkflowEntity.REQUISITION, id);
        log(pr, from, RequisitionStatus.CANCELLED, "Cancelled");
        audit.record(pr.getTenantId(), me, "REQUISITION_CANCELLED", "PurchaseRequisition", id, Map.of("status", from.name()), Map.of("status", "CANCELLED"));
        return view(pr);
    }

    /** Approve/reject shortcuts act on the caller's pending approval task; role, delegation and SoD are enforced by the workflow engine. */
    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public RequisitionView decide(UUID id, String action, String comment) {
        PurchaseRequisition pr = loadVisible(id);
        workflow.decideForEntity(WorkflowEntity.REQUISITION, pr.getId(), action, comment);
        return view(pr);
    }

    @PreAuthorize("hasAuthority('REQ_READ')")
    @Transactional(readOnly = true)
    public RequisitionView get(UUID id) { return view(loadVisible(id)); }

    @PreAuthorize("hasAuthority('REQ_READ')")
    @Transactional(readOnly = true)
    public Page<RequisitionSummary> list(String q, RequisitionStatus status, Pageable pageable) {
        UUID tid = TenantContext.requireTenantId();
        String st = status == null ? "" : status.name();
        Page<PurchaseRequisition> page = TenantContext.has(Permission.REQ_READ_ALL)
                ? requisitions.search(tid, st, PageRequests.like(q), pageable)
                : requisitions.searchOwn(tid, TenantContext.currentUserId(), st, PageRequests.like(q), pageable);
        Map<UUID, String> names = users.names(tid, page.getContent().stream().map(PurchaseRequisition::getRequesterId).collect(Collectors.toSet()));
        return page.map(p -> new RequisitionSummary(p.getId(), p.getNumber(), names.get(p.getRequesterId()), p.getDepartment(), p.getPriority(),
                p.getStatus(), p.getRequiredDate(), p.getTotalEstimate(), p.getCurrency(), p.getCreatedAt()));
    }

    @PreAuthorize("hasAuthority('REQ_READ')")
    @Transactional
    public CommentView addComment(UUID id, String text) {
        PurchaseRequisition pr = loadVisible(id);
        RequisitionComment c = comments.save(new RequisitionComment(pr.getTenantId(), id, TenantContext.currentUserId(), text.trim()));
        return new CommentView(c.getId(), c.getUserId(), users.names(pr.getTenantId(), List.of(c.getUserId())).get(c.getUserId()), c.getText(), c.getCreatedAt());
    }

    @PreAuthorize("hasAuthority('REQ_READ')")
    @Transactional(readOnly = true)
    public List<CommentView> comments(UUID id) {
        PurchaseRequisition pr = loadVisible(id);
        List<RequisitionComment> list = comments.findByTenantIdAndRequisitionIdOrderByCreatedAtAsc(pr.getTenantId(), id);
        Map<UUID, String> names = users.names(pr.getTenantId(), list.stream().map(RequisitionComment::getUserId).collect(Collectors.toSet()));
        return list.stream().map(c -> new CommentView(c.getId(), c.getUserId(), names.get(c.getUserId()), c.getText(), c.getCreatedAt())).toList();
    }

    @PreAuthorize("hasAuthority('REQ_READ')")
    @Transactional(readOnly = true)
    public List<HistoryView> history(UUID id) {
        PurchaseRequisition pr = loadVisible(id);
        List<HistoryEntry> list = history.findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(pr.getTenantId(), TYPE, id);
        Map<UUID, String> names = users.names(pr.getTenantId(), list.stream().map(HistoryEntry::getUserId).collect(Collectors.toSet()));
        return list.stream().map(h -> new HistoryView(h.getFromStatus(), h.getToStatus(), h.getUserId(), names.get(h.getUserId()), h.getComment(), h.getCreatedAt())).toList();
    }

    // ---------- internal API for purchase-order conversion ----------

    @Transactional(readOnly = true)
    PurchaseRequisition requireApproved(UUID id) {
        PurchaseRequisition pr = requisitions.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Requisition"));
        if (pr.getStatus() != RequisitionStatus.APPROVED) {
            throw BusinessException.conflict("NOT_APPROVED", "Only approved requisitions can be converted (status is " + pr.getStatus() + ")");
        }
        return pr;
    }

    @Transactional
    void markConverted(PurchaseRequisition pr, String poNumber) {
        RequisitionStatus from = pr.getStatus();
        pr.transitionTo(RequisitionStatus.CONVERTED_TO_PURCHASE_ORDER);
        log(pr, from, RequisitionStatus.CONVERTED_TO_PURCHASE_ORDER, "Converted to " + poNumber);
    }

    // ---------- workflow outcomes ----------

    @EventListener
    void onWorkflowOutcome(WorkflowOutcome e) {
        if (e.type() != WorkflowEntity.REQUISITION) return;
        PurchaseRequisition pr = requisitions.findByIdAndTenantId(e.entityId(), TenantContext.requireTenantId()).orElseThrow();
        RequisitionStatus from = pr.getStatus();
        switch (e.kind()) {
            case STEP_APPROVED -> { pr.transitionTo(RequisitionStatus.UNDER_REVIEW); log(pr, from, pr.getStatus(), "Approval step completed"); }
            case APPROVED -> {
                pr.transitionTo(RequisitionStatus.APPROVED);
                log(pr, from, pr.getStatus(), "Approved");
                audit.record(pr.getTenantId(), e.actorId(), "REQUISITION_APPROVED", "PurchaseRequisition", pr.getId(), Map.of("status", from.name()), Map.of("status", "APPROVED"));
            }
            case REJECTED -> {
                pr.transitionTo(RequisitionStatus.REJECTED);
                pr.setRejectionReason(e.comment());
                log(pr, from, pr.getStatus(), "Rejected: " + e.comment());
                audit.record(pr.getTenantId(), e.actorId(), "REQUISITION_REJECTED", "PurchaseRequisition", pr.getId(), Map.of("status", from.name()), Map.of("status", "REJECTED"));
            }
            case INFO_REQUESTED -> { pr.transitionTo(RequisitionStatus.DRAFT); log(pr, from, pr.getStatus(), "More information requested: " + e.comment()); }
        }
    }

    // ---------- helpers ----------

    /** For the attachment module: throws 404 unless the requisition exists in this tenant and the caller may see it. */
    @Transactional(readOnly = true)
    public void requireVisible(UUID id) { loadVisible(id); }

    /** Throws 404/403 unless the caller is the requester. */
    @Transactional(readOnly = true)
    public void requireOwn(UUID id) { loadOwn(id); }

    private PurchaseRequisition loadVisible(UUID id) {
        PurchaseRequisition pr = requisitions.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Requisition"));
        if (!TenantContext.has(Permission.REQ_READ_ALL) && !pr.getRequesterId().equals(TenantContext.currentUserId())) {
            throw BusinessException.notFound("Requisition");
        }
        return pr;
    }

    private PurchaseRequisition loadOwn(UUID id) {
        PurchaseRequisition pr = loadVisible(id);
        if (!pr.getRequesterId().equals(TenantContext.currentUserId())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "FORBIDDEN", "Only the requester can do this");
        }
        return pr;
    }

    private void log(PurchaseRequisition pr, RequisitionStatus from, RequisitionStatus to, String comment) {
        history.save(new HistoryEntry(pr.getTenantId(), TYPE, pr.getId(), from == null ? null : from.name(), to.name(), TenantContext.currentUserId(), comment));
    }

    private static void validateDate(RequisitionRequest r) {
        if (r.requiredDate().isBefore(LocalDate.now(ZoneOffset.UTC).minusDays(1))) {
            throw BusinessException.rule("INVALID_DATE", "Required delivery date cannot be in the past");
        }
    }

    private static List<RequisitionLine.Input> inputs(RequisitionRequest r) {
        return r.lines().stream().map(l -> new RequisitionLine.Input(l.description(), l.sku(), l.quantity(), l.unit(), l.estimatedUnitCost())).toList();
    }

    private RequisitionView view(PurchaseRequisition p) {
        String name = users.names(p.getTenantId(), List.of(p.getRequesterId())).get(p.getRequesterId());
        return new RequisitionView(p.getId(), p.getNumber(), p.getRequesterId(), name, p.getDepartment(), p.getPriority(), p.getStatus(), p.getRequiredDate(),
                p.getJustification(), p.getCurrency(), p.getTotalEstimate(), p.getRejectionReason(),
                p.getLines().stream().map(l -> new RequisitionLineView(l.getLineNo(), l.getDescription(), l.getSku(), l.getQuantity(), l.getUnit(),
                        l.getEstimatedUnitCost(), l.lineTotal())).toList(), p.getCreatedAt(), p.getUpdatedAt());
    }
}
