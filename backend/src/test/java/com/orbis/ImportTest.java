package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class ImportTest extends ProcurementTestBase {

    ResponseEntity<JsonNode> upload(Login who, String path, byte[] data, boolean dryRun) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(who.token());
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("file", new ByteArrayResource(data) { @Override public String getFilename() { return "import.csv"; } });
        return rest.exchange(path + "?dryRun=" + dryRun, HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
    }

    ResponseEntity<JsonNode> upload(Login who, String path, String csv, boolean dryRun) { return upload(who, path, csv.getBytes(StandardCharsets.UTF_8), dryRun); }

    long suppliers(Login who) { return call(HttpMethod.GET, "/api/v1/suppliers?size=1", who.token(), null).getBody().get("totalElements").asLong(); }

    @Test
    void aValidFileIsCheckedThenImportedWithSpreadsheetQuirks() {
        Team t = team();
        // BOM, semicolons (European Excel), CRLF, quoted value with separator, quote and line break, header in other casing
        String csv = "\uFEFFCode;Legal Name;country;email;address\r\n"
                + "ACME-1;Acme GmbH;DE;ap@acme.example;\"Hauptstr. 1; Berlin\"\r\n"
                + "BETA-2;\"Beta \"\"Best\"\" BV\";NL;;\"Line 1\nLine 2\"\r\n"
                + ";;;;\r\n";   // blank rows are ignored
        var check = upload(t.pm(), "/api/v1/suppliers/import", csv, true);
        assertThat(check.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(check.getBody().get("rows").asInt()).isEqualTo(2);
        assertThat(check.getBody().get("errors")).isEmpty();
        assertThat(suppliers(t.pm())).isZero();   // dry run writes nothing

        var done = upload(t.pm(), "/api/v1/suppliers/import", csv, false);
        assertThat(done.getBody().get("imported").asInt()).isEqualTo(2);
        JsonNode acme = call(HttpMethod.GET, "/api/v1/suppliers?q=ACME-1", t.pm().token(), null).getBody().at("/items/0");
        JsonNode beta = call(HttpMethod.GET, "/api/v1/suppliers?q=BETA-2", t.pm().token(), null).getBody().at("/items/0");
        assertThat(acme.get("address").asText()).isEqualTo("Hauptstr. 1; Berlin");
        assertThat(beta.get("legalName").asText()).isEqualTo("Beta \"Best\" BV");
        assertThat(beta.get("address").asText()).isEqualTo("Line 1\nLine 2");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id = ? AND action = 'SUPPLIER_CREATED'", Long.class, t.owner().tenantId())).isEqualTo(2);
    }

    @Test
    void everyBadRowIsReportedAndNothingIsWritten() {
        Team t = team();
        String csv = "code,legalName,country,email\n"
                + "OK-1,Fine Ltd,GB,a@fine.example\n"
                + "OK-1,Duplicate Code Ltd,GB,\n"           // repeats row 2
                + "BAD,,Germany,not-an-email\n"             // three problems
                + "OK-3,Fine Too,US,\n";
        var res = upload(t.pm(), "/api/v1/suppliers/import", csv, false);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        JsonNode errors = res.getBody().get("errors");
        assertThat(res.getBody().get("imported").asInt()).isZero();
        assertThat(errors.toString()).contains("Duplicate of row 2").contains("\"row\":4");
        assertThat(errors.findValuesAsText("field")).contains("legalName", "country", "email");
        assertThat(suppliers(t.pm())).isZero();
    }

    @Test
    void aConflictWithExistingDataRollsBackTheWholeFile() {
        Team t = team();
        call(HttpMethod.POST, "/api/v1/suppliers", t.pm().token(), java.util.Map.of("code", "TAKEN-1", "legalName", "Existing"));
        String csv = "code,legalName\nNEW-1,New One\nTAKEN-1,Clash\nNEW-2,New Two\n";
        var res = upload(t.pm(), "/api/v1/suppliers/import", csv, false);
        assertThat(res.getBody().get("imported").asInt()).isZero();
        assertThat(res.getBody().get("errors").get(0).get("row").asInt()).isEqualTo(3);
        assertThat(res.getBody().get("errors").get(0).get("message").asText()).contains("nothing was imported");
        assertThat(suppliers(t.pm())).isEqualTo(1);   // NEW-1 was rolled back with the rest
    }

    @Test
    void unknownColumnsAndBrokenFilesAreRejectedClearly() {
        Team t = team();
        var unknown = upload(t.pm(), "/api/v1/suppliers/import", "code,legalName,favouriteColour\nX-1,X,blue\n", true);
        assertThat(unknown.getBody().get("errors").get(0).get("message").asText()).startsWith("Unknown column");

        var latin1 = upload(t.pm(), "/api/v1/suppliers/import", "code,legalName\nX-1,M\u00fcller\n".getBytes(StandardCharsets.ISO_8859_1), true);
        assertThat(latin1.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(latin1.getBody().get("code").asText()).isEqualTo("NOT_UTF8");

        var unclosed = upload(t.pm(), "/api/v1/suppliers/import", "code,legalName\nX-1,\"open\n", true);
        assertThat(unclosed.getBody().get("code").asText()).isEqualTo("MALFORMED_CSV");

        var empty = upload(t.pm(), "/api/v1/suppliers/import", "", true);
        assertThat(empty.getStatusCode().is4xxClientError()).isTrue();
    }

    @Test
    void importNeedsWritePermissionEvenForADryRun() {
        Team t = team();
        assertThat(upload(t.emp(), "/api/v1/suppliers/import", "code,legalName\nX-1,X\n", true).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(upload(t.wm(), "/api/v1/products/import", "sku,name,unit\nA,B,pcs\n", true).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
    }

    @Test
    void productsImportWithDecimalsAndReportBadNumbers() {
        Team t = team();
        String csv = "sku,name,unit,unitCost,reorderThreshold,category\nP-1,Steel plate,kg,1.85,60,Raw\nP-2,Bolt M8,pcs,0.0425,1000,Parts\n";
        assertThat(upload(t.pm(), "/api/v1/products/import", csv, false).getBody().get("imported").asInt()).isEqualTo(2);
        JsonNode p = call(HttpMethod.GET, "/api/v1/products?q=P-2", t.pm().token(), null).getBody().at("/items/0");
        assertThat(new java.math.BigDecimal(p.get("unitCost").asText())).isEqualByComparingTo("0.0425");

        var bad = upload(t.pm(), "/api/v1/products/import", "sku,name,unit,unitCost\nP-3,X,pcs,abc\nP-4,Y,pcs,-1\n", true);
        assertThat(bad.getBody().get("errors").findValuesAsText("field")).containsExactly("unitCost", "unitCost");
    }

    @Test
    void theTemplateListsTheImportableColumns() {
        Team t = team();
        var res = rest.exchange("/api/v1/suppliers/import-template.csv", HttpMethod.GET, new HttpEntity<>(bearer(t.pm().token())), String.class);
        assertThat(res.getBody()).startsWith("code,legalName,tradingName");
        assertThat(res.getHeaders().getContentDisposition().getFilename()).isEqualTo("suppliers-template.csv");
    }

    @Test
    void importedRowsStayInTheImportersTenant() {
        Team a = team();
        Team b = team();
        upload(a.pm(), "/api/v1/suppliers/import", "code,legalName\nISO-1,Only In A\n", false);
        assertThat(suppliers(a.pm())).isEqualTo(1);
        assertThat(suppliers(b.pm())).isZero();
    }
}
