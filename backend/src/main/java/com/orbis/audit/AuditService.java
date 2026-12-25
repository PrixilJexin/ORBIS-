package com.orbis.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.common.CorrelationIdFilter;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Append-only audit trail. Callers pass only non-secret values; known secret keys are stripped as a safeguard. */
@Service
public class AuditService {
    private static final Set<String> FORBIDDEN = Set.of("password", "passwordHash", "token", "accessToken", "refreshToken", "bankAccount", "bankAccountRef", "secret");
    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    private final ApplicationEventPublisher events;

    public AuditService(JdbcTemplate jdbc, ObjectMapper mapper, ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.events = events;
    }

    /** Published for every audited action of an organization (secrets already removed); webhooks subscribe to these. */
    public record AuditedEvent(UUID tenantId, UUID userId, String action, String entityType, String entityId, Map<String, Object> data) {}

    public void record(UUID tenantId, UUID userId, String action, String entityType, Object entityId,
                       Map<String, ?> previous, Map<String, ?> updated) {
        jdbc.update("""
            INSERT INTO audit_log(id, tenant_id, user_id, action, entity_type, entity_id, previous_values, new_values, correlation_id)
            VALUES (?,?,?,?,?,?,?,?,?)""",
            UUID.randomUUID(), tenantId, userId, action, entityType, entityId == null ? null : entityId.toString(),
            json(previous), json(updated), MDC.get(CorrelationIdFilter.MDC_KEY));
        if (tenantId != null) {
            events.publishEvent(new AuditedEvent(tenantId, userId, action, entityType, entityId == null ? null : entityId.toString(), sanitize(updated)));
        }
    }

    private static Map<String, Object> sanitize(Map<String, ?> m) {
        var safe = new java.util.LinkedHashMap<String, Object>();
        if (m != null) m.forEach((k, v) -> { if (!FORBIDDEN.contains(k)) safe.put(k, v); });
        return safe;
    }

    private String json(Map<String, ?> m) {
        if (m == null) return null;
        var safe = new java.util.LinkedHashMap<String, Object>();
        m.forEach((k, v) -> { if (!FORBIDDEN.contains(k)) safe.put(k, v); });
        try { return mapper.writeValueAsString(safe); } catch (JsonProcessingException e) { return "{}"; }
    }
}
