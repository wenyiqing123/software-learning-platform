package edu.wfust.learning.common;

import java.time.Clock;
import java.time.Duration;

/**
 * 跨服务请求截止时间预算请求头（X-Deadline-Epoch-Ms）工具：
 * 网关剥离外部客户端伪造头后统一签发权威截止时间，下游按剩余预算动态收敛超时，避免上游断开后下游持续空算。
 */
public final class DeadlineHeaders {
    public static final String HEADER = "X-Deadline-Epoch-Ms";
    public static final String MDC_KEY = "deadlineEpochMs";

    private DeadlineHeaders() {
    }

    public static String issueDeadline(Clock clock, Duration budget) {
        Clock effectiveClock = clock == null ? Clock.systemUTC() : clock;
        Duration effectiveBudget = (budget == null || budget.isZero() || budget.isNegative())
                ? Duration.ofSeconds(30)
                : budget;
        return Long.toString(effectiveClock.millis() + effectiveBudget.toMillis());
    }

    public static String sanitizeHeader(String rawHeader) {
        if (rawHeader == null || rawHeader.isBlank()) {
            return null;
        }
        try {
            long parsed = Long.parseLong(rawHeader.trim());
            return parsed > 0L ? Long.toString(parsed) : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    public static Duration parseRemaining(
            String rawHeader,
            Clock clock,
            Duration defaultTimeout,
            Duration minFloor,
            Duration maxCeiling
    ) {
        Duration fallback = defaultTimeout == null ? Duration.ofSeconds(30) : defaultTimeout;
        String clean = sanitizeHeader(rawHeader);
        if (clean == null) {
            return fallback;
        }
        long deadlineMs = Long.parseLong(clean);
        long nowMs = (clock == null ? Clock.systemUTC() : clock).millis();
        long remainingMs = deadlineMs - nowMs;
        long floorMs = minFloor == null ? 200L : Math.max(100L, minFloor.toMillis());
        long ceilMs = maxCeiling == null ? fallback.toMillis() : Math.max(floorMs, maxCeiling.toMillis());
        if (remainingMs <= floorMs) {
            return Duration.ofMillis(floorMs);
        }
        return Duration.ofMillis(Math.min(remainingMs, ceilMs));
    }
}
