package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Tenant B must never see, change or reference tenant A's procurement data. */
class ProcurementTenantIsolationTest extends ProcurementTestBase {

    @Test
    void crossTenantAccessToSuppliersRequisitionsOrdersAndApprovalsIsRejected() {
        Team a = team();
        Team b = team();
        String supplierA = createSupplier(a.pm());
        String reqA = submittedRequisition(a.emp(), "1", "100");
        String poA = call(HttpMethod.POST, "/api/v1/purchase-orders", a.pm().token(), poBody(supplierA, poLine("1", "10", "19"))).getBody().get("id").asText();
        String taskA = call(HttpMethod.GET, "/api/v1/approvals/inbox", a.dm().token(), null).getBody().get(0).get("taskId").asText();

        // B's privileged users, using A's ids
        for (Login b1 : new Login[] {b.owner(), b.pm(), b.dm()}) {
            assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + supplierA, b1.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqA, b1.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + poA, b1.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        }
        assertThat(call(HttpMethod.PUT, "/api/v1/suppliers/" + supplierA, b.pm().token(), supplierBody("Hijack")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/suppliers/" + supplierA + "/archive", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, "/api/v1/suppliers/" + supplierA, b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, "/api/v1/suppliers/" + supplierA + "/status", b.pm().token(), Map.of("status", "BLOCKED")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poA + "/submit", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + poA + "/cancel", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + poA + "/pdf", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + poA + "/history", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + supplierA + "/purchase-history", b.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqA + "/comments", b.dm().token(), Map.of("text", "spy")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // approving or delegating another tenant's task, even with the matching role
        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + taskA + "/approve", b.dm().token(), Map.of("comment", "x")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + taskA + "/reject", b.dm().token(), Map.of("comment", "x")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqA + "/approve", b.dm().token(), Map.of("comment", "x")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", b.dm().token(), null).getBody().size()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/instances?entityType=REQUISITION&entityId=" + reqA, b.owner().token(), null).getBody().size()).isZero();

        // referencing A's supplier from B's new order, or converting A's requisition
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders", b.pm().token(), poBody(supplierA, poLine("1", "10", "19"))).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + reqA + "/convert", b.pm().token(),
                Map.of("supplierId", createSupplier(b.pm()), "taxRate", "19")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // lists never leak
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", b.owner().token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions", b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders", b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders?supplierId=" + supplierA, b.owner().token(), null).getBody().get("totalElements").asInt()).isZero();

        // A's data is untouched
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + supplierA, a.pm().token(), null).getBody().get("status").asText()).isEqualTo("ACTIVE");
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + poA, a.pm().token(), null).getBody().get("status").asText()).isEqualTo("DRAFT");
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + reqA, a.emp().token(), null).getBody().get("status").asText()).isEqualTo("SUBMITTED");
    }

    @Test
    void databaseForeignKeysBlockCrossTenantReferencesEvenWithDirectSql() {
        Team a = team();
        Team b = team();
        String supplierA = createSupplier(a.pm());
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> jdbc.update("""
            INSERT INTO purchase_order(id, tenant_id, number, supplier_id, status, order_date, currency, subtotal, tax_total, grand_total, created_by, created_at, updated_at)
            VALUES (gen_random_uuid(), ?, 'PO-X', ?::uuid, 'DRAFT', now(), 'EUR', 0, 0, 0, ?, now(), now())""",
            b.owner().tenantId(), supplierA, b.owner().userId())).hasMessageContaining("foreign key");
    }
}
