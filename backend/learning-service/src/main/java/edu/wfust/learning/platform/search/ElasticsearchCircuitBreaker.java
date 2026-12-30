package edu.wfust.learning.platform.search;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 轻量级无锁原子状态机熔断器（CLOSED / OPEN / HALF_OPEN），
 * 用于在 Elasticsearch 宕机或不可达时快速熔断并直降 MySQL，避免每次搜索硬等 TCP 超时。
 */
public final class ElasticsearchCircuitBreaker {
    public enum State { CLOSED, OPEN, HALF_OPEN }

    private final int failureThreshold;
    private final Duration openDuration;
    private final Clock clock;
    private final AtomicReference<State> state = new AtomicReference<>(State.CLOSED);
    private final AtomicInteger consecutiveFailures = new AtomicInteger(0);
    private final AtomicReference<Instant> openedAt = new AtomicReference<>(null);

    public ElasticsearchCircuitBreaker(int failureThreshold, Duration openDuration) {
        this(failureThreshold, openDuration, Clock.systemUTC());
    }

    public ElasticsearchCircuitBreaker(int failureThreshold, Duration openDuration, Clock clock) {
        this.failureThreshold = Math.max(1, failureThreshold);
        this.openDuration = (openDuration == null || openDuration.isZero() || openDuration.isNegative())
                ? Duration.ofSeconds(30)
                : openDuration;
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    public boolean allowRequest() {
        State current = state.get();
        if (current == State.CLOSED) {
            return true;
        }
        if (current == State.HALF_OPEN) {
            return false;
        }
        Instant since = openedAt.get();
        if (since != null && Duration.between(since, Instant.now(clock)).compareTo(openDuration) >= 0) {
            // 冷却期已过，原子竞争放行单次探活请求进入 HALF_OPEN
            return state.compareAndSet(State.OPEN, State.HALF_OPEN);
        }
        return false;
    }

    public void recordSuccess() {
        consecutiveFailures.set(0);
        openedAt.set(null);
        state.set(State.CLOSED);
    }

    public void recordFailure() {
        if (state.get() == State.HALF_OPEN) {
            openCircuit();
            return;
        }
        if (consecutiveFailures.incrementAndGet() >= failureThreshold) {
            openCircuit();
        }
    }

    public State state() {
        return state.get();
    }

    public String stateName() {
        return state.get().name();
    }

    public int consecutiveFailures() {
        return consecutiveFailures.get();
    }

    private void openCircuit() {
        openedAt.set(Instant.now(clock));
        state.set(State.OPEN);
    }
}
