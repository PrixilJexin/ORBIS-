package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class SupplierTest extends ProcurementTestBase {

    @Test
    void procurementManagerManagesSuppliersWithAutoCodeAndAudit() {
        Team t = team();
        var created = call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), supplierBody("Alpha Fasteners GmbH"));
        assertThat(created.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(created.getBody().get("code").asText()).isEqualTo("SUP-000001");
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), supplierBody("Beta")).getBody().get("code").asText()).isEqualTo("SUP-000002");
        String id = created.getBody().get("id").asText();

        var body = supplierBody("Alpha Fasteners AG");
        body.put("bankAccountRef", "DE-REF-SECRET-123");
        var upd = call(HttpMethod.PUT, "/api/v1/suppliers/" + id, t.pm().token(), body);
        assertThat(upd.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(upd.getBody().get("legalName").asText()).isEqualTo("Alpha Fasteners AG");

        var audits = jdbc.queryForList("SELECT coalesce(previous_values,'') || coalesce(new_values,'') AS v FROM audit_log WHERE tenant_id=? AND entity_type='Supplier'", t.owner().tenantId());
        assertThat(audits).hasSize(3);
        audits.forEach(a -> assertThat(a.get("v").toString()).doesNotContain("DE-REF-SECRET-123"));
    }

    @Test
    void permissionsAreEnforced() {
        Team t = team();
        var body = supplierBody("Gamma");
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.emp().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.dm().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.fm().token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void validationAndDuplicateCodes() {
        Team t = team();
        var bad = supplierBody("");
        bad.put("email", "nope");
        bad.put("country", "Germany");
        var res = call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), bad);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody().get("errors").size()).isEqualTo(3);

        var a = supplierBody("Delta");
        a.put("code", "dlt-1");
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), a).getBody().get("code").asText()).isEqualTo("DLT-1");
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), a).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void searchFilterSortAndPaging() {
        Team t = team();
        for (String n : new String[] {"Zeta Metals", "Acme Bolts", "Acme Springs"}) call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), supplierBody(n));
        var q = call(HttpMethod.GET, "/api/v1/suppliers?q=acme&sort=legalName&dir=asc", t.pm().token(), null).getBody();
        assertThat(q.get("totalElements").asInt()).isEqualTo(2);
        assertThat(q.at("/items/0/legalName").asText()).isEqualTo("Acme Bolts");
        var paged = call(HttpMethod.GET, "/api/v1/suppliers?size=2&page=1", t.pm().token(), null).getBody();
        assertThat(paged.get("items").size()).isEqualTo(1);
        assertThat(paged.get("totalPages").asInt()).isEqualTo(2);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers?q=100%25", t.pm().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers?sort=password_hash", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers?status=BLOCKED", t.pm().token(), null).getBody().get("totalElements").asInt()).isZero();
    }

    @Test
    void blockedSupplierCannotReceiveNewOrdersAndCodeIsImmutable() {
        Team t = team();
        String id = createSupplier(t.pm());
        assertThat(call(HttpMethod.PUT, "/api/v1/suppliers/" + id + "/status", t.pm().token(), Map.of("status", "BLOCKED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        var po = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(id, poLine("1", "10", "19")));
        assertThat(po.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(po.getBody().get("code").asText()).isEqualTo("SUPPLIER_NOT_ACTIVE");

        var change = supplierBody("Renamed");
        change.put("code", "OTHER-CODE");
        assertThat(call(HttpMethod.PUT, "/api/v1/suppliers/" + id, t.pm().token(), change).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void archiveAndDeleteRespectTransactionHistory() {
        Team t = team();
        String clean = createSupplier(t.pm());
        assertThat(call(HttpMethod.DELETE, "/api/v1/suppliers/" + clean, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + clean, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        String used = createSupplier(t.pm());
        String po = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(used, poLine("1", "10", "19"))).getBody().get("id").asText();
        assertThat(call(HttpMethod.DELETE, "/api/v1/suppliers/" + used, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers/" + used + "/archive", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);

        call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/cancel", t.pm().token(), null);
        var archived = call(HttpMethod.POST, "/api/v1/suppliers/" + used + "/archive", t.pm().token(), null);
        assertThat(archived.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(archived.getBody().get("status").asText()).isEqualTo("ARCHIVED");
        assertThat(call(HttpMethod.PUT, "/api/v1/suppliers/" + used, t.pm().token(), supplierBody("x")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.DELETE, "/api/v1/suppliers/" + used, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void purchaseHistoryReflectsOrders() {
        Team t = team();
        String id = createSupplier(t.pm());
        call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(id, poLine("2", "50", "19")));
        var h = call(HttpMethod.GET, "/api/v1/suppliers/" + id + "/purchase-history", t.pm().token(), null).getBody();
        assertThat(h.get("orderCount").asLong()).isEqualTo(1);
        assertThat(h.get("openOrders").asLong()).isEqualTo(1);
        assertThat(h.get("recentOrders").size()).isEqualTo(1);
    }
}
