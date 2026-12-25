package com.orbis.common;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/**
 * Per-tenant gap-free numbering. The upsert row-locks the counter until the surrounding transaction ends,
 * so concurrent creators serialize and can never receive the same number; a rollback also rolls back the increment.
 */
@Service
public class DocumentNumbers {
    private final JdbcTemplate jdbc;

    public DocumentNumbers(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** e.g. PO-2026-000042 */
    public String yearly(UUID tenantId, String type) {
        int year = LocalDate.now(ZoneOffset.UTC).getYear();
        return "%s-%d-%06d".formatted(type, year, increment(tenantId, type, year));
    }

    /** e.g. SUP-000007 */
    public String plain(UUID tenantId, String type) {
        return "%s-%06d".formatted(type, increment(tenantId, type, 0));
    }

    private long increment(UUID tenantId, String type, int year) {
        Long n = jdbc.queryForObject("""
            INSERT INTO document_sequence(tenant_id, doc_type, year, next_value) VALUES (?, ?, ?, 1)
            ON CONFLICT (tenant_id, doc_type, year) DO UPDATE SET next_value = document_sequence.next_value + 1
            RETURNING next_value""", Long.class, tenantId, type, year);
        return n;
    }
}
