package edu.wfust.learning.common;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;

class DeadlineHeadersTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-12-30T13:00:00Z"), ZoneOffset.UTC);

    @Test
    void issuesValidDeadlineAndClampsRemainingBudget() {
        String issued = DeadlineHeaders.issueDeadline(clock, Duration.ofSeconds(30));
        assertThat(Long.parseLong(issued)).isEqualTo(clock.millis() + 30_000L);

        assertThat(DeadlineHeaders.parseRemaining(issued, clock, Duration.ofSeconds(120), Duration.ofSeconds(1), Duration.ofSeconds(120)))
                .isEqualTo(Duration.ofSeconds(30));

        // 超过上限时收敛到 maxCeiling
        String farFuture = DeadlineHeaders.issueDeadline(clock, Duration.ofSeconds(600));
        assertThat(DeadlineHeaders.parseRemaining(farFuture, clock, Duration.ofSeconds(60), Duration.ofSeconds(1), Duration.ofSeconds(90)))
                .isEqualTo(Duration.ofSeconds(90));

        // 已过期时兜底返回 minFloor
        String expired = Long.toString(clock.millis() - 5_000L);
        assertThat(DeadlineHeaders.parseRemaining(expired, clock, Duration.ofSeconds(60), Duration.ofSeconds(1), Duration.ofSeconds(90)))
                .isEqualTo(Duration.ofSeconds(1));

        // 非法字符串安全回落默认预算
        assertThat(DeadlineHeaders.parseRemaining("not-a-number", clock, Duration.ofSeconds(45), Duration.ofSeconds(1), Duration.ofSeconds(90)))
                .isEqualTo(Duration.ofSeconds(45));
    }
}
