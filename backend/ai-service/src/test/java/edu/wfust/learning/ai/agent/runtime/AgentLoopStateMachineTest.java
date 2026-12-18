package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.runtime.AgentLoopStateMachine.AgentLoopTransition;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentLoopStateMachineTest {

    @Test
    void enforcesValidLifecycleTransitionsAndBlocksTerminalBackjumps() {
        Clock fixedClock = Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC);
        AgentLoopStateMachine sm = new AgentLoopStateMachine(fixedClock);
        assertThat(sm.currentState()).isEqualTo(AgentLoopState.CREATED);

        // CREATED -> OBSERVING 非法跳转
        assertThatThrownBy(() -> sm.transition(AgentLoopState.OBSERVING, null, null, 0, 0L, "invalid", false))
                .isInstanceOf(IllegalStateException.class);

        sm.transition(AgentLoopState.ROUTING, null, null, 10, 5L, "routed", false);
        sm.transition(AgentLoopState.PLANNING, null, null, 20, 12L, "planned", false);
        AgentLoopTransition r1 = sm.transition(AgentLoopState.REASONING, null, null, 100, 30L, "step 1", false);
        assertThat(r1.stepIndex()).isEqualTo(1);
        sm.transition(AgentLoopState.ACTING, null, "retrieve_course_knowledge_graph", 150, 40L, "act", false);
        sm.transition(AgentLoopState.OBSERVING, null, "retrieve_course_knowledge_graph", 200, 55L, "obs", true);
        AgentLoopTransition r2 = sm.transition(AgentLoopState.REASONING, null, null, 260, 60L, "step 2", false);
        assertThat(r2.stepIndex()).isEqualTo(2);

        AgentLoopTransition converged = sm.transition(
                AgentLoopState.CONVERGED, AgentStopReason.FINAL_ANSWER, null, 320, 120L, "done", false);
        assertThat(converged.stopCategory()).isEqualTo(AgentStopCategory.NORMAL_CONVERGED);
        assertThat(sm.isHalted()).isTrue();

        // 终态严禁任何回跳，tryTransition 幂等返回 null
        assertThatThrownBy(() -> sm.transition(AgentLoopState.REASONING, null, null, 0, 0L, "backjump", false))
                .isInstanceOf(IllegalStateException.class);
        assertThat(sm.tryTransition(AgentLoopState.CANCELLED, AgentStopReason.CLIENT_DISCONNECTED, null, 0, 0L, "ignored", false))
                .isNull();
        assertThat(sm.currentState()).isEqualTo(AgentLoopState.CONVERGED);
        assertThat(sm.history()).hasSize(7);
    }

    @Test
    void categorizesStopConditionsResumabilityAndScrubsLoopStatePayload() {
        assertThat(AgentLoopState.CONVERGED.isResumableState()).isFalse();
        assertThat(AgentLoopState.PAUSED_FOR_HITL.isResumableState()).isTrue();
        assertThat(AgentLoopState.PAUSED_FOR_STEER.isResumableState()).isTrue();
        assertThat(AgentLoopState.STOPPED_BY_BUDGET.isResumableState()).isTrue();
        assertThat(AgentLoopState.STOPPED_BY_ERROR.isResumableState()).isTrue();
        assertThat(AgentLoopState.CANCELLED.isResumableState()).isTrue();

        assertThat(AgentStopReason.MAX_STEPS_EXCEEDED.category()).isEqualTo(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT);
        assertThat(AgentStopReason.TIME_BUDGET_EXCEEDED.category()).isEqualTo(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT);
        assertThat(AgentStopReason.TOKEN_BUDGET_EXCEEDED.category()).isEqualTo(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT);
        assertThat(AgentStopReason.LOOP_DETECTED.category()).isEqualTo(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT);
        assertThat(AgentStopReason.TOOL_CIRCUIT_OPEN.category()).isEqualTo(AgentStopCategory.SAFETY_OR_BUDGET_LIMIT);
        assertThat(AgentStopReason.HITL_CONFIRMATION_REQUIRED.category()).isEqualTo(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT);
        assertThat(AgentStopReason.USER_STEER_ABORT.category()).isEqualTo(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT);
        assertThat(AgentStopReason.CLIENT_DISCONNECTED.category()).isEqualTo(AgentStopCategory.EXTERNAL_OR_HUMAN_INTERRUPT);
        assertThat(AgentStopReason.KNOWLEDGE_UNAVAILABLE.category()).isEqualTo(AgentStopCategory.SYSTEM_ERROR);

        List<Map<String, Object>> emitted = new ArrayList<>();
        StudentRequestContext ctx = new StudentRequestContext(
                "101", "Bearer t", "tr-1", "s1", false, Duration.ofSeconds(30),
                (eventName, payload) -> {
                    if ("loop_state".equals(eventName)) {
                        emitted.add(payload);
                    }
                });
        ctx.transitionLoopState(
                AgentLoopState.ROUTING,
                null,
                null,
                10L,
                "[GROUNDED_ANSWER_V3] [RANKED] \"answer_json\":\"B\" 路由至图谱核查",
                false
        );
        assertThat(emitted).hasSize(1);
        assertThat(emitted.getFirst().get("runId")).isEqualTo(ctx.runId());
        assertThat(String.valueOf(emitted.getFirst().get("summary")))
                .doesNotContain("[GROUNDED_ANSWER_V3]")
                .doesNotContain("[RANKED]")
                .doesNotContain("\"B\"");
    }
}
