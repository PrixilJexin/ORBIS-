package com.orbis.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.orbis.common.ApiError;
import com.orbis.common.CorrelationIdFilter;
import com.orbis.tenancy.OrbisPrincipal;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Set;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Authenticates machine clients by X-API-Key. Only the read-only /api/v1/public/** surface honours keys; the key's
 * scopes become the authorities, so the same service-level permission checks apply as for users.
 */
public class ApiKeyAuthFilter extends OncePerRequestFilter {
    public static final String HEADER = "X-API-Key";
    public static final String PUBLIC_PREFIX = "/api/v1/public/";
    public static final String API_ACCESS = "API_ACCESS";

    private final ApiKeyAuthenticator authenticator;
    private final RateLimit limiter;
    private final ObjectMapper mapper;

    public ApiKeyAuthFilter(ApiKeyAuthenticator authenticator, RateLimit limiter, ObjectMapper mapper) {
        this.authenticator = authenticator;
        this.limiter = limiter;
        this.mapper = mapper;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String raw = req.getHeader(HEADER);
        if (raw != null && req.getRequestURI().startsWith(PUBLIC_PREFIX)) {
            var auth = authenticator.authenticate(raw.trim());
            if (auth.isPresent()) {
                if (!limiter.tryAcquire(auth.get().keyId().toString())) {
                    res.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
                    res.setHeader("Retry-After", "60");
                    res.setContentType(MediaType.APPLICATION_JSON_VALUE);
                    mapper.writeValue(res.getOutputStream(), new ApiError("orbis/rate_limited", "Too many requests", 429, "RATE_LIMITED", MDC.get(CorrelationIdFilter.MDC_KEY), null));
                    return;
                }
                var a = auth.get();
                var principal = new OrbisPrincipal(a.keyId(), a.tenantId(), "api-key:" + a.name(), EnumSet.noneOf(com.orbis.identity.Role.class), null);
                Set<SimpleGrantedAuthority> authorities = new HashSet<>();
                a.permissions().forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));
                authorities.add(new SimpleGrantedAuthority(API_ACCESS));
                SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, authorities));
            }
        }
        try {
            chain.doFilter(req, res);
        } finally {
            SecurityContextHolder.clearContext();
        }
    }
}
