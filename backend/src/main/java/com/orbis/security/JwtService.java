package com.orbis.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class JwtService {
    private final SecretKey key;
    private final Duration accessTtl;

    public JwtService(@Value("${orbis.jwt.secret:}") String secret,
                      @Value("${orbis.jwt.access-ttl-minutes:10}") long ttlMinutes) {
        if (secret == null || secret.length() < 48) {
            throw new IllegalStateException("ORBIS_JWT_SECRET must be set to at least 48 characters");
        }
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.accessTtl = Duration.ofMinutes(ttlMinutes);
    }

    public Duration accessTtl() { return accessTtl; }

    /** Token carries only identity; roles and tenant are re-read from the database on each request. */
    public String issue(UUID userId, UUID tenantId, UUID sessionId) {
        Instant now = Instant.now();
        var b = Jwts.builder().subject(userId.toString()).issuedAt(Date.from(now)).expiration(Date.from(now.plus(accessTtl)));
        if (tenantId != null) b.claim("tid", tenantId.toString());
        if (sessionId != null) b.claim("sid", sessionId.toString());
        return b.signWith(key).compact();
    }

    public Optional<Claims> parse(String token) {
        try {
            return Optional.of(Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload());
        } catch (JwtException | IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
