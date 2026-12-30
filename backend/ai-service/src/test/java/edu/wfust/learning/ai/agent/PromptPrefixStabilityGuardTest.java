package edu.wfust.learning.ai.agent;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PromptPrefixStabilityGuardTest {

    @Test
    void detectsDynamicTimestampsAndComputesOrderIndependentHash() {
        assertThat(PromptPrefixStabilityGuard.isStaticPrefixPure("你是课程知识图谱智能助教。")).isTrue();
        assertThat(PromptPrefixStabilityGuard.isStaticPrefixPure("当前时间 2026-12-30T20:00")).isFalse();
        assertThat(PromptPrefixStabilityGuard.isStaticPrefixPure("会话 123e4567-e89b-12d3-a456-426614174000")).isFalse();

        String h1 = PromptPrefixStabilityGuard.computeStablePrefixHash("固定前缀", List.of("tool_b", "tool_a"));
        String h2 = PromptPrefixStabilityGuard.computeStablePrefixHash("固定前缀", List.of("tool_a", "tool_b"));
        String h3 = PromptPrefixStabilityGuard.computeStablePrefixHash("变化前缀", List.of("tool_a", "tool_b"));

        assertThat(h1).hasSize(16).isEqualTo(h2).isNotEqualTo(h3);
    }

    @Test
    void observabilityStoreComputesTtftPercentilesAndExposesInSummary() {
        var store = new AgentObservabilityStore();
        store.recordTtftMs(120);
        store.recordTtftMs(240);
        store.recordTtftMs(360);
        store.recordTtftMs(1800);

        assertThat(store.ttftP50Ms()).isEqualTo(240L);
        assertThat(store.ttftP95Ms()).isEqualTo(1800L);

        var summary = store.getOverview(10).summary();
        assertThat(summary.ttftP50Ms()).isEqualTo(240L);
        assertThat(summary.ttftP95Ms()).isEqualTo(1800L);
    }
}
