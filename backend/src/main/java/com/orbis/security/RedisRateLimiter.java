package com.orbis.security;

import java.time.Clock;
import java.util.List;
import java.util.UUID;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;

/**
 * Sliding-window limiter shared by every backend instance, so the limit holds behind a load balancer.
 * The check-and-record runs as one Lua script, which Redis executes atomically.
 */
public class RedisRateLimiter implements RateLimit {
    private static final DefaultRedisScript<Long> SCRIPT = new DefaultRedisScript<>("""
        local key = KEYS[1]
        local now = tonumber(ARGV[1])
        local window = tonumber(ARGV[2])
        local max = tonumber(ARGV[3])
        redis.call('ZREMRANGEBYSCORE', key, 0, now - window)
        if redis.call('ZCARD', key) >= max then return 0 end
        redis.call('ZADD', key, now, ARGV[4])
        redis.call('PEXPIRE', key, window)
        return 1
        """, Long.class);

    private final StringRedisTemplate redis;
    private final String scope;
    private final int max;
    private final long windowMillis;
    private final Clock clock;
    private final RateLimit fallback;

    public RedisRateLimiter(StringRedisTemplate redis, String scope, int max, long windowMillis, Clock clock, RateLimit fallback) {
        this.redis = redis;
        this.scope = scope;
        this.max = max;
        this.windowMillis = windowMillis;
        this.clock = clock;
        this.fallback = fallback;
    }

    @Override
    public boolean tryAcquire(String key) {
        try {
            Long r = redis.execute(SCRIPT, List.of("orbis:rl:" + scope + ":" + key), String.valueOf(clock.millis()), String.valueOf(windowMillis), String.valueOf(max), UUID.randomUUID().toString());
            return r != null && r == 1L;
        } catch (RuntimeException e) {
            // Redis unreachable: keep limiting per node rather than switching protection off.
            return fallback.tryAcquire(key);
        }
    }
}
