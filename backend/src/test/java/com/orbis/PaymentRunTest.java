package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.common.BankAccount;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.SchemaFactory;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.w3c.dom.Document;

class PaymentRunTest extends ProcurementTestBase {
    private static final String ORG_IBAN = "DE89370400440532013000";
    private static final String SUP_IBAN = "DE02120300000000202051";
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private String supplierWithIban(Login pm, String name, String iban, String bic) {
        Map<String, Object> b = supplierBody(name);
        if (iban != null) b.put("iban", iban);
        if (bic != null) b.put("bic", bic);
        var res = call(HttpMethod.POST, "/api/v1/suppliers", pm.token(), b);
        assertThat(res.getStatusCode()).as(res.toString()).isEqualTo(HttpStatus.CREATED);
        return res.getBody().get("id").asText();
    }

    /** An approved invoice without a purchase order, created by the procurement manager and approved by finance. */
    private String approvedInvoice(Team t, String supplier, String number, String net) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("category", "Professional services");
        line.put("description", "Consulting");
        line.put("quantity", "1");
        line.put("unitPrice", net);
        line.put("taxRate", "19");
        Map<String, Object> b = new LinkedHashMap<>();
        b.put("supplierId", supplier);
        b.put("supplierInvoiceNumber", number);
        b.put("invoiceDate", TODAY.toString());
        b.put("dueDate", TODAY.plusDays(10).toString());
        b.put("lines", List.of(line));
        String id = createInvoiceOk(t.pm(), b);
        submitInvoice(t.pm(), id);
        assertThat(approve(t.fm(), "invoices", id).getBody().get("status").asText()).isEqualTo("APPROVED");
        return id;
    }

    private ResponseEntity<JsonNode> createRun(Login who, LocalDate date, String... invoices) {
        return call(HttpMethod.POST, "/api/v1/payment-runs", who.token(), Map.of("executionDate", date.toString(), "invoiceIds", List.of(invoices)));
    }

    private ResponseEntity<String> download(Login who, String path) {
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(bearer(who.token())), String.class);
    }

    private static String code(ResponseEntity<JsonNode> r) { return r.getBody().get("code").asText(); }

    private void setOrgAccount(Login owner) {
        var r = call(HttpMethod.PUT, "/api/v1/organization/bank-account", owner.token(), Map.of("iban", "de89 3704 0044 0532 0130 00", "bic", "COBADEFFXXX"));
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(r.getBody().get("iban").asText()).isEqualTo(ORG_IBAN);
    }

    @Test
    void ibanAndBicAreValidatedByChecksum() {
        assertThat(BankAccount.isValidIban("DE89 3704 0044 0532 0130 00")).isTrue();
        assertThat(BankAccount.isValidIban("GB82WEST12345698765432")).isTrue();
        assertThat(BankAccount.isValidIban("FR1420041010050500013M02606")).isTrue();
        assertThat(BankAccount.isValidIban("NL91ABNA0417164300")).isTrue();
        assertThat(BankAccount.isValidIban("DE89370400440532013001")).isFalse();   // one digit off
        assertThat(BankAccount.isValidIban("DE8937040044053201300")).isFalse();    // too short for DE
        assertThat(BankAccount.isValidIban("XX00")).isFalse();
        assertThat(BankAccount.isValidBic("COBADEFFXXX")).isTrue();
        assertThat(BankAccount.isValidBic("DEUTDEFF")).isTrue();
        assertThat(BankAccount.isValidBic("DEUT1EFF")).isFalse();

        Team t = team();
        Map<String, Object> bad = supplierBody("Bad IBAN GmbH");
        bad.put("iban", "DE89370400440532013001");
        assertThat(code(call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), bad))).isEqualTo("INVALID_IBAN");
        bad.put("iban", SUP_IBAN);
        bad.put("bic", "NOPE");
        assertThat(code(call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), bad))).isEqualTo("INVALID_BIC");
        assertThat(code(call(HttpMethod.PUT, "/api/v1/organization/bank-account", t.owner().token(), Map.of("iban", "DE00")))).isEqualTo("INVALID_IBAN");
        assertThat(call(HttpMethod.PUT, "/api/v1/organization/bank-account", t.fm().token(), Map.of("iban", ORG_IBAN)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void aRunPaysApprovedInvoicesNetOfCreditsAndProducesAValidSepaFile() throws Exception {
        Team t = team();
        String acme = supplierWithIban(t.pm(), "Müller & Söhne Beratung", SUP_IBAN, "BYLADEM1001");
        String beta = supplierWithIban(t.pm(), "Beta Consulting", "NL91ABNA0417164300", null);
        String a = approvedInvoice(t, acme, "MS-100", "100.00");   // 119.00
        String b = approvedInvoice(t, beta, "BC-7", "50.00");      //  59.50

        // a credit note reduces what is paid
        String lineId = call(HttpMethod.GET, "/api/v1/invoices/" + a, t.pm().token(), null).getBody().at("/lines/0/id").asText();
        Map<String, Object> cn = new LinkedHashMap<>();
        cn.put("invoiceId", a);
        cn.put("supplierCreditNumber", "CR-1");
        cn.put("creditDate", TODAY.toString());
        cn.put("reason", "PRICE_CORRECTION");
        cn.put("lines", List.of(Map.of("invoiceLineId", lineId, "quantity", "1", "unitPrice", "10.00")));
        String cnId = call(HttpMethod.POST, "/api/v1/credit-notes", t.pm().token(), cn).getBody().get("id").asText();
        call(HttpMethod.POST, "/api/v1/credit-notes/" + cnId + "/submit", t.pm().token(), null);
        assertThat(call(HttpMethod.POST, "/api/v1/credit-notes/" + cnId + "/approve", t.fm().token(), Map.of("comment", "ok")).getBody().get("status").asText()).isEqualTo("APPROVED");

        // without the organization's own account there is nothing to pay from
        assertThat(code(createRun(t.fm(), TODAY, a, b))).isEqualTo("ORG_BANK_ACCOUNT_MISSING");
        setOrgAccount(t.owner());

        JsonNode payable = call(HttpMethod.GET, "/api/v1/payment-runs/payable", t.fm().token(), null).getBody();
        assertThat(payable.size()).isEqualTo(2);
        assertThat(payable.toString()).contains("107.10");   // 119.00 - 11.90 credited (10.00 net + 19% tax)
        assertThat(call(HttpMethod.GET, "/api/v1/payment-runs/payable", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(code(createRun(t.fm(), TODAY.minusDays(1), a, b))).isEqualTo("EXECUTION_DATE_IN_PAST");
        var created = createRun(t.fm(), TODAY.plusDays(2), a, b);
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode run = created.getBody();
        String id = run.get("id").asText();
        String number = run.get("number").asText();
        assertThat(number).matches("PAY-\\d{4}-000001");
        assertThat(new BigDecimal(run.get("total").asText())).isEqualByComparingTo("166.60");
        assertThat(run.get("itemCount").asInt()).isEqualTo(2);

        // an invoice can be in one run only
        assertThat(code(createRun(t.fm(), TODAY, a))).isEqualTo("INVOICE_IN_OTHER_RUN");
        assertThat(call(HttpMethod.GET, "/api/v1/payment-runs/payable", t.fm().token(), null).getBody().get(0).get("inRun").asText()).isEqualTo(number);

        // the SEPA file is valid against the ISO 20022 schema and says exactly what the run says
        var sepa = download(t.fm(), "/api/v1/payment-runs/" + id + "/sepa.xml");
        assertThat(sepa.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(sepa.getHeaders().getFirst("Content-Disposition")).contains(number + ".xml");
        byte[] xml = sepa.getBody().getBytes(StandardCharsets.UTF_8);
        SchemaFactory sf = SchemaFactory.newInstance(XMLConstants.W3C_XML_SCHEMA_NS_URI);
        sf.newSchema(getClass().getResource("/iso20022/pain.001.001.09.xsd")).newValidator().validate(new StreamSource(new ByteArrayInputStream(xml)));
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(true);
        Document doc = dbf.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        var xp = javax.xml.xpath.XPathFactory.newInstance().newXPath();
        assertThat(xp.evaluate("//*[local-name()='GrpHdr']/*[local-name()='MsgId']", doc)).isEqualTo(number);
        assertThat(xp.evaluate("//*[local-name()='GrpHdr']/*[local-name()='NbOfTxs']", doc)).isEqualTo("2");
        assertThat(xp.evaluate("//*[local-name()='GrpHdr']/*[local-name()='CtrlSum']", doc)).isEqualTo("166.60");
        assertThat(xp.evaluate("//*[local-name()='ReqdExctnDt']/*[local-name()='Dt']", doc)).isEqualTo(TODAY.plusDays(2).toString());
        assertThat(xp.evaluate("//*[local-name()='DbtrAcct']//*[local-name()='IBAN']", doc)).isEqualTo(ORG_IBAN);
        String sepaText = sepa.getBody();
        assertThat(sepaText).contains("<Nm>Mueller + Soehne Beratung</Nm>").contains(SUP_IBAN).contains("<BICFI>BYLADEM1001</BICFI>")
                .contains("Ccy=\"EUR\">107.10<").contains("Ccy=\"EUR\">59.50<").contains("Invoice MS-100");

        var csv = download(t.fm(), "/api/v1/payment-runs/" + id + "/payments.csv");
        assertThat(csv.getBody()).contains("creditor_iban").contains("NL91ABNA0417164300").contains("59.50");

        // four eyes: the creator cannot confirm; someone else with payment rights can
        assertThat(code(call(HttpMethod.POST, "/api/v1/payment-runs/" + id + "/confirm", t.fm().token(), null))).isEqualTo("SEGREGATION_OF_DUTIES");
        JsonNode confirmed = call(HttpMethod.POST, "/api/v1/payment-runs/" + id + "/confirm", t.owner().token(), null).getBody();
        assertThat(confirmed.get("status").asText()).isEqualTo("CONFIRMED");
        assertThat(confirmed.get("exportedAt").isNull()).isFalse();
        for (String inv : List.of(a, b)) {
            JsonNode v = call(HttpMethod.GET, "/api/v1/invoices/" + inv, t.fm().token(), null).getBody();
            assertThat(v.get("status").asText()).isEqualTo("PAID");
            assertThat(v.get("paymentReference").asText()).isEqualTo(number);
            assertThat(v.get("paidAt").asText()).isEqualTo(TODAY.plusDays(2).toString());
        }
        assertThat(code(call(HttpMethod.POST, "/api/v1/payment-runs/" + id + "/cancel", t.owner().token(), null))).isEqualTo("NOT_DRAFT");
        assertThat(call(HttpMethod.GET, "/api/v1/payment-runs/payable", t.fm().token(), null).getBody().size()).isZero();
        for (String action : List.of("PAYMENT_RUN_CREATED", "PAYMENT_RUN_EXPORTED", "PAYMENT_RUN_CONFIRMED", "ORGANIZATION_BANK_ACCOUNT_CHANGED")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action=?", Long.class, t.owner().tenantId(), action)).as(action).isPositive();
        }
    }

    @Test
    void runsRefuseWhatCannotBePaidAndGoStaleWhenAnInvoiceChanges() {
        Team t = team();
        setOrgAccount(t.owner());
        String ok = supplierWithIban(t.pm(), "Paid Right AG", SUP_IBAN, null);
        String noIban = supplierWithIban(t.pm(), "No Account Ltd", null, null);
        String a = approvedInvoice(t, ok, "A-1", "10");
        String c = approvedInvoice(t, noIban, "C-1", "10");
        assertThat(code(createRun(t.fm(), TODAY, a, c))).isEqualTo("SUPPLIER_IBAN_MISSING");
        assertThat(code(createRun(t.fm(), TODAY, a, a))).isEqualTo("DUPLICATE_INVOICE");

        // another currency cannot share the run, and gets a CSV but no SEPA file
        Map<String, Object> line = Map.of("category", "Travel", "description", "Hotel", "quantity", "1", "unitPrice", "80", "taxRate", "0");
        Map<String, Object> usdBody = new LinkedHashMap<>();
        usdBody.put("supplierId", ok);
        usdBody.put("currency", "USD");
        usdBody.put("supplierInvoiceNumber", "US-1");
        usdBody.put("invoiceDate", TODAY.toString());
        usdBody.put("dueDate", TODAY.toString());
        usdBody.put("lines", List.of(line));
        // with a rate the invoice takes the normal approval band (without one, the strictest band would apply)
        call(HttpMethod.PUT, "/api/v1/exchange-rates", t.fm().token(), Map.of("currency", "USD", "rateDate", TODAY.minusDays(1).toString(), "rate", "0.9"));
        String usd = createInvoiceOk(t.pm(), usdBody);
        submitInvoice(t.pm(), usd);
        approve(t.fm(), "invoices", usd);
        assertThat(code(createRun(t.fm(), TODAY, a, usd))).isEqualTo("MIXED_CURRENCIES");
        String usdRun = createRun(t.fm(), TODAY, usd).getBody().get("id").asText();
        var sepa = call(HttpMethod.GET, "/api/v1/payment-runs/" + usdRun + "/sepa.xml", t.fm().token(), null);
        assertThat(code(sepa)).isEqualTo("SEPA_REQUIRES_EUR");
        assertThat(download(t.fm(), "/api/v1/payment-runs/" + usdRun + "/payments.csv").getBody()).contains("USD");

        // a draft invoice is not payable
        String draft = createInvoiceOk(t.pm(), new LinkedHashMap<>(Map.of("supplierId", ok, "supplierInvoiceNumber", "D-1", "invoiceDate", TODAY.toString(),
                "dueDate", TODAY.toString(), "lines", List.of(line))));
        assertThat(code(createRun(t.fm(), TODAY, draft))).isEqualTo("NOT_PAYABLE");

        // paid by hand after the run was created: the run is out of date, cancelling frees the invoice again
        String runId = createRun(t.fm(), TODAY, a).getBody().get("id").asText();
        call(HttpMethod.POST, "/api/v1/invoices/" + a + "/pay", t.fm().token(), Map.of("paymentReference", "MANUAL-1"));
        assertThat(code(call(HttpMethod.POST, "/api/v1/payment-runs/" + runId + "/confirm", t.owner().token(), null))).isEqualTo("RUN_OUT_OF_DATE");
        assertThat(call(HttpMethod.POST, "/api/v1/payment-runs/" + runId + "/cancel", t.fm().token(), null).getBody().get("status").asText()).isEqualTo("CANCELLED");
        assertThat(code(call(HttpMethod.GET, "/api/v1/payment-runs/" + runId + "/sepa.xml", t.fm().token(), null))).isEqualTo("RUN_CANCELLED");
        String b = approvedInvoice(t, ok, "B-1", "20");
        String r2 = createRun(t.fm(), TODAY, b).getBody().get("id").asText();
        call(HttpMethod.POST, "/api/v1/payment-runs/" + r2 + "/cancel", t.fm().token(), null);
        assertThat(createRun(t.fm(), TODAY, b).getStatusCode()).isEqualTo(HttpStatus.CREATED);

        // other tenants see nothing
        Team other = team();
        assertThat(call(HttpMethod.GET, "/api/v1/payment-runs/" + r2, other.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/payment-runs", other.fm().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(code(createRun(other.fm(), TODAY, b))).isEqualTo("ORG_BANK_ACCOUNT_MISSING");
        setOrgAccount(other.owner());
        assertThat(createRun(other.fm(), TODAY, b).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }
}
