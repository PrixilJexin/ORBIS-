package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.*;

class SessionTest extends AbstractIntegrationTest {

    private record Device(String token, String cookie) {}

    private Device signIn(String email, String userAgent) {
        HttpHeaders h = bearer(null);
        h.set(HttpHeaders.USER_AGENT, userAgent);
        var res = rest.exchange("/api/v1/auth/login", HttpMethod.POST, new HttpEntity<>(Map.of("email", email, "password", PASSWORD), h), JsonNode.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        return new Device(res.getBody().get("accessToken").asText(), res.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0]);
    }

    private ResponseEntity<JsonNode> refresh(String cookie) {
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.COOKIE, cookie);
        h.add("X-Requested-With", "orbis");
        return rest.exchange("/api/v1/auth/refresh", HttpMethod.POST, new HttpEntity<>(h), JsonNode.class);
    }

    private HttpStatusCode me(String token) { return call(HttpMethod.GET, "/api/v1/auth/me", token, null).getStatusCode(); }

    private JsonNode sessions(String token) { return call(HttpMethod.GET, "/api/v1/auth/sessions", token, null).getBody(); }

    private String idOf(JsonNode list, boolean current) {
        for (JsonNode s : list) if (s.get("current").asBoolean() == current) return s.get("id").asText();
        throw new AssertionError("no " + (current ? "current" : "other") + " session in " + list);
    }

    @Test
    void eachSignInIsADeviceThatCanBeSignedOutRemotely() {
        Login o = register("Sessions " + uniq());
        Device laptop = signIn(o.email(), "Mozilla/5.0 (Windows NT 10.0) Firefox/133.0");
        Device phone = signIn(o.email(), "Mozilla/5.0 (iPhone) Safari/604.1");

        JsonNode list = sessions(laptop.token());
        assertThat(list.size()).isEqualTo(3);   // registration, laptop, phone
        assertThat(list.toString()).contains("Firefox/133.0").contains("iPhone");
        String laptopId = idOf(list, true);
        assertThat(list.toString()).doesNotContain("token");

        // refreshing keeps the same session and its id travels into the new access token
        var r = refresh(laptop.cookie());
        assertThat(r.getStatusCode()).isEqualTo(HttpStatus.OK);
        Device laptop2 = new Device(r.getBody().get("accessToken").asText(), r.getHeaders().getFirst(HttpHeaders.SET_COOKIE).split(";")[0]);
        assertThat(idOf(sessions(laptop2.token()), true)).isEqualTo(laptopId);
        assertThat(sessions(laptop2.token()).size()).isEqualTo(3);

        // sign the phone out from the laptop: its access token stops working at once, and it cannot refresh
        String phoneId = null;
        for (JsonNode s : sessions(laptop2.token())) if (s.get("userAgent").asText().contains("iPhone")) phoneId = s.get("id").asText();
        assertThat(me(phone.token())).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.DELETE, "/api/v1/auth/sessions/" + phoneId, laptop2.token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(me(phone.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(phone.cookie()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(me(laptop2.token())).isEqualTo(HttpStatus.OK);

        // "sign out everywhere else"
        var others = call(HttpMethod.POST, "/api/v1/auth/sessions/revoke-others", laptop2.token(), null);
        assertThat(others.getBody().get("revoked").asInt()).isEqualTo(1);   // the registration session
        assertThat(me(o.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(sessions(laptop2.token()).size()).isEqualTo(1);

        // ending the current session clears the cookie
        var self = call(HttpMethod.DELETE, "/api/v1/auth/sessions/" + laptopId, laptop2.token(), null);
        assertThat(self.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("Max-Age=0");
        assertThat(me(laptop2.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
        Long audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE user_id = ? AND action IN ('SESSION_REVOKED','SESSIONS_REVOKED')", Long.class, o.userId());
        assertThat(audits).isEqualTo(3);
    }

    @Test
    void signingOutEndsTheAccessTokenToo() {
        Login o = register("Logout " + uniq());
        HttpHeaders h = new HttpHeaders();
        h.add(HttpHeaders.COOKIE, o.setCookie().split(";")[0]);
        h.add("X-Requested-With", "orbis");
        rest.exchange("/api/v1/auth/logout", HttpMethod.POST, new HttpEntity<>(h), Void.class);
        assertThat(me(o.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void sessionsOfOtherPeopleCannotBeSeenOrEnded() {
        Login a = register("A " + uniq());
        Login b = register("B " + uniq());
        String bSession = idOf(sessions(b.token()), true);
        assertThat(call(HttpMethod.DELETE, "/api/v1/auth/sessions/" + bSession, a.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(me(b.token())).isEqualTo(HttpStatus.OK);
        assertThat(sessions(a.token()).toString()).doesNotContain(bSession);
    }

    @Test
    void changingThePasswordKeepsThisDeviceAndSignsOutTheOthers() {
        Login o = register("Pw " + uniq());
        Device other = signIn(o.email(), "Other browser");
        var res = call(HttpMethod.POST, "/api/v1/auth/change-password", o.token(), Map.of("currentPassword", PASSWORD, "newPassword", "An0ther-passw0rd!"));
        assertThat(res.getStatusCode().is2xxSuccessful()).isTrue();
        assertThat(me(o.token())).isEqualTo(HttpStatus.OK);
        assertThat(refresh(o.setCookie().split(";")[0]).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(me(other.token())).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(refresh(other.cookie()).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void disablingAUserEndsAllTheirSessions() {
        Login owner = register("Dis " + uniq());
        Login emp = addUser(owner, "EMPLOYEE");
        assertThat(call(HttpMethod.PUT, "/api/v1/users/" + emp.userId() + "/status", owner.token(), Map.of("status", "DISABLED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        Long open = jdbc.queryForObject("SELECT count(*) FROM user_session WHERE user_id = ? AND revoked_at IS NULL", Long.class, emp.userId());
        assertThat(open).isZero();
    }
}
