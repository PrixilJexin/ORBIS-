package com.orbis.security;

import java.time.Clock;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;

/** Chooses the limiter implementation from {@code orbis.rate-limit.store} ("memory" or "redis"). */
@Component
public class RateLimiters {
    private final ObjectProvider<StringRedisTemplate> redis;
    private final String store;

    public RateLimiters(ObjectProvider<StringRedisTemplate> redis, @Value("${orbis.rate-limit.store:memory}") String store) {
        this.redis = redis;
        this.store = store;
    }

    public RateLimit perMinute(String scope, int max) {
        RateLimiter local = new RateLimiter(max, 60_000, Clock.systemUTC());
        StringRedisTemplate template = "redis".equalsIgnoreCase(store) ? redis.getIfAvailable() : null;
        return template == null ? local : new RedisRateLimiter(template, scope, max, 60_000, Clock.systemUTC(), local);
    }
}
