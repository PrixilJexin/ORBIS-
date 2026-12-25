package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

class AnalyticsTest extends ProcurementTestBase {

    private static BigDecimal n(JsonNode v) { return new BigDecimal(v.asText()); }

    private JsonNode get(Login who, String path) { return call(HttpMethod.GET, path, who.token(), null).getBody(); }

    /** Order 10 x 5 (+19% = 59.50), fully received, invoiced, approved. */
    private String settledInvoice(Team t, String supplier, String number) {
        Order o = orderWithReceipt(t, supplier, "10", "5", "10");
        String inv = createInvoiceOk(t.pm(), invoiceBody(o.id(), number, invLine(o.lineIds().get(0), "10", "5", "19")));
        submitInvoice(t.pm(), inv);
        approve(t.fm(), "invoices", inv);
        return inv;
    }

    @Test
    void dashboardsAggregateTheOrganizationsData() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String inv = settledInvoice(t, supplier, "SI-A1");

        JsonNode o = get(t.fm(), "/api/v1/analytics/overview");
        assertThat(n(o.get("spendInPeriod"))).isEqualByComparingTo("59.50");
        assertThat(n(o.get("payablesOutstanding"))).isEqualByComparingTo("59.50");
        assertThat(n(o.get("payablesOverdue"))).isEqualByComparingTo("0");
        assertThat(n(o.get("inventoryValue"))).isEqualByComparingTo("50.00");
        assertThat(o.get("openPurchaseOrders").asInt()).isZero();
        assertThat(o.get("pendingApprovals").asInt()).isZero();

        JsonNode p = get(t.pm(), "/api/v1/analytics/procurement");
        assertThat(p.at("/spendByMonth/0/month").asText()).isEqualTo(LocalDate.now(ZoneOffset.UTC).toString().substring(0, 7));
        assertThat(n(p.at("/spendByMonth/0/spend"))).isEqualByComparingTo("59.50");
        assertThat(p.at("/spendBySupplier/0/orders").asInt()).isEqualTo(1);
        assertThat(p.at("/ordersByStatus/0/status").asText()).isEqualTo("FULLY_RECEIVED");
        assertThat(p.at("/supplierPerformance/0/orders").asInt()).isEqualTo(1);
        assertThat(n(p.at("/supplierPerformance/0/avgInvoicePriceVariancePercent"))).isEqualByComparingTo("0");
        assertThat(p.at("/approvalTurnaroundHours/0/entityType").asText()).isNotBlank();

        JsonNode i = get(t.owner(), "/api/v1/analytics/inventory");
        assertThat(n(i.get("totalValue"))).isEqualByComparingTo("50.00");
        assertThat(i.at("/valuationByCategory/0/category").asText()).isEqualTo("Hydraulics");
        assertThat(i.at("/movementsByType/0/type").asText()).isEqualTo("GOODS_RECEIPT");

        JsonNode f = get(t.fm(), "/api/v1/analytics/finance");
        assertThat(f.at("/invoicesByStatus/0/status").asText()).isEqualTo("APPROVED");
        assertThat(n(f.at("/invoicesByStatus/0/total"))).isEqualByComparingTo("59.50");
        assertThat(f.at("/payablesAging/0/bucket").asText()).isEqualTo("1_NOT_DUE");
        assertThat(f.get("invoicesInPeriod").asInt()).isEqualTo(1);
        assertThat(n(f.get("exceptionRatePercent"))).isEqualByComparingTo("0");

