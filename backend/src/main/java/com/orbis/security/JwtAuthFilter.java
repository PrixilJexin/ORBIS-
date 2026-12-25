package com.orbis.security;

import com.orbis.identity.AppUser;
import com.orbis.identity.AppUserRepository;
import com.orbis.identity.RolePermissions;
import com.orbis.identity.UserStatus;
import com.orbis.organization.OrganizationRepository;
import com.orbis.organization.OrganizationStatus;
import com.orbis.tenancy.OrbisPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Validates the bearer token, then re-loads the user so disabled users, role changes and suspended
 * organizations take effect immediately. Not a @Component: it is added to the security chain only.
 */
public class JwtAuthFilter extends OncePerRequestFilter {
    private final JwtService jwt;
    private final AppUserRepository users;
    private final OrganizationRepository orgs;
    private final com.orbis.identity.UserSessionRepository sessions;

    public JwtAuthFilter(JwtService jwt, AppUserRepository users, OrganizationRepository orgs, com.orbis.identity.UserSessionRepository sessions) {
        this.jwt = jwt;
        this.sessions = sessions;
        this.users = users;
        this.orgs = orgs;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String h = req.getHeader("Authorization");
        boolean[] mfaSetupRequired = {false};
        if (h != null && h.startsWith("Bearer ")) {
            jwt.parse(h.substring(7)).ifPresent(c -> mfaSetupRequired[0] = authenticate(c.getSubject(), c.get("sid", String.class)));
        }
        // Organization policy: until two-step sign-in is set up, only the account endpoints (to enrol) are reachable.
        if (mfaSetupRequired[0] && !req.getRequestURI().startsWith("/api/v1/auth/")) {
            SecurityContextHolder.clearContext();
            res.setStatus(HttpServletResponse.SC_FORBIDDEN);
            res.setContentType("application/json");
            res.getWriter().write("{\"type\":\"about:blank\",\"title\":\"Your organization requires two-step sign-in. Set it up under My account first.\",\"status\":403,\"code\":\"MFA_SETUP_REQUIRED\"}");
            return;
        }
        try {
            chain.doFilter(req, res);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }

    /** @return true when the user must still set up two-step sign-in */
    private boolean authenticate(String subject, String sid) {
        try {
            // a signed-out or revoked device: its access token stops working at once
            UUID sessionId = sid == null ? null : UUID.fromString(sid);
            if (sessionId != null && !sessions.isOpen(sessionId)) return false;
            AppUser u = users.findById(UUID.fromString(subject)).orElse(null);
            if (u == null || u.getStatus() != UserStatus.ACTIVE) return false;
            var org = u.getTenantId() == null ? null : orgs.findById(u.getTenantId()).orElse(null);
            if (u.getTenantId() != null && (org == null || org.getStatus() != OrganizationStatus.ACTIVE)) return false;
            var principal = new OrbisPrincipal(u.getId(), u.getTenantId(), u.getEmail(), java.util.Set.copyOf(u.getRoles()), sessionId);
            var authorities = RolePermissions.of(u.getRoles()).stream()
                    .map(p -> new SimpleGrantedAuthority(p.name())).collect(Collectors.toSet());
            SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, authorities));
            return org != null && org.isRequireMfa() && !u.isMfaEnabled();
        } catch (IllegalArgumentException ignored) {
            return false;   // malformed subject: stay unauthenticated
        }
    }

}
