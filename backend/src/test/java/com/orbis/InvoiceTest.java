package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class InvoiceTest extends ProcurementTestBase {

    private static BigDecimal n(JsonNode v) { return new BigDecimal(v.asText()); }

    private List<String> codes(JsonNode invoice, String status) {
        List<String> out = new ArrayList<>();
        invoice.get("exceptions").forEach(e -> { if (e.get("status").asText().equals(status)) out.add(e.get("code").asText()); });
        return out;
    }

    private JsonNode get(Login who, String id) { return call(HttpMethod.GET, "/api/v1/invoices/" + id, who.token(), null).getBody(); }

    private String exceptionId(Login who, String invoiceId, String code) {
        for (JsonNode e : get(who, invoiceId).get("exceptions")) if (e.get("code").asText().equals(code)) return e.get("id").asText();
        throw new IllegalStateException("no exception " + code);
    }

    @Test
    void cleanInvoiceIsMatchedApprovedAndPaid() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        Order o = orderWithReceipt(t, supplier, "10", "5", "10");
        var body = invoiceBody(o.id(), "SI-1001", invLine(o.lineIds().get(0), "10", "5", "19"));
        body.put("declaredTotal", "59.50");

        var created = call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), body);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String id = created.getBody().get("id").asText();
        assertThat(created.getBody().get("number").asText()).matches("INV-\\d{4}-000001");
        assertThat(n(created.getBody().get("grandTotal"))).isEqualByComparingTo("59.50");
        assertThat(created.getBody().get("status").asText()).isEqualTo("DRAFT");
        assertThat(created.getBody().get("supplierId").asText()).isEqualTo(supplier);

        var match = call(HttpMethod.GET, "/api/v1/invoices/" + id + "/match", t.fm().token(), null).getBody();
        assertThat(match.get("matched").asBoolean()).isTrue();
        assertThat(n(match.at("/lines/0/receivedQuantity"))).isEqualByComparingTo("10");
        assertThat(n(match.at("/lines/0/orderedQuantity"))).isEqualByComparingTo("10");
        assertThat(n(match.at("/lines/0/priceVariancePercent"))).isEqualByComparingTo("0");

        var submitted = submitInvoice(t.pm(), id);
        assertThat(submitted.getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.fm().token(), null).getBody().toString()).contains(id);

        var approved = approve(t.fm(), "invoices", id);
        assertThat(approved.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approved.getBody().get("status").asText()).isEqualTo("APPROVED");

        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/pay", t.pm().token(), Map.of("paymentReference", "BANK-1")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var paid = call(HttpMethod.POST, "/api/v1/invoices/" + id + "/pay", t.fm().token(), Map.of("paymentReference", "BANK-1"));
        assertThat(paid.getBody().get("status").asText()).isEqualTo("PAID");
        assertThat(paid.getBody().get("paymentReference").asText()).isEqualTo("BANK-1");
        assertThat(paid.getBody().get("paidAt").asText()).isEqualTo(LocalDate.now(ZoneOffset.UTC).toString());
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/pay", t.fm().token(), Map.of("paymentReference", "BANK-2")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/cancel", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        var history = call(HttpMethod.GET, "/api/v1/invoices/" + id + "/history", t.fm().token(), null).getBody();
        List<String> path = new ArrayList<>();
        history.forEach(h -> path.add(h.get("to").asText()));
        assertThat(path).containsExactly("DRAFT", "PENDING_APPROVAL", "APPROVED", "PAID");
        for (String action : List.of("INVOICE_CREATED", "INVOICE_SUBMITTED", "INVOICE_APPROVED", "INVOICE_PAID")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action=?", Long.class, t.owner().tenantId(), action)).as(action).isEqualTo(1);
        }
        // supplier invoice history = the list filtered by supplier
        assertThat(call(HttpMethod.GET, "/api/v1/invoices?supplierId=" + supplier, t.pm().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
    }

    @Test
    void goodsNotReceivedBlocksTheInvoiceUntilOverriddenWithAReason() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        String id = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-NR", invLine(o.lineIds().get(0), "10", "5", "19")));

        var s = submitInvoice(t.pm(), id).getBody();
        assertThat(s.get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        assertThat(s.get("openExceptions").asInt()).isEqualTo(1);
        assertThat(codes(s, "OPEN")).containsExactly("NO_RECEIPT");
        String ex = exceptionId(t.pm(), id, "NO_RECEIPT");

        // procurement cannot waive a control; the reason is mandatory
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.pm().token(), Map.of("note", "please let it through")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.fm().token(), Map.of("note", "no")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + UUID.randomUUID() + "/override", t.fm().token(), Map.of("note", "Delivery confirmed by phone")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        var overridden = call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.fm().token(), Map.of("note", "Delivery confirmed by phone"));
        assertThat(overridden.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(overridden.getBody().get("openExceptions").asInt()).isZero();
        assertThat(codes(overridden.getBody(), "OVERRIDDEN")).containsExactly("NO_RECEIPT");
        assertThat(overridden.getBody().at("/exceptions/0/resolutionNote").asText()).isEqualTo("Delivery confirmed by phone");
        assertThat(overridden.getBody().at("/exceptions/0/resolvedByName").asText()).contains("FINANCE_MANAGER");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.fm().token(), Map.of("note", "Second time round")).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // resubmitting keeps the override (no new exception) and starts the approval
        var again = submitInvoice(t.pm(), id).getBody();
        assertThat(again.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(again.get("exceptions").size()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='INVOICE_EXCEPTION_OVERRIDDEN'", Long.class, t.owner().tenantId())).isEqualTo(1);
    }

    @Test
    void invoicedQuantityIsLimitedToWhatWasReceivedAndNotYetInvoiced() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "4");
        String line = o.lineIds().get(0);

        String a = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-A", invLine(line, "4", "5", "19")));
        assertThat(submitInvoice(t.pm(), a).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");

        String b = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-B", invLine(line, "1", "5", "19")));
        var sb = submitInvoice(t.pm(), b).getBody();
        assertThat(sb.get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        assertThat(codes(sb, "OPEN")).containsExactly("QUANTITY_EXCEEDS_RECEIVED");
        assertThat(sb.at("/exceptions/0/message").asText()).contains("only 0 of the 4 received");
        var matchB = call(HttpMethod.GET, "/api/v1/invoices/" + b + "/match", t.pm().token(), null).getBody();
        assertThat(n(matchB.at("/lines/0/invoicedByOthers"))).isEqualByComparingTo("4");
        assertThat(matchB.get("matched").asBoolean()).isFalse();

        // cancelling A releases its claim: B can now be matched, and its exception closes by itself
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + a + "/cancel", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("CANCELLED");
        var sb2 = submitInvoice(t.pm(), b).getBody();
        assertThat(sb2.get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(codes(sb2, "RESOLVED")).containsExactly("QUANTITY_EXCEEDS_RECEIVED");
    }

    @Test
    void concurrentInvoicesCannotBothClaimTheSameGoods() throws Exception {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        List<String> ids = new ArrayList<>();
        for (int i = 0; i < 4; i++) ids.add(createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-C" + i, invLine(o.lineIds().get(0), "6", "5", "19"))));

        ExecutorService pool = Executors.newFixedThreadPool(4);
        List<Future<String>> results = new ArrayList<>();
        for (String id : ids) {
            Callable<String> task = () -> submitInvoice(t.pm(), id).getBody().get("status").asText();
            results.add(pool.submit(task));
        }
        int pending = 0, exception = 0;
        for (Future<String> f : results) {
            String s = f.get();
            if (s.equals("PENDING_APPROVAL")) pending++; else if (s.equals("MATCH_EXCEPTION")) exception++;
        }
        pool.shutdown();
        // 10 received: only one invoice of 6 fits
        assertThat(pending).isEqualTo(1);
        assertThat(exception).isEqualTo(3);
    }

    @Test
    void priceVarianceIsJudgedAgainstTheOrganizationTolerance() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        Order o1 = orderWithReceipt(t, supplier, "5", "100", "5");
        // 1.5% above the order price: inside the default 2% tolerance
        String ok = createInvoiceOk(t.pm(), invoiceBody(o1.id(), "SI-P1", invLine(o1.lineIds().get(0), "5", "101.50", "19")));
        assertThat(submitInvoice(t.pm(), ok).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");

        Order o2 = orderWithReceipt(t, supplier, "5", "100", "5");
        String bad = createInvoiceOk(t.pm(), invoiceBody(o2.id(), "SI-P2", invLine(o2.lineIds().get(0), "5", "105", "19")));
        var s = submitInvoice(t.pm(), bad).getBody();
        assertThat(s.get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        assertThat(codes(s, "OPEN")).containsExactly("PRICE_VARIANCE");
        assertThat(s.at("/exceptions/0/message").asText()).contains("5.00%").contains("tolerance 2.00%");
        var m = call(HttpMethod.GET, "/api/v1/invoices/" + bad + "/match", t.fm().token(), null).getBody();
        assertThat(n(m.at("/lines/0/priceVariancePercent"))).isEqualByComparingTo("5");
        assertThat(m.at("/lines/0/priceWithinTolerance").asBoolean()).isFalse();

        // the owner widens the tolerance; the exception closes on the next match. Invalid values are refused.
        var settings = new java.util.LinkedHashMap<String, Object>(Map.of("legalName", "Tol GmbH", "country", "DE", "currency", "EUR", "timeZone", "Europe/Berlin"));
        settings.put("priceTolerancePercent", "101");
        assertThat(call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), settings).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        settings.put("priceTolerancePercent", "6");
        assertThat(n(call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), settings).getBody().get("priceTolerancePercent"))).isEqualByComparingTo("6");
        assertThat(submitInvoice(t.pm(), bad).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void taxRateAndStatedTotalMismatchesAreFlagged() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        var body = invoiceBody(o.id(), "SI-T", invLine(o.lineIds().get(0), "10", "5", "7"));
        body.put("declaredTotal", "60.00");
        String id = createInvoiceOk(t.pm(), body);
        var s = submitInvoice(t.pm(), id).getBody();
        assertThat(s.get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        assertThat(codes(s, "OPEN")).containsExactlyInAnyOrder("TAX_RATE_MISMATCH", "TOTAL_MISMATCH");
        assertThat(n(s.get("grandTotal"))).isEqualByComparingTo("53.50");
    }

    @Test
    void invoiceInputIsValidated() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        Order o = orderWithReceipt(t, supplier, "10", "5", "10");
        String line = o.lineIds().get(0);

        createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-V1", invLine(line, "1", "5", "19")));
        var dup = call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "  si-v1 ", invLine(line, "1", "5", "19")));
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(dup.getBody().get("code").asText()).isEqualTo("DUPLICATE_INVOICE");

        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "SI-V2", invLine(UUID.randomUUID().toString(), "1", "5", "19"))).getBody().get("code").asText()).isEqualTo("LINE_NOT_ON_ORDER");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "SI-V3", invLine(line, "1", "5", "19"), invLine(line, "2", "5", "19"))).getBody().get("code").asText()).isEqualTo("DUPLICATE_LINE");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "SI-V4", invLine(line, "0", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "SI-V5", invLine(line, "1", "-5", "19"))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        var late = invoiceBody(o.id(), "SI-V6", invLine(line, "1", "5", "19"));
        late.put("dueDate", LocalDate.now(ZoneOffset.UTC).minusDays(5).toString());
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), late).getBody().get("code").asText()).isEqualTo("DUE_DATE_BEFORE_INVOICE_DATE");
        var future = invoiceBody(o.id(), "SI-V7", invLine(line, "1", "5", "19"));
        future.put("invoiceDate", LocalDate.now(ZoneOffset.UTC).plusDays(10).toString());
        future.put("dueDate", LocalDate.now(ZoneOffset.UTC).plusDays(40).toString());
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), future).getBody().get("code").asText()).isEqualTo("INVOICE_DATE_IN_FUTURE");

        // an order that was never sent cannot be invoiced
        var draft = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLineSku("X-" + uniq(), "1", "5"))).getBody();
        var res = call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(draft.get("id").asText(), "SI-V8", invLine(draft.at("/lines/0/id").asText(), "1", "5", "19")));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(res.getBody().get("code").asText()).isEqualTo("NOT_INVOICEABLE");

        // a cancelled invoice frees its supplier invoice number
        String first = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-V9", invLine(line, "1", "5", "19")));
        call(HttpMethod.POST, "/api/v1/invoices/" + first + "/cancel", t.pm().token(), null);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", t.pm().token(), invoiceBody(o.id(), "SI-V9", invLine(line, "1", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void permissionsFollowTheRoles() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        var body = invoiceBody(o.id(), "SI-PERM", invLine(o.lineIds().get(0), "1", "5", "19"));
        for (Login who : List.of(t.emp(), t.wm(), t.dm())) {
            assertThat(call(HttpMethod.POST, "/api/v1/invoices", who.token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", null, body).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        String id = createInvoiceOk(t.pm(), body);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id, t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id, t.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id, t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id, t.wm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/submit", t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/approve", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void segregationOfDutiesAppliesToOverridesAndApprovals() {
        Team t = team();
        // the finance manager records an invoice with a discrepancy and cannot waive it personally
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        String id = createInvoiceOk(t.fm(), invoiceBody(o.id(), "SI-SOD", invLine(o.lineIds().get(0), "10", "5", "19")));
        assertThat(submitInvoice(t.fm(), id).getBody().get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        String ex = exceptionId(t.fm(), id, "NO_RECEIPT");
        var own = call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.fm().token(), Map.of("note", "I know best, trust me"));
        assertThat(own.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(own.getBody().get("code").asText()).isEqualTo("SEGREGATION_OF_DUTIES");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/exceptions/" + ex + "/override", t.owner().token(), Map.of("note", "Checked with the warehouse")).getStatusCode()).isEqualTo(HttpStatus.OK);

        // ...and cannot approve what they submitted
        assertThat(submitInvoice(t.fm(), id).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        var self = approve(t.fm(), "invoices", id);
        assertThat(self.getStatusCode().is4xxClientError()).isTrue();
        assertThat(get(t.fm(), id).get("status").asText()).isEqualTo("PENDING_APPROVAL");
    }

    @Test
    void editingCancellingAndRejectingFollowTheLifecycle() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "4");
        String line = o.lineIds().get(0);
        String id = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-L", invLine(line, "6", "5", "19")));
        assertThat(submitInvoice(t.pm(), id).getBody().get("status").asText()).isEqualTo("MATCH_EXCEPTION");

        // editing resets the matching state
        assertThat(call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), invoiceBody(UUID.randomUUID().toString(), "SI-L", invLine(line, "4", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var fixed = call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), invoiceBody(o.id(), "SI-L", invLine(line, "4", "5", "19")));
        assertThat(fixed.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(fixed.getBody().get("status").asText()).isEqualTo("DRAFT");
        assertThat(fixed.getBody().get("exceptions").size()).isZero();
        assertThat(n(fixed.getBody().get("grandTotal"))).isEqualByComparingTo("23.80");
        assertThat(submitInvoice(t.pm(), id).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");

        // locked while approval is running
        assertThat(call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), invoiceBody(o.id(), "SI-L", invLine(line, "3", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(submitInvoice(t.pm(), id).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // rejection needs a reason and returns the invoice to draft
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/reject", t.fm().token(), null).getStatusCode().is4xxClientError()).isTrue();
        var rejected = call(HttpMethod.POST, "/api/v1/invoices/" + id + "/reject", t.fm().token(), Map.of("comment", "Wrong cost centre"));
        assertThat(rejected.getBody().get("status").asText()).isEqualTo("DRAFT");

        // cancelling during approval closes the approval
        assertThat(submitInvoice(t.pm(), id).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/cancel", t.pm().token(), null).getBody().get("status").asText()).isEqualTo("CANCELLED");
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.fm().token(), null).getBody().toString()).doesNotContain(id);
        assertThat(call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), invoiceBody(o.id(), "SI-L", invLine(line, "3", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // an approved invoice can only be paid, never cancelled
        String ok = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-L2", invLine(line, "2", "5", "19")));
        submitInvoice(t.pm(), ok);
        approve(t.fm(), "invoices", ok);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + ok + "/cancel", t.pm().token(), null).getBody().get("code").asText()).isEqualTo("NOT_CANCELLABLE");
    }

    @Test
    void highValueInvoicesNeedFinanceAndOwnerApproval() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String sku = "BIG-" + uniq();
        createProduct(t.pm(), sku, "0", "1");
        String wh = createWarehouse(t.wm(), "BIG");
        // 100 x 50 + 19% = 5,950: the order itself needs department + procurement approval (the owner raises it)
        var po = call(HttpMethod.POST, "/api/v1/purchase-orders", t.owner().token(), poBody(supplier, poLineSku(sku, "100", "50"))).getBody();
        String poId = po.get("id").asText();
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/submit", t.owner().token(), null);
        approve(t.dm(), "purchase-orders", poId);
        approve(t.pm(), "purchase-orders", poId);
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + poId + "/send", t.owner().token(), null);
        String poLine = po.at("/lines/0/id").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(poId, wh, "DN-BIG", poLine, "100", "0", "0")).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        String id = createInvoiceOk(t.pm(), invoiceBody(poId, "SI-BIG", invLine(poLine, "100", "50", "19")));
        assertThat(submitInvoice(t.pm(), id).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(n(get(t.fm(), id).get("grandTotal"))).isEqualByComparingTo("5950.00");

        assertThat(approve(t.fm(), "invoices", id).getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");
        assertThat(approve(t.owner(), "invoices", id).getBody().get("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void invoicesAreInvisibleAcrossTenants() {
        Team a = team();
        Team b = team();
        Order o = orderWithReceipt(a, createSupplier(a.pm()), "10", "5", "10");
        String id = createInvoiceOk(a.pm(), invoiceBody(o.id(), "SI-X", invLine(o.lineIds().get(0), "1", "5", "19")));

        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id + "/match", b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices/" + id + "/history", b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, "/api/v1/invoices/" + id, b.pm().token(), invoiceBody(o.id(), "SI-X", invLine(o.lineIds().get(0), "1", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(submitInvoice(b.pm(), id).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/cancel", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/pay", b.fm().token(), Map.of("paymentReference", "X")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/invoices", b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();
        // another tenant cannot invoice our order either
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", b.pm().token(), invoiceBody(o.id(), "SI-Y", invLine(o.lineIds().get(0), "1", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        // the same supplier invoice number is independent per tenant
        Order ob = orderWithReceipt(b, createSupplier(b.pm()), "10", "5", "10");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices", b.pm().token(), invoiceBody(ob.id(), "SI-X", invLine(ob.lineIds().get(0), "1", "5", "19"))).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }
}
