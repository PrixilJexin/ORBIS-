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

/** Invoices for services, utilities and subscriptions that were never ordered through a purchase order. */
class NonPoInvoiceTest extends ProcurementTestBase {

    private static Map<String, Object> serviceLine(String category, String description, String qty, String price, String tax) {
        Map<String, Object> l = new LinkedHashMap<>();
        if (category != null) l.put("category", category);
        if (description != null) l.put("description", description);
        l.put("quantity", qty);
        l.put("unitPrice", price);
        l.put("taxRate", tax);
        return l;
    }

    @SafeVarargs
    private static Map<String, Object> body(String supplierId, String number, Map<String, Object>... lines) {
        Map<String, Object> b = new LinkedHashMap<>();
        if (supplierId != null) b.put("supplierId", supplierId);
        b.put("supplierInvoiceNumber", number);
        b.put("invoiceDate", LocalDate.now(ZoneOffset.UTC).toString());
        b.put("dueDate", LocalDate.now(ZoneOffset.UTC).plusDays(14).toString());
        b.put("lines", List.of(lines));
        return b;
    }

    private ResponseEntity<JsonNode> create(Login who, Map<String, Object> b) { return call(HttpMethod.POST, "/api/v1/invoices", who.token(), b); }

    private static String code(ResponseEntity<JsonNode> r) { return r.getBody().get("code").asText(); }

    @Test
    void aServiceInvoiceSkipsMatchingButIsApprovedAndPaid() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        var created = create(t.pm(), body(supplier, "EL-2026-12",
                serviceLine("Utilities", "Electricity December", "1", "420.00", "19"),
                serviceLine("Software subscriptions", "Design tool, 5 seats", "5", "12.50", "19")));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode v = created.getBody();
        String id = v.get("id").asText();
        assertThat(v.get("purchaseOrderId").isNull()).isTrue();
        assertThat(v.get("currency").asText()).isEqualTo("EUR");                       // the organization's currency
        assertThat(new BigDecimal(v.get("grandTotal").asText())).isEqualByComparingTo("574.18");   // (420 + 62.50) * 1.19, per line half-up
        assertThat(v.at("/lines/0/category").asText()).isEqualTo("Utilities");
        assertThat(v.at("/lines/0/poLineNo").isNull()).isTrue();

        JsonNode match = call(HttpMethod.GET, "/api/v1/invoices/" + id + "/match", t.fm().token(), null).getBody();
        assertThat(match.get("matched").asBoolean()).isTrue();
        assertThat(match.get("lines").size()).isZero();

        var submitted = submitInvoice(t.pm(), id);
        assertThat(submitted.getBody().get("status").asText()).isEqualTo("PENDING_APPROVAL");   // never straight to approved
        assertThat(approve(t.fm(), "invoices", id).getBody().get("status").asText()).isEqualTo("APPROVED");
        assertThat(call(HttpMethod.POST, "/api/v1/invoices/" + id + "/pay", t.fm().token(), Map.of("paymentReference", "BANK-77")).getBody().get("status").asText()).isEqualTo("PAID");

        // lists, exports and analytics cope with an invoice that has no order
        JsonNode list = call(HttpMethod.GET, "/api/v1/invoices?supplierId=" + supplier, t.pm().token(), null).getBody();
        assertThat(list.get("totalElements").asInt()).isEqualTo(1);
        assertThat(list.at("/items/0/purchaseOrderNumber").isNull()).isTrue();
        var csv = rest.exchange("/api/v1/analytics/export/invoices.csv", HttpMethod.GET, new org.springframework.http.HttpEntity<>(bearer(t.owner().token())), String.class);
        assertThat(csv.getBody()).contains("EL-2026-12");
        JsonNode fin = call(HttpMethod.GET, "/api/v1/analytics/finance", t.owner().token(), null).getBody();
        assertThat(fin.get("nonPoSpendByCategory").toString()).contains("Utilities").contains("420.00").contains("Software subscriptions").contains("62.50");

