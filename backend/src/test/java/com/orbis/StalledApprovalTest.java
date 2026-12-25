package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** An approval step that nobody can take is reported to the owners immediately instead of stalling until the deadline. */
class StalledApprovalTest extends ProcurementTestBase {

    List<String> types(Login who) {
        List<String> out = new ArrayList<>();
        call(HttpMethod.GET, "/api/v1/notifications?size=50", who.token(), null).getBody().get("items").forEach(n -> out.add(n.get("type").asText()));
        return out;
    }

    @Test
    void ownersAreWarnedWhenNobodyHoldsTheApproverRole() {
        Login owner = register("Stall " + uniq());
        Login emp = addUser(owner, "EMPLOYEE");   // no department manager in this organization
        String req = submittedRequisition(emp, "2", "10");
        assertThat(types(owner)).contains("APPROVAL_UNASSIGNABLE");
        String msg = call(HttpMethod.GET, "/api/v1/notifications?size=50", owner.token(), null).getBody().get("items").get(0).get("message").asText();
        assertThat(msg).contains("DEPARTMENT_MANAGER").contains("Assign the role");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'APPROVAL_UNASSIGNABLE' AND entity_id = ?", Long.class, req)).isEqualTo(1);
    }

    @Test
    void theRequesterDoesNotCountAsTheirOwnApprover() {
        Team t = team();
        // the only department manager raises the request: segregation of duties rules them out
        submittedRequisition(t.dm(), "2", "10");
        assertThat(types(t.owner())).contains("APPROVAL_UNASSIGNABLE");
    }

    @Test
    void noWarningWhenSomeoneCanApprove() {
        Team t = team();
        submittedRequisition(t.emp(), "2", "10");
        assertThat(types(t.owner())).doesNotContain("APPROVAL_UNASSIGNABLE");
        assertThat(types(t.dm())).containsExactly("APPROVAL_REQUESTED");
    }
}
