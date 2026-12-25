package com.orbis;

import static org.assertj.core.api.Assertions.assertThat;

import com.orbis.security.RateLimiter;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

class RateLimiterTest {
    static class MutableClock extends Clock {
        long now = 0;
        public java.time.ZoneId getZone() { return ZoneOffset.UTC; }
        public Clock withZone(java.time.ZoneId z) { return this; }
        public Instant instant() { return Instant.ofEpochMilli(now); }
    }

    @Test
    void blocksAfterLimitAndRecoversAfterWindow() {
        var clock = new MutableClock();
        var rl = new RateLimiter(3, 1000, clock);
        assertThat(rl.tryAcquire("ip")).isTrue();
        assertThat(rl.tryAcquire("ip")).isTrue();
        assertThat(rl.tryAcquire("ip")).isTrue();
        assertThat(rl.tryAcquire("ip")).isFalse();
        assertThat(rl.tryAcquire("other")).isTrue();
        clock.now = 1001;
        assertThat(rl.tryAcquire("ip")).isTrue();
    }
}
