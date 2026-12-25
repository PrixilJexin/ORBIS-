package com.orbis.integration;

import com.orbis.common.BusinessException;
import com.orbis.tenancy.TenantContext;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Simulated SAP adapter. It shows how ORBIS records would look when handed to an SAP system, using the field names of
 * the standard interfaces (ORDERS05 purchase-order IDoc, LFA1 vendor master, MARD storage-location stock). It only
 * builds the payloads: nothing is ever sent to an SAP system, which keeps the integration contract testable and safe.
 */
@Service
public class SapAdapter {
    static final int MAX = 50;
    private final JdbcTemplate jdbc;
    private final IntegrationLogService logs;

    public SapAdapter(JdbcTemplate jdbc, IntegrationLogService logs) {
        this.jdbc = jdbc;
        this.logs = logs;
    }

    public record Preview(String system, String messageType, boolean simulated, int count, List<Map<String, Object>> payloads) {}

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public Preview preview(String kind, List<UUID> ids) {
        UUID tid = TenantContext.requireTenantId();
        if (ids != null && ids.size() > MAX) throw BusinessException.rule("TOO_MANY_IDS", "At most " + MAX + " records per preview");
        Preview p = switch (kind) {
            case "purchase-orders" -> new Preview("SAP-SIMULATED", "ORDERS05", true, 0, purchaseOrders(tid, ids));
            case "suppliers" -> new Preview("SAP-SIMULATED", "LFA1", true, 0, suppliers(tid, ids));
            case "inventory" -> new Preview("SAP-SIMULATED", "MARD", true, 0, inventory(tid, ids));
            default -> throw BusinessException.notFound("Preview type");
        };
        Preview result = new Preview(p.system(), p.messageType(), true, p.payloads().size(), p.payloads());
        logs.record(tid, "SAP", kind, true, null, "Built " + result.count() + " " + result.messageType() + " payload(s); nothing was transmitted", null);
        return result;
    }

    private static String pgArray(List<UUID> ids) {
        return "{" + ids.stream().map(UUID::toString).collect(java.util.stream.Collectors.joining(",")) + "}";
    }

    private List<Map<String, Object>> purchaseOrders(UUID tid, List<UUID> ids) {
        List<Map<String, Object>> orders = ids == null || ids.isEmpty()
            ? jdbc.queryForList("SELECT p.id, p.number, p.currency, p.order_date, p.payment_terms, p.grand_total, s.code AS vendor FROM purchase_order p JOIN supplier s ON s.tenant_id=p.tenant_id AND s.id=p.supplier_id WHERE p.tenant_id=? AND p.status <> 'DRAFT' ORDER BY p.created_at DESC LIMIT 20", tid)
            : jdbc.queryForList("SELECT p.id, p.number, p.currency, p.order_date, p.payment_terms, p.grand_total, s.code AS vendor FROM purchase_order p JOIN supplier s ON s.tenant_id=p.tenant_id AND s.id=p.supplier_id WHERE p.tenant_id=? AND p.id = ANY (?::uuid[]) ORDER BY p.number", tid, pgArray(ids));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> o : orders) {
            List<Map<String, Object>> items = new ArrayList<>();
            for (Map<String, Object> l : jdbc.queryForList("SELECT line_no, sku, description, quantity, unit_price, line_subtotal FROM po_line WHERE tenant_id=? AND purchase_order_id=? ORDER BY line_no", tid, o.get("id"))) {
                Map<String, Object> item = new LinkedHashMap<>();
                item.put("POSEX", String.format("%06d", ((Number) l.get("line_no")).intValue() * 10));
                item.put("MATNR", l.get("sku"));
                item.put("ARKTX", l.get("description"));
                item.put("MENGE", plain(l.get("quantity")));
                item.put("PREIS", plain(l.get("unit_price")));
                item.put("NETWR", plain(l.get("line_subtotal")));
                items.add(item);
            }
            Map<String, Object> idoc = new LinkedHashMap<>();
            idoc.put("EDI_DC40", Map.of("IDOCTYP", "ORDERS05", "MESTYP", "ORDERS", "DIRECT", "1"));
            idoc.put("E1EDK01", Map.of("BELNR", o.get("number"), "CURCY", o.get("currency"), "BSART", "NB", "ZTERM", String.valueOf(o.get("payment_terms") == null ? "" : o.get("payment_terms"))));
            idoc.put("E1EDKA1", Map.of("PARVW", "LF", "PARTN", o.get("vendor")));
            idoc.put("E1EDP01", items);
            idoc.put("E1EDS01", Map.of("SUMID", "011", "SUMME", plain(o.get("grand_total"))));
            out.add(idoc);
        }
        return out;
    }

    private List<Map<String, Object>> suppliers(UUID tid, List<UUID> ids) {
        String cols = "code, legal_name, country, vat_id, payment_terms, email, address";
        List<Map<String, Object>> rows = ids == null || ids.isEmpty()
            ? jdbc.queryForList("SELECT " + cols + " FROM supplier WHERE tenant_id=? ORDER BY code LIMIT 20", tid)
            : jdbc.queryForList("SELECT " + cols + " FROM supplier WHERE tenant_id=? AND id = ANY (?::uuid[]) ORDER BY code", tid, pgArray(ids));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> s : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("LIFNR", s.get("code"));
            m.put("NAME1", s.get("legal_name"));
            m.put("LAND1", s.get("country"));
            m.put("STCEG", s.get("vat_id"));
            m.put("ZTERM", s.get("payment_terms"));
            m.put("SMTP_ADDR", s.get("email"));
            m.put("STRAS", s.get("address"));
            out.add(m);
        }
        return out;
    }

    private List<Map<String, Object>> inventory(UUID tid, List<UUID> ids) {
        String base = "SELECT p.sku, p.unit, p.unit_cost, w.code AS warehouse, s.quantity, s.reserved FROM stock_level s JOIN product p ON p.tenant_id=s.tenant_id AND p.id=s.product_id JOIN warehouse w ON w.tenant_id=s.tenant_id AND w.id=s.warehouse_id WHERE s.tenant_id=?";
        List<Map<String, Object>> rows = ids == null || ids.isEmpty()
            ? jdbc.queryForList(base + " ORDER BY p.sku, w.code LIMIT 50", tid)
            : jdbc.queryForList(base + " AND s.product_id = ANY (?::uuid[]) ORDER BY p.sku, w.code", tid, pgArray(ids));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("MATNR", r.get("sku"));
            m.put("LGORT", r.get("warehouse"));
            m.put("LABST", plain(r.get("quantity")));
            m.put("SPEME", plain(r.get("reserved")));
            m.put("MEINS", r.get("unit"));
            m.put("VERPR", plain(r.get("unit_cost")));
            out.add(m);
        }
        return out;
    }

    private static String plain(Object v) { return v instanceof BigDecimal d ? d.stripTrailingZeros().toPlainString() : String.valueOf(v); }
}
