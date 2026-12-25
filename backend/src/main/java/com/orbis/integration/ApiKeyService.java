package com.orbis.integration;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.integration.IntegrationDtos.*;
import com.orbis.security.ApiKeyAuthenticator;
import com.orbis.tenancy.TenantContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * API keys for machine clients. Format orbis_&lt;prefix&gt;_&lt;secret&gt;; only a SHA-256 hash of the whole key is stored
 * (the secret has 240 bits of entropy, so a fast hash is appropriate), and the key is displayed once at creation.
 */
@Service
public class ApiKeyService implements ApiKeyAuthenticator {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final String PREFIX_ALPHABET = "abcdefghijklmnopqrstuvwxyz0123456789";

    private final ApiKeyRepository keys;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final IntegrationLogService logs;

    public ApiKeyService(ApiKeyRepository keys, JdbcTemplate jdbc, AuditService audit, IntegrationLogService logs) {
        this.keys = keys;
        this.jdbc = jdbc;
        this.audit = audit;
        this.logs = logs;
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public ApiKeyCreated create(ApiKeyRequest r) {
        UUID tid = TenantContext.requireTenantId();
        if (keys.findByTenantIdOrderByCreatedAtDesc(tid).stream().filter(k -> k.getRevokedAt() == null).count() >= 50) {
            throw BusinessException.rule("TOO_MANY_API_KEYS", "At most 50 active API keys are allowed; revoke unused ones first");
        }
        String prefix = randomPrefix();
        byte[] secretBytes = new byte[30];
        RANDOM.nextBytes(secretBytes);
        String raw = "orbis_" + prefix + "_" + Base64.getUrlEncoder().withoutPadding().encodeToString(secretBytes);
        Instant expires = r.expiresInDays() == null ? null : Instant.now().plus(Duration.ofDays(r.expiresInDays()));
        String scopes = r.scopes().stream().distinct().map(Enum::name).collect(Collectors.joining(","));
        ApiKey k = keys.save(new ApiKey(tid, r.name().trim(), prefix, hash(raw), scopes, TenantContext.currentUserId(), expires));
        audit.record(tid, TenantContext.currentUserId(), "API_KEY_CREATED", "ApiKey", k.getId(), null,
                Map.of("name", k.getName(), "prefix", prefix, "scopes", scopes));
        return new ApiKeyCreated(view(k), raw);
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional(readOnly = true)
    public List<ApiKeyView> list() {
        return keys.findByTenantIdOrderByCreatedAtDesc(TenantContext.requireTenantId()).stream().map(ApiKeyService::view).toList();
    }

    @PreAuthorize("hasAuthority('INTEGRATION_MANAGE')")
    @Transactional
    public ApiKeyView revoke(UUID id) {
        UUID tid = TenantContext.requireTenantId();
        ApiKey k = keys.findByIdAndTenantId(id, tid).orElseThrow(() -> BusinessException.notFound("API key"));
        k.revoke();
        audit.record(tid, TenantContext.currentUserId(), "API_KEY_REVOKED", "ApiKey", k.getId(), null, Map.of("name", k.getName(), "prefix", k.getKeyPrefix()));
        return view(k);
    }

    // ---------- authentication (called by the security filter, before any user context exists) ----------

    @Override
    public Optional<Authenticated> authenticate(String raw) {
        String[] parts = raw.split("_", 3);
        if (parts.length != 3 || !parts[0].equals("orbis") || parts[1].length() < 6 || parts[1].length() > 16 || raw.length() > 120) return Optional.empty();
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT id, tenant_id, name, key_hash, scopes, expires_at, revoked_at, last_used_at FROM api_key WHERE key_prefix = ?", parts[1]);
        if (rows.isEmpty()) return Optional.empty();
        Map<String, Object> row = rows.get(0);
        UUID tenant = (UUID) row.get("tenant_id");
        UUID id = (UUID) row.get("id");
        boolean hashOk = MessageDigest.isEqual(hash(raw).getBytes(StandardCharsets.US_ASCII), String.valueOf(row.get("key_hash")).getBytes(StandardCharsets.US_ASCII));
        if (!hashOk) return Optional.empty();
        Timestamp expires = (Timestamp) row.get("expires_at");
        String problem = row.get("revoked_at") != null ? "revoked" : expires != null && expires.toInstant().isBefore(Instant.now()) ? "expired" : null;
        if (problem == null) {
            String status = jdbc.queryForObject("SELECT status FROM organization WHERE id = ?", String.class, tenant);
            if (!"ACTIVE".equals(status)) problem = "organization not active";
        }
        if (problem != null) {
            logs.record(tenant, "API_KEY", String.valueOf(row.get("name")), false, 401, "Rejected API key (" + problem + ")", null);
            return Optional.empty();
        }
        Timestamp last = (Timestamp) row.get("last_used_at");
        if (last == null || last.toInstant().isBefore(Instant.now().minusSeconds(60))) jdbc.update("UPDATE api_key SET last_used_at = now() WHERE id = ?", id);
        Set<String> permissions = new HashSet<>();
        for (String s : String.valueOf(row.get("scopes")).split(",")) {
            try { permissions.addAll(ApiScope.valueOf(s).permissions()); } catch (IllegalArgumentException ignored) { /* unknown scope grants nothing */ }
        }
        return Optional.of(new Authenticated(id, tenant, String.valueOf(row.get("name")), permissions));
    }

    private static ApiKeyView view(ApiKey k) {
        boolean active = k.getRevokedAt() == null && (k.getExpiresAt() == null || k.getExpiresAt().isAfter(Instant.now()));
        return new ApiKeyView(k.getId(), k.getName(), k.getKeyPrefix(), Arrays.asList(k.getScopes().split(",")), k.getExpiresAt(), k.getLastUsedAt(), k.getRevokedAt(), active, k.getCreatedAt());
    }

    private static String randomPrefix() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 8; i++) sb.append(PREFIX_ALPHABET.charAt(RANDOM.nextInt(PREFIX_ALPHABET.length())));
        return sb.toString();
    }

    private static String hash(String raw) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
