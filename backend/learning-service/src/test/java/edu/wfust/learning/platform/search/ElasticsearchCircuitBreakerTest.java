package edu.wfust.learning.platform.search;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class ElasticsearchCircuitBreakerTest {

    private static final class MutableClock extends Clock {
        private Instant current;

        MutableClock(Instant initial) {
            this.current = initial;
        }

        void advance(Duration duration) {
            current = current.plus(duration);
        }

        @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(java.time.ZoneId zone) { return this; }
        @Override public Instant instant() { return current; }
    }

    @Test
    void opensAfterThresholdAndRecoversViaSingleHalfOpenProbe() {
        var clock = new MutableClock(Instant.parse("2026-12-30T12:00:00Z"));
        var cb = new ElasticsearchCircuitBreaker(3, Duration.ofSeconds(30), clock);

        assertThat(cb.stateName()).isEqualTo("CLOSED");
        assertThat(cb.allowRequest()).isTrue();

        cb.recordFailure();
        cb.recordFailure();
        assertThat(cb.stateName()).isEqualTo("CLOSED");

        cb.recordFailure();
        assertThat(cb.stateName()).isEqualTo("OPEN");
        assertThat(cb.allowRequest()).isFalse();

        // 冷却期未满继续快速拒绝
        clock.advance(Duration.ofSeconds(29));
        assertThat(cb.allowRequest()).isFalse();

        // 冷却期满放行单次 HALF_OPEN 探活，其余并发仍被拦截
        clock.advance(Duration.ofSeconds(1));
        assertThat(cb.allowRequest()).isTrue();
        assertThat(cb.stateName()).isEqualTo("HALF_OPEN");
        assertThat(cb.allowRequest()).isFalse();

        // 探活失败重新回到 OPEN
        cb.recordFailure();
        assertThat(cb.stateName()).isEqualTo("OPEN");

        // 再次冷却后探活成功则完全恢复 CLOSED
        clock.advance(Duration.ofSeconds(30));
        assertThat(cb.allowRequest()).isTrue();
        cb.recordSuccess();
        assertThat(cb.stateName()).isEqualTo("CLOSED");
        assertThat(cb.consecutiveFailures()).isZero();
        assertThat(cb.allowRequest()).isTrue();
    }
}
