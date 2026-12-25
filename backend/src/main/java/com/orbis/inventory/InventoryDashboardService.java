package com.orbis.inventory;

import com.orbis.inventory.InventoryDtos.*;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.sql.Date;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read-side aggregations over real stock data. Every statement is scoped by tenant_id. */
@Service
public class InventoryDashboardService {
    private static final String ON_HAND = """
        SELECT p.id, p.sku, p.name, p.reorder_threshold, COALESCE(SUM(s.quantity), 0) AS on_hand
        FROM product p LEFT JOIN stock_level s ON s.product_id = p.id AND s.tenant_id = p.tenant_id
        WHERE p.tenant_id = ? AND p.status = 'ACTIVE'
        GROUP BY p.id, p.sku, p.name, p.reorder_threshold""";

    private final JdbcTemplate jdbc;
    private final StockService stock;

    public InventoryDashboardService(JdbcTemplate jdbc, StockService stock) {
        this.jdbc = jdbc;
        this.stock = stock;
    }

    @PreAuthorize("hasAuthority('STOCK_READ')")
    @Transactional(readOnly = true)
    public Dashboard dashboard(int trendDays) {
        UUID tid = TenantContext.requireTenantId();
        int days = Math.min(Math.max(trendDays, 1), 365);

        long skus = jdbc.queryForObject("SELECT count(*) FROM product WHERE tenant_id = ? AND status = 'ACTIVE'", Long.class, tid);
        BigDecimal value = jdbc.queryForObject("""
            SELECT COALESCE(SUM(s.quantity * p.unit_cost), 0) FROM stock_level s JOIN product p ON p.id = s.product_id AND p.tenant_id = s.tenant_id
            WHERE s.tenant_id = ? AND s.quantity > 0""", BigDecimal.class, tid);

        List<ProductStock> low = jdbc.query("SELECT * FROM (" + ON_HAND + ") t WHERE reorder_threshold > 0 AND on_hand > 0 AND on_hand <= reorder_threshold ORDER BY sku",
                (rs, i) -> new ProductStock(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"), rs.getBigDecimal("on_hand"), rs.getBigDecimal("reorder_threshold")), tid);
        List<ProductStock> out = jdbc.query("SELECT * FROM (" + ON_HAND + ") t WHERE on_hand <= 0 ORDER BY sku",
                (rs, i) -> new ProductStock(rs.getObject("id", UUID.class), rs.getString("sku"), rs.getString("name"), rs.getBigDecimal("on_hand"), rs.getBigDecimal("reorder_threshold")), tid);

        List<WarehouseStock> byWarehouse = jdbc.query("""
            SELECT w.id, w.code, w.name, count(*) FILTER (WHERE s.quantity > 0) AS skus, COALESCE(SUM(s.quantity), 0) AS qty,
                   COALESCE(SUM(s.quantity * p.unit_cost) FILTER (WHERE s.quantity > 0), 0) AS value
            FROM warehouse w LEFT JOIN stock_level s ON s.warehouse_id = w.id AND s.tenant_id = w.tenant_id
            LEFT JOIN product p ON p.id = s.product_id AND p.tenant_id = s.tenant_id
            WHERE w.tenant_id = ? GROUP BY w.id, w.code, w.name ORDER BY w.code""",
                (rs, i) -> new WarehouseStock(rs.getObject("id", UUID.class), rs.getString("code"), rs.getString("name"), rs.getLong("skus"),
                        rs.getBigDecimal("qty"), rs.getBigDecimal("value")), tid);

        List<TrendPoint> trend = jdbc.query("""
            SELECT (created_at AT TIME ZONE 'UTC')::date AS day,
                   COALESCE(SUM(quantity_delta) FILTER (WHERE quantity_delta > 0), 0) AS inbound,
                   COALESCE(-SUM(quantity_delta) FILTER (WHERE quantity_delta < 0), 0) AS outbound
            FROM stock_movement WHERE tenant_id = ? AND created_at >= now() - make_interval(days => ?)
            GROUP BY 1 ORDER BY 1""",
                (rs, i) -> new TrendPoint(rs.getObject("day", Date.class).toLocalDate(), rs.getBigDecimal("inbound"), rs.getBigDecimal("outbound")), tid, days);

        return new Dashboard(skus, value.setScale(2, java.math.RoundingMode.HALF_UP), low, out, stock.recent(tid), byWarehouse, trend);
    }
}
