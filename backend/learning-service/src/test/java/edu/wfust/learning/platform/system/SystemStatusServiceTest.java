package edu.wfust.learning.platform.system;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class SystemStatusServiceTest {
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-20T03:00:00Z"), ZoneOffset.UTC);

    @Test
    void reportsDegradedWhenOptionalKnowledgeDependencyIsDownButLearningStorageIsUp() {
        var service = new SystemStatusService(Map.of(
                "mysql", () -> true,
                "redis", () -> true,
                "rabbitmq", () -> true,
                "knowledge", () -> false,
                "ai", () -> true
        ), clock);

        var status = service.current();

        assertThat(status.overallStatus()).isEqualTo("DEGRADED");
        assertThat(status.checkedAt()).isEqualTo(Instant.parse("2026-11-20T03:00:00Z"));
        assertThat(status.dependencies()).extracting(SystemStatusService.Dependency::key)
                .containsExactly("mysql", "redis", "rabbitmq", "knowledge", "ai");
        assertThat(status.dependencies().get(3).status()).isEqualTo("DOWN");
        assertThat(status.dependencies().get(3).impact()).contains("知识图谱");
    }

    @Test
    void reportsDownWhenRequiredLearningStorageIsDown() {
        var service = new SystemStatusService(Map.of(
                "mysql", () -> false,
                "redis", () -> true,
                "rabbitmq", () -> true,
                "knowledge", () -> true,
                "ai", () -> true
        ), clock);

        assertThat(service.current().overallStatus()).isEqualTo("DOWN");
    }

    @Test
    void reusesInMemorySnapshotWithinTtlAndRefreshesAfterExpiration() {
        var current = new java.util.concurrent.atomic.AtomicReference<>(Instant.parse("2026-12-30T12:00:00Z"));
        Clock mutableClock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return current.get(); }
        };
        var probeCount = new java.util.concurrent.atomic.AtomicInteger(0);
        var service = new SystemStatusService(Map.of(
                "mysql", () -> { probeCount.incrementAndGet(); return true; },
                "redis", () -> true,
                "rabbitmq", () -> true,
                "knowledge", () -> true,
                "ai", () -> true
        ), mutableClock, java.time.Duration.ofSeconds(5));

        var first = service.current();
        current.set(current.get().plusSeconds(4));
        var second = service.current();
        assertThat(probeCount.get()).isEqualTo(1);
        assertThat(second.checkedAt()).isEqualTo(first.checkedAt());

        current.set(current.get().plusSeconds(2));
        var third = service.current();
        assertThat(probeCount.get()).isEqualTo(2);
        assertThat(third.checkedAt()).isAfter(first.checkedAt());
    }
}
