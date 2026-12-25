package com.orbis.integration;

import com.orbis.common.SecretBox;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Sends queued webhook deliveries. Each delivery is claimed with a lease (FOR UPDATE SKIP LOCKED), so several
 * application instances cooperate and a crash only delays a delivery. Failures are retried with exponential backoff
 * (30 s, 1 min, 2 min, ... capped at 1 h) up to {@value #MAX_ATTEMPTS} attempts, then marked FAILED for manual retry.
 *
 * Request: POST, JSON body, headers X-Orbis-Event, X-Orbis-Delivery, X-Orbis-Timestamp and
 * X-Orbis-Signature = "sha256=" + hex(HMAC-SHA256(secret, timestamp + "." + body)).
 */
@Component
public class WebhookDispatcher {
    static final int MAX_ATTEMPTS = 6;
    private static final Logger log = LoggerFactory.getLogger(WebhookDispatcher.class);

    private final JdbcTemplate jdbc;
    private final SecretBox secrets;
    private final UrlGuard urlGuard;
    private final IntegrationLogService logs;
    private final HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NEVER).build();

    public WebhookDispatcher(JdbcTemplate jdbc, SecretBox secrets, UrlGuard urlGuard, IntegrationLogService logs) {
        this.jdbc = jdbc;
        this.secrets = secrets;
        this.urlGuard = urlGuard;
        this.logs = logs;
    }

    @Scheduled(initialDelayString = "${orbis.webhooks.initial-delay-ms:10000}", fixedDelayString = "${orbis.webhooks.dispatch-interval-ms:5000}")
    void scheduled() {
        try {
            dispatchDue();
        } catch (RuntimeException e) {
            log.error("Webhook dispatch run failed", e);
        }
    }

    /** Sends everything that is due; returns the number of attempts made. */
    public int dispatchDue() {
        List<Map<String, Object>> claimed = jdbc.queryForList("""
            UPDATE webhook_delivery SET next_attempt_at = now() + interval '2 minutes', updated_at = now()
            WHERE id IN (SELECT id FROM webhook_delivery WHERE status = 'PENDING' AND next_attempt_at <= now()
                AND tenant_id IN (SELECT id FROM organization WHERE status = 'ACTIVE')
                         ORDER BY next_attempt_at LIMIT 25 FOR UPDATE SKIP LOCKED)
            RETURNING id, tenant_id, endpoint_id, event, payload, attempts""");
        for (Map<String, Object> d : claimed) deliver(d);
        return claimed.size();
    }

    private void deliver(Map<String, Object> d) {
        UUID id = (UUID) d.get("id");
        UUID tenant = (UUID) d.get("tenant_id");
        int attempts = ((Number) d.get("attempts")).intValue() + 1;
        List<Map<String, Object>> ep = jdbc.queryForList("SELECT url, secret_encrypted, active FROM webhook_endpoint WHERE id = ? AND tenant_id = ?", d.get("endpoint_id"), tenant);
        if (ep.isEmpty() || !(Boolean) ep.get(0).get("active")) {
            jdbc.update("UPDATE webhook_delivery SET status='FAILED', attempts=?, last_error='Endpoint is disabled or was removed', updated_at=now() WHERE id=?", attempts, id);
            return;
        }
        String url = (String) ep.get(0).get("url");
        long start = System.nanoTime();
        Integer status = null;
        String error = null;
        try {
            URI target = urlGuard.validate(url);
            String body = (String) d.get("payload");
            String ts = String.valueOf(System.currentTimeMillis() / 1000);
            HttpRequest req = HttpRequest.newBuilder(target).timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .header("User-Agent", "ORBIS-Webhooks/1.0")
                    .header("X-Orbis-Event", (String) d.get("event"))
                    .header("X-Orbis-Delivery", id.toString())
                    .header("X-Orbis-Timestamp", ts)
                    .header("X-Orbis-Signature", "sha256=" + sign(secrets.decrypt((String) ep.get(0).get("secret_encrypted")), ts, body))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)).build();
            HttpResponse<Void> res = client.send(req, HttpResponse.BodyHandlers.discarding());
            status = res.statusCode();
            if (status < 200 || status >= 300) error = "Receiver answered HTTP " + status;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            error = "Interrupted";
        } catch (Exception e) {
            error = e instanceof com.orbis.common.BusinessException b ? b.getMessage() : e.getClass().getSimpleName() + ": " + String.valueOf(e.getMessage());
        }
        int ms = (int) ((System.nanoTime() - start) / 1_000_000);
        boolean ok = error == null;
        if (ok) {
            jdbc.update("UPDATE webhook_delivery SET status='DELIVERED', attempts=?, last_status_code=?, last_error=NULL, delivered_at=now(), updated_at=now() WHERE id=?", attempts, status, id);
        } else if (attempts >= MAX_ATTEMPTS) {
            jdbc.update("UPDATE webhook_delivery SET status='FAILED', attempts=?, last_status_code=?, last_error=?, updated_at=now() WHERE id=?", attempts, status, clip(error), id);
        } else {
            long delay = Math.min(30L * (1L << (attempts - 1)), 3600L);
            jdbc.update("UPDATE webhook_delivery SET attempts=?, last_status_code=?, last_error=?, next_attempt_at = now() + (? * interval '1 second'), updated_at=now() WHERE id=?",
                    attempts, status, clip(error), delay, id);
        }
        logs.record(tenant, "WEBHOOK", d.get("event") + " -> " + host(url), ok, status, ok ? "Delivered (attempt " + attempts + ")" : error, ms);
    }

    static String sign(String secret, String timestamp, String body) throws java.security.GeneralSecurityException {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal((timestamp + "." + body).getBytes(StandardCharsets.UTF_8)));
    }

    private static String clip(String s) { return s == null ? null : s.substring(0, Math.min(s.length(), 500)); }

    private static String host(String url) {
        try { return URI.create(url).getHost(); } catch (RuntimeException e) { return "?"; }
    }
}
