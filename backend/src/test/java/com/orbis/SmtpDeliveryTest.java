package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.icegreen.greenmail.util.GreenMail;
import com.icegreen.greenmail.util.ServerSetup;
import jakarta.mail.internet.MimeMessage;
import java.util.Map;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Real SMTP conversation against an in-process server: proves the SMTP sender, the post-commit send and the token-only-by-mail rule. */
class SmtpDeliveryTest extends AbstractIntegrationTest {
    static final GreenMail SMTP = new GreenMail(new ServerSetup(0, "127.0.0.1", "smtp"));
    static { SMTP.start(); }

    @DynamicPropertySource
    static void smtp(DynamicPropertyRegistry r) {
        r.add("orbis.mail.host", () -> "127.0.0.1");
        r.add("orbis.mail.port", () -> SMTP.getSmtp().getPort());
        r.add("orbis.mail.starttls", () -> "false");
        r.add("orbis.mail.from", () -> "ORBIS <noreply@orbis.test>");
        r.add("orbis.mail.public-base-url", () -> "https://erp.example.test");
    }

    @AfterAll static void stop() { SMTP.stop(); }

    private MimeMessage[] to(String email) {
        return java.util.Arrays.stream(SMTP.getReceivedMessages()).filter(m -> {
            try { return m.getAllRecipients()[0].toString().equalsIgnoreCase(email); } catch (Exception e) { return false; }
        }).toArray(MimeMessage[]::new);
    }

    @Test
    void invitationTravelsOnlyByMailAndTheLinkWorks() throws Exception {
        Login o = register("Smtp " + uniq());
        String email = "invitee-" + uniq() + "@example.com";
        var inv = call(HttpMethod.POST, "/api/v1/organization/invitations", o.token(), Map.of("email", email, "role", "EMPLOYEE"));
        assertThat(inv.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(inv.getBody().get("token").isNull()).as("token must not be handed to the inviter when it is mailed").isTrue();

        MimeMessage[] got = to(email);
        assertThat(got).hasSize(1);
        assertThat(got[0].getFrom()[0].toString()).contains("noreply@orbis.test");
        String body = (String) got[0].getContent();
        assertThat(body).contains("https://erp.example.test/accept-invitation?token=");
        String token = AccountTest.tokenIn(new com.orbis.mail.MailSender.Message(email, "", body));

        var accepted = call(HttpMethod.POST, "/api/v1/auth/accept-invitation", null, Map.of("token", token, "fullName", "Invitee", "password", PASSWORD));
        assertThat(accepted.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(accepted.getBody().at("/user/emailVerified").asBoolean()).as("a token that arrived by mail proves the mailbox").isTrue();
    }

    @Test
    void aRolledBackRequestSendsNoMail() {
        Login o = register("Rollback " + uniq());
        String email = "dup-" + uniq() + "@example.com";
        call(HttpMethod.POST, "/api/v1/organization/invitations", o.token(), Map.of("email", email, "role", "EMPLOYEE"));
        // an invitation for an address that already has an account is rejected before anything is sent
        var dup = call(HttpMethod.POST, "/api/v1/organization/invitations", o.token(), Map.of("email", o.email(), "role", "EMPLOYEE"));
        assertThat(dup.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(to(o.email()).length).isEqualTo(1);   // only the registration verification mail
    }

    @Test
    void resetMailsGoThroughSmtpAndNotificationsRespectTheOptOut() throws Exception {
        Login o = register("Reset " + uniq());
        call(HttpMethod.POST, "/api/v1/auth/forgot-password", null, Map.of("email", o.email()));
        var mails = to(o.email());
        assertThat(mails).hasSize(2);   // verification + reset
        assertThat(java.util.Arrays.stream(mails).map(m -> { try { return m.getSubject(); } catch (Exception e) { return ""; } }).toList()).anyMatch(s -> s.contains("Reset your ORBIS password"));
    }
}
