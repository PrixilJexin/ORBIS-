package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class CreditNoteTest extends ProcurementTestBase {

    private record Inv(String id, String lineId) {}

    /** Order 10 x 5 (+19%), received, invoiced, approved: 50.00 net, 59.50 gross. */
    private Inv approvedInvoice(Team t, String number) {
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        String inv = createInvoiceOk(t.pm(), invoiceBody(o.id(), number, invLine(o.lineIds().get(0), "10", "5", "19")));
        submitInvoice(t.pm(), inv);
        approve(t.fm(), "invoices", inv);
        JsonNode v = call(HttpMethod.GET, "/api/v1/invoices/" + inv, t.pm().token(), null).getBody();
        assertThat(v.get("status").asText()).isEqualTo("APPROVED");
        return new Inv(inv, v.at("/lines/0/id").asText());
    }

    private Map<String, Object> body(String invoiceId, String number, String lineId, String qty, String price) {
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("invoiceId", invoiceId);
        b.put("supplierCreditNumber", number);
        b.put("creditDate", LocalDate.now(ZoneOffset.UTC).toString());
        b.put("reason", "RETURN");
        b.put("lines", List.of(Map.of("invoiceLineId", lineId, "quantity", qty, "unitPrice", price)));
        return b;
    }

    private ResponseEntity<JsonNode> create(Login who, Map<String, Object> b) { return call(HttpMethod.POST, "/api/v1/credit-notes", who.token(), b); }

    private ResponseEntity<JsonNode> act(Login who, String id, String action, Object b) {
        return call(HttpMethod.POST, "/api/v1/credit-notes/" + id + "/" + action, who.token(), b);
    }

    private String approvedCredit(Team t, Inv inv, String number, String qty, String price) {
        var c = create(t.pm(), body(inv.id(), number, inv.lineId(), qty, price));
        assertThat(c.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = c.getBody().get("id").asText();
        assertThat(act(t.pm(), id, "submit", null).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(act(t.fm(), id, "approve", Map.of("comment", "Matches the return note")).getBody().get("status").asText()).isEqualTo("APPROVED");
        return id;
    }

    @Test
    void fullLifecycleReducesWhatIsOwed() {
        Team t = team();
        Inv inv = approvedInvoice(t, "SI-CN1");

        var c = create(t.pm(), body(inv.id(), "CR-1", inv.lineId(), "2", "5"));
        assertThat(c.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode cn = c.getBody();
        assertThat(cn.get("number").asText()).startsWith("CN-");
        assertThat(cn.get("status").asText()).isEqualTo("DRAFT");
        assertThat(new BigDecimal(cn.get("subtotal").asText())).isEqualByComparingTo("10.00");
        assertThat(new BigDecimal(cn.get("taxTotal").asText())).isEqualByComparingTo("1.90");
        assertThat(new BigDecimal(cn.get("grandTotal").asText())).isEqualByComparingTo("11.90");
        assertThat(new BigDecimal(cn.at("/lines/0/taxRate").asText())).isEqualByComparingTo("19");
        String id = cn.get("id").asText();

        // a draft does not count yet
        JsonNode inv0 = call(HttpMethod.GET, "/api/v1/invoices/" + inv.id(), t.pm().token(), null).getBody();
        assertThat(new BigDecimal(inv0.get("creditedTotal").asText())).isEqualByComparingTo("0");

        act(t.pm(), id, "submit", null);
        JsonNode approved = act(t.fm(), id, "approve", null).getBody();
        assertThat(approved.get("status").asText()).isEqualTo("APPROVED");
        assertThat(approved.get("decidedByName").asText()).isNotBlank();

        JsonNode inv1 = call(HttpMethod.GET, "/api/v1/invoices/" + inv.id(), t.pm().token(), null).getBody();
        assertThat(new BigDecimal(inv1.get("creditedTotal").asText())).isEqualByComparingTo("11.90");
        assertThat(new BigDecimal(inv1.get("netPayable").asText())).isEqualByComparingTo("47.60");

        JsonNode overview = call(HttpMethod.GET, "/api/v1/analytics/overview", t.fm().token(), null).getBody();
        assertThat(new BigDecimal(overview.get("payablesOutstanding").asText())).isEqualByComparingTo("47.60");
        JsonNode finance = call(HttpMethod.GET, "/api/v1/analytics/finance", t.fm().token(), null).getBody();
        assertThat(new BigDecimal(finance.at("/payablesAging/0/total").asText())).isEqualByComparingTo("47.60");

        JsonNode creditable = call(HttpMethod.GET, "/api/v1/invoices/" + inv.id() + "/creditable", t.pm().token(), null).getBody();
        assertThat(new BigDecimal(creditable.at("/0/creditedSubtotal").asText())).isEqualByComparingTo("10.00");
        assertThat(new BigDecimal(creditable.at("/0/remainingSubtotal").asText())).isEqualByComparingTo("40.00");

        var settled = act(t.fm(), id, "settle", Map.of("settlementReference", "OFFSET-PAY-7"));
        assertThat(settled.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(settled.getBody().get("status").asText()).isEqualTo("SETTLED");
        assertThat(act(t.pm(), id, "cancel", null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        JsonNode hist = call(HttpMethod.GET, "/api/v1/credit-notes/" + id + "/history", t.pm().token(), null).getBody();
        assertThat(hist.size()).isEqualTo(4);
        assertThat(hist.get(3).get("to").asText()).isEqualTo("SETTLED");
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + inv.id() + "/credit-notes", t.pm().token(), null).getBody().size()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/credit-notes?status=SETTLED", t.pm().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
        Integer audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE entity_id = ? AND action LIKE 'CREDIT_NOTE_%'", Integer.class, id);
        assertThat(audits).isEqualTo(4);
    }

    @Test
    void creditsCanNeverExceedWhatWasInvoiced() {
        Team t = team();
        Inv inv = approvedInvoice(t, "SI-CN2");

        var tooMany = create(t.pm(), body(inv.id(), "CR-X", inv.lineId(), "11", "5"));
        assertThat(tooMany.getBody().get("code").asText()).isEqualTo("QUANTITY_EXCEEDS_INVOICE");
        var tooDear = create(t.pm(), body(inv.id(), "CR-X", inv.lineId(), "1", "5.01"));
        assertThat(tooDear.getBody().get("code").asText()).isEqualTo("PRICE_EXCEEDS_INVOICE");

        // 30 credited for returns, then a 1.50 price correction on all 10: 45 of 50 used
        approvedCredit(t, inv, "CR-A", "6", "5");
        approvedCredit(t, inv, "CR-B", "10", "1.50");
        var over = create(t.pm(), body(inv.id(), "CR-C", inv.lineId(), "2", "5"));
        assertThat(over.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(over.getBody().get("code").asText()).isEqualTo("CREDIT_EXCEEDS_INVOICE");
        assertThat(over.getBody().get("title").asText()).contains("(5 ");

        // exactly the rest is fine
        approvedCredit(t, inv, "CR-D", "1", "5");
        JsonNode v = call(HttpMethod.GET, "/api/v1/invoices/" + inv.id(), t.pm().token(), null).getBody();
        assertThat(new BigDecimal(v.get("netPayable").asText())).isEqualByComparingTo("0");
    }

    @Test
    void twoDraftsSubmittedTogetherCannotBothUseTheSameAmount() throws Exception {
        Team t = team();
        Inv inv = approvedInvoice(t, "SI-CN3");
        // each draft alone is valid (40 of 50); together they would be 80
        String a = create(t.pm(), body(inv.id(), "CR-P1", inv.lineId(), "8", "5")).getBody().get("id").asText();
        String b = create(t.pm(), body(inv.id(), "CR-P2", inv.lineId(), "8", "5")).getBody().get("id").asText();

        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch go = new CountDownLatch(1);
        Callable<Integer> submitA = () -> { go.await(); return act(t.pm(), a, "submit", null).getStatusCode().value(); };
        Callable<Integer> submitB = () -> { go.await(); return act(t.pm(), b, "submit", null).getStatusCode().value(); };
        Future<Integer> fa = pool.submit(submitA);
        Future<Integer> fb = pool.submit(submitB);
        go.countDown();
        List<Integer> codes = List.of(fa.get(30, TimeUnit.SECONDS), fb.get(30, TimeUnit.SECONDS));
        pool.shutdown();
        assertThat(codes).containsExactlyInAnyOrder(200, 422);
        Integer pending = jdbc.queryForObject("SELECT count(*) FROM credit_note WHERE invoice_id = ?::uuid AND status = 'PENDING_APPROVAL'", Integer.class, inv.id());
        assertThat(pending).isEqualTo(1);
    }

    @Test
    void approvalRulesAndInvoiceState() {
        Team t = team();
        // only approved or paid invoices can be credited
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        String draft = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-CN4", invLine(o.lineIds().get(0), "10", "5", "19")));
        String draftLine = call(HttpMethod.GET, "/api/v1/invoices/" + draft, t.pm().token(), null).getBody().at("/lines/0/id").asText();
        var notYet = create(t.pm(), body(draft, "CR-N", draftLine, "1", "5"));
        assertThat(notYet.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(notYet.getBody().get("code").asText()).isEqualTo("INVOICE_NOT_CREDITABLE");

        Inv inv = approvedInvoice(t, "SI-CN5");
        // a line from another invoice is refused
        assertThat(create(t.pm(), body(inv.id(), "CR-L", draftLine, "1", "5")).getBody().get("code").asText()).isEqualTo("LINE_NOT_ON_INVOICE");

        // the finance manager entered it, so they cannot approve it themselves
        String own = create(t.fm(), body(inv.id(), "CR-S", inv.lineId(), "1", "5")).getBody().get("id").asText();
        act(t.fm(), own, "submit", null);
        var self = act(t.fm(), own, "approve", null);
        assertThat(self.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(self.getBody().get("code").asText()).isEqualTo("SEGREGATION_OF_DUTIES");
        // a procurement manager has no authority to approve credit
        assertThat(act(t.pm(), own, "approve", null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // rejecting needs a reason and returns the note to draft for correction
        assertThat(act(t.owner(), own, "reject", Map.of()).getBody().get("code").asText()).isEqualTo("COMMENT_REQUIRED");
        JsonNode rejected = act(t.owner(), own, "reject", Map.of("comment", "Wrong quantity")).getBody();
        assertThat(rejected.get("status").asText()).isEqualTo("DRAFT");
        assertThat(rejected.get("decisionComment").asText()).isEqualTo("Wrong quantity");

        // the same supplier credit number cannot be booked twice
        var dup = create(t.pm(), body(inv.id(), "cr-s", inv.lineId(), "1", "5"));
        assertThat(dup.getBody().get("code").asText()).isEqualTo("DUPLICATE_CREDIT_NOTE");
        // ...until the first one is cancelled
        assertThat(act(t.fm(), own, "cancel", null).getBody().get("status").asText()).isEqualTo("CANCELLED");
        assertThat(create(t.pm(), body(inv.id(), "cr-s", inv.lineId(), "1", "5")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // settling needs approval first, and only finance can settle
        String draftCn = create(t.pm(), body(inv.id(), "CR-T", inv.lineId(), "1", "5")).getBody().get("id").asText();
        assertThat(act(t.fm(), draftCn, "settle", Map.of("settlementReference", "R")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        String ok = approvedCredit(t, inv, "CR-U", "1", "5");
        assertThat(act(t.pm(), ok, "settle", Map.of("settlementReference", "R")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // the creator was told about the decision
        Integer told = jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ?::uuid AND type = 'CREDIT_NOTE_REJECTED'", Integer.class, t.fm().userId());
        assertThat(told).isEqualTo(1);
    }

    @Test
    void creditNotesAreTenantScoped() {
        Team t = team();
        Inv inv = approvedInvoice(t, "SI-CN6");
        String id = approvedCredit(t, inv, "CR-I", "1", "5");
        Team other = team();
        assertThat(call(HttpMethod.GET, "/api/v1/credit-notes/" + id, other.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(act(other.fm(), id, "settle", Map.of("settlementReference", "X")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(create(other.pm(), body(inv.id(), "CR-I2", inv.lineId(), "1", "5")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/credit-notes", other.fm().token(), null).getBody().get("totalElements").asInt()).isZero();
    }
}
