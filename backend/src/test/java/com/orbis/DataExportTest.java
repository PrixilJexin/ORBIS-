package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.export.DataExportService;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class DataExportTest extends ProcurementTestBase {
    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);

    private ResponseEntity<byte[]> export(Login who, boolean documents) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(who.token());
        return rest.exchange("/api/v1/organization/export?documents=" + documents, HttpMethod.GET, new HttpEntity<>(h), byte[].class);
    }

    private static Map<String, byte[]> unzip(byte[] zip) throws IOException {
        Map<String, byte[]> files = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            for (ZipEntry e; (e = in.getNextEntry()) != null; ) files.put(e.getName(), in.readAllBytes());
        }
        return files;
    }

    private JsonNode json(Map<String, byte[]> files, String name) throws IOException { return mapper.readTree(files.get(name)); }

    private void upload(Login who, String invoiceId) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(who.token());
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("ownerType", "INVOICE");
        body.add("ownerId", invoiceId);
        body.add("file", new ByteArrayResource(PDF) { @Override public String getFilename() { return "../scan: 2026.pdf"; } });
        assertThat(rest.exchange("/api/v1/attachments", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class).getStatusCode()).isEqualTo(HttpStatus.CREATED);
    }

    @Test
    void theOwnerGetsAllOfTheirDataAndNoCredentials() throws IOException {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        String inv = createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-EXP", invLine(o.lineIds().get(0), "10", "5", "19")));
        upload(t.pm(), inv);
        call(HttpMethod.POST, "/api/v1/integrations/api-keys", t.owner().token(), Map.of("name", "ERP reader", "scopes", List.of("SUPPLIERS_READ")));
        call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.owner().token(), Map.of("url", "http://127.0.0.1:9/hook", "description", "ERP", "events", List.of("INVOICE_PAID")));
        Team other = team();
        call(HttpMethod.POST, "/api/v1/suppliers", other.pm().token(), supplierBody("Other Tenant Secret Supplier"));

        var res = export(t.owner(), true);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getHeaders().getContentType().toString()).isEqualTo("application/zip");
        assertThat(res.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).contains("orbis-export-").contains(".zip");
        Map<String, byte[]> files = unzip(res.getBody());

        JsonNode manifest = json(files, "manifest.json");
        assertThat(manifest.get("organizationId").asText()).isEqualTo(t.owner().tenantId().toString());
        assertThat(manifest.get("documents").asInt()).isEqualTo(1);
        for (String table : DataExportService.exportedTables()) {
            assertThat(files).containsKey("data/" + table + ".json");
            assertThat(json(files, "data/" + table + ".json").size()).isEqualTo(manifest.at("/rows/" + table).asInt());
        }

        // the content matches the database
        assertThat(json(files, "data/organization.json").get(0).get("id").asText()).isEqualTo(t.owner().tenantId().toString());
        assertThat(json(files, "data/app_user.json").size()).isEqualTo(6);
        assertThat(json(files, "data/invoice.json").get(0).get("supplier_invoice_number").asText()).isEqualTo("SI-EXP");
        assertThat(json(files, "data/invoice.json").get(0).get("grand_total").decimalValue()).isEqualByComparingTo("59.50");
        assertThat(json(files, "data/po_line.json").size()).isEqualTo(1);
        assertThat(json(files, "data/stock_movement.json").size()).isEqualTo(1);
        assertThat(json(files, "data/workflow_step_def.json").size()).isPositive();
        assertThat(json(files, "data/audit_log.json").size()).isPositive();
        JsonNode owner = null;
        for (JsonNode u : json(files, "data/app_user.json")) if (u.get("id").asText().equals(t.owner().userId().toString())) owner = u;
        assertThat(owner.get("roles").toString()).isEqualTo("[\"ORG_OWNER\"]");
        String attachmentId = json(files, "data/attachment.json").get(0).get("id").asText();
        String doc = files.keySet().stream().filter(n -> n.startsWith("documents/" + attachmentId + "/")).findFirst().orElseThrow();
        assertThat(doc).doesNotContain("..").endsWith("scan_ 2026.pdf");
        assertThat(files.get(doc)).isEqualTo(PDF);

        // no credentials of any kind, and nothing of the other organization
        String all = new String(String.join("\n", files.entrySet().stream().filter(e -> e.getKey().endsWith(".json"))
                .map(e -> new String(e.getValue(), StandardCharsets.UTF_8)).toList()));
        for (String column : List.of("password_hash", "mfa_secret_enc", "mfa_pending_secret_enc", "key_hash", "secret_encrypted", "token_hash")) {
            assertThat(all).doesNotContain("\"" + column + "\"");
        }
        String bcrypt = jdbc.queryForObject("SELECT password_hash FROM app_user WHERE id = ?", String.class, t.owner().userId());
        String hookSecret = jdbc.queryForObject("SELECT secret_encrypted FROM webhook_endpoint WHERE tenant_id = ?", String.class, t.owner().tenantId());
        String keyHash = jdbc.queryForObject("SELECT key_hash FROM api_key WHERE tenant_id = ?", String.class, t.owner().tenantId());
        assertThat(all).doesNotContain(bcrypt).doesNotContain(hookSecret).doesNotContain(keyHash);
        assertThat(all).doesNotContain("Other Tenant Secret Supplier").doesNotContain(other.owner().tenantId().toString());

        Long audits = jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = 'ORGANIZATION_EXPORTED'", Long.class, t.owner().tenantId());
        assertThat(audits).isEqualTo(1);

        // documents can be left out
        Map<String, byte[]> light = unzip(export(t.owner(), false).getBody());
        assertThat(light.keySet()).noneMatch(n -> n.startsWith("documents/"));
        assertThat(json(light, "manifest.json").get("documents").asText()).isEqualTo("not included");
    }

    @Test
    void onlyOwnersMayExport() {
        Team t = team();
        for (Login l : List.of(t.fm(), t.pm(), t.emp())) {
            var res = export(l, false);
            assertThat(res.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
            assertThat(res.getHeaders().getContentType().toString()).doesNotContain("zip");
        }
    }

    /** A new table with tenant data must be exported or explicitly excluded; otherwise exports silently become incomplete. */
    @Test
    void everyTableWithTenantDataIsExportedOrDeliberatelyExcluded() {
        List<String> tenantTables = jdbc.queryForList("""
            SELECT DISTINCT table_name FROM information_schema.columns
            WHERE table_schema = current_schema() AND column_name IN ('tenant_id', 'user_id') AND table_name <> 'flyway_schema_history'""", String.class);
        Set<String> covered = new HashSet<>(DataExportService.exportedTables());
        covered.addAll(DataExportService.EXCLUDED.keySet());
        covered.add("user_role");   // exported inside app_user.roles
        assertThat(tenantTables).isNotEmpty().allMatch(covered::contains, "exported or excluded");
        List<String> all = jdbc.queryForList("SELECT table_name FROM information_schema.tables WHERE table_schema = current_schema() AND table_name <> 'flyway_schema_history'", String.class);
        covered.add("workflow_step_def");
        assertThat(all).allMatch(covered::contains, "exported or excluded");
    }
}
