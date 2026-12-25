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

/** Orders and invoices in foreign currencies, converted to the organization's currency at the rate of the document date. */
class CurrencyTest extends ProcurementTestBase {
    private static final LocalDate TODAY = LocalDate.now(ZoneOffset.UTC);

    private ResponseEntity<JsonNode> rate(Login who, String currency, LocalDate date, String rate) {
        return call(HttpMethod.PUT, "/api/v1/exchange-rates", who.token(), Map.of("currency", currency, "rateDate", date.toString(), "rate", rate));
    }

    private String approvedOrder(Team t, String supplier, String currency, String price) {
        Map<String, Object> body = poBody(supplier, poLine("1", price, "0"));
        body.put("currency", currency);
        body.put("department", "Operations");
        JsonNode c = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), body).getBody();
        assertThat(c.get("currency").asText()).isEqualTo(currency);
        String id = c.get("id").asText();
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + id + "/submit", t.pm().token(), null);
        // approve every step the band needs; the creator may not approve their own order, so a second procurement manager signs
        Login pm2 = secondPm.computeIfAbsent(t, k -> addUser(t.owner(), "PROCUREMENT_MANAGER"));
        for (Login who : List.of(t.dm(), pm2, t.fm(), t.owner())) {
            if (!"PENDING_APPROVAL".equals(call(HttpMethod.GET, "/api/v1/purchase-orders/" + id, t.pm().token(), null).getBody().get("status").asText())) break;
            approve(who, "purchase-orders", id);
        }
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + id, t.pm().token(), null).getBody().get("status").asText()).isEqualTo("APPROVED");
        return id;
    }

    private final Map<Team, Login> secondPm = new LinkedHashMap<>();

    private JsonNode budget(Login who) {
        return call(HttpMethod.GET, "/api/v1/budgets?year=" + TODAY.getYear(), who.token(), null).getBody().get(0);
    }

    private static BigDecimal n(JsonNode b, String f) { return new BigDecimal(b.get(f).asText()); }

    @Test
    void foreignOrdersAreConvertedAtTheRateOfTheirDate() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        assertThat(rate(t.pm(), "USD", TODAY, "0.9").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(rate(t.fm(), "EUR", TODAY, "1").getBody().get("code").asText()).isEqualTo("BASE_CURRENCY");
        assertThat(rate(t.fm(), "USD", TODAY.plusDays(5), "0.9").getBody().get("code").asText()).isEqualTo("RATE_DATE_IN_FUTURE");
        assertThat(rate(t.fm(), "USD", TODAY.minusDays(30), "0.90").getStatusCode()).isEqualTo(HttpStatus.OK);
        call(HttpMethod.PUT, "/api/v1/budgets", t.fm().token(), Map.of("department", "Operations", "year", TODAY.getYear(), "amount", "1000"));

        approvedOrder(t, supplier, "USD", "100");
        assertThat(n(budget(t.fm()), "committed")).isEqualByComparingTo("90.00");       // 100 USD x 0.90

        // a newer rate applies to documents from its date on
        rate(t.fm(), "USD", TODAY, "0.80");
        assertThat(n(budget(t.fm()), "committed")).isEqualByComparingTo("80.00");
        // setting the same day again replaces it rather than adding a second rate
        rate(t.fm(), "USD", TODAY, "0.85");
        assertThat(call(HttpMethod.GET, "/api/v1/exchange-rates", t.fm().token(), null).getBody().size()).isEqualTo(2);
        assertThat(n(budget(t.fm()), "committed")).isEqualByComparingTo("85.00");

        // without a rate the order is not guessed at: it is reported as unconverted
        String jpy = approvedOrder(t, supplier, "JPY", "10000");
        // no rate: the strictest approval band applied, so more than the department manager signed
        assertThat(approvalSteps(t.owner(), "PURCHASE_ORDER", jpy).split(",").length).isGreaterThan(1);
        // with a rate, a small foreign order needs the department manager only, like a small euro order
        String usdSmall = approvedOrder(t, supplier, "USD", "50");
        assertThat(approvalSteps(t.owner(), "PURCHASE_ORDER", usdSmall)).isEqualTo("DEPARTMENT_MANAGER");
        JsonNode b = budget(t.fm());
        assertThat(n(b, "committed")).isEqualByComparingTo("127.50");         // 85.00 + 50 USD x 0.85
        assertThat(b.get("unconverted").asLong()).isEqualTo(1);
        JsonNode overview = call(HttpMethod.GET, "/api/v1/analytics/overview", t.owner().token(), null).getBody();
        assertThat(overview.get("baseCurrency").asText()).isEqualTo("EUR");
        assertThat(overview.get("unconvertedDocuments").asLong()).isEqualTo(1);
        assertThat(new BigDecimal(overview.get("spendInPeriod").asText())).isEqualByComparingTo("127.50");

        // the order itself keeps its own currency and amounts
        JsonNode list = call(HttpMethod.GET, "/api/v1/purchase-orders?size=50", t.pm().token(), null).getBody();
        assertThat(list.toString()).contains("\"currency\":\"JPY\"").contains("\"currency\":\"USD\"");

        // with blocking budgets, a foreign document without a rate cannot be checked and is refused
        JsonNode org = call(HttpMethod.GET, "/api/v1/organization", t.owner().token(), null).getBody();
        Map<String, Object> upd = new LinkedHashMap<>();
        for (String f : List.of("legalName", "country", "currency", "timeZone")) upd.put(f, org.get(f).asText());
        upd.put("budgetBlocking", true);
        call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), upd);
        Map<String, Object> body = poBody(supplier, poLine("1", "50", "0"));
        body.put("currency", "CHF");
        body.put("department", "Operations");
        String chf = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), body).getBody().get("id").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + chf + "/submit", t.pm().token(), null).getBody().get("code").asText()).isEqualTo("NO_EXCHANGE_RATE");
        rate(t.fm(), "CHF", TODAY, "1.05");
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + chf + "/submit", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);

        // tenant isolation
        Team other = team();
        assertThat(call(HttpMethod.GET, "/api/v1/exchange-rates", other.fm().token(), null).getBody().size()).isZero();
        String id = call(HttpMethod.GET, "/api/v1/exchange-rates", t.fm().token(), null).getBody().get(0).get("id").asText();
        assertThat(call(HttpMethod.DELETE, "/api/v1/exchange-rates/" + id, other.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, "/api/v1/exchange-rates/" + id, t.fm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void ecbReferenceRatesAreImportedAsUnitsOfEuro() {
        Team t = team();
        JsonNode res = call(HttpMethod.POST, "/api/v1/exchange-rates/import-ecb", t.fm().token(), null).getBody();
        assertThat(res.get("rateDate").asText()).isEqualTo("2026-12-01");
        assertThat(res.get("imported").asInt()).isEqualTo(3);
        Map<String, String> byCur = new LinkedHashMap<>();
        call(HttpMethod.GET, "/api/v1/exchange-rates", t.fm().token(), null).getBody().forEach(r -> byCur.put(r.get("currency").asText(), r.get("rate").asText() + "/" + r.get("source").asText()));
        assertThat(new BigDecimal(byCur.get("USD").split("/")[0])).isEqualByComparingTo("0.8");          // 1 EUR = 1.25 USD
        assertThat(new BigDecimal(byCur.get("GBP").split("/")[0])).isEqualByComparingTo("1.25");
        assertThat(new BigDecimal(byCur.get("CHF").split("/")[0])).isEqualByComparingTo("1.06666667");
        assertThat(byCur.get("USD")).endsWith("ECB");
        // importing again updates instead of duplicating
        call(HttpMethod.POST, "/api/v1/exchange-rates/import-ecb", t.fm().token(), null);
        assertThat(call(HttpMethod.GET, "/api/v1/exchange-rates", t.fm().token(), null).getBody().size()).isEqualTo(3);

        // an organization that does not keep its books in euro enters rates by hand
        Team usd = team();
        JsonNode org = call(HttpMethod.GET, "/api/v1/organization", usd.owner().token(), null).getBody();
        Map<String, Object> upd = new LinkedHashMap<>();
        for (String f : List.of("legalName", "country", "timeZone")) upd.put(f, org.get(f).asText());
        upd.put("currency", "USD");
        call(HttpMethod.PUT, "/api/v1/organization", usd.owner().token(), upd);
        assertThat(call(HttpMethod.POST, "/api/v1/exchange-rates/import-ecb", usd.fm().token(), null).getBody().get("code").asText()).isEqualTo("ECB_NEEDS_EUR_BASE");
    }
}
