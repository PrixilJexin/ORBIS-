package com.orbis.integration;

import com.orbis.common.SecretBox;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.audit.AuditService;
import com.orbis.audit.AuditService.AuditedEvent;
import com.orbis.common.BusinessException;
import com.orbis.integration.IntegrationDtos.*;
import com.orbis.tenancy.TenantContext;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Webhook endpoints and the delivery outbox. A delivery row is written in the same transaction as the business change
 * (via the audit event), so an event is never lost and never announced for a change that rolled back. The
 * {@link WebhookDispatcher} sends the rows afterwards, with retries.
 */
@Service
public class WebhookService {
    static final int MAX_ENDPOINTS = 20;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final WebhookEndpointRepository endpoints;
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;
    private final SecretBox secrets;
    private final UrlGuard urlGuard;
    private final AuditService audit;

    public WebhookService(WebhookEndpointRepository endpoints, JdbcTemplate jdbc, ObjectMapper mapper, SecretBox secrets, UrlGuard urlGuard, AuditService audit) {
        this.endpoints = endpoints;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.secrets = secrets;
        this.urlGuard = urlGuard;
        this.audit = audit;
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public WebhookCreated create(WebhookRequest r) {
        UUID tid = TenantContext.requireTenantId();
        if (endpoints.countByTenantId(tid) >= MAX_ENDPOINTS) throw BusinessException.rule("TOO_MANY_WEBHOOKS", "At most " + MAX_ENDPOINTS + " webhook endpoints are allowed");
        urlGuard.validate(r.url());
        String secret = newSecret();
        WebhookEndpoint e = endpoints.save(new WebhookEndpoint(tid, r.url().trim(), blankToNull(r.description()), secrets.encrypt(secret), validEvents(r.events()), TenantContext.currentUserId()));
        audit.record(tid, TenantContext.currentUserId(), "WEBHOOK_CREATED", "WebhookEndpoint", e.getId(), null, Map.of("url", e.getUrl(), "events", e.getEvents()));
        return new WebhookCreated(view(e), secret);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public WebhookView update(UUID id, WebhookRequest r) {
        UUID tid = TenantContext.requireTenantId();
        WebhookEndpoint e = load(id);
        urlGuard.validate(r.url());
        e.update(r.url().trim(), blankToNull(r.description()), validEvents(r.events()), r.active() == null || r.active());
        audit.record(tid, TenantContext.currentUserId(), "WEBHOOK_UPDATED", "WebhookEndpoint", e.getId(), null, Map.of("url", e.getUrl(), "events", e.getEvents(), "active", e.isActive()));
        return view(e);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public WebhookCreated rotateSecret(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        WebhookEndpoint e = load(id);
        String secret = newSecret();
        e.replaceSecret(secrets.encrypt(secret));
        audit.record(tid, TenantContext.currentUserId(), "WEBHOOK_SECRET_ROTATED", "WebhookEndpoint", e.getId(), null, Map.of("url", e.getUrl()));
        return new WebhookCreated(view(e), secret);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public void delete(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        WebhookEndpoint e = load(id);
        endpoints.deleteScoped(id, tid);
        audit.record(tid, TenantContext.currentUserId(), "WEBHOOK_DELETED", "WebhookEndpoint", id, Map.of("url", e.getUrl()), null);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional(readOnly = true)
    public List<WebhookView> list() {
        return endpoints.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()).stream().map(WebhookService::view).toList();
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    public List<String> availableEvents() { return WebhookEvents.SUBSCRIBABLE.stream().sorted().toList(); }

    /** Queues a test event so the receiving side can verify its signature check. */
    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public DeliveryView sendTest(UUID id) {
        WebhookEndpoint e = load(id);
        UUID delivery = enqueue(e.getTenantId(), e.getId(), WebhookEvents.TEST, "Webhook", e.getId().toString(), Map.of("message", "This is a test event from ORBIS"));
        return deliveries(e.getId(), 0, 1).getContent().stream().filter(d -> d.id().equals(delivery)).findFirst().orElseThrow();
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional(readOnly = true)
    public Page<DeliveryView> deliveries(UUID endpointId, int page, int size) {
        UUID tid = TenantContext.requireTenantId();
        load(endpointId);
        PageRequest pr = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        Long total = jdbc.queryForObject("SELECT count(*) FROM webhook_delivery WHERE tenant_id = ? AND endpoint_id = ?", Long.class, tid, endpointId);
        List<DeliveryView> items = jdbc.query("""
            SELECT id, endpoint_id, event, status, attempts, next_attempt_at, last_status_code, last_error, delivered_at, created_at
            FROM webhook_delivery WHERE tenant_id = ? AND endpoint_id = ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?""",
            (rs, i) -> new DeliveryView(rs.getObject("id", UUID.class), rs.getObject("endpoint_id", UUID.class), rs.getString("event"), rs.getString("status"),
                    rs.getInt("attempts"), rs.getTimestamp("next_attempt_at").toInstant(), (Integer) rs.getObject("last_status_code"), rs.getString("last_error"),
                    rs.getTimestamp("delivered_at") == null ? null : rs.getTimestamp("delivered_at").toInstant(), rs.getTimestamp("created_at").toInstant()),
            tid, endpointId, pr.getPageSize(), pr.getOffset());
        return new PageImpl<>(items, pr, total == null ? 0 : total);
    }

    /** Puts a permanently failed delivery back in the queue. */
    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public void retry(UUID deliveryId) {
        UUID tid = TenantContext.requireTenantId();
        int n = jdbc.update("UPDATE webhook_delivery SET status='PENDING', attempts=0, next_attempt_at=now(), updated_at=now() WHERE id=? AND tenant_id=? AND status='FAILED'", deliveryId, tid);
        if (n == 0) {
            Integer exists = jdbc.queryForObject("SELECT count(*) FROM webhook_delivery WHERE id=? AND tenant_id=?", Integer.class, deliveryId, tid);
            if (exists == null || exists == 0) throw BusinessException.notFound("Delivery");
            throw BusinessException.conflict("NOT_RETRYABLE", "Only failed deliveries can be retried");
        }
    }

    // ---------- outbox ----------

    @EventListener
    void onAudited(AuditedEvent ev) {
        if (!WebhookEvents.SUBSCRIBABLE.contains(ev.action())) return;
        for (WebhookEndpoint e : endpoints.findByTenantIdAndActiveTrue(ev.tenantId())) {
            if (e.getEvents().contains(ev.action())) enqueue(ev.tenantId(), e.getId(), ev.action(), ev.entityType(), ev.entityId(), ev.data());
        }
    }

    private UUID enqueue(UUID tenantId, UUID endpointId, String event, String entityType, String entityId, Map<String, Object> data) {
        UUID id = UUID.randomUUID();
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("id", id);
        payload.put("event", event);
        payload.put("createdAt", Instant.now().toString());
        payload.put("entity", Map.of("type", entityType, "id", entityId == null ? "" : entityId));
        payload.put("data", data);
        String json;
        try {
            json = mapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize webhook payload", ex);
        }
        jdbc.update("INSERT INTO webhook_delivery(id, tenant_id, endpoint_id, event, payload, status, next_attempt_at) VALUES (?,?,?,?,?,'PENDING',now())", id, tenantId, endpointId, event, json);
        return id;
    }

    // ---------- helpers ----------

    private List<String> validEvents(List<String> requested) {
        List<String> out = requested.stream().map(String::trim).distinct().toList();
        for (String ev : out) {
            if (!WebhookEvents.SUBSCRIBABLE.contains(ev)) throw BusinessException.rule("UNKNOWN_EVENT", "Unknown event: " + ev);
        }
        return out;
    }

    private WebhookEndpoint load(UUID id) {
        return endpoints.findByIdAndTenantId(id, TenantContext.requireTenantId()).orElseThrow(() -> BusinessException.notFound("Webhook"));
    }

    private static WebhookView view(WebhookEndpoint e) { return new WebhookView(e.getId(), e.getUrl(), e.getDescription(), e.getEvents(), e.isActive(), e.getCreatedAt()); }

    private static String newSecret() {
        byte[] b = new byte[32];
        RANDOM.nextBytes(b);
        return "whsec_" + Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String blankToNull(String s) { return s == null || s.isBlank() ? null : s.trim(); }
}
