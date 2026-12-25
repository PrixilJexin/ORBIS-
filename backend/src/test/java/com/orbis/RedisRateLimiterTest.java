package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.orbis.security.RateLimiter;
import com.orbis.security.RedisRateLimiter;
import java.time.Clock;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.utility.DockerImageName;

/** Runs the Lua sliding window against a real Redis, as two "instances" that share one limit. */
class RedisRateLimiterTest {
    static GenericContainer<?> redis = new GenericContainer<>(DockerImageName.parse("redis:7-alpine")).withExposedPorts(6379);
    static LettuceConnectionFactory factory;
    static StringRedisTemplate template;

    @BeforeAll
    static void start() {
        redis.start();
        factory = new LettuceConnectionFactory(new RedisStandaloneConfiguration(redis.getHost(), redis.getMappedPort(6379)));
        factory.afterPropertiesSet();
        template = new StringRedisTemplate(factory);
        template.afterPropertiesSet();
    }

    @AfterAll
    static void stop() {
        factory.destroy();
        redis.stop();
    }

    private RedisRateLimiter limiter(String scope, int max, long window) {
        return new RedisRateLimiter(template, scope, max, window, Clock.systemUTC(), new RateLimiter(max, window, Clock.systemUTC()));
    }

    @Test
    void limitIsSharedAcrossInstancesAndPerKey() {
        var nodeA = limiter("shared", 3, 60_000);
        var nodeB = limiter("shared", 3, 60_000);
        assertThat(nodeA.tryAcquire("1.2.3.4")).isTrue();
        assertThat(nodeB.tryAcquire("1.2.3.4")).isTrue();
        assertThat(nodeA.tryAcquire("1.2.3.4")).isTrue();
        assertThat(nodeB.tryAcquire("1.2.3.4")).as("fourth call from the same caller, on the other node").isFalse();
        assertThat(nodeB.tryAcquire("5.6.7.8")).as("another caller is unaffected").isTrue();
        assertThat(limiter("other-scope", 3, 60_000).tryAcquire("1.2.3.4")).as("scopes are separate").isTrue();
    }

    @Test
    void windowSlidesAndKeysExpire() throws Exception {
        var l = limiter("slide", 2, 1500);
        l.tryAcquire("warm-up"); // opens the connection so connect time does not eat into the window
        assertThat(l.tryAcquire("k")).isTrue();
        assertThat(l.tryAcquire("k")).isTrue();
        assertThat(l.tryAcquire("k")).isFalse();
        Thread.sleep(1700);
        assertThat(l.tryAcquire("k")).isTrue();
    }

    @Test
    void concurrentCallersNeverExceedTheLimit() throws Exception {
        var l = limiter("race", 10, 60_000);
        var allowed = new java.util.concurrent.atomic.AtomicInteger();
        var pool = java.util.concurrent.Executors.newFixedThreadPool(8);
        var tasks = new java.util.ArrayList<java.util.concurrent.Future<?>>();
        for (int i = 0; i < 50; i++) tasks.add(pool.submit(() -> { if (l.tryAcquire("same")) allowed.incrementAndGet(); }));
        for (var t : tasks) t.get();
        pool.shutdown();
        assertThat(allowed.get()).isEqualTo(10);
    }

    @Test
    void fallsBackToPerNodeLimitingWhenRedisIsUnreachable() {
        var dead = new LettuceConnectionFactory(new RedisStandaloneConfiguration("127.0.0.1", 1));
        dead.afterPropertiesSet();
        var t = new StringRedisTemplate(dead);
        t.afterPropertiesSet();
        var l = new RedisRateLimiter(t, "down", 2, 60_000, Clock.systemUTC(), new RateLimiter(2, 60_000, Clock.systemUTC()));
        assertThat(l.tryAcquire("k")).isTrue();
        assertThat(l.tryAcquire("k")).isTrue();
        assertThat(l.tryAcquire("k")).as("still limited, not open").isFalse();
        dead.destroy();
    }
}