        // a credit note against it works like for any other invoice
        String lineId = v.at("/lines/1/id").asText();
        Map<String, Object> cn = new LinkedHashMap<>();
        cn.put("invoiceId", id);
        cn.put("supplierCreditNumber", "CR-1");
        cn.put("creditDate", LocalDate.now(ZoneOffset.UTC).toString());
        cn.put("reason", "PRICE_CORRECTION");
        cn.put("lines", List.of(Map.of("invoiceLineId", lineId, "quantity", "1", "unitPrice", "12.50")));
        assertThat(call(HttpMethod.POST, "/api/v1/credit-notes", t.pm().token(), cn).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void inputIsValidated() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        var line = serviceLine("Rent", "Office rent January", "1", "2000", "0");

        assertThat(code(create(t.pm(), body(null, "R-1", line)))).isEqualTo("SUPPLIER_REQUIRED");
        assertThat(code(create(t.pm(), body(supplier, "R-1", serviceLine(null, "Office rent", "1", "2000", "0"))))).isEqualTo("CATEGORY_REQUIRED");
        assertThat(code(create(t.pm(), body(supplier, "R-1", serviceLine("Rent", null, "1", "2000", "0"))))).isEqualTo("DESCRIPTION_REQUIRED");
        var withOrderLine = serviceLine("Rent", "Office rent", "1", "2000", "0");
        withOrderLine.put("poLineId", java.util.UUID.randomUUID().toString());
        assertThat(code(create(t.pm(), body(supplier, "R-1", withOrderLine)))).isEqualTo("LINE_NOT_ON_ORDER");
        var lowercase = body(supplier, "R-1", line);
        lowercase.put("currency", "usd");
        assertThat(create(t.pm(), lowercase).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);

        var usd = body(supplier, "R-1", line);
        usd.put("currency", "USD");
        var ok = create(t.pm(), usd);
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(ok.getBody().get("currency").asText()).isEqualTo("USD");
        String id = ok.getBody().get("id").asText();

        // the same supplier invoice number is still refused, also case-insensitively
        assertThat(create(t.pm(), body(supplier, " r-1 ", line)).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);

        // an archived or blocked supplier cannot be invoiced
        String blocked = createSupplier(t.pm());
        call(HttpMethod.PUT, "/api/v1/suppliers/" + blocked + "/status", t.pm().token(), Map.of("status", "BLOCKED"));
        assertThat(code(create(t.pm(), body(blocked, "B-1", line)))).isEqualTo("SUPPLIER_NOT_ACTIVE");

        // editing: supplier, currency and the missing order stay fixed
        var other = body(createSupplier(t.pm()), "R-1", line);
        assertThat(code(call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), other))).isEqualTo("SUPPLIER_CHANGE_NOT_ALLOWED");
        var eur = body(supplier, "R-1", line);
        eur.put("currency", "EUR");
        assertThat(code(call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), eur))).isEqualTo("CURRENCY_CHANGE_NOT_ALLOWED");
        var edited = call(HttpMethod.PUT, "/api/v1/invoices/" + id, t.pm().token(), body(supplier, "R-1", serviceLine("Rent", "Office rent January", "1", "2100", "0")));
        assertThat(edited.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(new BigDecimal(edited.getBody().get("grandTotal").asText())).isEqualByComparingTo("2100");
        assertThat(edited.getBody().get("currency").asText()).isEqualTo("USD");

        // an invoice against an order cannot also name its own supplier or currency, nor be turned into a non-PO one
        Order o = orderWithReceipt(t, supplier, "1", "10", "1");
        var mixed = invoiceBody(o.id(), "M-1", invLine(o.lineIds().get(0), "1", "10", "19"));
        mixed.put("supplierId", supplier);
        assertThat(code(create(t.pm(), mixed))).isEqualTo("SUPPLIER_FROM_ORDER");
        String poInv = createInvoiceOk(t.pm(), invoiceBody(o.id(), "M-2", invLine(o.lineIds().get(0), "1", "10", "19")));
        assertThat(code(call(HttpMethod.PUT, "/api/v1/invoices/" + poInv, t.pm().token(), body(supplier, "M-2", line)))).isEqualTo("PO_CHANGE_NOT_ALLOWED");
        var noLine = invoiceBody(o.id(), "M-3", serviceLine("Rent", "x", "1", "10", "19"));
        assertThat(code(create(t.pm(), noLine))).isEqualTo("ORDER_LINE_REQUIRED");
    }

    @Test
    void aStatedTotalThatDoesNotAddUpStillStopsTheInvoice() {
        Team t = team();
        var b = body(createSupplier(t.pm()), "T-1", serviceLine("Cleaning", "Office cleaning", "4", "80", "19"));
        b.put("declaredTotal", "390.00");
        String id = create(t.pm(), b).getBody().get("id").asText();
        JsonNode s = submitInvoice(t.pm(), id).getBody();
        assertThat(s.get("status").asText()).isEqualTo("MATCH_EXCEPTION");
        assertThat(s.at("/exceptions/0/code").asText()).isEqualTo("TOTAL_MISMATCH");
    }
}
