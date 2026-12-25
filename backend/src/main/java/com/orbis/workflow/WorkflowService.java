package com.orbis.workflow;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.identity.Permission;
import com.orbis.identity.Role;
import com.orbis.identity.RolePermissions;
import com.orbis.identity.UserDirectory;
import com.orbis.identity.UserStatus;
import com.orbis.organization.OrganizationSettings;
import com.orbis.tenancy.OrbisPrincipal;
import com.orbis.tenancy.TenantContext;
import com.orbis.workflow.WorkflowDtos.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class WorkflowService {
    /** Roles that may appear as approvers in a configured workflow. */
    static final Set<Role> APPROVER_ROLES = EnumSet.of(Role.DEPARTMENT_MANAGER, Role.PROCUREMENT_MANAGER, Role.FINANCE_MANAGER, Role.ORG_OWNER);

    private final WorkflowDefinitionRepository definitions;
    private final WorkflowInstanceRepository instances;
    private final ApprovalTaskRepository tasks;
    private final UserDirectory users;
    private final OrganizationSettings orgSettings;
    private final AuditService audit;
    private final ApplicationEventPublisher events;
    private final com.orbis.notification.NotificationService notifications;

    private final com.orbis.fx.ExchangeRateService fx;

    public WorkflowService(WorkflowDefinitionRepository definitions, WorkflowInstanceRepository instances, ApprovalTaskRepository tasks,
                           UserDirectory users, OrganizationSettings orgSettings, AuditService audit, ApplicationEventPublisher events,
                           com.orbis.notification.NotificationService notifications, com.orbis.fx.ExchangeRateService fx) {
        this.fx = fx;
        this.definitions = definitions;
        this.instances = instances;
        this.tasks = tasks;
        this.users = users;
        this.orgSettings = orgSettings;
        this.audit = audit;
        this.events = events;
        this.notifications = notifications;
    }

    // ---------- configuration ----------

    @PreAuthorize("hasAuthority('WORKFLOW_MANAGE')")
    @Transactional
    public DefinitionsView getDefinitions(WorkflowEntity type) {
        return view(type, ensureDefaults(TenantContext.requireTenantId(), type));
    }

    @PreAuthorize("hasAuthority('WORKFLOW_MANAGE')")
    @Transactional
    public DefinitionsView replaceDefinitions(DefinitionsRequest r) {
        UUID tid = TenantContext.requireTenantId();
        Set<BigDecimal> seen = new HashSet<>();
        boolean hasZero = false;
        for (BandRequest b : r.bands()) {
            if (!seen.add(b.minAmount().stripTrailingZeros())) throw BusinessException.rule("DUPLICATE_BAND", "Two bands start at " + b.minAmount());
            if (b.minAmount().signum() == 0) hasZero = true;
            b.steps().forEach(s -> {
                if (!APPROVER_ROLES.contains(s.role())) throw BusinessException.rule("INVALID_APPROVER_ROLE", s.role() + " cannot be an approver");
            });
        }
        if (!hasZero) throw BusinessException.rule("BAND_ZERO_REQUIRED", "One band must start at 0 so every amount is covered");
        int oldCount = definitions.findByTenantIdAndEntityTypeOrderByMinAmountAsc(tid, r.entityType()).size();
        definitions.deleteByTenantIdAndEntityType(tid, r.entityType());
        definitions.flush();
        List<WorkflowDefinition> created = r.bands().stream().map(b -> definitions.save(new WorkflowDefinition(tid, r.entityType(), b.name(), b.minAmount(),
                b.steps().stream().map(s -> new StepDef(s.role(), s.deadlineHours())).toList()))).toList();
        audit.record(tid, TenantContext.currentUserId(), "WORKFLOW_CONFIG_CHANGED", "WorkflowDefinition", r.entityType(),
                Map.of("bands", oldCount), Map.of("bands", created.size()));
        return view(r.entityType(), created.stream().sorted(Comparator.comparing(WorkflowDefinition::getMinAmount)).toList());
    }

    private DefinitionsView view(WorkflowEntity type, List<WorkflowDefinition> defs) {
        return new DefinitionsView(type, defs.stream().map(d -> new BandView(d.getName(), d.getMinAmount(),
                d.getSteps().stream().map(s -> new StepRequest(s.getRole(), s.getDeadlineHours())).toList())).toList());
    }

    /** Default policy from the product spec: below 1,000 DM; 1,000-10,000 DM+PM; above 10,000 DM+PM+FM+Owner. */
    private List<WorkflowDefinition> ensureDefaults(UUID tid, WorkflowEntity type) {
        List<WorkflowDefinition> existing = definitions.findByTenantIdAndEntityTypeOrderByMinAmountAsc(tid, type);
        if (!existing.isEmpty()) return existing;
        if (type == WorkflowEntity.INVOICE) {
            // Invoices are a financial approval: finance signs every invoice, the owner co-signs high values.
            return List.of(
                new WorkflowDefinition(tid, type, "Standard (below 5,000)", BigDecimal.ZERO, List.of(new StepDef(Role.FINANCE_MANAGER, 72))),
                new WorkflowDefinition(tid, type, "High value (5,000 and above)", new BigDecimal("5000"),
                    List.of(new StepDef(Role.FINANCE_MANAGER, 72), new StepDef(Role.ORG_OWNER, 72)))).stream().map(definitions::save).toList();
        }
        List<WorkflowDefinition> d = List.of(
            new WorkflowDefinition(tid, type, "Standard (below 1,000)", BigDecimal.ZERO, List.of(new StepDef(Role.DEPARTMENT_MANAGER, 48))),
            new WorkflowDefinition(tid, type, "Elevated (1,000 - 10,000)", new BigDecimal("1000"),
                List.of(new StepDef(Role.DEPARTMENT_MANAGER, 48), new StepDef(Role.PROCUREMENT_MANAGER, 48))),
            new WorkflowDefinition(tid, type, "High value (above 10,000)", new BigDecimal("10000.01"),
                List.of(new StepDef(Role.DEPARTMENT_MANAGER, 48), new StepDef(Role.PROCUREMENT_MANAGER, 48),
                        new StepDef(Role.FINANCE_MANAGER, 72), new StepDef(Role.ORG_OWNER, 72))));
        return d.stream().map(definitions::save).toList();
    }

    // ---------- starting / cancelling (called by owning modules after their own authorization) ----------

    @Transactional
    public WorkflowInstance start(WorkflowEntity type, UUID entityId, String ref, BigDecimal amount, String currency) {
        UUID tid = TenantContext.requireTenantId();
        if (instances.findFirstByTenantIdAndEntityTypeAndEntityIdAndStatus(tid, type, entityId, WorkflowStatus.PENDING).isPresent()) {
            throw BusinessException.conflict("ALREADY_IN_APPROVAL", "An approval is already in progress");
        }
        ensureDefaults(tid, type);
        // Bands are in the organization's currency. A foreign amount is converted at today's rate; with no rate known the strictest band applies.
        BigDecimal bandAmount = fx.toBase(currency, java.time.LocalDate.now(java.time.ZoneOffset.UTC), amount).orElse(new BigDecimal("999999999999999"));
        WorkflowDefinition def = definitions.findByTenantIdAndEntityTypeAndMinAmountLessThanEqualOrderByMinAmountDesc(tid, type, bandAmount).stream().findFirst()
                .orElseThrow(() -> BusinessException.rule("NO_WORKFLOW", "No approval rule covers this amount"));
        WorkflowInstance inst = instances.save(new WorkflowInstance(tid, type, entityId, ref, TenantContext.currentUserId(), amount, currency, def.getName()));
        for (int i = 0; i < def.getSteps().size(); i++) {
            StepDef s = def.getSteps().get(i);
            ApprovalTask created = tasks.save(new ApprovalTask(tid, inst.getId(), i + 1, s.getRole(), s.getDeadlineHours(), i == 0));
            if (i == 0) notifyPending(inst, created);
        }
        audit.record(tid, TenantContext.currentUserId(), "APPROVAL_STARTED", type.name(), entityId, null,
                Map.of("ref", ref, "amount", amount, "band", def.getName(), "steps", def.getSteps().size()));
        return inst;
    }

    @Transactional
    public void cancel(WorkflowEntity type, UUID entityId) {
        UUID tid = TenantContext.requireTenantId();
        instances.findFirstByTenantIdAndEntityTypeAndEntityIdAndStatus(tid, type, entityId, WorkflowStatus.PENDING).ifPresent(inst -> {
            closeOpenTasks(tid, inst.getId());
            inst.complete(WorkflowStatus.CANCELLED);
        });
    }

    // ---------- decisions ----------

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InstanceView approve(UUID taskId, String comment) {
        UUID tid = TenantContext.requireTenantId();
        ApprovalTask t = loadTask(taskId);
        WorkflowInstance inst = loadInstance(t);
        authorize(t, inst);
        t.decide(TaskStatus.APPROVED, TenantContext.currentUserId(), comment);
        audit.record(tid, TenantContext.currentUserId(), "APPROVAL_STEP_APPROVED", inst.getEntityType().name(), inst.getEntityId(), null,
                Map.of("ref", inst.getEntityRef(), "step", t.getStepNo(), "role", t.getRole().name()));
        Optional<ApprovalTask> next = tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(tid, inst.getId()).stream()
                .filter(x -> x.getStatus() == TaskStatus.WAITING).findFirst();
        if (next.isPresent()) {
            next.get().activate();
            notifyPending(inst, next.get());
            publish(inst, WorkflowOutcome.Kind.STEP_APPROVED, comment);
        } else {
            inst.complete(WorkflowStatus.APPROVED);
            audit.record(tid, TenantContext.currentUserId(), "APPROVAL_COMPLETED", inst.getEntityType().name(), inst.getEntityId(), null, Map.of("ref", inst.getEntityRef()));
            publish(inst, WorkflowOutcome.Kind.APPROVED, comment);
        }
        return instanceView(inst);
    }

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InstanceView reject(UUID taskId, String comment) {
        requireComment(comment, "A reason is required to reject");
        UUID tid = TenantContext.requireTenantId();
        ApprovalTask t = loadTask(taskId);
        WorkflowInstance inst = loadInstance(t);
        authorize(t, inst);
        t.decide(TaskStatus.REJECTED, TenantContext.currentUserId(), comment);
        closeOpenTasks(tid, inst.getId());
        inst.complete(WorkflowStatus.REJECTED);
        audit.record(tid, TenantContext.currentUserId(), "APPROVAL_REJECTED", inst.getEntityType().name(), inst.getEntityId(), null,
                Map.of("ref", inst.getEntityRef(), "step", t.getStepNo()));
        publish(inst, WorkflowOutcome.Kind.REJECTED, comment);
        return instanceView(inst);
    }

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InstanceView requestInfo(UUID taskId, String comment) {
        requireComment(comment, "Describe the information that is needed");
        UUID tid = TenantContext.requireTenantId();
        ApprovalTask t = loadTask(taskId);
        WorkflowInstance inst = loadInstance(t);
        authorize(t, inst);
        t.decide(TaskStatus.CANCELLED, TenantContext.currentUserId(), comment);
        closeOpenTasks(tid, inst.getId());
        inst.complete(WorkflowStatus.INFO_REQUESTED);
        audit.record(tid, TenantContext.currentUserId(), "APPROVAL_INFO_REQUESTED", inst.getEntityType().name(), inst.getEntityId(), null, Map.of("ref", inst.getEntityRef()));
        publish(inst, WorkflowOutcome.Kind.INFO_REQUESTED, comment);
        return instanceView(inst);
    }

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InstanceView delegate(UUID taskId, UUID toUserId) {
        UUID tid = TenantContext.requireTenantId();
        ApprovalTask t = loadTask(taskId);
        WorkflowInstance inst = loadInstance(t);
        assertEligible(t);
        if (t.getStatus() != TaskStatus.PENDING) throw BusinessException.conflict("INVALID_TRANSITION", "Task is not awaiting a decision");
        var target = users.find(tid, toUserId).orElseThrow(() -> BusinessException.notFound("User"));
        if (target.status() != UserStatus.ACTIVE || !RolePermissions.of(target.roles()).contains(Permission.APPROVAL_DECIDE)) {
            throw BusinessException.rule("INVALID_DELEGATE", "Delegate must be an active user who may approve");
        }
        t.delegateTo(toUserId);
        notifyPending(inst, t);
        audit.record(tid, TenantContext.currentUserId(), "APPROVAL_DELEGATED", inst.getEntityType().name(), inst.getEntityId(), null,
                Map.of("ref", inst.getEntityRef(), "step", t.getStepNo(), "delegatedTo", toUserId.toString()));
        return instanceView(inst);
    }

    /** Entity-level shortcut: acts on the single pending task of the entity's open approval. */
    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional
    public InstanceView decideForEntity(WorkflowEntity type, UUID entityId, String action, String comment) {
        UUID tid = TenantContext.requireTenantId();
        WorkflowInstance inst = instances.findFirstByTenantIdAndEntityTypeAndEntityIdAndStatus(tid, type, entityId, WorkflowStatus.PENDING)
                .orElseThrow(() -> BusinessException.conflict("NO_OPEN_APPROVAL", "There is no approval in progress"));
        ApprovalTask t = tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(tid, inst.getId()).stream()
                .filter(x -> x.getStatus() == TaskStatus.PENDING).findFirst()
                .orElseThrow(() -> BusinessException.conflict("NO_OPEN_APPROVAL", "There is no approval in progress"));
        return switch (action) {
            case "approve" -> approve(t.getId(), comment);
            case "reject" -> reject(t.getId(), comment);
            default -> requestInfo(t.getId(), comment);
        };
    }

    // ---------- queries ----------

    @PreAuthorize("hasAuthority('APPROVAL_DECIDE')")
    @Transactional(readOnly = true)
    public List<InboxItem> inbox() {
        UUID tid = TenantContext.requireTenantId();
        OrbisPrincipal p = TenantContext.principal();
        List<ApprovalTask> mine = tasks.inbox(tid, p.roles(), p.userId());
        Map<UUID, WorkflowInstance> byId = new HashMap<>();
        mine.forEach(t -> byId.computeIfAbsent(t.getInstanceId(), id -> instances.findByIdAndTenantId(id, tid).orElseThrow()));
        Map<UUID, String> names = users.names(tid, byId.values().stream().map(WorkflowInstance::getSubmitterId).collect(Collectors.toSet()));
        Instant now = Instant.now();
        return mine.stream().map(t -> {
            WorkflowInstance i = byId.get(t.getInstanceId());
            return new InboxItem(t.getId(), i.getId(), i.getEntityType(), i.getEntityId(), i.getEntityRef(), t.getStepNo(), t.getRole(), i.getAmount(),
                    i.getCurrency(), i.getSubmitterId(), names.get(i.getSubmitterId()), t.getDueAt(), t.getDueAt() != null && t.getDueAt().isBefore(now));
        }).toList();
    }

    @PreAuthorize("hasAnyAuthority('APPROVAL_DECIDE','REQ_READ_ALL','PO_READ','INVOICE_READ')")
    @Transactional(readOnly = true)
    public List<InstanceView> history(WorkflowEntity type, UUID entityId) {
        UUID tid = TenantContext.requireTenantId();
        List<WorkflowInstance> list = instances.findByTenantIdAndEntityTypeAndEntityIdOrderByCreatedAtAsc(tid, type, entityId);
        if (list.isEmpty()) return List.of();
        Map<UUID, List<ApprovalTask>> byInstance = tasks.findByTenantIdAndInstanceIdInOrderByStepNoAsc(tid, list.stream().map(WorkflowInstance::getId).toList())
                .stream().collect(Collectors.groupingBy(ApprovalTask::getInstanceId));
        return list.stream().map(i -> toView(i, byInstance.getOrDefault(i.getId(), List.of()))).toList();
    }

    // ---------- rules ----------

    private void authorize(ApprovalTask t, WorkflowInstance inst) {
        assertEligible(t);
        if (t.getStatus() != TaskStatus.PENDING) throw BusinessException.conflict("INVALID_TRANSITION", "Task is not awaiting a decision (" + t.getStatus() + ")");
        UUID me = TenantContext.currentUserId();
        UUID tid = TenantContext.requireTenantId();
        if (orgSettings.segregationOfDuties(tid)) {
            if (inst.getSubmitterId().equals(me)) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "SOD_VIOLATION", "Segregation of duties: you cannot approve your own request");
            }
            boolean alreadyApproved = tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(tid, inst.getId()).stream()
                    .anyMatch(x -> me.equals(x.getDecidedBy()) && x.getStatus() == TaskStatus.APPROVED);
            if (alreadyApproved) {
                throw new BusinessException(HttpStatus.FORBIDDEN, "SOD_VIOLATION", "Segregation of duties: you already approved another step of this request");
            }
        }
    }

    private void assertEligible(ApprovalTask t) {
        OrbisPrincipal p = TenantContext.principal();
        if (!p.roles().contains(t.getRole()) && !p.userId().equals(t.getDelegatedTo())) {
            throw new BusinessException(HttpStatus.FORBIDDEN, "NOT_AUTHORIZED_APPROVER", "This step requires the role " + t.getRole());
        }
    }

    private static void requireComment(String c, String msg) {
        if (c == null || c.isBlank()) throw new BusinessException(HttpStatus.BAD_REQUEST, "COMMENT_REQUIRED", msg);
    }

    private void closeOpenTasks(UUID tid, UUID instanceId) {
        tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(tid, instanceId).stream()
                .filter(x -> x.getStatus() == TaskStatus.WAITING || x.getStatus() == TaskStatus.PENDING).forEach(ApprovalTask::cancel);
    }

    /** Tells whoever must decide next (the delegate, or everyone holding the step role) that an approval awaits them. */
    private void notifyPending(WorkflowInstance inst, ApprovalTask t) {
        String title = "Approval needed: " + inst.getEntityRef();
        String msg = inst.getEntityType() + " " + inst.getEntityRef() + " (" + inst.getAmount().stripTrailingZeros().toPlainString() + " " + inst.getCurrency()
                + ") awaits your approval as " + t.getRole() + ".";
        if (t.getDelegatedTo() != null) {
            notifications.notifyUser(inst.getTenantId(), t.getDelegatedTo(), "APPROVAL_REQUESTED", title, msg, inst.getEntityType().name(), inst.getEntityId());
        } else {
            notifications.notifyRole(inst.getTenantId(), t.getRole(), "APPROVAL_REQUESTED", title, msg, inst.getEntityType().name(), inst.getEntityId());
            warnIfNobodyCanApprove(inst, t);
        }
    }

    /**
     * A step whose role nobody (eligible) holds would stall silently until the deadline. Tell the owners at once, while
     * the fix (assign the role, delegate, or change the workflow) is still quick.
     */
    private void warnIfNobodyCanApprove(WorkflowInstance inst, ApprovalTask t) {
        UUID tid = inst.getTenantId();
        java.util.Set<UUID> excluded = new java.util.HashSet<>();
        if (orgSettings.segregationOfDuties(tid)) {
            excluded.add(inst.getSubmitterId());
            tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(tid, inst.getId()).stream()
                    .filter(x -> x.getStatus() == TaskStatus.APPROVED && x.getDecidedBy() != null).forEach(x -> excluded.add(x.getDecidedBy()));
        }
        boolean someoneCan = users.activeUserIdsWithRole(tid, t.getRole()).stream().anyMatch(u -> !excluded.contains(u));
        if (someoneCan) return;
        String title = "No one can approve " + inst.getEntityRef();
        String msg = inst.getEntityType() + " " + inst.getEntityRef() + " needs approval by the role " + t.getRole()
                + ", but no active user can take it" + (excluded.isEmpty() ? "" : " (segregation of duties excludes the requester and earlier approvers)")
                + ". Assign the role to someone, delegate the step, or adjust the approval workflow.";
        notifications.notifyRole(tid, Role.ORG_OWNER, "APPROVAL_UNASSIGNABLE", title, msg, inst.getEntityType().name(), inst.getEntityId());
        audit.record(tid, null, "APPROVAL_UNASSIGNABLE", inst.getEntityType().name(), inst.getEntityId(), null, java.util.Map.of("role", t.getRole().name(), "step", t.getStepNo()));
    }

    private void publish(WorkflowInstance i, WorkflowOutcome.Kind kind, String comment) {
        if (kind != WorkflowOutcome.Kind.STEP_APPROVED && !i.getSubmitterId().equals(TenantContext.currentUserId())) {
            String verb = switch (kind) { case APPROVED -> "was approved"; case REJECTED -> "was rejected"; default -> "needs more information"; };
            notifications.notifyUser(i.getTenantId(), i.getSubmitterId(), "APPROVAL_" + kind.name(), i.getEntityType() + " " + i.getEntityRef() + " " + verb,
                    comment == null || comment.isBlank() ? i.getEntityType() + " " + i.getEntityRef() + " " + verb + "." : comment, i.getEntityType().name(), i.getEntityId());
        }
        events.publishEvent(new WorkflowOutcome(i.getEntityType(), i.getEntityId(), kind, comment, TenantContext.currentUserId()));
    }

    private ApprovalTask loadTask(UUID id) {
        return tasks.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Approval task"));
    }

    private WorkflowInstance loadInstance(ApprovalTask t) {
        return instances.findByIdAndTenantId(t.getInstanceId(), t.getTenantId()).orElseThrow(() -> BusinessException.notFound("Approval"));
    }

    private InstanceView instanceView(WorkflowInstance i) {
        return toView(i, tasks.findByTenantIdAndInstanceIdOrderByStepNoAsc(i.getTenantId(), i.getId()));
    }

    private static InstanceView toView(WorkflowInstance i, List<ApprovalTask> ts) {
        return new InstanceView(i.getId(), i.getEntityType(), i.getEntityId(), i.getEntityRef(), i.getStatus(), i.getSubmitterId(), i.getAmount(),
                i.getCurrency(), i.getDefinitionName(), i.getCreatedAt(), i.getCompletedAt(), ts.stream().map(TaskView::of).toList());
    }
}
