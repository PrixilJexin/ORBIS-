package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

class TenantIsolationTest extends AbstractIntegrationTest {

    @Test
    void ownerOfTenantACannotReadOrModifyTenantBUsers() {
        Login a = register("Tenant A " + uniq());
        Login b = register("Tenant B " + uniq());
        Login bEmp = addUser(b, "EMPLOYEE");

        String url = "/api/v1/users/" + bEmp.userId();
        assertThat(call(HttpMethod.GET, url, a.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, url + "/roles", a.token(), Map.of("roles", List.of("ORG_OWNER"))).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, url + "/status", a.token(), Map.of("status", "DISABLED")).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);

        // B's user is untouched
        String role = jdbc.queryForObject("SELECT role FROM user_role WHERE user_id = ?", String.class, bEmp.userId());
        String status = jdbc.queryForObject("SELECT status FROM app_user WHERE id = ?", String.class, bEmp.userId());
        assertThat(role).isEqualTo("EMPLOYEE");
        assertThat(status).isEqualTo("ACTIVE");
    }

    @Test
    void userListsOnlyContainOwnTenantAndOrganizationEndpointIgnoresClientTenant() {
        Login a = register("List A " + uniq());
        Login b = register("List B " + uniq());
        addUser(b, "EMPLOYEE");

        var users = call(HttpMethod.GET, "/api/v1/users?size=100", a.token(), null).getBody();
        assertThat(users.get("totalElements").asLong()).isEqualTo(1);
        assertThat(users.at("/items/0/tenantId").asText()).isEqualTo(a.tenantId().toString());

        // a spoofed tenant id (header or parameter) must have no effect
        var org = rest.exchange("/api/v1/organization?tenantId=" + b.tenantId(), HttpMethod.GET,
                new org.springframework.http.HttpEntity<>(new org.springframework.http.HttpHeaders() {{
                    setBearerAuth(a.token()); add("X-Tenant-Id", b.tenantId().toString()); }}), com.fasterxml.jackson.databind.JsonNode.class);
        assertThat(org.getBody().get("id").asText()).isEqualTo(a.tenantId().toString());
    }

    @Test
    void tenantOwnerCannotUsePlatformEndpoints() {
        Login a = register("NoPlatform " + uniq());
        assertThat(call(HttpMethod.GET, "/api/v1/platform/organizations", a.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/platform/organizations/" + a.tenantId() + "/suspend", a.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void platformAdminManagesOrganizationsButHasNoTenantBusinessAccess() {
        Login org = register("Managed " + uniq());
        Login admin = platformAdmin();

        assertThat(call(HttpMethod.GET, "/api/v1/platform/organizations", admin.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        // cannot read/modify tenant data: no tenant context
        assertThat(call(HttpMethod.GET, "/api/v1/users", admin.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/organization", admin.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        var suspended = call(HttpMethod.POST, "/api/v1/platform/organizations/" + org.tenantId() + "/suspend", admin.token(), null);
        assertThat(suspended.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(suspended.getBody().get("status").asText()).isEqualTo("SUSPENDED");

        // suspended tenant: existing token stops working and login is refused
        assertThat(call(HttpMethod.GET, "/api/v1/organization", org.token(), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", org.email(), "password", PASSWORD)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        call(HttpMethod.POST, "/api/v1/platform/organizations/" + org.tenantId() + "/activate", admin.token(), null);
        assertThat(call(HttpMethod.GET, "/api/v1/organization", org.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        Long audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action IN ('ORGANIZATION_SUSPENDED','ORGANIZATION_ACTIVE')", Long.class, org.tenantId());
        assertThat(audits).isEqualTo(2);
    }

    @Test
    void invitationsAreBoundToTheInvitingTenant() {
        Login a = register("Inv A " + uniq());
        Login b = register("Inv B " + uniq());
        Login invitedByA = addUser(a, "PROCUREMENT_MANAGER");
        assertThat(invitedByA.tenantId()).isEqualTo(a.tenantId()).isNotEqualTo(b.tenantId());
    }
}
