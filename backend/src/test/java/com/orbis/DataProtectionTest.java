package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.organization.DataProtectionService;
import com.orbis.storage.FileStorage;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class DataProtectionTest extends ProcurementTestBase {
    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);

    @Autowired DataProtectionService protection;
    @Autowired FileStorage storage;

    private ResponseEntity<JsonNode> requestDeletion(Login who, String password, String name) {
        return call(HttpMethod.POST, "/api/v1/organization/deletion", who.token(), Map.of("password", password, "confirmName", name));
    }

    private String orgName(Login owner) { return call(HttpMethod.GET, "/api/v1/organization", owner.token(), null).getBody().get("legalName").asText(); }

    private ResponseEntity<JsonNode> login(String email) {
        return call(HttpMethod.POST, "/api/v1/auth/login", null, Map.of("email", email, "password", PASSWORD));
    }

    /** Puts data into every module: order, receipt, stock, invoice, credit note, document, comment, webhook, API key, notifications. */
    private void fill(Team t) {
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        String inv = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-DEL", invLine(o.lineIds().get(0), "10", "5", "19")));
        submitInvoice(t.pm(), inv);
        approve(t.fm(), "invoices", inv);
        String line = call(HttpMethod.GET, "/api/v1/invoices/" + inv, t.pm().token(), null).getBody().at("/lines/0/id").asText();
        call(HttpMethod.POST, "/api/v1/credit-notes", t.pm().token(), Map.of("invoiceId", inv, "supplierCreditNumber", "CR-DEL", "creditDate",
                java.time.LocalDate.now(java.time.ZoneOffset.UTC).toString(), "reason", "RETURN", "lines", List.of(Map.of("invoiceLineId", line, "quantity", "1", "unitPrice", "5"))));
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(t.pm().token());
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("ownerType", "INVOICE");
        body.add("ownerId", inv);
        body.add("file", new ByteArrayResource(PDF) { @Override public String getFilename() { return "scan.pdf"; } });
        assertThat(rest.exchange("/api/v1/attachments", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        String req = submittedRequisition(t.emp(), "2", "40");
        call(HttpMethod.POST, "/api/v1/requisitions/" + req + "/comments", t.emp().token(), Map.of("text", "Needed for the new office"));
        call(HttpMethod.POST, "/api/v1/integrations/api-keys", t.owner().token(), Map.of("name", "ERP", "scopes", List.of("SUPPLIERS_READ")));
        call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.owner().token(), Map.of("url", "http://127.0.0.1:9/hook", "description", "ERP", "events", List.of("INVOICE_PAID")));
    }

    private long rowsOf(UUID tenant) {
        long n = 0;
        for (String table : jdbc.queryForList("SELECT table_name FROM information_schema.columns WHERE table_schema = current_schema() AND column_name = 'tenant_id'", String.class)) {
            n += jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE tenant_id = ?", Long.class, tenant);
        }
        return n;
    }

    @Test
    void deletingAnOrganizationEndsAccessAtOnceAndPurgesEverythingAfterTheGracePeriod() {
        Team t = team();
        fill(t);
        Team other = team();
        String otherSupplier = createSupplier(other.pm());
        UUID tid = t.owner().tenantId();
        List<String> keys = jdbc.queryForList("SELECT storage_key FROM attachment WHERE tenant_id = ?", String.class, tid);
        assertThat(keys).hasSize(1);
        List<UUID> people = jdbc.queryForList("SELECT id FROM app_user WHERE tenant_id = ?", UUID.class, tid);

        // the owner must prove it twice; other roles cannot do it at all
        assertThat(requestDeletion(t.fm(), PASSWORD, orgName(t.owner())).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(requestDeletion(t.owner(), "wrong-Passw0rd!", orgName(t.owner())).getBody().get("code").asText()).isEqualTo("WRONG_PASSWORD");
        assertThat(requestDeletion(t.owner(), PASSWORD, "Some other name").getBody().get("code").asText()).isEqualTo("NAME_MISMATCH");

        var ok = requestDeletion(t.owner(), PASSWORD, "  " + orgName(t.owner()).toUpperCase() + " ");
        assertThat(ok.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(ok.getBody().get("purgeAfter").asText()).isNotBlank();

        // nobody gets in any more
        for (Login l : List.of(t.owner(), t.pm(), t.fm())) assertThat(call(HttpMethod.GET, "/api/v1/auth/me", l.token(), null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(login(t.pm().email()).getBody().get("code").asText()).isEqualTo("ORG_DELETED");
        // the other organization is untouched
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + otherSupplier, other.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);

        // a platform admin can restore it during the grace period
        Login admin = platformAdmin();
        assertThat(call(HttpMethod.POST, "/api/v1/platform/organizations/" + tid + "/activate", admin.token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.POST, "/api/v1/platform/organizations/" + tid + "/restore", admin.token(), null).getBody().get("status").asText()).isEqualTo("ACTIVE");
        Login owner = toLogin(login(t.owner().email()));
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers?size=1", owner.token(), null).getBody().get("totalElements").asInt()).isEqualTo(1);

        // not yet due: nothing is purged
        requestDeletion(owner, PASSWORD, orgName(owner));
        protection.purgeDue();
        assertThat(rowsOf(tid)).isPositive();

        // due: every row and every document is gone
        jdbc.update("UPDATE organization SET purge_after = now() - interval '1 minute' WHERE id = ?", tid);
        assertThat(protection.purgeDue()).isEqualTo(1);
        assertThat(rowsOf(tid)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM organization WHERE id = ?", Long.class, tid)).isZero();
        for (String table : List.of("user_role", "user_session", "refresh_token", "user_token", "mfa_recovery_code")) {
            assertThat(jdbc.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ANY(?)", Long.class, (Object) people.toArray(new UUID[0]))).as(table).isZero();
        }
        assertThatThrownBy(() -> storage.get(keys.get(0))).isInstanceOf(RuntimeException.class);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id IS NULL AND action = 'ORGANIZATION_PURGED' AND entity_id = ?", Long.class, tid.toString())).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/suppliers/" + otherSupplier, other.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.OK);
    }

    @Test
    void erasingAPersonRemovesWhoTheyWereButKeepsTheRecords() {
        Team t = team();
        String req = submittedRequisition(t.emp(), "1", "25");
        String email = t.emp().email();
        String name = jdbc.queryForObject("SELECT full_name FROM app_user WHERE id = ?", String.class, t.emp().userId());
        String erase = "/api/v1/users/" + t.emp().userId() + "/erase";

        assertThat(call(HttpMethod.POST, erase, t.owner().token(), null).getBody().get("code").asText()).isEqualTo("USER_NOT_DISABLED");
        call(HttpMethod.PUT, "/api/v1/users/" + t.emp().userId() + "/status", t.owner().token(), Map.of("status", "DISABLED"));
        assertThat(call(HttpMethod.POST, erase, t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.POST, "/api/v1/users/" + t.owner().userId() + "/erase", t.owner().token(), null).getBody().get("code").asText()).isEqualTo("SELF_ERASURE");

        var res = call(HttpMethod.POST, erase, t.owner().token(), null);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody().get("fullName").asText()).startsWith("Former user ");
        assertThat(res.getBody().get("email").asText()).endsWith("@erased.invalid");
        assertThat(call(HttpMethod.POST, erase, t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(call(HttpMethod.PUT, "/api/v1/users/" + t.emp().userId() + "/status", t.owner().token(), Map.of("status", "ACTIVE")).getBody().get("code").asText()).isEqualTo("USER_ERASED");

        // the address is free and can no longer sign in
        assertThat(login(email).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // the requisition stays, now attributed to the placeholder
        JsonNode r = call(HttpMethod.GET, "/api/v1/requisitions/" + req, t.owner().token(), null).getBody();
        assertThat(r.toString()).doesNotContain(name).doesNotContain(email);
        // the audit trail keeps the events but not the address or name
        String audit = String.join("\n", jdbc.queryForList("SELECT coalesce(previous_values,'') || coalesce(new_values,'') FROM audit_log WHERE tenant_id = ?", String.class, t.owner().tenantId()));
        assertThat(audit).doesNotContain(email).doesNotContain(name).contains("[erased]");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM invitation WHERE lower(email) = lower(?)", Long.class, email)).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM notification WHERE user_id = ?", Long.class, t.emp().userId())).isZero();
    }

    @Autowired org.springframework.transaction.PlatformTransactionManager txm;

    @Test
    void theAuditLogStaysAppendOnlyOutsideADeclaredPurgeOrErasure() {
        Team a = team();
        Team b = team();
        var tx = new org.springframework.transaction.support.TransactionTemplate(txm);
        String aid = a.owner().tenantId().toString();
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?::uuid", aid)).hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("UPDATE audit_log SET new_values = 'x' WHERE tenant_id = ?::uuid", aid)).hasMessageContaining("append-only");
        // a purge declared for organization B does not unlock organization A
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            jdbc.queryForObject("SELECT set_config('orbis.purge_tenant', ?, true)", String.class, b.owner().tenantId().toString());
            jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?::uuid", aid);
        })).hasMessageContaining("append-only");
        // an erasure may rewrite the values, never what happened or who did it
        assertThatThrownBy(() -> tx.executeWithoutResult(s -> {
            jdbc.queryForObject("SELECT set_config('orbis.erase_tenant', ?, true)", String.class, aid);
            jdbc.update("UPDATE audit_log SET action = 'FORGED' WHERE tenant_id = ?::uuid", aid);
        })).hasMessageContaining("append-only");
        // and the setting does not outlive its transaction
        tx.executeWithoutResult(s -> jdbc.queryForObject("SELECT set_config('orbis.purge_tenant', ?, true)", String.class, aid));
        assertThatThrownBy(() -> jdbc.update("DELETE FROM audit_log WHERE tenant_id = ?::uuid", aid)).hasMessageContaining("append-only");
    }
}
