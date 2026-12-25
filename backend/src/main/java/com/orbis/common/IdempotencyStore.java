package com.orbis.common;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Storage for {@link IdempotencyFilter}. Plain JDBC in autocommit mode, outside the business transaction: the
 * reservation must be visible to a concurrent retry before the business work commits.
 */
@Component
public class IdempotencyStore {
    private static final Logger log = LoggerFactory.getLogger(IdempotencyStore.class);

    public enum Outcome { RESERVED, REPLAY, IN_PROGRESS, MISMATCH }
    public record Stored(String requestHash, String status, Integer responseStatus, String contentType, byte[] body, Instant createdAt) {}
    public record Claim(Outcome outcome, Stored stored) {}

    private final JdbcTemplate jdbc;
    private final Duration ttl;
    private final Duration staleAfter;

    public IdempotencyStore(JdbcTemplate jdbc, @Value("${orbis.idempotency.ttl:PT24H}") Duration ttl,
                            @Value("${orbis.idempotency.stale-after:PT5M}") Duration staleAfter) {
        this.jdbc = jdbc;
        this.ttl = ttl;
        this.staleAfter = staleAfter;
    }

    /** Reserves the key for this request, or reports what an earlier request with the same key left behind. */
    public Claim claim(UUID userId, UUID tenantId, String key, String hash, String method, String path) {
        jdbc.update("DELETE FROM idempotency_record WHERE user_id = ? AND idem_key = ? AND expires_at < now()", userId, key);
        int inserted = jdbc.update("""
            INSERT INTO idempotency_record (user_id, idem_key, tenant_id, request_hash, method, path, status, expires_at)
            VALUES (?, ?, ?, ?, ?, ?, 'IN_PROGRESS', now() + make_interval(secs => ?)) ON CONFLICT (user_id, idem_key) DO NOTHING""",
                userId, key, tenantId, hash, method, path, (double) ttl.toSeconds());
        if (inserted == 1) return new Claim(Outcome.RESERVED, null);
        Optional<Stored> found = find(userId, key);
        if (found.isEmpty()) return claim(userId, tenantId, key, hash, method, path); // expired and removed in between
        Stored s = found.get();
        if (!s.requestHash().equals(hash)) return new Claim(Outcome.MISMATCH, s);
        if ("COMPLETED".equals(s.status())) return new Claim(Outcome.REPLAY, s);
        // A request that never finished (the server died mid-way) may be taken over after a while.
        // All times are the database's own clock, so a skew between application and database hosts cannot make a fresh request look stale.
        int taken = jdbc.update("""
            UPDATE idempotency_record SET created_at = now() WHERE user_id = ? AND idem_key = ? AND status = 'IN_PROGRESS'
              AND created_at < now() - make_interval(secs => ?)""",
                userId, key, (double) staleAfter.toSeconds());
        return taken == 1 ? new Claim(Outcome.RESERVED, null) : new Claim(Outcome.IN_PROGRESS, s);
    }

    public void complete(UUID userId, String key, int status, String contentType, byte[] body) {
        jdbc.update("""
            UPDATE idempotency_record SET status = 'COMPLETED', response_status = ?, response_content_type = ?, response_body = ?
            WHERE user_id = ? AND idem_key = ?""", status, contentType, body, userId, key);
    }

    /** Frees the key so the client can retry, for outcomes that say nothing about the business result. */
    public void release(UUID userId, String key) {
        jdbc.update("DELETE FROM idempotency_record WHERE user_id = ? AND idem_key = ? AND status = 'IN_PROGRESS'", userId, key);
    }

    private Optional<Stored> find(UUID userId, String key) {
        List<Stored> rows = jdbc.query("""
            SELECT request_hash, status, response_status, response_content_type, response_body, created_at
            FROM idempotency_record WHERE user_id = ? AND idem_key = ? AND expires_at >= now()""",
                (rs, i) -> new Stored(rs.getString(1), rs.getString(2), (Integer) rs.getObject(3), rs.getString(4), rs.getBytes(5), rs.getTimestamp(6).toInstant()),
                userId, key);
        return rows.stream().findFirst();
    }

    @Scheduled(initialDelayString = "${orbis.idempotency.cleanup-initial-delay-ms:120000}", fixedDelayString = "${orbis.idempotency.cleanup-interval-ms:3600000}")
    void purgeExpired() {
        int n = jdbc.update("DELETE FROM idempotency_record WHERE expires_at < now()");
        if (n > 0) log.info("Removed {} expired idempotency records", n);
    }
}
