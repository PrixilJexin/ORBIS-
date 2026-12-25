package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.orbis.common.BusinessException;
import com.orbis.integration.UrlGuard;
import com.orbis.integration.WebhookDispatcher;
import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class IntegrationTest extends ProcurementTestBase {
    @Autowired WebhookDispatcher dispatcher;

    record Received(Map<String, String> headers, String body) {}

    HttpServer server;
    final List<Received> received = Collections.synchronizedList(new ArrayList<>());
    volatile int answer = 200;
    String hookUrl;

    @BeforeEach
    void startReceiver() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", ex -> {
            Map<String, String> h = new java.util.HashMap<>();
            ex.getRequestHeaders().forEach((k, v) -> h.put(k.toLowerCase(), v.get(0)));
            received.add(new Received(h, new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8)));
            if (answer == 302) ex.getResponseHeaders().add("Location", "http://127.0.0.1:1/elsewhere");
            ex.sendResponseHeaders(answer, -1);
            ex.close();
        });
        server.start();
        hookUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/hook";
    }

    @AfterEach
    void stopReceiver() { server.stop(0); }

    private JsonNode createHook(Login owner, String... events) {
        var res = call(HttpMethod.POST, "/api/v1/integrations/webhooks", owner.token(), Map.of("url", hookUrl, "description", "ERP sync", "events", List.of(events)));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return res.getBody();
    }

    private String sign(String secret, String ts, String body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((ts + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    private JsonNode deliveries(Login owner, String hookId) { return call(HttpMethod.GET, "/api/v1/integrations/webhooks/" + hookId + "/deliveries", owner.token(), null).getBody(); }

    private ResponseEntity<JsonNode> withKey(String key, String path) {
        HttpHeaders h = new HttpHeaders();
        if (key != null) h.set("X-API-Key", key);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(h), JsonNode.class);
    }

    private String newKey(Login owner, String... scopes) {
        var res = call(HttpMethod.POST, "/api/v1/integrations/api-keys", owner.token(), Map.of("name", "ERP reader", "scopes", List.of(scopes)));
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        return res.getBody().get("apiKey").asText();
    }

    // ---------- API keys ----------

    @Test
    void apiKeysAuthenticateReadOnlyAccessWithinTheirScopes() {
        Team t = team();
        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        var created = call(HttpMethod.POST, "/api/v1/integrations/api-keys", t.owner().token(), Map.of("name", "ERP reader", "scopes", List.of("PURCHASE_ORDERS_READ", "INVENTORY_READ"), "expiresInDays", 30));
        String key = created.getBody().get("apiKey").asText();
        assertThat(key).startsWith("orbis_");
        assertThat(created.getBody().at("/key/scopes").size()).isEqualTo(2);
        assertThat(created.getBody().at("/key/keyPrefix").asText()).isEqualTo(key.split("_", 3)[1]);
        // only a hash is stored; the list never shows the key again
        assertThat(jdbc.queryForObject("SELECT key_hash FROM api_key WHERE id = ?::uuid", String.class, created.getBody().at("/key/id").asText())).hasSize(64).isNotEqualTo(key);
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/api-keys", t.owner().token(), null).getBody().toString()).doesNotContain(key);

        var orders = withKey(key, "/api/v1/public/purchase-orders");
        assertThat(orders.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(orders.getBody().get("totalElements").asInt()).isEqualTo(1);
        assertThat(withKey(key, "/api/v1/public/purchase-orders/" + o.id()).getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(withKey(key, "/api/v1/public/inventory/stock").getBody().get("totalElements").asInt()).isEqualTo(1);
        // scopes limit what a key can read
        assertThat(withKey(key, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(withKey(key, "/api/v1/public/invoices").getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // keys only work on the public surface
        assertThat(withKey(key, "/api/v1/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(withKey(key, "/api/v1/integrations/api-keys").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        // and users cannot use the public surface with their login
        assertThat(call(HttpMethod.GET, "/api/v1/public/purchase-orders", t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        // the key never writes
        assertThat(rest.exchange("/api/v1/public/purchase-orders", HttpMethod.POST, new HttpEntity<>(Map.of(), keyHeaders(key)), JsonNode.class).getStatusCode().is2xxSuccessful()).isFalse();
        assertThat(jdbc.queryForObject("SELECT last_used_at IS NOT NULL FROM api_key WHERE id = ?::uuid", Boolean.class, created.getBody().at("/key/id").asText())).isTrue();
    }

    private HttpHeaders keyHeaders(String key) {
        HttpHeaders h = new HttpHeaders();
        h.set("X-API-Key", key);
        h.setContentType(org.springframework.http.MediaType.APPLICATION_JSON);
        return h;
    }

    @Test
    void invalidRevokedAndExpiredKeysAreRejected() {
        Team t = team();
        String key = newKey(t.owner(), "SUPPLIERS_READ");
        assertThat(withKey(key, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(withKey(null, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(withKey("garbage", "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        String[] p = key.split("_", 3);
        assertThat(withKey("orbis_" + p[1] + "_" + "x".repeat(40), "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(withKey("orbis_nosuchpf_" + p[2], "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);

        jdbc.update("UPDATE api_key SET expires_at = now() - interval '1 minute' WHERE key_prefix = ?", p[1]);
        assertThat(withKey(key, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        jdbc.update("UPDATE api_key SET expires_at = NULL WHERE key_prefix = ?", p[1]);
        assertThat(withKey(key, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.OK);

        String id = jdbc.queryForObject("SELECT id::text FROM api_key WHERE key_prefix = ?", String.class, p[1]);
        assertThat(call(HttpMethod.DELETE, "/api/v1/integrations/api-keys/" + id, t.owner().token(), null).getBody().get("active").asBoolean()).isFalse();
        assertThat(withKey(key, "/api/v1/public/suppliers").getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        var failures = call(HttpMethod.GET, "/api/v1/integrations/logs?source=API_KEY&success=false", t.owner().token(), null).getBody();
        assertThat(failures.get("totalElements").asInt()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void apiKeysAreTenantBoundAndOwnerManaged() {
        Team a = team();
        Team b = team();
        createSupplier(a.pm());
        String keyB = newKey(b.owner(), "SUPPLIERS_READ");
        assertThat(withKey(keyB, "/api/v1/public/suppliers").getBody().get("totalElements").asInt()).isZero();

        var body = Map.of("name", "x", "scopes", List.of("SUPPLIERS_READ"));
        for (Login who : List.of(a.pm(), a.fm(), a.dm(), a.wm(), a.emp())) {
            assertThat(call(HttpMethod.POST, "/api/v1/integrations/api-keys", who.token(), body).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        }
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/api-keys", a.owner().token(), Map.of("name", "x", "scopes", List.of())).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/api-keys", a.owner().token(), Map.of("name", "x", "scopes", List.of("EVERYTHING"))).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        String id = call(HttpMethod.GET, "/api/v1/integrations/api-keys", b.owner().token(), null).getBody().get(0).get("id").asText();
        assertThat(call(HttpMethod.DELETE, "/api/v1/integrations/api-keys/" + id, a.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/api-keys", a.owner().token(), null).getBody().size()).isZero();
    }

    // ---------- webhooks ----------

    @Test
    void subscribedEventsAreDeliveredSignedAndLogged() throws Exception {
        Team t = team();
        JsonNode hook = createHook(t.owner(), "PURCHASE_ORDER_APPROVED", "GOODS_RECEIVED");
        String secret = hook.get("secret").asText();
        String hookId = hook.at("/webhook/id").asText();
        assertThat(secret).startsWith("whsec_");
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/webhooks", t.owner().token(), null).getBody().toString()).doesNotContain(secret).doesNotContain("secret");
        assertThat(jdbc.queryForObject("SELECT secret_encrypted FROM webhook_endpoint WHERE id = ?::uuid", String.class, hookId)).doesNotContain(secret);

        Order o = orderWithReceipt(t, createSupplier(t.pm()), "10", "5", "10");
        // creation, submission, sending and so on are not subscribed; approval and receipt are
        JsonNode queued = deliveries(t.owner(), hookId);
        assertThat(queued.get("totalElements").asInt()).isEqualTo(2);
        assertThat(received).isEmpty();

        assertThat(dispatcher.dispatchDue()).isGreaterThanOrEqualTo(2);
        assertThat(received).hasSize(2);
        Received first = received.stream().filter(r -> r.headers().get("x-orbis-event").equals("PURCHASE_ORDER_APPROVED")).findFirst().orElseThrow();
        JsonNode payload = mapper.readTree(first.body());
        assertThat(payload.get("event").asText()).isEqualTo("PURCHASE_ORDER_APPROVED");
        assertThat(payload.at("/entity/type").asText()).isEqualTo("PurchaseOrder");
        assertThat(payload.at("/entity/id").asText()).isEqualTo(o.id());
        assertThat(payload.at("/data/status").asText()).isEqualTo("APPROVED");
        assertThat(first.headers().get("x-orbis-delivery")).isEqualTo(payload.get("id").asText());
        assertThat(first.headers().get("content-type")).startsWith("application/json");
        assertThat(first.headers().get("x-orbis-signature")).isEqualTo("sha256=" + sign(secret, first.headers().get("x-orbis-timestamp"), first.body()));
        assertThat(first.headers().get("x-orbis-signature")).isNotEqualTo("sha256=" + sign("whsec_wrong", first.headers().get("x-orbis-timestamp"), first.body()));

        JsonNode done = deliveries(t.owner(), hookId);
        done.get("items").forEach(d -> {
            assertThat(d.get("status").asText()).isEqualTo("DELIVERED");
            assertThat(d.get("attempts").asInt()).isEqualTo(1);
            assertThat(d.get("lastStatusCode").asInt()).isEqualTo(200);
        });
        var log = call(HttpMethod.GET, "/api/v1/integrations/logs?source=WEBHOOK&success=true", t.owner().token(), null).getBody();
        assertThat(log.get("totalElements").asInt()).isEqualTo(2);
        assertThat(dispatcher.dispatchDue()).isGreaterThanOrEqualTo(0);
        assertThat(received).hasSize(2);
    }

    @Test
    void failedDeliveriesAreRetriedWithBackoffThenGiveUpAndCanBeRetriedByHand() {
        Team t = team();
        JsonNode hook = createHook(t.owner(), "PURCHASE_ORDER_APPROVED");
        String hookId = hook.at("/webhook/id").asText();
        orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        answer = 500;
        dispatcher.dispatchDue();
        JsonNode d = deliveries(t.owner(), hookId).at("/items/0");
        assertThat(d.get("status").asText()).isEqualTo("PENDING");
        assertThat(d.get("attempts").asInt()).isEqualTo(1);
        assertThat(d.get("lastStatusCode").asInt()).isEqualTo(500);
        assertThat(d.get("lastError").asText()).contains("HTTP 500");
        // backoff: not due again straight away
        long waitSeconds = jdbc.queryForObject("SELECT extract(epoch FROM (next_attempt_at - now()))::bigint FROM webhook_delivery WHERE endpoint_id = ?::uuid", Long.class, hookId);
        assertThat(waitSeconds).isBetween(20L, 40L);
        int before = received.size();
        dispatcher.dispatchDue();
        assertThat(received).hasSize(before);

        // second attempt succeeds
        answer = 200;
        jdbc.update("UPDATE webhook_delivery SET next_attempt_at = now() WHERE endpoint_id = ?::uuid", hookId);
        dispatcher.dispatchDue();
        assertThat(deliveries(t.owner(), hookId).at("/items/0/status").asText()).isEqualTo("DELIVERED");
        assertThat(deliveries(t.owner(), hookId).at("/items/0/attempts").asInt()).isEqualTo(2);

        // a permanently failing receiver is given up on after six attempts, then retried manually
        orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        answer = 503;
        for (int i = 0; i < 6; i++) {
            jdbc.update("UPDATE webhook_delivery SET next_attempt_at = now() WHERE endpoint_id = ?::uuid AND status = 'PENDING'", hookId);
            dispatcher.dispatchDue();
        }
        JsonNode failed = null;
        for (JsonNode x : deliveries(t.owner(), hookId).get("items")) if (x.get("status").asText().equals("FAILED")) failed = x;
        assertThat(failed).isNotNull();
        assertThat(failed.get("attempts").asInt()).isEqualTo(6);
        String failedId = failed.get("id").asText();
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/deliveries/" + UUID.randomUUID() + "/retry", t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        answer = 200;
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/deliveries/" + failedId + "/retry", t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        dispatcher.dispatchDue();
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/deliveries/" + failedId + "/retry", t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(jdbc.queryForObject("SELECT status FROM webhook_delivery WHERE id = ?::uuid", String.class, failedId)).isEqualTo("DELIVERED");
    }

    @Test
    void redirectsAreNotFollowedAndDisabledEndpointsReceiveNothing() {
        Team t = team();
        JsonNode hook = createHook(t.owner(), "PURCHASE_ORDER_APPROVED");
        String hookId = hook.at("/webhook/id").asText();
        orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        answer = 302;
        dispatcher.dispatchDue();
        assertThat(deliveries(t.owner(), hookId).at("/items/0/lastError").asText()).contains("HTTP 302");
        assertThat(deliveries(t.owner(), hookId).at("/items/0/status").asText()).isEqualTo("PENDING");

        var off = call(HttpMethod.PUT, "/api/v1/integrations/webhooks/" + hookId, t.owner().token(), Map.of("url", hookUrl, "events", List.of("PURCHASE_ORDER_APPROVED"), "active", false));
        assertThat(off.getBody().get("active").asBoolean()).isFalse();
        int before = deliveries(t.owner(), hookId).get("totalElements").asInt();
        orderWithReceipt(t, createSupplier(t.pm()), "10", "5", null);
        assertThat(deliveries(t.owner(), hookId).get("totalElements").asInt()).isEqualTo(before);
        // what was already queued is dropped rather than sent to a disabled endpoint
        answer = 200;
        jdbc.update("UPDATE webhook_delivery SET next_attempt_at = now() WHERE endpoint_id = ?::uuid", hookId);
        int received0 = received.size();
        dispatcher.dispatchDue();
        assertThat(received).hasSize(received0);
        assertThat(deliveries(t.owner(), hookId).at("/items/0/status").asText()).isEqualTo("FAILED");
    }

    @Test
    void testEventsSecretRotationAndValidation() throws Exception {
        Team t = team();
        JsonNode hook = createHook(t.owner(), "INVOICE_PAID");
        String hookId = hook.at("/webhook/id").asText();
        var test = call(HttpMethod.POST, "/api/v1/integrations/webhooks/" + hookId + "/test", t.owner().token(), null);
        assertThat(test.getStatusCode()).isEqualTo(HttpStatus.ACCEPTED);
        assertThat(test.getBody().get("event").asText()).isEqualTo("webhook.test");
        dispatcher.dispatchDue();
        assertThat(received).hasSize(1);
        assertThat(mapper.readTree(received.get(0).body()).at("/data/message").asText()).contains("test event");

        String old = hook.get("secret").asText();
        String fresh = call(HttpMethod.POST, "/api/v1/integrations/webhooks/" + hookId + "/rotate-secret", t.owner().token(), null).getBody().get("secret").asText();
        assertThat(fresh).startsWith("whsec_").isNotEqualTo(old);
        call(HttpMethod.POST, "/api/v1/integrations/webhooks/" + hookId + "/test", t.owner().token(), null);
        dispatcher.dispatchDue();
        Received r = received.get(1);
        assertThat(r.headers().get("x-orbis-signature")).isEqualTo("sha256=" + sign(fresh, r.headers().get("x-orbis-timestamp"), r.body()));

        assertThat(call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.owner().token(), Map.of("url", hookUrl, "events", List.of("NOT_AN_EVENT"))).getBody().get("code").asText()).isEqualTo("UNKNOWN_EVENT");
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.owner().token(), Map.of("url", "ftp://example.com/x", "events", List.of("INVOICE_PAID"))).getBody().get("code").asText()).isEqualTo("INVALID_URL");
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.owner().token(), Map.of("url", hookUrl, "events", List.of())).getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/webhook-events", t.owner().token(), null).getBody().toString()).contains("PURCHASE_ORDER_APPROVED", "INVOICE_PAID");
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/webhooks", t.pm().token(), Map.of("url", hookUrl, "events", List.of("INVOICE_PAID"))).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);

        assertThat(call(HttpMethod.DELETE, "/api/v1/integrations/webhooks/" + hookId, t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NO_CONTENT);
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/webhooks", t.owner().token(), null).getBody().size()).isZero();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM webhook_delivery WHERE endpoint_id = ?::uuid", Long.class, hookId)).isZero();
    }

    @Test
    void webhooksNeverLeakAnotherOrganizationsEvents() {
        Team a = team();
        Team b = team();
        JsonNode hookB = createHook(b.owner(), "PURCHASE_ORDER_APPROVED");
        String hookId = hookB.at("/webhook/id").asText();
        orderWithReceipt(a, createSupplier(a.pm()), "10", "5", null);
        assertThat(deliveries(b.owner(), hookId).get("totalElements").asInt()).isZero();
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/webhooks/" + hookId + "/deliveries", a.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, "/api/v1/integrations/webhooks/" + hookId + "/rotate-secret", a.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.PUT, "/api/v1/integrations/webhooks/" + hookId, a.owner().token(), Map.of("url", hookUrl, "events", List.of("INVOICE_PAID"))).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.DELETE, "/api/v1/integrations/webhooks/" + hookId, a.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.GET, "/api/v1/integrations/webhooks", a.owner().token(), null).getBody().size()).isZero();
    }

    @Test
    void urlGuardBlocksInternalTargets() {
        UrlGuard strict = new UrlGuard(false, false);
        for (String bad : List.of("http://example.com/x", "https://127.0.0.1/x", "https://localhost/x", "https://169.254.169.254/latest/meta-data", "https://10.1.2.3/x",
                "https://192.168.0.10/x", "https://172.16.5.5/x", "https://100.64.0.1/x", "https://[::1]/x", "https://[fd00::1]/x", "https://0.0.0.0/x", "ftp://93.184.216.34/x",
                "https://user:secret@93.184.216.34/x", "not a url", "https:///nohost")) {
            org.junit.jupiter.api.Assertions.assertThrows(BusinessException.class, () -> strict.validate(bad), bad);
        }
        assertThat(strict.validate("https://93.184.216.34/hook").getHost()).isEqualTo("93.184.216.34");
    }

    // ---------- SAP adapter ----------

    @Test
    void sapAdapterBuildsSimulatedIdocsWithoutSendingAnything() {
        Team t = team();
        String supplier = createSupplier(t.pm());
        Order o = orderWithReceipt(t, supplier, "10", "5", "10");
        String base = "/api/v1/integrations/sap/preview/";

        var poRes = call(HttpMethod.POST, base + "purchase-orders", t.owner().token(), Map.of("ids", List.of(o.id())));
        JsonNode po = poRes.getBody();
        assertThat(poRes.getStatusCode()).as(String.valueOf(po)).isEqualTo(HttpStatus.OK);
        assertThat(po.get("system").asText()).isEqualTo("SAP-SIMULATED");
        assertThat(po.get("simulated").asBoolean()).isTrue();
        assertThat(po.get("messageType").asText()).isEqualTo("ORDERS05");
        assertThat(po.get("count").asInt()).isEqualTo(1);
        JsonNode idoc = po.at("/payloads/0");
        assertThat(idoc.at("/E1EDK01/BELNR").asText()).startsWith("PO-");
        assertThat(idoc.at("/E1EDK01/CURCY").asText()).isEqualTo("EUR");
        assertThat(idoc.at("/E1EDKA1/PARVW").asText()).isEqualTo("LF");
        assertThat(idoc.at("/E1EDP01/0/POSEX").asText()).isEqualTo("000010");
        assertThat(idoc.at("/E1EDP01/0/MENGE").asText()).isEqualTo("10");
        assertThat(idoc.at("/E1EDP01/0/PREIS").asText()).isEqualTo("5");
        assertThat(idoc.at("/E1EDS01/SUMME").asText()).isEqualTo("59.5");

        JsonNode vendors = call(HttpMethod.POST, base + "suppliers", t.owner().token(), null).getBody();
        assertThat(vendors.get("messageType").asText()).isEqualTo("LFA1");
        assertThat(vendors.at("/payloads/0/LIFNR").asText()).startsWith("SUP-");
        assertThat(vendors.at("/payloads/0/LAND1").asText()).isEqualTo("DE");

        JsonNode stock = call(HttpMethod.POST, base + "inventory", t.owner().token(), null).getBody();
        assertThat(stock.get("messageType").asText()).isEqualTo("MARD");
        assertThat(stock.at("/payloads/0/LABST").asText()).isEqualTo("10");
        assertThat(stock.at("/payloads/0/MEINS").asText()).isEqualTo("pcs");

        assertThat(call(HttpMethod.POST, base + "payroll", t.owner().token(), null).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(call(HttpMethod.POST, base + "suppliers", t.pm().token(), null).getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        var tooMany = new ArrayList<String>();
        for (int i = 0; i < 51; i++) tooMany.add(UUID.randomUUID().toString());
        assertThat(call(HttpMethod.POST, base + "suppliers", t.owner().token(), Map.of("ids", tooMany)).getBody().get("code").asText()).isEqualTo("TOO_MANY_IDS");

        // another organization cannot preview our records, even by id
        Team other = team();
        JsonNode foreign = call(HttpMethod.POST, base + "purchase-orders", other.owner().token(), Map.of("ids", List.of(o.id()))).getBody();
        assertThat(foreign.get("count").asInt()).isZero();
        JsonNode logs = call(HttpMethod.GET, "/api/v1/integrations/logs?source=SAP", t.owner().token(), null).getBody();
        assertThat(logs.get("totalElements").asInt()).isEqualTo(3);
        assertThat(logs.at("/items/0/message").asText()).contains("nothing was transmitted");
    }
}
