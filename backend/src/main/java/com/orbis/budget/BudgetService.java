package com.orbis.budget;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.identity.Role;
import com.orbis.notification.NotificationService;
import com.orbis.organization.OrganizationSettings;
import com.orbis.tenancy.TenantContext;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Budgets per department and year. Committed = approved orders not yet invoiced; spent = approved and paid invoices net of approved credit notes;
 * both converted to the organization's currency at the rate of the order or invoice date (documents without a known rate are counted as unconverted). Requisitions, orders and invoices without an order are checked when submitted:
 * over budget warns (finance is notified) or, if the organization chose so, is refused.
 */
@Service
public class BudgetService {
    /** Orders that commit money until they are invoiced. */
    private static final String COMMITTING = "('APPROVED','SENT','PARTIALLY_RECEIVED','FULLY_RECEIVED')";

    private final BudgetRepository budgets;
    private final JdbcTemplate jdbc;
    private final OrganizationSettings org;
    private final AuditService audit;
    private final NotificationService notifications;
    private final com.orbis.fx.ExchangeRateService fx;

    public BudgetService(BudgetRepository budgets, JdbcTemplate jdbc, OrganizationSettings org, AuditService audit, NotificationService notifications,
                         com.orbis.fx.ExchangeRateService fx) {
        this.fx = fx;
        this.budgets = budgets;
        this.jdbc = jdbc;
        this.org = org;
        this.audit = audit;
        this.notifications = notifications;
    }

    public record BudgetRequest(@NotBlank @Size(max = 100) String department, @Min(2000) @Max(2100) int year,
                                @NotNull @DecimalMin("0") @Digits(integer = 17, fraction = 2) BigDecimal amount) {}

    public record BudgetView(UUID id, String department, int year, String currency, BigDecimal amount, BigDecimal committed, BigDecimal spent,
                             BigDecimal inApproval, BigDecimal remaining, BigDecimal usedPercent, long unconverted) {}

    /** What a submission would do to a budget. {@code budget} is null when the department has none for that year. */
    public record BudgetCheck(String department, int year, String currency, BigDecimal budget, BigDecimal committed, BigDecimal spent, BigDecimal remaining,
                              BigDecimal amount, boolean overBudget, boolean blocking) {}

    // ---------- managing budgets ----------

    @PreAuthorize("hasAuthority('BUDGET_MANAGE')")
    @Transactional
    public BudgetView set(BudgetRequest r) {
        UUID tid = TenantContext.requireTenantId();
        String dept = r.department().trim();
        Optional<Budget> existing = budgets.findByTenantIdAndDepartmentKeyAndYear(tid, Budget.keyOf(dept), r.year());
        Budget b;
        Map<String, Object> before = null;
        if (existing.isPresent()) {
            b = existing.get();
            before = Map.of("amount", b.getAmount());
            b.setAmount(r.amount());
        } else {
            b = budgets.save(new Budget(tid, dept, r.year(), r.amount(), org.currency(tid)));
        }
        audit.record(tid, TenantContext.currentUserId(), "BUDGET_SET", "Budget", b.getId(), before,
                Map.of("department", b.getDepartment(), "year", b.getYear(), "amount", r.amount()));
        return view(tid, b);
    }

    @PreAuthorize("hasAuthority('BUDGET_MANAGE')")
    @Transactional
    public void delete(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        Budget b = budgets.findByIdAndTenantId(id, tid).orElseThrow(() -> BusinessException.notFound("Budget"));
        budgets.deleteByIdAndTenantId(b.getId(), tid);
        audit.record(tid, TenantContext.currentUserId(), "BUDGET_DELETED", "Budget", id, Map.of("department", b.getDepartment(), "year", b.getYear(), "amount", b.getAmount()), null);
    }

    @PreAuthorize("hasAnyAuthority('BUDGET_MANAGE', 'ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public List<BudgetView> list(int year) {
        UUID tid = TenantContext.requireTenantId();
        return budgets.findByTenantIdAndYearOrderByDepartmentKeyAsc(tid, year).stream().map(b -> view(tid, b)).toList();
    }

