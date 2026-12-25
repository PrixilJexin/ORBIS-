package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class BudgetTest extends ProcurementTestBase {
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);
    private static final int YEAR = TODAY.getYear();

    private ResponseEntity<JsonNode> setBudget(Login who, String dept, String amount) {
        return call(HttpMethod.PUT, "/api/v1/budgets", who.token(), Map.of("department", dept, "year", YEAR, "amount", amount));
    }

    private JsonNode budgetOf(Login who, String dept) {
        for (JsonNode b : call(HttpMethod.GET, "/api/v1/budgets?year=" + YEAR, who.token(), null).getBody()) if (b.get("department").asText().equalsIgnoreCase(dept)) return b;
        throw new IllegalStateException("no budget " + dept);
    }

    private static BigDecimal n(JsonNode b, String f) { return new BigDecimal(b.get(f).asText()); }

    /** Creates a draft order charged to a department. */
    private String draftOrder(Team t, String supplier, String dept, String price) {
        Map<String, Object> body = poBody(supplier, poLine("1", price, "0"));
        body.put("department", dept);
        var c = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), body);
        assertThat(c.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(c.getBody().get("department").asText()).isEqualTo(dept);
        return c.getBody().get("id").asText();
    }

    private String nonPoInvoice(Team t, String supplier, String dept, String net) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("supplierId", supplier);
        b.put("department", dept);
        b.put("supplierInvoiceNumber", "S-" + uniq());
        b.put("invoiceDate", TODAY.toString());
        b.put("dueDate", TODAY.toString());
        b.put("lines", List.of(Map.of("category", "Advertising", "description", "Campaign", "quantity", "1", "unitPrice", net, "taxRate", "0")));
        return createInvoiceOk(t.pm(), b);
    }

    @Test
    void ordersCommitAndInvoicesSpendTheBudgetAndOverspendingWarns() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        assertThat(setBudget(t.pm(), "Marketing", "1000").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(setBudget(t.fm(), "Marketing", "900").getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode b = setBudget(t.fm(), " marketing ", "1000").getBody();      // same department, case and spaces ignored: updated, not duplicated
        assertThat(n(b, "amount")).isEqualByComparingTo("1000");
        assertThat(call(HttpMethod.GET, "/api/v1/budgets?year=" + YEAR, t.fm().token(), null).getBody().size()).isEqualTo(1);

        // an approved order commits its amount
        String po1 = draftOrder(t, supplier, "Marketing", "500");
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + po1 + "/submit", t.pm().token(), null);
        assertThat(n(budgetOf(t.fm(), "Marketing"), "inApproval")).isEqualByComparingTo("500");
        approve(t.dm(), "purchase-orders", po1);
        JsonNode after1 = budgetOf(t.fm(), "Marketing");
        assertThat(n(after1, "committed")).isEqualByComparingTo("500");
        assertThat(n(after1, "remaining")).isEqualByComparingTo("500");

        // an approved invoice without an order spends it
        String inv = nonPoInvoice(t, supplier, "Marketing", "200");
        submitInvoice(t.pm(), inv);
        approve(t.fm(), "invoices", inv);
        JsonNode after2 = budgetOf(t.fm(), "Marketing");
        assertThat(n(after2, "spent")).isEqualByComparingTo("200");
        assertThat(n(after2, "remaining")).isEqualByComparingTo("300");
        assertThat(n(after2, "usedPercent")).isEqualByComparingTo("70.0");

        // what a form shows before submitting
        JsonNode check = call(HttpMethod.GET, "/api/v1/budgets/check?department=MARKETING&amount=400", t.pm().token(), null).getBody();
        assertThat(check.get("overBudget").asBoolean()).isTrue();
        assertThat(n(check, "remaining")).isEqualByComparingTo("300");
        assertThat(call(HttpMethod.GET, "/api/v1/budgets/check?department=Unknown&amount=400", t.pm().token(), null).getBody().get("budget").isNull()).isTrue();

        // over budget with the default setting: submitted anyway, finance is told, the history says so
        String po2 = draftOrder(t, supplier, "Marketing", "400");
        var sub = call(HttpMethod.POST, "/api/v1/purchase-orders/" + po2 + "/submit", t.pm().token(), null);
        assertThat(sub.getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + po2 + "/history", t.pm().token(), null).getBody().toString()).contains("over the Marketing budget: 300.00 left");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='BUDGET_EXCEEDED'", Long.class, t.owner().tenantId())).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/notifications?size=50", t.fm().token(), null).getBody().toString()).contains("BUDGET_EXCEEDED");

        // a department without a budget, or a document without a department, is never checked
        String po3 = draftOrder(t, supplier, "Research", "999");
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + po3 + "/submit", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void invoicingAnOrderMovesMoneyFromCommittedToSpent() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        setBudget(t.fm(), "Operations", "5000");
        String sku = "B-" + uniq();
        createProduct(t.pm(), sku, "0", "1");
        Map<String, Object> body = poBody(supplier, poLineSku(sku, "10", "50"));
        body.put("department", "Operations");
        var c = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), body).getBody();
        String po = c.get("id").asText();
        String line = c.at("/lines/0/id").asText();
        BigDecimal total = n(c, "grandTotal");
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/submit", t.pm().token(), null);
        approve(t.dm(), "purchase-orders", po);
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/send", t.pm().token(), null);
        assertThat(n(budgetOf(t.fm(), "Operations"), "committed")).isEqualByComparingTo(total);

        String wh = createWarehouse(t.wm(), "W" + uniq().substring(0, 4));
        call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(po, wh, "DN-" + uniq(), line, "10", "0", "0"));
        String inv = createInvoiceOk(t.pm(), invoiceBody(po, "OP-1", invLine(line, "4", "50", c.at("/lines/0/taxRate").asText())));
        submitInvoice(t.pm(), inv);
        approve(t.fm(), "invoices", inv);
        JsonNode bud = budgetOf(t.fm(), "Operations");
        BigDecimal invoiced = n(call(HttpMethod.GET, "/api/v1/invoices/" + inv, t.pm().token(), null).getBody(), "grandTotal");
        assertThat(n(bud, "spent")).isEqualByComparingTo(invoiced);
        assertThat(n(bud, "committed")).isEqualByComparingTo(total.subtract(invoiced));
        assertThat(n(bud, "remaining")).isEqualByComparingTo(new BigDecimal("5000").subtract(total));
    }

    @Test
    void anOrganizationCanBlockSpendingOverBudget() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        setBudget(t.fm(), "Operations", "100");
        JsonNode org = call(HttpMethod.GET, "/api/v1/organization", t.owner().token(), null).getBody();
        Map<String, Object> upd = new LinkedHashMap<>();
        for (String f : List.of("legalName", "country", "currency", "timeZone")) upd.put(f, org.get(f).asText());
        upd.put("budgetBlocking", true);
        assertThat(call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), upd).getBody().get("budgetBlocking").asBoolean()).isTrue();

        // requisitions in the test base are for Operations, 2 x 60 = 120 > 100
        var req = call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("2", "60"));
        String reqId = req.getBody().get("id").asText();
        var refused = call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/submit", t.emp().token(), null);
        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(refused.getBody().get("code").asText()).isEqualTo("OVER_BUDGET");
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqId, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("DRAFT");

        String inv = nonPoInvoice(t, supplier, "Operations", "150");
        assertThat(submitInvoice(t.pm(), inv).getBody().get("code").asText()).isEqualTo("OVER_BUDGET");

        // within budget goes through; raising the budget unblocks
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("1", "60")).getBody().get("id").asText() + "/submit",
                t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        setBudget(t.fm(), "Operations", "1000");
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/submit", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);

        // budgets are per tenant
        Team other = team();
        assertThat(call(HttpMethod.GET, "/api/v1/budgets?year=" + YEAR, other.fm().token(), null).getBody().size()).isZero();
        String id = budgetOf(t.fm(), "Operations").get("id").asText();
        assertThat(call(HttpMethod.DELETE, "/api/v1/budgets/" + id, other.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, "/api/v1/budgets/" + id, t.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }
}
