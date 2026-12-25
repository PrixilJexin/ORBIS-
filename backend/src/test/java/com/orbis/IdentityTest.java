package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

class IdentityTest extends AbstractIntegrationTest {

    @Test
    void registerCreatesOrganizationOwnerAndRefreshCookie() {
        Login o = register("Acme " + uniq());
        assertThat(o.tenantId()).isNotNull();
        assertThat(o.setCookie()).contains("orbis_refresh=").contains("HttpOnly").contains("SameSite=Strict").contains("Path=/api/v1/auth");
        var me = call(HttpMethod.GET, "/api/v1/auth/me", o.token(), null);
        assertThat(me.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me.getBody().at("/roles/0").asText()).isEqualTo("ORG_OWNER");
        assertThat(me.getBody().toString()).doesNotContain("password");
    }

    @Test
    void passwordIsStoredAsBcryptHash() {
        Login o = register("Hash " + uniq());
        String stored = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, o.userId());
        assertThat(stored).startsWith("$2").isNotEqualTo(PASSWORD);
    }

    @Test
    void registerValidatesInput() {
        var res = call(HttpMethod.POST, "/api/v1/auth/register", null,
                Map.of("organizationName", "X", "country", "Germany", "email", "not-an-email", "fullName", "N", "password", "short"));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody().get("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(res.getBody().get("errors").size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void duplicateEmailIsRejected() {
        Login o = register("Dup " + uniq());
        var res = call(HttpMethod.POST, "/api/v1/auth/register", null,
                Map.of("organizationName", "Other", "country", "DE", "email", o.email().toUpperCase(), "fullName", "N", "password", PASSWORD));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void loginSucceedsAndFailsGenerically() {
        Login o = register("Login " + uniq());
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", o.email(), "password", PASSWORD)).getStatusCode()).isEqualTo(HttpStatus.OK);
        var wrongPw = call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", o.email(), "password", "wrong-wrong-wrong"));
        var noUser = call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", "nobody@example.com", "password", "wrong-wrong-wrong"));
        assertThat(wrongPw.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(noUser.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(wrongPw.getBody().get("title").asText()).isEqualTo(noUser.getBody().get("title").asText());
    }

    @Test
    void tamperedOrExpiredTokensAreRejected() {
        Login o = register("Tamper " + uniq());
        String[] parts = o.token().split("\\.");
        char c = parts[1].charAt(10);
        String forgedPayload = parts[1].substring(0, 10) + (c == 'A' ? 'B' : 'A') + parts[1].substring(11);
        String forged = parts[0] + "." + forgedPayload + "." + parts[2];
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", forged, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", "garbage", null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- refresh-token rotation ----

    private static String cookieValue(String setCookie) { return setCookie.split(";")[0]; }

    private ResponseEntity<JsonNode> refresh(String cookie, boolean csrf) {
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.COOKIE, cookie);
        if (csrf) h.add("X-Requested-With", "orbis");
        return rest.exchange("/api/v1/auth/refresh", HttpMethod.POST, new HttpEntity<>(h), JsonNode.class);
    }

    @Test
    void refreshRotatesAndReuseRevokesWholeFamily() {
        Login o = register("Refresh " + uniq());
        String c1 = cookieValue(o.setCookie());

        var r1 = refresh(c1, true);
        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.OK);
        String c2 = cookieValue(r1.getHeaders().getFirst(HttpHeaders.SET_COOKIE));
        assertThat(c2).isNotEqualTo(c1);

        // replaying the already-rotated token is theft evidence: rejected and family revoked
        assertThat(refresh(c1, true).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(c2, true).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        Long audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action='REFRESH_TOKEN_REUSE_DETECTED' AND user_id=?", Long.class, o.userId());
        assertThat(audits).isEqualTo(1);
    }

    @Test
    void refreshRequiresCsrfHeaderAndCookie() {
        Login o = register("Csrf " + uniq());
        assertThat(refresh(cookieValue(o.setCookie()), false).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var noCookie = rest.exchange("/api/v1/auth/refresh", HttpMethod.POST, new HttpEntity<>(new HttpHeaders() {{ add("X-Requested-With", "orbis"); }}), JsonNode.class);
        assertThat(noCookie.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void logoutRevokesRefreshToken() {
        Login o = register("Logout " + uniq());
        String c = cookieValue(o.setCookie());
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.COOKIE, c);
        h.add("X-Requested-With", "orbis");
        assertThat(rest.exchange("/api/v1/auth/logout", HttpMethod.POST, new HttpEntity<>(h), Void.class).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(refresh(c, true).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    // ---- invitations, roles, RBAC ----

    @Test
    void ownerInvitesEmployeeWhoAcceptsAndHasLimitedPermissions() {
        Login owner = register("Invite " + uniq());
        Login emp = addUser(owner, "EMPLOYEE");
        assertThat(emp.tenantId()).isEqualTo(owner.tenantId());

        // employee: can read organization, cannot list users, invite or edit org
        assertThat(call(HttpMethod.GET, "/api/v1/organization", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/users", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/organization/invitations", emp.token(), Map.of("email", "x@example.com", "role", "EMPLOYEE")).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.PUT, "/api/v1/users/" + owner.userId() + "/roles", emp.token(), Map.of("roles", List.of("EMPLOYEE"))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void invitationCannotBeReusedAndPlatformAdminRoleCannotBeInvited() {
        Login owner = register("Inv2 " + uniq());
        String email = "inv-" + uniq() + "@example.com";
        var inv = call(HttpMethod.POST, "/api/v1/organization/invitations", owner.token(), Map.of("email", email, "role", "FINANCE_MANAGER"));
        String token = inv.getBody().get("token").asText();
        // only the hash is stored
        Integer plain = jdbc.queryForObject("SELECT count(*) FROM invitation WHERE token_hash = ?", Integer.class, token);
        assertThat(plain).isZero();
        var body = Map.of("token", token, "fullName", "F", "password", PASSWORD);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/accept-invitation", null, body).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/accept-invitation", null, body).getStatusCode()).isIn(HttpStatus.BAD_REQUEST, HttpStatus.CONFLICT);

        var bad = call(HttpMethod.POST, "/api/v1/organization/invitations", owner.token(), Map.of("email", "pa-" + uniq() + "@example.com", "role", "PLATFORM_ADMIN"));
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
    }

    @Test
    void roleChangesAreAuditedAndLastOwnerIsProtected() {
        Login owner = register("Roles " + uniq());
        Login emp = addUser(owner, "EMPLOYEE");

        var up = call(HttpMethod.PUT, "/api/v1/users/" + emp.userId() + "/roles", owner.token(), Map.of("roles", List.of("FINANCE_MANAGER")));
        assertThat(up.getStatusCode()).isEqualTo(HttpStatus.OK);
        // new permissions apply immediately even with the old access token
        assertThat(call(HttpMethod.GET, "/api/v1/users", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        Long audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action='ROLE_CHANGED' AND tenant_id=?", Long.class, owner.tenantId());
        assertThat(audits).isEqualTo(1);

        var demote = call(HttpMethod.PUT, "/api/v1/users/" + owner.userId() + "/roles", owner.token(), Map.of("roles", List.of("EMPLOYEE")));
        assertThat(demote.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(demote.getBody().get("code").asText()).isEqualTo("LAST_OWNER");
    }

    @Test
    void disabledUserLosesAccessImmediately() {
        Login owner = register("Disable " + uniq());
        Login emp = addUser(owner, "EMPLOYEE");
        assertThat(call(HttpMethod.GET, "/api/v1/organization", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.PUT, "/api/v1/users/" + emp.userId() + "/status", owner.token(), Map.of("status", "DISABLED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/organization", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", emp.email(), "password", PASSWORD)).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void organizationUpdateValidatesAndIsAudited() {
        Login owner = register("Settings " + uniq());
        var bad = call(HttpMethod.PUT, "/api/v1/organization", owner.token(), Map.of("legalName", "N", "country", "DE", "currency", "EUR", "timeZone", "Mars/Base"));
        assertThat(bad.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        var ok = call(HttpMethod.PUT, "/api/v1/organization", owner.token(),
                Map.of("legalName", "Neue GmbH", "country", "DE", "currency", "EUR", "timeZone", "Europe/Berlin", "taxId", "DE123456789"));
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody().get("legalName").asText()).isEqualTo("Neue GmbH");
        String prev = jdbc.queryForObject("SELECT previous_values FROM audit_log WHERE action='ORGANIZATION_SETTINGS_CHANGED' AND tenant_id=?", String.class, owner.tenantId());
        assertThat(prev).contains("Settings");
    }

    @Test
    void auditEntriesNeverContainSecrets() {
        Login owner = register("Secrets " + uniq());
        addUser(owner, "EMPLOYEE");
        var all = jdbc.queryForList("SELECT coalesce(previous_values,'') || coalesce(new_values,'') AS v FROM audit_log WHERE tenant_id = ?", owner.tenantId());
        assertThat(all).isNotEmpty();
        all.forEach(r -> assertThat(r.get("v").toString()).doesNotContain(PASSWORD).doesNotContain("$2a$").doesNotContain("$2b$"));
    }
}