    /** Remaining budget for a form, before anything is submitted. Anyone who can raise spending may ask. */
    @PreAuthorize("hasAnyAuthority('REQ_CREATE', 'PO_WRITE', 'INVOICE_WRITE', 'BUDGET_MANAGE')")
    @Transactional(readOnly = true)
    public BudgetCheck preview(String department, LocalDate date, BigDecimal amount) {
        return evaluate(TenantContext.requireTenantId(), department, date == null ? LocalDate.now(ZoneOffset.UTC) : date, amount == null ? BigDecimal.ZERO : amount, null);
    }

    // ---------- checks used by other modules when a document is submitted ----------

    /**
     * Checks a document about to be submitted. Over budget: refused (422 OVER_BUDGET) if the organization blocks, otherwise audited and finance notified.
     * Amounts in another currency are converted at the rate of the document date; without a known rate the document is not checked,
     * unless the organization blocks, in which case it is refused (422 NO_EXCHANGE_RATE). Documents without a department are not checked.
     * @return the check, or null when no budget applies
     */
    @Transactional
    public BudgetCheck checkSubmission(String department, LocalDate date, BigDecimal amount, String currency, String entityType, UUID entityId, String ref) {
        UUID tid = TenantContext.requireTenantId();
        if (department == null || department.isBlank()) return null;
        Optional<BigDecimal> base = fx.toBase(currency, date, amount);
        if (base.isEmpty()) {
            boolean hasBudget = budgets.findByTenantIdAndDepartmentKeyAndYear(tid, Budget.keyOf(department), date.getYear()).isPresent();
            if (hasBudget && org.budgetBlocking(tid)) {
                throw BusinessException.rule("NO_EXCHANGE_RATE", "No exchange rate from " + currency + " on or before " + date + " is known, so " + ref
                        + " cannot be checked against the budget; add the rate in Settings");
            }
            return null;
        }
        amount = base.get();
        String baseCurrency = org.currency(tid);
        BudgetCheck c = evaluate(tid, department, date, amount, entityId);
        if (c.budget() == null || !c.overBudget()) return c;
        String msg = ref + " (" + amount.toPlainString() + " " + baseCurrency + ") exceeds the " + c.year() + " budget of " + c.department() + ": "
                + c.remaining().max(BigDecimal.ZERO).toPlainString() + " " + baseCurrency + " left of " + c.budget().toPlainString();
        if (c.blocking()) throw BusinessException.rule("OVER_BUDGET", msg);
        audit.record(tid, TenantContext.currentUserId(), "BUDGET_EXCEEDED", entityType, entityId, null,
                Map.of("department", c.department(), "year", c.year(), "budget", c.budget(), "remaining", c.remaining(), "amount", amount, "ref", ref));
        notifications.notifyRole(tid, Role.FINANCE_MANAGER, "BUDGET_EXCEEDED", "Over budget: " + c.department(), msg, entityType, entityId);
        return c;
    }

    // ---------- arithmetic ----------

    private BudgetCheck evaluate(UUID tid, String department, LocalDate date, BigDecimal amount, UUID self) {
        int year = date.getYear();
        String dept = department == null ? "" : department.trim();
        String currency = org.currency(tid);
        boolean blocking = org.budgetBlocking(tid);
        Optional<Budget> b = dept.isEmpty() ? Optional.empty() : budgets.findByTenantIdAndDepartmentKeyAndYear(tid, Budget.keyOf(dept), year);
        if (b.isEmpty()) return new BudgetCheck(dept, year, currency, null, null, null, null, amount, false, blocking);
        BigDecimal committed = committed(tid, Budget.keyOf(dept), year, self);
        BigDecimal spent = spent(tid, Budget.keyOf(dept), year);
        BigDecimal remaining = b.get().getAmount().subtract(committed).subtract(spent);
        return new BudgetCheck(b.get().getDepartment(), year, currency, b.get().getAmount(), committed, spent, remaining, amount,
                amount.compareTo(remaining) > 0, blocking);
    }

