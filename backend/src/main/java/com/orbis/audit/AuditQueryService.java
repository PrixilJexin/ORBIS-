package com.orbis.audit;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.tenancy.TenantContext;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Read side of the append-only audit log. Always scoped to the caller's organization. */
@Service
public class AuditQueryService {
    public record AuditEntry(UUID id, UUID userId, String userName, String action, String entityType, String entityId, JsonNode previous, JsonNode updated,
                             String correlationId, Instant createdAt) {}

    public record Filter(String entityType, String entityId, UUID userId, String action, Instant from, Instant to) {}

    private final JdbcTemplate jdbc;
    private final ObjectMapper mapper;

    public AuditQueryService(JdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @PreAuthorize("hasAuthority('AUDIT_READ')")
    @Transactional(readOnly = true)
    public Page<AuditEntry> search(Filter f, int page, int size) {
        PageRequest pr = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        UUID tid = TenantContext.requireTenantId();
        StringBuilder where = new StringBuilder(" WHERE a.tenant_id = ?");
        List<Object> args = new ArrayList<>(List.of(tid));
        if (f.entityType() != null && !f.entityType().isBlank()) { where.append(" AND a.entity_type = ?"); args.add(f.entityType()); }
        if (f.entityId() != null && !f.entityId().isBlank()) { where.append(" AND a.entity_id = ?"); args.add(f.entityId()); }
        if (f.userId() != null) { where.append(" AND a.user_id = ?"); args.add(f.userId()); }
        if (f.action() != null && !f.action().isBlank()) { where.append(" AND a.action = ?"); args.add(f.action()); }
        if (f.from() != null) { where.append(" AND a.created_at >= ?"); args.add(java.sql.Timestamp.from(f.from())); }
        if (f.to() != null) { where.append(" AND a.created_at < ?"); args.add(java.sql.Timestamp.from(f.to())); }
        Long total = jdbc.queryForObject("SELECT count(*) FROM audit_log a" + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pr.getPageSize());
        pageArgs.add(pr.getOffset());
        List<AuditEntry> items = jdbc.query("""
            SELECT a.id, a.user_id, u.full_name, a.action, a.entity_type, a.entity_id, a.previous_values, a.new_values, a.correlation_id, a.created_at
            FROM audit_log a LEFT JOIN app_user u ON u.id = a.user_id AND u.tenant_id = a.tenant_id""" + where + " ORDER BY a.created_at DESC, a.id LIMIT ? OFFSET ?",
            (rs, i) -> new AuditEntry(rs.getObject("id", UUID.class), rs.getObject("user_id", UUID.class), rs.getString("full_name"), rs.getString("action"),
                    rs.getString("entity_type"), rs.getString("entity_id"), parse(rs.getString("previous_values")), parse(rs.getString("new_values")),
                    rs.getString("correlation_id"), rs.getTimestamp("created_at").toInstant()), pageArgs.toArray());
        return new PageImpl<>(items, pr, total == null ? 0 : total);
    }

    private JsonNode parse(String json) {
        if (json == null) return null;
        try { return mapper.readTree(json); } catch (JsonProcessingException e) { return null; }
    }
}