        call(HttpMethod.POST, "/api/v1/invoices/" + inv + "/pay", t.fm().token(), Map.of("paymentReference", "PAY-1"));
        JsonNode after = get(t.fm(), "/api/v1/analytics/finance");
        assertThat(n(after.get("paidInPeriod"))).isEqualByComparingTo("59.50");
        assertThat(n(get(t.fm(), "/api/v1/analytics/overview").get("payablesOutstanding"))).isEqualByComparingTo("0");
    }

    @Test
    void overdueInvoicesAndExceptionsShowUpInFinance() {
        Team t = team();
        String inv = settledInvoice(t, createSupplier(t.pm()), "SI-A2");
        jdbc.update("UPDATE invoice SET due_date = current_date - 45 WHERE id = ?::uuid", inv);
        JsonNode f = get(t.fm(), "/api/v1/analytics/finance");
        assertThat(f.at("/payablesAging/0/bucket").asText()).isEqualTo("3_OVERDUE_31_60");
        assertThat(n(get(t.fm(), "/api/v1/analytics/overview").get("payablesOverdue"))).isEqualByComparingTo("59.50");

        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        String bad = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-A3", invLine(o.lineIds().get(0), "10", "5", "19")));
        submitInvoice(t.pm(), bad);
        JsonNode f2 = get(t.fm(), "/api/v1/analytics/finance");
        assertThat(f2.get("invoicesWithExceptions").asInt()).isEqualTo(1);
        assertThat(n(f2.get("exceptionRatePercent"))).isEqualByComparingTo("50.0");
        assertThat(f2.at("/exceptionsByCode/0/code").asText()).isEqualTo("NO_RECEIPT");
        assertThat(get(t.fm(), "/api/v1/analytics/overview").get("invoicesWithMatchExceptions").asInt()).isEqualTo(1);
    }

    @Test
    void accessRangeAndTenantRules() {
        Team a = team();
        Team b = team();
        settledInvoice(a, createSupplier(a.pm()), "SI-A4");

        for (Login who : new Login[] {a.emp(), a.wm()}) {
            assertThat(call(HttpMethod.GET, "/api/v1/analytics/overview", who.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(call(HttpMethod.GET, "/api/v1/analytics/overview", a.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/analytics/overview", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.GET, "/api/v1/analytics/overview?from=2026-05-01&to=2026-01-01", a.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/v1/analytics/overview?from=garbage", a.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, "/api/v1/analytics/export/unknown.csv", a.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        JsonNode other = get(b.owner(), "/api/v1/analytics/overview");
        assertThat(n(other.get("spendInPeriod"))).isEqualByComparingTo("0");
        assertThat(n(other.get("inventoryValue"))).isEqualByComparingTo("0");
        assertThat(get(b.owner(), "/api/v1/analytics/procurement").get("spendBySupplier").size()).isZero();
        // a range with no activity is empty, not an error
        assertThat(n(get(a.fm(), "/api/v1/analytics/overview?from=2020-01-01&to=2020-12-31").get("spendInPeriod"))).isEqualByComparingTo("0");
    }

    @Test
    void csvExportsAreCompleteAndSafeInSpreadsheets() {
        Team t = team();
        var hostile = call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), supplierBody("=HYPERLINK(\"http://evil.example\",\"x\"), Ltd"));
        assertThat(hostile.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String supplier = hostile.getBody().get("id").asText();
        settledInvoice(t, supplier, "SI-A5");

        var res = rest.exchange("/api/v1/analytics/export/supplier-spend.csv", HttpMethod.GET, new HttpEntity<>(bearer(t.fm().token())), byte[].class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getHeaders().getContentType().toString()).startsWith("text/csv");
        assertThat(res.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("attachment").contains("supplier-spend.csv");
        String csv = new String(res.getBody(), StandardCharsets.UTF_8);
        String[] lines = csv.split("\r\n");
        assertThat(lines[0]).isEqualTo("\uFEFFcode,supplier,orders,spend");
        assertThat(lines).hasSize(2);
        // the cell is neutralised with a leading apostrophe and quoted because it contains commas and quotes
        assertThat(lines[1]).contains("\"'=HYPERLINK(\"\"http://evil.example\"\",\"\"x\"\"), Ltd\"").endsWith(",1,59.50");
        assertThat(lines[1]).doesNotContain(",=HYPERLINK");

        for (String report : new String[] {"purchase-orders", "invoices", "inventory-valuation"}) {
            var r = rest.exchange("/api/v1/analytics/export/" + report + ".csv", HttpMethod.GET, new HttpEntity<>(bearer(t.fm().token())), byte[].class);
            assertThat(r.getStatusCode()).as(report).isEqualTo(HttpStatus.OK);
            assertThat(new String(r.getBody(), StandardCharsets.UTF_8).split("\r\n").length).as(report).isEqualTo(2);
        }
        var denied = rest.exchange("/api/v1/analytics/export/invoices.csv", HttpMethod.GET, new HttpEntity<>(bearer(t.emp().token())), String.class);
        assertThat(denied.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void auditLogCanBeSearchedByFinanceAndStaysInsideTheTenant() {
        Team a = team();
        Team b = team();
        String inv = settledInvoice(a, createSupplier(a.pm()), "SI-A6");

        JsonNode all = get(a.fm(), "/api/v1/audit-logs?size=100");
        assertThat(all.get("totalElements").asInt()).isGreaterThan(5);
        JsonNode byEntity = get(a.fm(), "/api/v1/audit-logs?entityType=Invoice&entityId=" + inv);
        java.util.List<String> actions = new java.util.ArrayList<>();
        byEntity.get("items").forEach(e -> actions.add(e.get("action").asText()));
        assertThat(actions).contains("INVOICE_CREATED", "INVOICE_SUBMITTED", "INVOICE_APPROVED");
        JsonNode created = null;
        for (JsonNode e : byEntity.get("items")) if (e.get("action").asText().equals("INVOICE_CREATED")) created = e;
        assertThat(created.get("userName").asText()).contains("PROCUREMENT_MANAGER");
        assertThat(created.at("/updated/supplierInvoiceNumber").asText()).isEqualTo("SI-A6");
        assertThat(created.get("correlationId").asText()).isNotBlank();

        assertThat(get(a.fm(), "/api/v1/audit-logs?action=INVOICE_APPROVED").get("totalElements").asInt()).isEqualTo(1);
        assertThat(get(a.fm(), "/api/v1/audit-logs?userId=" + a.pm().userId()).get("items").size()).isGreaterThan(0);
        assertThat(get(a.fm(), "/api/v1/audit-logs?from=2099-01-01T00:00:00Z").get("totalElements").asInt()).isZero();
        assertThat(get(a.fm(), "/api/v1/audit-logs?size=3").get("items").size()).isEqualTo(3);

        assertThat(call(HttpMethod.GET, "/api/v1/audit-logs", a.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/audit-logs", a.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(get(b.owner(), "/api/v1/audit-logs?entityId=" + inv).get("totalElements").asInt()).isZero();
        for (JsonNode e : get(b.owner(), "/api/v1/audit-logs?size=100").get("items")) {
            assertThat(e.get("userId").isNull() || !e.get("userId").asText().equals(a.pm().userId().toString())).isTrue();
        }
    }
}