    private BudgetView view(UUID tid, Budget b) {
        String key = Budget.keyOf(b.getDepartment());
        BigDecimal committed = committed(tid, key, b.getYear(), null);
        BigDecimal spent = spent(tid, key, b.getYear());
        BigDecimal inApproval = jdbc.queryForObject("""
            SELECT coalesce(sum(orbis_to_base(tenant_id, currency, order_date, grand_total)), 0) FROM purchase_order
            WHERE tenant_id = ? AND lower(department) = ? AND status = 'PENDING_APPROVAL' AND extract(year FROM order_date) = ?""", BigDecimal.class, tid, key, b.getYear());
        Long unconverted = jdbc.queryForObject("""
            SELECT (SELECT count(*) FROM purchase_order WHERE tenant_id = ? AND lower(department) = ? AND status IN %s AND extract(year FROM order_date) = ?
                      AND orbis_to_base(tenant_id, currency, order_date, grand_total) IS NULL)
                 + (SELECT count(*) FROM invoice i LEFT JOIN purchase_order po ON po.tenant_id = i.tenant_id AND po.id = i.purchase_order_id
                    WHERE i.tenant_id = ? AND lower(coalesce(po.department, i.department)) = ? AND i.status IN ('APPROVED','PAID') AND extract(year FROM i.invoice_date) = ?
                      AND orbis_to_base(i.tenant_id, i.currency, i.invoice_date, i.grand_total) IS NULL)""".formatted(COMMITTING), Long.class, tid, key, b.getYear(), tid, key, b.getYear());
        BigDecimal remaining = b.getAmount().subtract(committed).subtract(spent);
        BigDecimal used = b.getAmount().signum() == 0 ? null
                : committed.add(spent).multiply(BigDecimal.valueOf(100)).divide(b.getAmount(), 1, java.math.RoundingMode.HALF_UP);
        return new BudgetView(b.getId(), b.getDepartment(), b.getYear(), b.getCurrency(), b.getAmount(), committed, spent, inApproval.setScale(2, java.math.RoundingMode.HALF_UP), remaining, used,
                unconverted == null ? 0 : unconverted);
    }

    /** Approved, not yet fully invoiced orders: what is left of each order after its approved and paid invoices. */
    private BigDecimal committed(UUID tid, String key, int year, UUID self) {
        // an order and its invoices share the order's currency, so the remainder is converted once, at the order date
        return jdbc.queryForObject("""
            SELECT coalesce(sum(orbis_to_base(po.tenant_id, po.currency, po.order_date, greatest(po.grand_total - coalesce(inv.total, 0), 0))), 0)::numeric(19,2)
            FROM purchase_order po
            LEFT JOIN (SELECT purchase_order_id, sum(grand_total) AS total FROM invoice
                       WHERE tenant_id = ? AND status IN ('APPROVED','PAID') AND purchase_order_id IS NOT NULL GROUP BY purchase_order_id) inv
              ON inv.purchase_order_id = po.id
            WHERE po.tenant_id = ? AND lower(po.department) = ? AND po.status IN %s AND extract(year FROM po.order_date) = ?
              AND po.id <> ?""".formatted(COMMITTING), BigDecimal.class, tid, tid, key, year, self == null ? new UUID(0, 0) : self);
    }

    /** Approved and paid invoices of the department (through their order, or directly without one), net of approved credit notes. */
    private BigDecimal spent(UUID tid, String key, int year) {
        return jdbc.queryForObject("""
            SELECT coalesce(sum(orbis_to_base(i.tenant_id, i.currency, i.invoice_date, i.grand_total - coalesce(cn.total, 0))), 0)::numeric(19,2)
            FROM invoice i
            LEFT JOIN purchase_order po ON po.tenant_id = i.tenant_id AND po.id = i.purchase_order_id
            LEFT JOIN (SELECT invoice_id, sum(grand_total) AS total FROM credit_note WHERE tenant_id = ? AND status IN ('APPROVED','SETTLED') GROUP BY invoice_id) cn
              ON cn.invoice_id = i.id
            WHERE i.tenant_id = ? AND i.status IN ('APPROVED','PAID') AND extract(year FROM i.invoice_date) = ?
              AND lower(coalesce(po.department, i.department)) = ?""", BigDecimal.class, tid, tid, year, key);
    }
}
