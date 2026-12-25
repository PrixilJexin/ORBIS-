package com.orbis.identity;

import com.orbis.audit.AuditService;
import com.orbis.common.BusinessException;
import com.orbis.tenancy.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Signed-in devices. Every sign-in opens a session (a refresh-token family); refreshing keeps it alive. Ending a
 * session revokes its refresh tokens and, because access tokens carry the session id, its access token too.
 */
@Service
public class SessionService {
    public record SessionView(UUID id, String userAgent, String ipAddress, Instant createdAt, Instant lastUsedAt, Instant expiresAt, boolean current) {}

    private final UserSessionRepository sessions;
    private final RefreshTokenRepository refreshTokens;
    private final AuditService audit;

    public SessionService(UserSessionRepository sessions, RefreshTokenRepository refreshTokens, AuditService audit) {
        this.sessions = sessions;
        this.refreshTokens = refreshTokens;
        this.audit = audit;
    }

    void opened(UUID sessionId, UUID userId, Instant expiresAt) {
        sessions.save(new UserSession(sessionId, userId, ClientInfo.current(), expiresAt));
    }

    void refreshed(UUID sessionId, UUID userId, Instant expiresAt) {
        sessions.findById(sessionId).ifPresentOrElse(s -> s.touch(ClientInfo.current(), expiresAt),
                () -> opened(sessionId, userId, expiresAt));   // a family from before sessions were recorded
    }

    /** Ends one session (sign-out, refresh-token reuse). */
    @Transactional
    public void end(UUID sessionId) {
        refreshTokens.revokeFamily(sessionId);
        sessions.revoke(sessionId);
    }

    /** Ends every session of a user (password reset, account disabled). */
    @Transactional
    public void endAll(UUID userId) {
        refreshTokens.revokeAllForUser(userId);
        sessions.revokeAllForUser(userId);
    }

    /** Ends every session of a user except the one making the request. */
    @Transactional
    public int endOthers(UUID userId, UUID keep) {
        if (keep == null) { endAll(userId); return 0; }
        int n = sessions.revokeOthers(userId, keep);
        refreshTokens.revokeOthers(userId, keep);
        return n;
    }

    public boolean isOpen(UUID sessionId) { return sessions.isOpen(sessionId); }

    // ---------- the signed-in user's own sessions ----------

    @Transactional(readOnly = true)
    public List<SessionView> mine() {
        UUID me = TenantContext.currentUserId();
        UUID current = TenantContext.principal().sessionId();
        return sessions.active(me).stream().map(s -> new SessionView(s.getId(), s.getUserAgent(), s.getIpAddress(), s.getCreatedAt(), s.getLastUsedAt(),
                s.getExpiresAt(), s.getId().equals(current))).toList();
    }

    @Transactional
    public void endMine(UUID sessionId) {
        UUID me = TenantContext.currentUserId();
        UserSession s = sessions.findById(sessionId).filter(x -> x.getUserId().equals(me) && x.active())
                .orElseThrow(() -> BusinessException.notFound("Session"));
        end(s.getId());
        audit.record(TenantContext.principal().tenantId(), me, "SESSION_REVOKED", "AppUser", me, null,
                java.util.Map.of("session", s.getId().toString(), "current", s.getId().equals(TenantContext.principal().sessionId())));
    }

    @Transactional
    public int endMyOthers() {
        UUID me = TenantContext.currentUserId();
        int n = endOthers(me, TenantContext.principal().sessionId());
        audit.record(TenantContext.principal().tenantId(), me, "SESSIONS_REVOKED", "AppUser", me, null, java.util.Map.of("count", n));
        return n;
    }
}
