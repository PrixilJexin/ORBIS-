package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class ProcurementFlowTest extends ProcurementTestBase {

    @Test
    void requisitionToApprovedPurchaseOrderEndToEnd() {
        Team t = team();
        String supplier = createSupplier(t.pm());

        // employee drafts a requisition (5 x 100 = 500)
        var created = call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("5", "100"));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String reqId = created.getBody().get("id").asText();
        assertThat(created.getBody().get("number").asText()).matches("PR-\\d{4}-000001");
        assertThat(created.getBody().get("status").asText()).isEqualTo("DRAFT");
        assertThat(new BigDecimal(created.getBody().get("totalEstimate").asText())).isEqualByComparingTo("500.00");

        // draft can be edited, then submitted
        assertThat(call(HttpMethod.PUT, "/api/v1/requisitions/" + reqId, t.emp().token(), reqBody("5", "100")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/submit", t.emp().token(), null).getBody().get("status").asText()).isEqualTo("SUBMITTED");
        assertThat(call(HttpMethod.PUT, "/api/v1/requisitions/" + reqId, t.emp().token(), reqBody("1", "1")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // inbox: only the department manager sees the task
        var inbox = call(HttpMethod.GET, "/api/v1/approvals/inbox", t.dm().token(), null).getBody();
        assertThat(inbox.size()).isEqualTo(1);
        assertThat(inbox.get(0).get("entityRef").asText()).startsWith("PR-");
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.pm().token(), null).getBody().size()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // unauthorised approvals
        assertThat(approve(t.emp(), "requisitions", reqId).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var wrongRole = approve(t.pm(), "requisitions", reqId);
        assertThat(wrongRole.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(wrongRole.getBody().get("code").asText()).isEqualTo("NOT_AUTHORIZED_APPROVER");
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqId, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("SUBMITTED");

        // department manager approves
        assertThat(approve(t.dm(), "requisitions", reqId).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqId, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("APPROVED");

        // a second approval attempt has nothing to act on
        assertThat(approve(t.dm(), "requisitions", reqId).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // employee cannot convert; procurement manager can, exactly once
        var convertBody = Map.of("supplierId", supplier, "taxRate", "19");
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/convert", t.emp().token(), convertBody).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var po = call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/convert", t.pm().token(), convertBody);
        assertThat(po.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String poId = po.getBody().get("id").asText();
        assertThat(po.getBody().get("number").asText()).matches("PO-\\d{4}-000001");
        assertThat(po.getBody().get("status").asText()).isEqualTo("DRAFT");
        assertThat(new BigDecimal(po.getBody().get("subtotal").asText())).isEqualByComparingTo("500.00");
        assertThat(new BigDecimal(po.getBody().get("taxTotal").asText())).isEqualByComparingTo("95.00");
        assertThat(new BigDecimal(po.getBody().get("grandTotal").asText())).isEqualByComparingTo("595.00");
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqId, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("CONVERTED_TO_PURCHASE_ORDER");
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqId + "/convert", t.pm().token(), convertBody).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // invalid transitions on the purchase order
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/send", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(approve(t.dm(), "purchase-orders", poId).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // submit PO: 595 -> department manager only
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/submit", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(call(HttpMethod.PUT, "/api/v1/purchase-orders/" + poId, t.pm().token(), poBody(supplier, poLine("1", "1", "19"))).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(approve(t.fm(), "purchase-orders", poId).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(approve(t.dm(), "purchase-orders", poId).getBody().get("status").asText()).isEqualTo("APPROVED");

        // record supplier order, export PDF
        var sent = call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/send", t.pm().token(), null);
        assertThat(sent.getBody().get("status").asText()).isEqualTo("SENT");
        assertThat(sent.getBody().get("sentAt").isNull()).isFalse();
        var pdf = rest.exchange("/api/v1/purchase-orders/" + poId + "/pdf", HttpMethod.GET, new HttpEntity<>(bearer(t.pm().token())), byte[].class);
        assertThat(pdf.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new String(pdf.getBody(), 0, 5)).isEqualTo("%PDF-");

        // history and audit trail
        var hist = call(HttpMethod.GET, "/api/v1/purchase-orders/" + poId + "/history", t.pm().token(), null).getBody();
        assertThat(hist.size()).isGreaterThanOrEqualTo(4);
        assertThat(hist.get(hist.size() - 1).get("to").asText()).isEqualTo("SENT");
        List<String> actions = jdbc.queryForList("SELECT action FROM audit_log WHERE tenant_id=?", String.class, t.owner().tenantId());
        assertThat(actions).contains("REQUISITION_SUBMITTED", "REQUISITION_APPROVED", "PURCHASE_ORDER_CREATED", "PURCHASE_ORDER_SUBMITTED",
                "PURCHASE_ORDER_APPROVED", "PURCHASE_ORDER_SENT", "APPROVAL_STEP_APPROVED");

        // the order now blocks supplier deletion
        assertThat(call(HttpMethod.DELETE, "/api/v1/suppliers/" + supplier, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // sent orders can be closed, then nothing else is possible
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/close", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("CLOSED");
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/cancel", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void financialTotalsAreServerComputedWithHalfUpRounding() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        // 3 x 19.99 = 59.97, tax 19% = 11.3943 -> 11.39 ; 2.5 x 10.005 = 25.0125 -> 25.01, tax 7% = 1.7507 -> 1.75
        var res = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLine("3", "19.99", "19"), poLine("2.5", "10.005", "7")));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode b = res.getBody();
        assertThat(new BigDecimal(b.get("subtotal").asText())).isEqualByComparingTo("84.98");
        assertThat(new BigDecimal(b.get("taxTotal").asText())).isEqualByComparingTo("13.14");
        assertThat(new BigDecimal(b.get("grandTotal").asText())).isEqualByComparingTo("98.12");
        assertThat(new BigDecimal(b.at("/lines/0/lineTax").asText())).isEqualByComparingTo("11.39");
        assertThat(new BigDecimal(b.at("/lines/1/lineSubtotal").asText())).isEqualByComparingTo("25.01");

        // clients cannot inject totals
        var forged = poBody(supplier, poLine("1", "10", "19"));
        forged.put("grandTotal", "1.00");
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), forged).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void requestValidation() {
        Team t = team();
        var noLines = reqBody("1", "1");
        noLines.put("lines", List.of());
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), noLines).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("-2", "10")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("0", "10")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var past = reqBody("1", "1");
        past.put("requiredDate", LocalDate.now().minusDays(30).toString());
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), past).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        String supplier = createSupplier(t.pm());
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLine("1", "10", "150"))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLine("1", "-10", "19"))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders", t.emp().token(), poBody(supplier, poLine("1", "10", "19"))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void employeesOnlySeeTheirOwnRequisitions() {
        Team t = team();
        Login other = addUser(t.owner(), "EMPLOYEE");
        var created = call(HttpMethod.POST, "/api/v1/requisitions", t.emp().token(), reqBody("1", "10"));
        String id = created.getBody().get("id").asText();
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, other.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions", other.token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.PUT, "/api/v1/requisitions/" + id, other.token(), reqBody("1", "10")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions", t.emp().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void commentsAndCancellation() {
        Team t = team();
        String id = submittedRequisition(t.emp(), "1", "10");
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/comments", t.dm().token(), Map.of("text", "Which cost centre?")).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        var comments = call(HttpMethod.GET, "/api/v1/requisitions/" + id + "/comments", t.emp().token(), null).getBody();
        assertThat(comments.size()).isEqualTo(1);
        assertThat(comments.get(0).get("userName").asText()).contains("DEPARTMENT_MANAGER");

        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/cancel", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/cancel", t.emp().token(), null).getBody().get("status").asText()).isEqualTo("CANCELLED");
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.dm().token(), null).getBody().size()).isZero();
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/submit", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void concurrentOrderCreationNeverDuplicatesNumbers() throws Exception {
        Team t = team();
        String supplier = createSupplier(t.pm());
        int n = 12;
        ExecutorService pool = Executors.newFixedThreadPool(6);
        List<Future<String>> futures = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            Callable<String> task = () -> {
                var res = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLine("1", "10", "19")));
                assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
                return res.getBody().get("number").asText();
            };
            futures.add(pool.submit(task));
        }
        Set<String> numbers = new HashSet<>();
        for (Future<String> f : futures) numbers.add(f.get());
        pool.shutdown();
        assertThat(numbers).hasSize(n);
        assertThat(numbers).contains("PO-" + LocalDate.now().getYear() + "-000001", "PO-" + LocalDate.now().getYear() + "-000012");
    }

    @Test
    void numberingIsIndependentPerTenant() {
        Team a = team();
        Team b = team();
        String sa = createSupplier(a.pm());
        String sb = createSupplier(b.pm());
        String na = call(HttpMethod.POST, "/api/v1/purchase-orders", a.pm().token(), poBody(sa, poLine("1", "1", "19"))).getBody().get("number").asText();
        String nb = call(HttpMethod.POST, "/api/v1/purchase-orders", b.pm().token(), poBody(sb, poLine("1", "1", "19"))).getBody().get("number").asText();
        assertThat(na).isEqualTo(nb).endsWith("000001");
    }
}
