package com.orbis.integration;

import com.orbis.integration.IntegrationDtos.LogView;
import com.orbis.tenancy.TenantContext;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Operational log of everything that crosses the system boundary (webhook attempts, SAP previews, API key problems). */
@Service
public class IntegrationLogService {
    private final JdbcTemplate jdbc;

    public IntegrationLogService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    void record(UUID tenantId, String source, String reference, boolean success, Integer statusCode, String message, Integer durationMs) {
        jdbc.update("INSERT INTO integration_log(id, tenant_id, source, reference, success, status_code, message, duration_ms) VALUES (?,?,?,?,?,?,?,?)",
                UUID.randomUUID(), tenantId, source, reference, success, statusCode, message == null ? null : message.substring(0, Math.min(message.length(), 500)), durationMs);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional(readOnly = true)
    public Page<LogView> list(String source, Boolean success, int page, int size) {
        PageRequest pr = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), 100));
        UUID tid = TenantContext.requireTenantId();
        String where = " WHERE tenant_id = ? AND (?::text IS NULL OR source = ?) AND (?::boolean IS NULL OR success = ?)";
        Object[] f = {tid, source, source, success, success};
        Long total = jdbc.queryForObject("SELECT count(*) FROM integration_log" + where, Long.class, f);
        List<LogView> items = jdbc.query("SELECT id, source, reference, success, status_code, message, duration_ms, created_at FROM integration_log" + where
                        + " ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
                (rs, i) -> new LogView(rs.getObject("id", UUID.class), rs.getString("source"), rs.getString("reference"), rs.getBoolean("success"),
                        (Integer) rs.getObject("status_code"), rs.getString("message"), (Integer) rs.getObject("duration_ms"), rs.getTimestamp("created_at").toInstant()),
                tid, source, source, success, success, pr.getPageSize(), pr.getOffset());
        return new PageImpl<>(items, pr, total == null ? 0 : total);
    }
}
