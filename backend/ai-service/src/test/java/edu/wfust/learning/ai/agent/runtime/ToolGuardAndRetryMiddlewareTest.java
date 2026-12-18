package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ToolGuardAndRetryMiddlewareTest {

    @Test
    void preValidationRejectsInvalidParamsAndClosesToolCallIdPairingInAgentState() {
        AgentScopeProperties props = new AgentScopeProperties();
        AgentObservabilityStore obs = new AgentObservabilityStore();
        ToolGuardAndRetryMiddleware guard = new ToolGuardAndRetryMiddleware(props, obs);

        StudentRequestContext reqCtx = new StudentRequestContext(
                "101", "Bearer x", "tr-v", "s-v", false, Duration.ofSeconds(30), null);
        reqCtx.setToolGuardEnabled(true);

        ToolUseBlock invalidFlashcard = new ToolUseBlock(
                "call-bad-id", "propose_create_flashcard", Map.of("knowledge_point_id", -3));
        ToolUseBlock invalidFile = new ToolUseBlock(
                "call-bad-file", "workspace_write_file", Map.of("filename", "../../app.yml", "content", "abc"));

        AgentState state = AgentState.builder().sessionId("s-v").userId("101").build();
        state.contextMutable().add(AssistantMessage.builder()
                .content(List.of(invalidFlashcard, invalidFile))
                .build());
        RuntimeContext rc = RuntimeContext.builder()
                .userId("101")
                .sessionId("s-v")
                .agentState(state)
                .put(StudentRequestContext.class, reqCtx)
                .build();

        AtomicBoolean downstreamCalled = new AtomicBoolean(false);
        List<AgentEvent> events = guard.onActing(
                null,
                rc,
                new ActingInput(List.of(invalidFlashcard, invalidFile)),
                in -> {
                    downstreamCalled.set(true);
                    return Flux.empty();
                }
        ).collectList().block();

        assertThat(downstreamCalled.get()).isFalse();
        assertThat(events).isNotNull();
        List<ToolResultEndEvent> ends = events.stream()
                .filter(ToolResultEndEvent.class::isInstance)
                .map(ToolResultEndEvent.class::cast)
                .toList();
        assertThat(ends).hasSize(2);
        assertThat(ends).allSatisfy(e -> assertThat(e.getState()).isEqualTo(ToolResultState.ERROR));

        // AgentState 中 ToolUseBlock 变为 FINISHED 且补齐配对 ToolResultMessage(ERROR)
        List<Msg> msgs = state.getContext();
        List<ToolUseBlock> storedUses = msgs.getFirst().getContentBlocks(ToolUseBlock.class);
        assertThat(storedUses).allSatisfy(u -> assertThat(u.getState()).isEqualTo(ToolCallState.FINISHED));
        assertThat(msgs.getLast()).isInstanceOf(ToolResultMessage.class);
        List<ToolResultBlock> errResults = msgs.getLast().getContentBlocks(ToolResultBlock.class);
        assertThat(errResults).extracting(ToolResultBlock::getId).containsExactly("call-bad-id", "call-bad-file");
        assertThat(errResults).allSatisfy(r -> assertThat(r.getState()).isEqualTo(ToolResultState.ERROR));

        OverviewResponse overview = obs.getOverview(10);
        assertThat(overview.runtimeResilience().toolGovernance().preValidationRejects()).isEqualTo(2L);
        assertThat(overview.runtimeResilience().toolGovernance().validationErrors()).isEqualTo(2L);
    }

    @Test
    void detectsIdenticalRepeatedCallsRegardlessOfKeyOrder() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getRuntime().setMaxIdenticalToolCalls(2);
        AgentObservabilityStore obs = new AgentObservabilityStore();
        ToolGuardAndRetryMiddleware guard = new ToolGuardAndRetryMiddleware(props, obs);

        StudentRequestContext reqCtx = new StudentRequestContext(
                "101", "Bearer x", "tr-loop", "s-loop", false, Duration.ofSeconds(30), null);
        RuntimeContext rc = RuntimeContext.builder()
                .userId("101")
                .sessionId("s-loop")
                .agentState(AgentState.builder().sessionId("s-loop").userId("101").build())
                .put(StudentRequestContext.class, reqCtx)
                .build();

        AtomicInteger downstreamExecutions = new AtomicInteger(0);
        for (int i = 1; i <= 3; i++) {
            Map<String, Object> args = (i % 2 == 1)
                    ? Map.of("query", "黑盒测试", "entities", "")
                    : Map.of("entities", "", "query", "黑盒测试");
            ToolUseBlock call = new ToolUseBlock("call-" + i, "retrieve_course_knowledge_graph", args);
            guard.onActing(null, rc, new ActingInput(List.of(call)), in -> {
                downstreamExecutions.incrementAndGet();
                return Flux.just(new ToolResultEndEvent("r", call.getId(), call.getName(), ToolResultState.SUCCESS));
            }).collectList().block();
        }

        assertThat(downstreamExecutions.get()).isEqualTo(2);
        assertThat(reqCtx.isLoopDetected()).isTrue();
        assertThat(obs.getOverview(10).runtimeResilience().toolGovernance().loopDetections()).isEqualTo(1L);
    }

    @Test
    void enforcesThreeWayErrorClassificationRetryPolicyAndCircuitBreaker() {
        AgentObservabilityStore obs = new AgentObservabilityStore();
        AtomicInteger sleepCalls = new AtomicInteger(0);
        ToolRetryExecutor executor = new ToolRetryExecutor(
                2, 50L, 3, millis -> sleepCalls.incrementAndGet(), new Random(1L), obs);

        StudentRequestContext reqCtx = new StudentRequestContext(
                "101", "Bearer x", "tr-r", "s-r", false, Duration.ofSeconds(30), null);
        reqCtx.setToolGuardEnabled(true);
        reqCtx.setObservabilityStore(obs);

        // 1. 只读幂等工具遇瞬时 502 自动重试并恢复成功
        AtomicInteger attempts = new AtomicInteger(0);
        String ok = executor.executeGuarded("get_student_mastery_map", reqCtx, () -> {
            if (attempts.incrementAndGet() <= 2) {
                throw new HttpServerErrorException(HttpStatus.BAD_GATEWAY, "temporary 502");
            }
            return "mastery-ok";
        });
        assertThat(ok).isEqualTo("mastery-ok");
        assertThat(attempts.get()).isEqualTo(3);
        assertThat(sleepCalls.get()).isEqualTo(2);
        assertThat(reqCtx.isToolCircuitOpen()).isFalse();

        // 2. 写工具严格 0 重试
        AtomicInteger writeAttempts = new AtomicInteger(0);
        assertThatThrownBy(() -> executor.executeGuarded("workspace_write_file", reqCtx, () -> {
            writeAttempts.incrementAndGet();
            throw new HttpServerErrorException(HttpStatus.SERVICE_UNAVAILABLE, "transient");
        })).isInstanceOf(ClassifiedToolException.class)
                .satisfies(e -> assertThat(((ClassifiedToolException) e).category()).isEqualTo(ToolErrorCategory.TRANSIENT));
        assertThat(writeAttempts.get()).isEqualTo(1);

        // 3. KnowledgeServiceUnavailableException 0 重试原样透出
        AtomicInteger graphAttempts = new AtomicInteger(0);
        assertThatThrownBy(() -> executor.executeGuarded("retrieve_course_knowledge_graph", reqCtx, () -> {
            graphAttempts.incrementAndGet();
            throw new KnowledgeServiceUnavailableException("python bridge down", null);
        })).isInstanceOf(KnowledgeServiceUnavailableException.class);
        assertThat(graphAttempts.get()).isEqualTo(1);

        // 4. 400 VALIDATION 不重试且不误触发熔断
        for (int i = 0; i < 4; i++) {
            assertThatThrownBy(() -> executor.executeGuarded("get_prerequisite_path", reqCtx, () -> {
                throw new HttpClientErrorException(HttpStatus.NOT_FOUND, "not found");
            })).isInstanceOf(ClassifiedToolException.class)
                    .satisfies(e -> assertThat(((ClassifiedToolException) e).category()).isEqualTo(ToolErrorCategory.VALIDATION));
        }
        assertThat(reqCtx.isToolCircuitOpen()).isFalse();

        // 5. 连续 403/500 致命故障到达阈值 3 触发熔断（重置前序失败计数后精确验证 3 次即熔断，第 4 次被短路）
        reqCtx.resetConsecutiveToolFailures();
        for (int i = 0; i < 3; i++) {
            assertThatThrownBy(() -> executor.executeGuarded("get_wrong_book_summary", reqCtx, () -> {
                throw new HttpClientErrorException(HttpStatus.FORBIDDEN, "forbidden");
            })).isInstanceOf(ClassifiedToolException.class);
        }
        assertThat(reqCtx.isToolCircuitOpen()).isTrue();
        assertThatThrownBy(() -> executor.executeGuarded("get_wrong_book_summary", reqCtx, () -> "skipped"))
                .isInstanceOf(ClassifiedToolException.class)
                .satisfies(e -> assertThat(((ClassifiedToolException) e).errorCode()).isEqualTo("TOOL_CIRCUIT_OPEN"));
        var governance = obs.getOverview(10).runtimeResilience().toolGovernance();
        assertThat(governance.retryAttempts()).isEqualTo(2L);
        assertThat(governance.retrySuccesses()).isEqualTo(1L);
        assertThat(governance.circuitBreaks()).isEqualTo(1L);
        assertThat(governance.validationErrors()).isGreaterThanOrEqualTo(4L);
        assertThat(governance.fatalErrors()).isGreaterThanOrEqualTo(3L);
    }
}
