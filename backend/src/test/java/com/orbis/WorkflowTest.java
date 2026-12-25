package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class WorkflowTest extends ProcurementTestBase {

    @Test
    void defaultBandsSelectApprovalChainByAmount() {
        Team t = team();
        String[][] cases = {
            {"999.99", "DEPARTMENT_MANAGER"},
            {"1000", "DEPARTMENT_MANAGER,PROCUREMENT_MANAGER"},
            {"10000", "DEPARTMENT_MANAGER,PROCUREMENT_MANAGER"},
            {"10000.01", "DEPARTMENT_MANAGER,PROCUREMENT_MANAGER,FINANCE_MANAGER,ORG_OWNER"}};
        for (String[] c : cases) {
            String id = submittedRequisition(t.emp(), "1", c[0]);
            assertThat(approvalSteps(t.dm(), "REQUISITION", id)).as("amount " + c[0]).isEqualTo(c[1]);
        }
    }

    @Test
    void multiStepApprovalRunsSequentiallyAndStatusFollows() {
        Team t = team();
        String id = submittedRequisition(t.emp(), "1", "20000");
        // only the current step's role can act: finance cannot jump the queue
        assertThat(approve(t.fm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(approve(t.owner(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(approve(t.dm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("UNDER_REVIEW");
        assertThat(approve(t.pm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(approve(t.fm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("UNDER_REVIEW");
        assertThat(approve(t.owner(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("APPROVED");

        var history = call(HttpMethod.GET, "/api/v1/approvals/instances?entityType=REQUISITION&entityId=" + id, t.owner().token(), null).getBody();
        assertThat(history.get(0).get("status").asText()).isEqualTo("APPROVED");
        history.get(0).get("tasks").forEach(task -> assertThat(task.get("status").asText()).isEqualTo("APPROVED"));
    }

    @Test
    void segregationOfDutiesPreventsSelfApprovalAndDoubleApproval() {
        Team t = team();
        Login multi = addUserWithRoles(t.owner(), "DEPARTMENT_MANAGER", "PROCUREMENT_MANAGER");

        // multi submits his own requisition (1500 -> DM, PM) and cannot approve it
        String own = submittedRequisition(multi, "1", "1500");
        var self = approve(multi, "requisitions", own);
        assertThat(self.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(self.getBody().get("code").asText()).isEqualTo("SOD_VIOLATION");

        // for someone else's request he may approve one step but not both
        String other = submittedRequisition(t.emp(), "1", "1500");
        assertThat(approve(multi, "requisitions", other).getStatusCode()).isEqualTo(HttpStatus.OK);
        var second = approve(multi, "requisitions", other);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(second.getBody().get("code").asText()).isEqualTo("SOD_VIOLATION");
        assertThat(approve(t.pm(), "requisitions", other).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void segregationOfDutiesCanBeDisabledPerOrganization() {
        Team t = team();
        Login multi = addUserWithRoles(t.owner(), "DEPARTMENT_MANAGER", "EMPLOYEE");
        var orgUpdate = Map.of("legalName", "Open Policy GmbH", "country", "DE", "currency", "EUR", "timeZone", "Europe/Berlin", "segregationOfDuties", false);
        assertThat(call(HttpMethod.PUT, "/api/v1/organization", t.owner().token(), orgUpdate).getStatusCode()).isEqualTo(HttpStatus.OK);
        String id = submittedRequisition(multi, "1", "10");
        assertThat(approve(multi, "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void rejectionNeedsReasonAndIsFinalForRequisitions() {
        Team t = team();
        String id = submittedRequisition(t.emp(), "1", "2000");
        var noReason = call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/reject", t.dm().token(), null);
        assertThat(noReason.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(noReason.getBody().get("code").asText()).isEqualTo("COMMENT_REQUIRED");

        var rejected = call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/reject", t.dm().token(), Map.of("comment", "Over budget"));
        assertThat(rejected.getStatusCode()).isEqualTo(HttpStatus.OK);
        var view = call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody();
        assertThat(view.get("status").asText()).isEqualTo("REJECTED");
        assertThat(view.get("rejectionReason").asText()).isEqualTo("Over budget");
        // remaining step is closed, nothing left in PM inbox, and the requisition cannot be resubmitted
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.pm().token(), null).getBody().size()).isZero();
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/submit", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(approve(t.pm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void requestingInformationReturnsToDraftAndAllowsResubmission() {
        Team t = team();
        String id = submittedRequisition(t.emp(), "1", "300");
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/request-info", t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/request-info", t.dm().token(), Map.of("comment", "Add a quote")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("DRAFT");

        assertThat(call(HttpMethod.PUT, "/api/v1/requisitions/" + id, t.emp().token(), reqBody("1", "300")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/requisitions/" + id + "/submit", t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        var instances = call(HttpMethod.GET, "/api/v1/approvals/instances?entityType=REQUISITION&entityId=" + id, t.dm().token(), null).getBody();
        assertThat(instances.size()).isEqualTo(2);
        assertThat(instances.get(0).get("status").asText()).isEqualTo("INFO_REQUESTED");
        assertThat(instances.get(1).get("status").asText()).isEqualTo("PENDING");
    }

    @Test
    void rejectedPurchaseOrderReturnsToDraft() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String po = call(HttpMethod.POST, "/api/v1/purchase-orders", t.pm().token(), poBody(supplier, poLine("1", "100", "19"))).getBody().get("id").asText();
        call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/submit", t.pm().token(), null);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/reject", t.dm().token(), Map.of("comment", "Wrong supplier")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/purchase-orders/" + po, t.pm().token(), null).getBody().get("status").asText()).isEqualTo("DRAFT");
        // editable again, then resubmittable
        assertThat(call(HttpMethod.PUT, "/api/v1/purchase-orders/" + po, t.pm().token(), poBody(supplier, poLine("2", "100", "19"))).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.POST, "/api/v1/purchase-orders/" + po + "/submit", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void delegationLetsAnotherApproverActButOnlyApprovers() {
        Team t = team();
        String id = submittedRequisition(t.emp(), "1", "100");
        JsonNode inbox = call(HttpMethod.GET, "/api/v1/approvals/inbox", t.dm().token(), null).getBody();
        String task = inbox.get(0).get("taskId").asText();

        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + task + "/delegate", t.dm().token(), Map.of("userId", t.emp().userId().toString())).getStatusCode())
                .isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + task + "/delegate", t.pm().token(), Map.of("userId", t.fm().userId().toString())).getStatusCode())
                .isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(approve(t.fm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + task + "/delegate", t.dm().token(), Map.of("userId", t.fm().userId().toString())).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/approvals/inbox", t.fm().token(), null).getBody().size()).isEqualTo(1);
        assertThat(call(HttpMethod.POST, "/api/v1/approvals/" + task + "/approve", t.fm().token(), Map.of("comment", "covering for DM")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/requisitions/" + id, t.emp().token(), null).getBody().get("status").asText()).isEqualTo("APPROVED");
    }

    @Test
    void ownerConfiguresApprovalPolicy() {
        Team t = team();
        var defaults = call(HttpMethod.GET, "/api/v1/workflow/definitions?entityType=REQUISITION", t.owner().token(), null);
        assertThat(defaults.getBody().get("bands").size()).isEqualTo(3);
        assertThat(call(HttpMethod.GET, "/api/v1/workflow/definitions?entityType=REQUISITION", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        var custom = Map.of("entityType", "REQUISITION", "bands", List.of(
            Map.of("name", "Everything via finance", "minAmount", "0", "steps", List.of(Map.of("role", "FINANCE_MANAGER", "deadlineHours", 24)))));
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.pm().token(), custom).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.owner().token(), custom).getStatusCode()).isEqualTo(HttpStatus.OK);

        String id = submittedRequisition(t.emp(), "1", "50");
        assertThat(approvalSteps(t.owner(), "REQUISITION", id)).isEqualTo("FINANCE_MANAGER");
        assertThat(approve(t.dm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(approve(t.fm(), "requisitions", id).getStatusCode()).isEqualTo(HttpStatus.OK);

        // the purchase-order policy is independent and still on defaults
        assertThat(call(HttpMethod.GET, "/api/v1/workflow/definitions?entityType=PURCHASE_ORDER", t.owner().token(), null).getBody().get("bands").size()).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action='WORKFLOW_CONFIG_CHANGED'", Long.class, t.owner().tenantId())).isEqualTo(1);
    }

    @Test
    void invalidPolicyConfigurationIsRejected() {
        Team t = team();
        var noZero = Map.of("entityType", "REQUISITION", "bands", List.of(
            Map.of("name", "Only high", "minAmount", "500", "steps", List.of(Map.of("role", "FINANCE_MANAGER", "deadlineHours", 24)))));
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.owner().token(), noZero).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var badRole = Map.of("entityType", "REQUISITION", "bands", List.of(
            Map.of("name", "x", "minAmount", "0", "steps", List.of(Map.of("role", "EMPLOYEE", "deadlineHours", 24)))));
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.owner().token(), badRole).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var dup = Map.of("entityType", "REQUISITION", "bands", List.of(
            Map.of("name", "a", "minAmount", "0", "steps", List.of(Map.of("role", "FINANCE_MANAGER", "deadlineHours", 24))),
            Map.of("name", "b", "minAmount", "0.00", "steps", List.of(Map.of("role", "FINANCE_MANAGER", "deadlineHours", 24)))));
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.owner().token(), dup).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var noSteps = Map.of("entityType", "REQUISITION", "bands", List.of(Map.of("name", "a", "minAmount", "0", "steps", List.of())));
        assertThat(call(HttpMethod.PUT, "/api/v1/workflow/definitions", t.owner().token(), noSteps).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }
}
