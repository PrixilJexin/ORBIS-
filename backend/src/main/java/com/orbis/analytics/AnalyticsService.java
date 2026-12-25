package com.orbis.analytics;

import com.orbis.common.BusinessException;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reporting read model. Reads across module tables with plain SQL (never writes), always filtered by the caller's
 * organization. Money is summed in the database from NUMERIC columns, so there is no floating point anywhere.
 */
@Service
public class AnalyticsService {
    /** What is still owed on an approved invoice: its total minus approved or settled credit notes. Used with alias i. */
    private static final String NET_PAYABLE = "(i.grand_total - coalesce((SELECT sum(c.grand_total) FROM credit_note c WHERE c.tenant_id=i.tenant_id AND c.invoice_id=i.id AND c.status IN ('APPROVED','SETTLED')),0))";

    private static final String COMMITTED = "('APPROVED','SENT','PARTIALLY_RECEIVED','FULLY_RECEIVED','CLOSED')";
    private final JdbcTemplate jdbc;

    public AnalyticsService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public record Range(LocalDate from, LocalDate to) {
        public static Range of(LocalDate from, LocalDate to) {
            LocalDate end = to != null ? to : LocalDate.now(ZoneOffset.UTC);
            LocalDate start = from != null ? from : end.minusDays(89);
            if (start.isAfter(end)) throw BusinessException.rule("INVALID_RANGE", "The start date must not be after the end date");
            if (start.plusYears(5).isBefore(end)) throw BusinessException.rule("RANGE_TOO_LARGE", "The date range can span at most five years");
            return new Range(start, end);
        }
    }

    private static UUID tid() { return TenantContext.requireTenantId(); }

    private List<Map<String, Object>> rows(String sql, Object... args) { return jdbc.queryForList(sql, args); }

    private BigDecimal sum(String sql, Object... args) {
        BigDecimal v = jdbc.queryForObject(sql, BigDecimal.class, args);
        return v == null ? BigDecimal.ZERO : v;
    }

