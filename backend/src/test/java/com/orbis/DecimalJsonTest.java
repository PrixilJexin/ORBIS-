package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** The web app reads decimals as exact strings; a JSON number here once crashed the organization settings page. */
class DecimalJsonTest extends ProcurementTestBase {

    @Test
    void decimalsAreWrittenAsExactStrings() {
        Team t = team();
        JsonNode org = call(HttpMethod.GET, "/api/v1/organization", t.owner().token(), null).getBody();
        assertThat(org.get("priceTolerancePercent").isTextual()).isTrue();
        assertThat(org.get("priceTolerancePercent").asText()).isEqualTo("2.00");

        Order o = orderWithReceipt(t, createSupplier(t.pm()), "3", "0.10", "3");
        JsonNode po = call(HttpMethod.GET, "/api/v1/purchase-orders/" + o.id(), t.pm().token(), null).getBody();
        assertThat(po.at("/lines/0/quantity").isTextual()).isTrue();
        String inv = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-DEC", invLine(o.lineIds().get(0), "3", "0.10", "19")));
        JsonNode i = call(HttpMethod.GET, "/api/v1/invoices/" + inv, t.pm().token(), null).getBody();
        // 3 x 0.10 is exactly 0.30 (a float would give 0.30000000000000004), and the trailing zero survives
        assertThat(i.get("subtotal").asText()).isEqualTo("0.30");
        assertThat(i.get("grandTotal").asText()).isEqualTo("0.36");
        assertThat(i.get("grandTotal").isTextual()).isTrue();

        JsonNode overview = call(HttpMethod.GET, "/api/v1/analytics/overview", t.fm().token(), null).getBody();
        assertThat(overview.get("spendInPeriod").isTextual()).isTrue();
        assertThat(overview.get("openPurchaseOrders").isNumber()).isTrue();   // counts stay numbers
    }
}
