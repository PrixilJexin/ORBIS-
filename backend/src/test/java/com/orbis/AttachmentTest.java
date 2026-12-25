package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.util.LinkedMultiValueMap;

class AttachmentTest extends ProcurementTestBase {

    private static final byte[] PDF = "%PDF-1.7\n1 0 obj\n<< /Type /Catalog >>\nendobj\n%%EOF".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0, 0, 0};

    private ResponseEntity<JsonNode> upload(Login who, String ownerType, String ownerId, String filename, byte[] data) {
        HttpHeaders h = new HttpHeaders();
        if (who != null) h.setBearerAuth(who.token());
        h.setContentType(MediaType.MULTIPART_FORM_DATA);
        var body = new LinkedMultiValueMap<String, Object>();
        body.add("ownerType", ownerType);
        body.add("ownerId", ownerId);
        body.add("file", new ByteArrayResource(data) { @Override public String getFilename() { return filename; } });
        return rest.exchange("/api/v1/attachments", HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
    }

    private ResponseEntity<byte[]> download(Login who, String id) {
        HttpHeaders h = new HttpHeaders();
        h.setBearerAuth(who.token());
        return rest.exchange("/api/v1/attachments/" + id + "/download", HttpMethod.GET, new HttpEntity<>(h), byte[].class);
    }

    private String invoiceOf(Team t) {
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        return createInvoiceOk(t.pm(), invoiceBody(o.id(), "SI-" + uniq(), invLine(o.lineIds().get(0), "1", "5", "19")));
    }

    @Test
    void invoiceDocumentsRoundTripThroughObjectStorage() {
        Team t = team();
        String invoice = invoiceOf(t);

        var up = upload(t.pm(), "INVOICE", invoice, "scan 2026.pdf", PDF);
        assertThat(up.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode a = up.getBody();
        assertThat(a.get("filename").asText()).isEqualTo("scan 2026.pdf");
        assertThat(a.get("contentType").asText()).isEqualTo("application/pdf");
        assertThat(a.get("sizeBytes").asLong()).isEqualTo(PDF.length);
        assertThat(a.get("sha256").asText()).hasSize(64);
        assertThat(a.has("storageKey")).isFalse();
        assertThat(a.get("uploadedByName").asText()).contains("PROCUREMENT_MANAGER");

        var list = call(HttpMethod.GET, "/api/v1/attachments?ownerType=INVOICE&ownerId=" + invoice, t.fm().token(), null);
        assertThat(list.getBody().size()).isEqualTo(1);

        var dl = download(t.fm(), a.get("id").asText());
        assertThat(dl.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(dl.getBody()).isEqualTo(PDF);
        assertThat(dl.getHeaders().getContentType().toString()).isEqualTo("application/pdf");
        assertThat(dl.getHeaders().getFirst(HttpHeaders.CONTENT_DISPOSITION)).startsWith("attachment");
        assertThat(dl.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(dl.getHeaders().getCacheControl()).contains("no-store");

        // the object key is server-generated and tenant-prefixed, never the user's file name
        String key = jdbc.queryForObject("SELECT storage_key FROM attachment WHERE id = ?::uuid", String.class, a.get("id").asText());
        assertThat(key).startsWith(t.owner().tenantId() + "/").doesNotContain("scan");

        assertThat(call(HttpMethod.DELETE, "/api/v1/attachments/" + a.get("id").asText(), t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(download(t.fm(), a.get("id").asText()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM audit_log WHERE tenant_id=? AND action IN ('ATTACHMENT_UPLOADED','ATTACHMENT_DELETED')", Long.class, t.owner().tenantId())).isEqualTo(2);
    }

    @Test
    void fileContentIsCheckedNotTheNameOrDeclaredType() {
        Team t = team();
        String invoice = invoiceOf(t);

        var script = upload(t.pm(), "INVOICE", invoice, "invoice.pdf", "<script>alert(1)</script>".getBytes(StandardCharsets.UTF_8));
        assertThat(script.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(script.getBody().get("code").asText()).isEqualTo("UNSUPPORTED_FILE_TYPE");
        assertThat(upload(t.pm(), "INVOICE", invoice, "x.pdf", new byte[0]).getBody().get("code").asText()).isEqualTo("EMPTY_FILE");

        // a PNG is accepted as a PNG whatever it is called; dangerous names are neutralised
        var png = upload(t.pm(), "INVOICE", invoice, "..\\..\\evil<name>.exe", PNG);
        assertThat(png.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(png.getBody().get("contentType").asText()).isEqualTo("image/png");
        assertThat(png.getBody().get("filename").asText()).isEqualTo("evil_name_.exe.png");
        var traversal = upload(t.pm(), "INVOICE", invoice, "../../etc/passwd", PDF);
        assertThat(traversal.getBody().get("filename").asText()).isEqualTo("passwd.pdf");

        byte[] big = Arrays.copyOf(PDF, 10_500_000);
        var tooLarge = upload(t.pm(), "INVOICE", invoice, "big.pdf", big);
        assertThat(tooLarge.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(tooLarge.getBody().get("code").asText()).isEqualTo("FILE_TOO_LARGE");
    }

    @Test
    void goodsReceiptAndRequisitionDocumentsFollowTheirOwnersRules() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        String sku = "ATT-" + uniq();
        createProduct(t.pm(), sku, "0", "1");
        String wh = createWarehouse(t.wm(), "ATT");
        Order o = sentOrder(t, supplier, poLineSku(sku, "5", "5"));
        String receipt = call(HttpMethod.POST, "/api/v1/goods-receipts", t.wm().token(), receiptBody(o.id(), wh, "DN-ATT", o.lineIds().get(0), "5", "0", "0")).getBody().get("id").asText();

        assertThat(upload(t.wm(), "GOODS_RECEIPT", receipt, "delivery-note.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(upload(t.pm(), "GOODS_RECEIPT", receipt, "x.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments?ownerType=GOODS_RECEIPT&ownerId=" + receipt, t.pm().token(), null).getBody().size()).isEqualTo(1);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments?ownerType=GOODS_RECEIPT&ownerId=" + receipt, t.emp().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        // requisition: the requester attaches; a manager who can see it may read but not change
        String req = submittedRequisition(t.emp(), "2", "10");
        var mine = upload(t.emp(), "REQUISITION", req, "quote.pdf", PDF);
        assertThat(mine.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments?ownerType=REQUISITION&ownerId=" + req, t.dm().token(), null).getBody().size()).isEqualTo(1);
        assertThat(download(t.dm(), mine.getBody().get("id").asText()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(upload(t.dm(), "REQUISITION", req, "x.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(call(HttpMethod.DELETE, "/api/v1/attachments/" + mine.getBody().get("id").asText(), t.dm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // a colleague who cannot see the requisition cannot even tell it exists
        Login colleague = addUserWithRoles(t.owner(), "EMPLOYEE");
        assertThat(call(HttpMethod.GET, "/api/v1/attachments?ownerType=REQUISITION&ownerId=" + req, colleague.token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(download(colleague, mine.getBody().get("id").asText()).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    void malformedRequestsAreClientErrorsNotServerErrors() {
        Team t = team();
        assertThat(upload(t.pm(), "INVOICE", "undefined", "a.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(upload(t.pm(), "NOT_A_TYPE", java.util.UUID.randomUUID().toString(), "a.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments/not-a-uuid/download", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.PATCH, "/api/v1/invoices", t.pm().token(), Map.of()).getStatusCode().is5xxServerError()).isFalse();
    }

    @Test
    void attachmentsAreInvisibleAcrossTenantsAndRequireAuthentication() {
        Team a = team();
        Team b = team();
        String invoice = invoiceOf(a);
        String att = upload(a.pm(), "INVOICE", invoice, "secret.pdf", PDF).getBody().get("id").asText();

        assertThat(download(b.owner(), att).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, "/api/v1/attachments/" + att, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments?ownerType=INVOICE&ownerId=" + invoice, b.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(upload(b.pm(), "INVOICE", invoice, "planted.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(upload(null, "INVOICE", invoice, "anon.pdf", PDF).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(call(HttpMethod.GET, "/api/v1/attachments/" + att + "/download", null, null).getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(download(a.fm(), att).getBody()).isEqualTo(PDF);
        assertThat(Map.of("n", 1)).isNotEmpty();
    }
}
