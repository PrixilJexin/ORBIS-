package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.workflow.EscalationJob;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class NotificationTest extends ProcurementTestBase {
    @Autowired EscalationJob escalation;

    private JsonNode inbox(Login who) { return call(HttpMethod.GET, "/api/v1/notifications?size=50", who.token(), null).getBody(); }

    private List<String> types(Login who) {
        List<String> out = new ArrayList<>();
        inbox(who).get("items").forEach(n -> out.add(n.get("type").asText()));
        return out;
    }

    private long unread(Login who) { return call(HttpMethod.GET, "/api/v1/notifications/unread-count", who.token(), null).getBody().get("count").asLong(); }

    @Test
    void approvalsNotifyTheNextApproverAndThenTheRequester() {
        Team t = team();
        String req = submittedRequisition(t.emp(), "2", "10");

        assertThat(types(t.dm())).containsExactly("APPROVAL_REQUESTED");
        assertThat(types(t.pm())).isEmpty();
        assertThat(types(t.emp())).isEmpty();
        assertThat(unread(t.dm())).isEqualTo(1);
        JsonNode n = inbox(t.dm()).at("/items/0");
        assertThat(n.get("title").asText()).contains("Approval needed");
        assertThat(n.get("entityType").asText()).isEqualTo("REQUISITION");
        assertThat(n.get("entityId").asText()).isEqualTo(req);
        assertThat(n.get("read").asBoolean()).isFalse();

        assertThat(approve(t.dm(), "requisitions", req).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(types(t.emp())).containsExactly("APPROVAL_APPROVED");

        // rejections carry the reason back to the requester
        String req2 = submittedRequisition(t.emp(), "3", "10");
        call(HttpMethod.POST, "/api/v1/requisitions/" + req2 + "/reject", t.dm().token(), Map.of("comment", "Budget exhausted this quarter"));
        JsonNode rejected = inbox(t.emp()).at("/items/0");
        assertThat(rejected.get("type").asText()).isEqualTo("APPROVAL_REJECTED");
        assertThat(rejected.get("message").asText()).isEqualTo("Budget exhausted this quarter");
    }

    @Test
    void multiStepApprovalsNotifyEachStepInTurn() {
        Team t = team();
        // 600 x 5 = 3,000: department manager then procurement manager
        String req = submittedRequisition(t.emp(), "600", "5");
        assertThat(types(t.pm())).isEmpty();
        approve(t.dm(), "requisitions", req);
        assertThat(types(t.pm())).containsExactly("APPROVAL_REQUESTED");
        assertThat(types(t.emp())).isEmpty();
    }

    @Test
    void notificationsArePrivateReadableOnceAndTenantScoped() {
        Team a = team();
        Team b = team();
        submittedRequisition(a.emp(), "2", "10");
        String id = inbox(a.dm()).at("/items/0/id").asText();

        assertThat(call(HttpMethod.POST, "/api/v1/notifications/" + id + "/read", a.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/notifications/" + id + "/read", b.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/notifications/" + id + "/read", a.dm().token(), null).getBody().get("read").asBoolean()).isTrue();
        assertThat(unread(a.dm())).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/notifications?unreadOnly=true", a.dm().token(), null).getBody().get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/notifications", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        submittedRequisition(a.emp(), "2", "10");
        submittedRequisition(a.emp(), "2", "11");
        assertThat(unread(a.dm())).isEqualTo(2);
        assertThat(call(HttpMethod.POST, "/api/v1/notifications/read-all", a.dm().token(), null).getBody().get("updated").asInt()).isEqualTo(2);
        assertThat(unread(a.dm())).isZero();
        assertThat(unread(b.dm())).isZero();
    }

    @Test
    void stockAlertsFireOnceWhenTheThresholdIsCrossed() {
        Team t = team();
        String p = createProduct(t.pm(), "ALERT-1", "5", "2");
        String w = createWarehouse(t.wm(), "W1");
        adjust(t.wm(), w, p, "10");
        assertThat(types(t.pm())).isEmpty();

        call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "6"));
        assertThat(types(t.pm())).containsExactly("LOW_STOCK");
        assertThat(types(t.wm())).containsExactly("LOW_STOCK");
        call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "1"));
        assertThat(types(t.pm())).containsExactly("LOW_STOCK");
        call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "3"));
        assertThat(types(t.pm())).containsExactlyInAnyOrder("LOW_STOCK", "OUT_OF_STOCK");
        assertThat(types(t.emp())).isEmpty();
        // restocking above the threshold re-arms the alert
        adjust(t.wm(), w, p, "10");
        call(HttpMethod.POST, "/api/v1/inventory/consume", t.wm().token(), Map.of("warehouseId", w, "productId", p, "quantity", "6"));
        assertThat(types(t.wm()).stream().filter("LOW_STOCK"::equals).count()).isEqualTo(2);
    }

    @Test
    void invoiceMatchExceptionsAlertFinance() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        String id = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-N1", invLine(o.lineIds().get(0), "10", "5", "19")));
        submitInvoice(t.pm(), id);
        assertThat(types(t.fm())).contains("INVOICE_EXCEPTION");
        assertThat(types(t.emp())).isEmpty();
    }

    @Test
    void overdueApprovalsAreEscalatedExactlyOnce() {
        Team t = team();
        String req = submittedRequisition(t.emp(), "2", "10");
        assertThat(types(t.owner())).isEmpty();

        // not yet due: nothing happens for this organization
        escalation.escalateOverdue();
        assertThat(types(t.owner())).isEmpty();

        jdbc.update("UPDATE approval_task SET due_at = now() - interval '1 hour' WHERE tenant_id = ? AND status = 'PENDING'", t.owner().tenantId());
        assertThat(escalation.escalateOverdue()).isGreaterThanOrEqualTo(1);
        assertThat(types(t.owner())).containsExactly("APPROVAL_ESCALATED");
        assertThat(types(t.emp())).containsExactly("APPROVAL_ESCALATED");
        assertThat(inbox(t.owner()).at("/items/0/entityId").asText()).isEqualTo(req);

        escalation.escalateOverdue();
        assertThat(types(t.owner())).containsExactly("APPROVAL_ESCALATED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='APPROVAL_ESCALATED'", Long.class, t.owner().tenantId())).isEqualTo(1);

        // a decided task is never escalated
        String req2 = submittedRequisition(t.emp(), "2", "12");
        approve(t.dm(), "requisitions", req2);
        jdbc.update("UPDATE approval_task SET due_at = now() - interval '1 hour' WHERE tenant_id = ?", t.owner().tenantId());
        escalation.escalateOverdue();
        assertThat(types(t.owner())).containsExactly("APPROVAL_ESCALATED");
        assertThat(UUID.fromString(req2)).isNotNull();
    }
}
