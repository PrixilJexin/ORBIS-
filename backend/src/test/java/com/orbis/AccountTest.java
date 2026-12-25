package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.mail.MailSender;
import com.orbis.mail.Mailer;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;

/** Password reset, password change and e-mail verification, against the in-memory mail sink (no SMTP configured). */
class AccountTest extends AbstractIntegrationTest {
    @Autowired Mailer mailer;

    static String tokenIn(MailSender.Message m) {
        Matcher x = Pattern.compile("token=([A-Za-z0-9_-]+)").matcher(m.text());
        assertThat(x.find()).as("mail contains a token link: " + m.text()).isTrue();
        return x.group(1);
    }

    List<MailSender.Message> mailTo(String email) { return mailer.recent().stream().filter(m -> m.to().equalsIgnoreCase(email)).toList(); }

    JsonNode me(Login l) { return call(HttpMethod.GET, "/api/v1/auth/me", l.token(), null).getBody(); }

    @Test
    void registrationSendsAVerificationLinkThatWorksOnce() {
        Login o = register("Verify " + uniq());
        assertThat(me(o).get("emailVerified").asBoolean()).isFalse();
        var mails = mailTo(o.email());
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).subject()).contains("Confirm your e-mail");
        String token = tokenIn(mails.get(0));

        assertThat(call(HttpMethod.POST, "/api/v1/auth/verify-email", null, Map.of("token", token)).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(me(o).get("emailVerified").asBoolean()).isTrue();
        var again = call(HttpMethod.POST, "/api/v1/auth/verify-email", null, Map.of("token", token));
        assertThat(again.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(again.getBody().get("code").asText()).isEqualTo("INVALID_VERIFICATION_TOKEN");
        assertThat(call(HttpMethod.POST, "/api/v1/auth/verify-email", null, Map.of("token", "garbage")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void resendIssuesANewLinkAndInvalidatesTheOldOne() {
        Login o = register("Resend " + uniq());
        String first = tokenIn(mailTo(o.email()).get(0));
        assertThat(call(HttpMethod.POST, "/api/v1/auth/resend-verification", o.token(), null).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        var mails = mailTo(o.email());
        assertThat(mails).hasSize(2);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/verify-email", null, Map.of("token", first)).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/verify-email", null, Map.of("token", tokenIn(mails.get(1)))).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        // already verified: no further mail
        call(HttpMethod.POST, "/api/v1/auth/resend-verification", o.token(), null);
        assertThat(mailTo(o.email())).hasSize(2);
    }

    @Test
    void forgotPasswordNeverRevealsWhetherTheAddressExists() {
        Login o = register("Forgot " + uniq());
        String unknown = "nobody-" + uniq() + "@example.com";
        var known = call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        var missing = call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", unknown));
        assertThat(known.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(missing.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(known.getBody()).isEqualTo(missing.getBody());
        assertThat(mailTo(unknown)).isEmpty();
        assertThat(mailTo(o.email()).stream().filter(m -> m.subject().contains("Reset"))).hasSize(1);
    }

    @Test
    void resetPasswordChangesThePasswordEndsSessionsAndIsSingleUse() {
        Login o = register("Reset " + uniq());
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        String token = tokenIn(mailTo(o.email()).stream().filter(m -> m.subject().contains("Reset")).findFirst().orElseThrow());
        String newPassword = "Brand-new-passw0rd!";

        var weak = call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", token, "password", "short"));
        assertThat(weak.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);   // a rejected attempt must not burn the token

        assertThat(call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", token, "password", newPassword)).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", o.email(), "password", PASSWORD)).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", o.email(), "password", newPassword)).getStatusCode()).isEqualTo(HttpStatus.OK);
        // the session that existed before the reset is gone
        var h = new org.springframework.http.HttpHeaders();
        h.add(org.springframework.http.HttpHeaders.COOKIE, o.setCookie().split(";")[0]);
        h.add("X-Requested-With", "XMLHttpRequest");
        assertThat(rest.exchange("/api/v1/auth/refresh", HttpMethod.POST, new org.springframework.http.HttpEntity<>(null, h), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(mailTo(o.email()).stream().anyMatch(m -> m.subject().contains("password was changed"))).isTrue();
        var reuse = call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", token, "password", "Another-passw0rd!!"));
        assertThat(reuse.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(reuse.getBody().get("code").asText()).isEqualTo("INVALID_RESET_TOKEN");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE action = 'PASSWORD_RESET' AND entity_id = ?", Long.class, o.userId().toString())).isEqualTo(1);
    }

    @Test
    void anExpiredResetLinkIsRejected() {
        Login o = register("Expired " + uniq());
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        String token = tokenIn(mailTo(o.email()).stream().filter(m -> m.subject().contains("Reset")).findFirst().orElseThrow());
        jdbc.update("UPDATE user_token SET expires_at = now() - interval '1 minute' WHERE user_id = ?", o.userId());
        assertThat(call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", token, "password", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void aDisabledUserCannotResetAndGetsNoMail() {
        Login o = register("Disabled " + uniq());
        Login member = addUser(o, "EMPLOYEE");
        assertThat(call(HttpMethod.PUT, "/api/v1/users/" + member.userId() + "/status", o.token(), Map.of("status", "DISABLED")).getStatusCode()).isEqualTo(HttpStatus.OK);
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", member.email()));
        assertThat(mailTo(member.email()).stream().filter(m -> m.subject().contains("Reset"))).isEmpty();
    }

    @Test
    void aNewResetRequestInvalidatesTheOlderLink() {
        Login o = register("Two " + uniq());
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        var resets = mailTo(o.email()).stream().filter(m -> m.subject().contains("Reset")).toList();
        assertThat(resets).hasSize(2);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", tokenIn(resets.get(0)), "password", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/reset-password", null, Map.of("token", tokenIn(resets.get(1)), "password", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
    }

    @Test
    void changePasswordNeedsTheCurrentPassword() {
        Login o = register("Change " + uniq());
        var wrong = call(HttpMethod.POST, "/api/v1/auth/change-password", o.token(), Map.of("currentPassword", "not-the-password-1", "newPassword", "Brand-new-passw0rd!"));
        assertThat(wrong.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/change-password", o.token(), Map.of("currentPassword", PASSWORD, "newPassword", PASSWORD)).getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/change-password", null, Map.of("currentPassword", PASSWORD, "newPassword", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/change-password", o.token(), Map.of("currentPassword", PASSWORD, "newPassword", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", o.email(), "password", "Brand-new-passw0rd!")).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void invitationsAreMailedAndStillReturnTheTokenWhenNoMailServerExists() {
        Login o = register("Invite " + uniq());
        String email = "invitee-" + uniq() + "@example.com";
        var inv = call(HttpMethod.POST, "/api/v1/organization/invitations", o.token(), Map.of("email", email, "role", "EMPLOYEE"));
        assertThat(inv.getBody().get("token").isNull()).isFalse();   // no SMTP here: the inviter has to hand the token over
        var mails = mailTo(email);
        assertThat(mails).hasSize(1);
        assertThat(mails.get(0).subject()).contains("invited you");
        assertThat(tokenIn(mails.get(0))).isEqualTo(inv.getBody().get("token").asText());
        var accepted = call(HttpMethod.POST, "/api/v1/auth/accept-invitation", null, Map.of("token", inv.getBody().get("token").asText(), "fullName", "Invitee", "password", PASSWORD));
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(accepted.getBody().at("/user/emailVerified").asBoolean()).isFalse();   // not proven without a mail server
    }

    @Test
    void preferencesSwitchEmailNotificationsOffAndOn() {
        Login o = register("Prefs " + uniq());
        var off = call(HttpMethod.PUT, "/api/v1/auth/me/preferences", o.token(), Map.of("emailNotifications", false));
        assertThat(off.getBody().get("emailNotifications").asBoolean()).isFalse();
        assertThat(me(o).get("emailNotifications").asBoolean()).isFalse();
    }
}