    private long count(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    // ---------- dashboards ----------

    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public Map<String, Object> overview(Range r) {
        UUID t = tid();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", r.from());
        m.put("to", r.to());
        m.put("openRequisitions", count("SELECT count(*) FROM purchase_requisition WHERE tenant_id=? AND status IN ('SUBMITTED','UNDER_REVIEW')", t));
        m.put("pendingApprovals", count("SELECT count(*) FROM workflow_instance WHERE tenant_id=? AND status='PENDING'", t));
        m.put("openPurchaseOrders", count("SELECT count(*) FROM purchase_order WHERE tenant_id=? AND status IN ('APPROVED','SENT','PARTIALLY_RECEIVED')", t));
        m.put("spendInPeriod", sum("SELECT coalesce(sum(orbis_to_base(tenant_id, currency, order_date, grand_total)),0) FROM purchase_order WHERE tenant_id=? AND status IN " + COMMITTED + " AND order_date BETWEEN ? AND ?", t, r.from(), r.to()));
        m.put("invoicesAwaitingApproval", count("SELECT count(*) FROM invoice WHERE tenant_id=? AND status='PENDING_APPROVAL'", t));
        m.put("invoicesWithMatchExceptions", count("SELECT count(*) FROM invoice WHERE tenant_id=? AND status='MATCH_EXCEPTION'", t));
        m.put("payablesOutstanding", sum("SELECT coalesce(sum(orbis_to_base(i.tenant_id, i.currency, i.invoice_date, " + NET_PAYABLE + ")),0) FROM invoice i WHERE i.tenant_id=? AND i.status='APPROVED'", t));
        m.put("baseCurrency", jdbc.queryForObject("SELECT currency FROM organization WHERE id=?", String.class, t));
        m.put("unconvertedDocuments", count("""
            SELECT (SELECT count(*) FROM purchase_order WHERE tenant_id=? AND order_date BETWEEN ? AND ? AND orbis_to_base(tenant_id, currency, order_date, grand_total) IS NULL)
                 + (SELECT count(*) FROM invoice WHERE tenant_id=? AND invoice_date BETWEEN ? AND ? AND orbis_to_base(tenant_id, currency, invoice_date, grand_total) IS NULL)""",
                t, r.from(), r.to(), t, r.from(), r.to()));
        m.put("payablesOverdue", sum("SELECT coalesce(sum(orbis_to_base(i.tenant_id, i.currency, i.invoice_date, " + NET_PAYABLE + ")),0) FROM invoice i WHERE i.tenant_id=? AND i.status='APPROVED' AND i.due_date < ?", t, today));
        m.put("creditNotesAwaitingApproval", count("SELECT count(*) FROM credit_note WHERE tenant_id=? AND status='PENDING_APPROVAL'", t));
        m.put("inventoryValue", inventoryValue(t));
        m.put("lowStockProducts", lowStockCount(t));
        m.put("outOfStockProducts", count("""
            SELECT count(*) FROM product p WHERE p.tenant_id=? AND p.status='ACTIVE'
              AND coalesce((SELECT sum(s.quantity) FROM stock_level s WHERE s.tenant_id=p.tenant_id AND s.product_id=p.id),0) <= 0""", t));
        return m;
    }

    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public Map<String, Object> procurement(Range r) {
        UUID t = tid();
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", r.from());
        m.put("to", r.to());
        m.put("spendByMonth", rows("""
            SELECT to_char(order_date,'YYYY-MM') AS month, count(*) AS orders, sum(orbis_to_base(tenant_id, currency, order_date, grand_total)) AS spend
            FROM purchase_order WHERE tenant_id=? AND status IN %s AND order_date BETWEEN ? AND ?
            GROUP BY 1 ORDER BY 1""".formatted(COMMITTED), t, r.from(), r.to()));
        m.put("spendBySupplier", rows("""
            SELECT s.id AS "supplierId", s.legal_name AS supplier, count(*) AS orders, sum(orbis_to_base(p.tenant_id, p.currency, p.order_date, p.grand_total)) AS spend
            FROM purchase_order p JOIN supplier s ON s.tenant_id=p.tenant_id AND s.id=p.supplier_id
            WHERE p.tenant_id=? AND p.status IN %s AND p.order_date BETWEEN ? AND ?
            GROUP BY s.id, s.legal_name ORDER BY spend DESC, s.legal_name LIMIT 10""".formatted(COMMITTED), t, r.from(), r.to()));
        m.put("ordersByStatus", rows("SELECT status, count(*) AS count, sum(orbis_to_base(tenant_id, currency, order_date, grand_total)) AS total FROM purchase_order WHERE tenant_id=? AND order_date BETWEEN ? AND ? GROUP BY status ORDER BY status", t, r.from(), r.to()));
        m.put("requisitionsByStatus", rows("SELECT status, count(*) AS count FROM purchase_requisition WHERE tenant_id=? AND created_at >= ? AND created_at < ? GROUP BY status ORDER BY status",
                t, r.from().atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC), r.to().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC)));
        m.put("approvalTurnaroundHours", rows("""
            SELECT entity_type AS "entityType", count(*) AS approvals,
                   round(avg(extract(epoch FROM (completed_at - created_at)) / 3600.0)::numeric, 1) AS "avgHours"
            FROM workflow_instance WHERE tenant_id=? AND status='APPROVED' AND completed_at IS NOT NULL
              AND created_at >= ? AND created_at < ? GROUP BY entity_type ORDER BY entity_type""",
                t, r.from().atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC), r.to().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC)));
        m.put("supplierPerformance", supplierPerformance(t, r));
        return m;
    }

    /** On-time delivery (first receipt on or before the promised date) and average invoice price variance per supplier. */
    private List<Map<String, Object>> supplierPerformance(UUID t, Range r) {
        return rows("""
            SELECT s.id AS "supplierId", s.legal_name AS supplier, count(*) AS orders,
                   count(*) FILTER (WHERE p.expected_delivery_date IS NOT NULL AND fr.first_receipt IS NOT NULL) AS "measuredDeliveries",
                   count(*) FILTER (WHERE p.expected_delivery_date IS NOT NULL AND fr.first_receipt IS NOT NULL AND fr.first_receipt <= p.expected_delivery_date) AS "onTimeDeliveries",
                   round(100.0 * count(*) FILTER (WHERE p.expected_delivery_date IS NOT NULL AND fr.first_receipt IS NOT NULL AND fr.first_receipt <= p.expected_delivery_date)
                         / nullif(count(*) FILTER (WHERE p.expected_delivery_date IS NOT NULL AND fr.first_receipt IS NOT NULL), 0), 1) AS "onTimePercent",
                   (SELECT round(avg((il.unit_price - pl.unit_price) * 100 / pl.unit_price), 2)
                      FROM invoice i JOIN invoice_line il ON il.invoice_id = i.id JOIN po_line pl ON pl.id = il.po_line_id
                     WHERE i.tenant_id = p.tenant_id AND i.supplier_id = s.id AND i.status <> 'CANCELLED' AND pl.unit_price > 0) AS "avgInvoicePriceVariancePercent"
            FROM purchase_order p
            JOIN supplier s ON s.tenant_id = p.tenant_id AND s.id = p.supplier_id
            LEFT JOIN (SELECT purchase_order_id, min(receipt_date) AS first_receipt FROM goods_receipt WHERE tenant_id = ? GROUP BY purchase_order_id) fr ON fr.purchase_order_id = p.id
            WHERE p.tenant_id = ? AND p.status IN %s AND p.order_date BETWEEN ? AND ?
            GROUP BY s.id, s.legal_name, p.tenant_id ORDER BY count(*) DESC, s.legal_name LIMIT 10""".formatted(COMMITTED), t, t, r.from(), r.to());
    }

    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public Map<String, Object> inventory(Range r) {
        UUID t = tid();
        var start = r.from().atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC);
        var end = r.to().plusDays(1).atStartOfDay().toInstant(ZoneOffset.UTC).atOffset(ZoneOffset.UTC);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", r.from());
        m.put("to", r.to());
        m.put("totalValue", inventoryValue(t));
        m.put("valuationByCategory", rows("""
            SELECT coalesce(p.category,'Uncategorised') AS category, count(DISTINCT p.id) AS products, sum(s.quantity) AS quantity, sum(s.quantity * p.unit_cost) AS value
            FROM stock_level s JOIN product p ON p.tenant_id=s.tenant_id AND p.id=s.product_id
            WHERE s.tenant_id=? GROUP BY 1 ORDER BY value DESC, 1""", t));
        m.put("movementsByType", rows("""
            SELECT type, count(*) AS movements, sum(abs(quantity_delta)) AS quantity
            FROM stock_movement WHERE tenant_id=? AND created_at >= ? AND created_at < ? GROUP BY type ORDER BY type""", t, start, end));
        m.put("topConsumed", rows("""
            SELECT p.id AS "productId", p.sku, p.name, sum(-m.quantity_delta) AS quantity
            FROM stock_movement m JOIN product p ON p.tenant_id=m.tenant_id AND p.id=m.product_id
            WHERE m.tenant_id=? AND m.type='CONSUMPTION' AND m.created_at >= ? AND m.created_at < ?
            GROUP BY p.id, p.sku, p.name ORDER BY quantity DESC, p.sku LIMIT 10""", t, start, end));
        m.put("lowStockProducts", lowStockCount(t));
        return m;
    }

    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public Map<String, Object> finance(Range r) {
        UUID t = tid();
        LocalDate today = LocalDate.now(ZoneOffset.UTC);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("from", r.from());
        m.put("to", r.to());
        m.put("invoicesByStatus", rows("SELECT status, count(*) AS count, sum(orbis_to_base(tenant_id, currency, invoice_date, grand_total)) AS total FROM invoice WHERE tenant_id=? AND invoice_date BETWEEN ? AND ? GROUP BY status ORDER BY status", t, r.from(), r.to()));
        m.put("paidInPeriod", sum("SELECT coalesce(sum(orbis_to_base(tenant_id, currency, paid_at, grand_total)),0) FROM invoice WHERE tenant_id=? AND status='PAID' AND paid_at BETWEEN ? AND ?", t, r.from(), r.to()));
        m.put("payablesAging", rows("""
            SELECT bucket, count(*) AS invoices, sum(grand_total) AS total FROM (
              SELECT orbis_to_base(i.tenant_id, i.currency, i.invoice_date, """ + NET_PAYABLE + """
                      ) AS grand_total, CASE WHEN i.due_date >= ? THEN '1_NOT_DUE' WHEN ? - i.due_date <= 30 THEN '2_OVERDUE_1_30'
                                       WHEN ? - i.due_date <= 60 THEN '3_OVERDUE_31_60' ELSE '4_OVERDUE_60_PLUS' END AS bucket
              FROM invoice i WHERE i.tenant_id=? AND i.status='APPROVED') x GROUP BY bucket ORDER BY bucket""", today, today, today, t));
        long total = count("SELECT count(*) FROM invoice WHERE tenant_id=? AND status <> 'CANCELLED' AND invoice_date BETWEEN ? AND ?", t, r.from(), r.to());
        long withExceptions = count("""
            SELECT count(*) FROM invoice i WHERE i.tenant_id=? AND i.status <> 'CANCELLED' AND i.invoice_date BETWEEN ? AND ?
              AND EXISTS (SELECT 1 FROM invoice_exception e WHERE e.tenant_id=i.tenant_id AND e.invoice_id=i.id)""", t, r.from(), r.to());
        m.put("invoicesInPeriod", total);
        m.put("invoicesWithExceptions", withExceptions);
        m.put("exceptionRatePercent", total == 0 ? BigDecimal.ZERO : BigDecimal.valueOf(withExceptions * 1000 / total, 1));
        m.put("exceptionsByCode", rows("SELECT e.code, count(*) AS count FROM invoice_exception e JOIN invoice i ON i.id=e.invoice_id WHERE e.tenant_id=? AND i.invoice_date BETWEEN ? AND ? GROUP BY e.code ORDER BY count DESC, e.code", t, r.from(), r.to()));
        // approved or paid spend without a purchase order, by the category on each line (net of tax)
        m.put("nonPoSpendByCategory", rows("""
            SELECT l.category, count(DISTINCT i.id) AS invoices, sum(orbis_to_base(i.tenant_id, i.currency, i.invoice_date, l.line_subtotal)) AS net FROM invoice i JOIN invoice_line l ON l.invoice_id = i.id
            WHERE i.tenant_id=? AND i.purchase_order_id IS NULL AND i.status IN ('APPROVED','PAID') AND i.invoice_date BETWEEN ? AND ?
            GROUP BY l.category ORDER BY net DESC, l.category""", t, r.from(), r.to()));
        return m;
    }

    private BigDecimal inventoryValue(UUID t) {
        return sum("SELECT coalesce(sum(s.quantity * p.unit_cost),0) FROM stock_level s JOIN product p ON p.tenant_id=s.tenant_id AND p.id=s.product_id WHERE s.tenant_id=?", t);
    }

    private long lowStockCount(UUID t) {
        return count("""
            SELECT count(*) FROM (
              SELECT p.id FROM product p JOIN stock_level s ON s.tenant_id=p.tenant_id AND s.product_id=p.id
              WHERE p.tenant_id=? AND p.status='ACTIVE' AND p.reorder_threshold > 0
              GROUP BY p.id, p.reorder_threshold HAVING sum(s.quantity) > 0 AND sum(s.quantity) <= p.reorder_threshold) x""", t);
    }

    // ---------- CSV export sources ----------

    public record Table(String filename, List<String> headers, List<List<Object>> rows) {}

    @PreAuthorize("hasAuthority('ANALYTICS_READ')")
    @Transactional(readOnly = true)
    public Table export(String report, Range r) {
        UUID t = tid();
        return switch (report) {
            case "purchase-orders" -> table("purchase-orders", """
                SELECT p.number, s.legal_name AS supplier, p.status, p.order_date, p.expected_delivery_date, p.currency, p.subtotal, p.tax_total, p.grand_total
                FROM purchase_order p JOIN supplier s ON s.tenant_id=p.tenant_id AND s.id=p.supplier_id
                WHERE p.tenant_id=? AND p.order_date BETWEEN ? AND ? ORDER BY p.order_date, p.number LIMIT 50000""", t, r.from(), r.to());
            case "invoices" -> table("invoices", """
                SELECT i.number, i.supplier_invoice_number, s.legal_name AS supplier, po.number AS purchase_order, i.status, i.invoice_date, i.due_date, i.currency,
                       i.subtotal, i.tax_total, i.grand_total, i.paid_at, i.payment_reference
                FROM invoice i JOIN supplier s ON s.tenant_id=i.tenant_id AND s.id=i.supplier_id LEFT JOIN purchase_order po ON po.tenant_id=i.tenant_id AND po.id=i.purchase_order_id
                WHERE i.tenant_id=? AND i.invoice_date BETWEEN ? AND ? ORDER BY i.invoice_date, i.number LIMIT 50000""", t, r.from(), r.to());
            case "supplier-spend" -> table("supplier-spend", """
                SELECT s.code, s.legal_name AS supplier, count(*) AS orders, sum(orbis_to_base(p.tenant_id, p.currency, p.order_date, p.grand_total)) AS spend
                FROM purchase_order p JOIN supplier s ON s.tenant_id=p.tenant_id AND s.id=p.supplier_id
                WHERE p.tenant_id=? AND p.status IN %s AND p.order_date BETWEEN ? AND ? GROUP BY s.code, s.legal_name ORDER BY spend DESC, s.code""".formatted(COMMITTED), t, r.from(), r.to());
            case "inventory-valuation" -> table("inventory-valuation", """
                SELECT p.sku, p.name, coalesce(p.category,'') AS category, w.code AS warehouse, s.quantity, s.reserved, p.unit_cost, s.quantity * p.unit_cost AS value
                FROM stock_level s JOIN product p ON p.tenant_id=s.tenant_id AND p.id=s.product_id JOIN warehouse w ON w.tenant_id=s.tenant_id AND w.id=s.warehouse_id
                WHERE s.tenant_id=? ORDER BY p.sku, w.code LIMIT 50000""", t);
            default -> throw BusinessException.notFound("Report");
        };
    }

    private Table table(String name, String sql, Object... args) {
        var data = new java.util.ArrayList<List<Object>>();
        List<String> headers = jdbc.query(sql, rs -> {
            var meta = rs.getMetaData();
            List<String> h = new java.util.ArrayList<>();
            for (int i = 1; i <= meta.getColumnCount(); i++) h.add(meta.getColumnLabel(i));
            while (rs.next()) {
                List<Object> row = new java.util.ArrayList<>();
                for (int i = 1; i <= meta.getColumnCount(); i++) row.add(rs.getObject(i));
                data.add(row);
            }
            return h;
        }, args);
        return new Table(name, headers, data);
    }
}
