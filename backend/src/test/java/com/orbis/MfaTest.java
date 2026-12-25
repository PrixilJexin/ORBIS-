package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.identity.Totp;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class MfaTest extends AbstractIntegrationTest {

    record Enrolled(Login login, String secret, JsonNode recoveryCodes) {}

    static long nowStep() { return Totp.step(Instant.now().getEpochSecond()); }

    /** Codes are taken one step ahead: the current step is spent by enrolment, and one step of drift is accepted. */
    static String nextCode(String secret) { return Totp.code(secret, nowStep() + 1); }

    Enrolled enrol(Login l) {
        var setup = call(HttpMethod.POST, "/api/v1/auth/mfa/setup", l.token(), null);
        assertThat(setup.getStatusCode()).isEqualTo(HttpStatus.OK);
        String secret = setup.getBody().get("secret").asText();
        assertThat(setup.getBody().get("otpauthUri").asText()).startsWith("otpauth://totp/ORBIS%3A").contains("secret=" + secret).contains("issuer=ORBIS");
        var on = call(HttpMethod.POST, "/api/v1/auth/mfa/enable", l.token(), Map.of("code", Totp.code(secret, nowStep())));
        assertThat(on.getStatusCode()).isEqualTo(HttpStatus.OK);
        return new Enrolled(l, secret, on.getBody().get("codes"));
    }

    ResponseEntity<JsonNode> password(String email) { return call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD)); }

    @Test
    void enrolmentNeedsAValidCodeAndStoresTheSeedEncrypted() {
        Login o = register("MfaSetup " + uniq());
        var setup = call(HttpMethod.POST, "/api/v1/auth/mfa/setup", o.token(), null);
        String secret = setup.getBody().get("secret").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/auth/mfa/enable", o.token(), Map.of("code", "000000")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", o.token(), null).getBody().get("mfaEnabled").asBoolean()).isFalse();

        var on = call(HttpMethod.POST, "/api/v1/auth/mfa/enable", o.token(), Map.of("code", Totp.code(secret, nowStep())));
        assertThat(on.getBody().get("codes")).hasSize(10);
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", o.token(), null).getBody().get("mfaEnabled").asBoolean()).isTrue();
        String stored = jdbc.queryForObject("SELECT mfa_secret_enc FROM app_user WHERE id = ?", String.class, o.userId());
        assertThat(stored).isNotBlank().doesNotContain(secret);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_recovery_code WHERE user_id = ? AND code_hash = ?", Long.class, o.userId(), on.getBody().at("/codes/0").asText())).isZero();   // hashed, never stored as is
        assertThat(call(HttpMethod.POST, "/api/v1/auth/mfa/setup", o.token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
    }

    @Test
    void aCorrectPasswordAloneGivesNoSessionOnlyAChallenge() {
        Enrolled e = enrol(register("MfaLogin " + uniq()));
        var first = password(e.login().email());
        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(first.getBody().get("mfaRequired").asBoolean()).isTrue();
        assertThat(first.getBody().has("accessToken")).isFalse();
        assertThat(first.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).isNull();

        String challenge = first.getBody().get("challenge").asText();
        var ok = call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", challenge, "code", nextCode(e.secret())));
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(ok.getBody().get("accessToken").asText()).isNotBlank();
        assertThat(ok.getHeaders().getFirst(HttpHeaders.SET_COOKIE)).contains("orbis_refresh=");
        // the challenge is spent
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", challenge, "code", nextCode(e.secret()))).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
    }

    @Test
    void theSameCodeCannotBeUsedTwice() {
        Enrolled e = enrol(register("MfaReplay " + uniq()));
        String code = nextCode(e.secret());
        String c1 = password(e.login().email()).getBody().get("challenge").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c1, "code", code)).getStatusCode()).isEqualTo(HttpStatus.OK);
        String c2 = password(e.login().email()).getBody().get("challenge").asText();
        var replay = call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c2, "code", code));
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(replay.getBody().get("code").asText()).isEqualTo("INVALID_MFA_CODE");
    }

    @Test
    void recoveryCodesWorkExactlyOnce() {
        Enrolled e = enrol(register("MfaRecovery " + uniq()));
        String rc = e.recoveryCodes().get(3).asText();
        String c1 = password(e.login().email()).getBody().get("challenge").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c1, "code", rc.toUpperCase())).getStatusCode()).isEqualTo(HttpStatus.OK);
        String c2 = password(e.login().email()).getBody().get("challenge").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c2, "code", rc)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.GET, "/api/v1/auth/mfa", e.login().token(), null).getBody().get("remainingRecoveryCodes").asInt()).isEqualTo(9);
    }

    @Test
    void fiveWrongCodesKillTheChallenge() {
        Enrolled e = enrol(register("MfaBrute " + uniq()));
        String c = password(e.login().email()).getBody().get("challenge").asText();
        for (int i = 0; i < 5; i++) {
            assertThat(call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c, "code", String.format("%06d", i))).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        }
        var after = call(HttpMethod.POST, "/api/v1/auth/login/mfa", null, Map.of("challenge", c, "code", nextCode(e.secret())));
        assertThat(after.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(after.getBody().get("code").asText()).isEqualTo("MFA_CHALLENGE_EXPIRED");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'MFA_FAILED' AND entity_id = ?", Long.class, e.login().userId().toString())).isEqualTo(5);
    }

    @Test
    void turningMfaOffNeedsThePasswordAndACode() {
        Enrolled e = enrol(register("MfaOff " + uniq()));
        String tok = e.login().token();
        assertThat(call(HttpMethod.POST, "/api/v1/auth/mfa/disable", tok, Map.of("password", "wrong-password-123", "code", nextCode(e.secret()))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/mfa/disable", tok, Map.of("password", PASSWORD, "code", "123456")).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/mfa/disable", tok, Map.of("password", PASSWORD, "code", nextCode(e.secret()))).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(password(e.login().email()).getBody().has("accessToken")).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM mfa_recovery_code WHERE user_id = ?", Long.class, e.login().userId())).isZero();
    }

    @Test
    void anOrganizationCanRequireMfaForEveryone() {
        Login owner = register("MfaPolicy " + uniq());
        Login emp = addUser(owner, "PROCUREMENT_MANAGER");
        JsonNode org = call(HttpMethod.GET, "/api/v1/organization", owner.token(), null).getBody();
        var policy = call(HttpMethod.PUT, "/api/v1/organization", owner.token(), Map.of("legalName", org.get("legalName").asText(), "country", "DE", "currency", "EUR", "timeZone", "Europe/Berlin", "requireMfa", true));
        assertThat(policy.getBody().get("requireMfa").asBoolean()).isTrue();

        var blocked = call(HttpMethod.GET, "/api/v1/suppliers", emp.token(), null);
        assertThat(blocked.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(blocked.getBody().get("code").asText()).isEqualTo("MFA_SETUP_REQUIRED");
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", emp.token(), null).getBody().get("mfaSetupRequired").asBoolean()).isTrue();

        enrol(emp);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", emp.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(call(HttpMethod.GET, "/api/v1/auth/me", emp.token(), null).getBody().get("mfaSetupRequired").asBoolean()).isFalse();
        // another tenant is not affected by this organization's policy
        Login other = register("NoPolicy " + uniq());
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers", other.token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
    }
}
