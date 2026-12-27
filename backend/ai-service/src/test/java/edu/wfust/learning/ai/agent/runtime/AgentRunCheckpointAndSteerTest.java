package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.AiExceptionHandler;
import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.TutorAgentOrchestrator;
import edu.wfust.learning.ai.agent.TutorAgentOrchestrator.PreparedResume;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.AgentLoopStoppedException;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.ResumeRequest;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerAction;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerDirective;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerReceipt;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerRequest;
import edu.wfust.learning.ai.agent.runtime.DistributedSessionLeaseManager.LeaseHandle;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.state.AgentState;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AgentRunCheckpointAndSteerTest {

    @Test
    void persistsSanitizedCheckpointsBoundedWithSingleKeyAclRedisOnly() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getRuntime().setMaxCheckpointsPerRun(3);

        Map<String, String> redisKV = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        doAnswer(inv -> {
            redisKV.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.get(anyString())).thenAnswer(inv -> redisKV.get(inv.getArgument(0)));
        when(redis.delete(anyString())).thenAnswer(inv -> redisKV.remove(inv.getArgument(0)) != null);

        BoundedInMemoryAgentRunCheckpointStore fallback = new BoundedInMemoryAgentRunCheckpointStore(32, Clock.systemUTC());
        AclSafeRedisAgentRunCheckpointStore store = new AclSafeRedisAgentRunCheckpointStore(redis, props, fallback);

        String runId = "run_ckptAclTest01";
        store.saveRunMetadata(new RunMetadataEnvelope(
                runId, "101", "s1", "[GROUNDED_ANSWER_V3] 请解释白盒测试 \"answer_json\":\"SECRET_ANS\"",
                false, "CONCEPT_QA", AgentLoopState.REASONING, null, 1, 0, false, false,
                "2026-12-18T10:00:00Z", 0L), Duration.ofHours(1));

        for (int step = 1; step <= 4; step++) {
            AgentState state = AgentState.builder().userId("101").sessionId("s1").curIter(step).build();
            state.contextMutable().add(UserMessage.builder().textContent("问题 " + step + " \"answer_json\":\"SECRET_A\"").build());
            CheckpointEnvelope env = new CheckpointEnvelope(
                    runId, "101", "s1", "question", false, "CONCEPT_QA",
                    step, AgentLoopState.OBSERVING, null, state.toJson(),
                    "[EVIDENCE_SELECTION_V1] [RANKED] 摘要 " + step, List.of("off-1-abcd1234"),
                    List.of(), "\"answer_json\":\"SECRET_ANS\" 部分输出 " + step, null,
                    "2026-12-18T10:00:0" + step + "Z", 0L);
            store.saveCheckpoint(env, env.toSummary(100 * step, 20L, "步 " + step), Duration.ofHours(1), 3);
        }

        // maxCheckpointsPerRun=3，step=1 应被精准 DEL 淘汰，仅保留 step 2/3/4
        verify(redis).delete("slp:as:ckpt:" + runId + ":1");
        assertThat(store.listCheckpointSummaries(runId)).extracting(CheckpointSummary::stepIndex)
                .containsExactly(2, 3, 4);

        CheckpointEnvelope latest = store.loadLatestCheckpoint(runId).orElseThrow();
        assertThat(latest.stepIndex()).isEqualTo(4);
        assertThat(latest.warmSummary()).doesNotContain("[EVIDENCE_SELECTION_V1]").doesNotContain("[RANKED]");
        assertThat(latest.partialAnswerSnapshot()).doesNotContain("SECRET_ANS");
        assertThat(latest.sanitizedAgentStateJson()).doesNotContain("SECRET_A");
        assertThat(redisKV.get("slp:as:run:" + runId))
                .doesNotContain("[GROUNDED_ANSWER_V3]")
                .doesNotContain("SECRET_ANS");

        // 严禁调用任何禁用 Redis 命令
        verify(redis, never()).opsForList();
        verify(redis, never()).opsForHash();
        verify(redis, never()).opsForSet();
        verify(redis, never()).opsForZSet();
        verify(redis, never()).hasKey(anyString());
        verify(redis, never()).keys(anyString());
        verify(valueOps, never()).multiGet(any());
        verify(valueOps, never()).increment(anyString());
    }

    @Test
    void enforcesSteeringSequenceOwnershipLifecycleAndRuntimeInjection() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        Map<String, String> kv = new ConcurrentHashMap<>();
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        doAnswer(inv -> {
            kv.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(valueOps).set(anyString(), anyString(), any(Duration.class));
        when(valueOps.get(anyString())).thenAnswer(inv -> kv.get(inv.getArgument(0)));

        BoundedInMemoryAgentRunCheckpointStore ckptStore = new BoundedInMemoryAgentRunCheckpointStore(32, Clock.systemUTC());
        ActiveRunRegistry registry = new ActiveRunRegistry();
        AgentObservabilityStore obs = new AgentObservabilityStore();
        MidRunSteeringCoordinator coordinator = new MidRunSteeringCoordinator(
                redis, props, ckptStore, registry, obs, Clock.fixed(Instant.parse("2026-12-18T10:00:00Z"), ZoneOffset.UTC));

        String runId = "run_steerTest001";
        // 不存在返回 404
        assertThatThrownBy(() -> coordinator.submitSteer(runId, "101", new SteerRequest(SteerAction.APPEND, "补充举例")))
                .isInstanceOf(AiFailure.class)
                .satisfies(e -> assertThat(((AiFailure) e).status()).isEqualTo(HttpStatus.NOT_FOUND));

        StudentRequestContext reqCtx = new StudentRequestContext(
                "101", "Bearer x", "tr-s", "sess-s", false, Duration.ofSeconds(30), null,
                runId, "解释黑盒测试", AgentLoopState.REASONING, 0);
        AtomicBoolean cancelled = new AtomicBoolean(false);
        registry.register(runId, "101", reqCtx, () -> cancelled.set(true));

        // 跨学生干预返回 403
        assertThatThrownBy(() -> coordinator.submitSteer(runId, "202", new SteerRequest(SteerAction.APPEND, "劫持")))
                .isInstanceOf(AiFailure.class)
                .satisfies(e -> assertThat(((AiFailure) e).status()).isEqualTo(HttpStatus.FORBIDDEN));

        SteerReceipt r1 = coordinator.submitSteer(runId, "101", new SteerRequest(SteerAction.APPEND, "补一个等价类例子"));
        SteerReceipt r2 = coordinator.submitSteer(runId, "101", new SteerRequest(SteerAction.REDIRECT, "改为先用表格对比"));
        assertThat(r1.steerSeq()).isEqualTo(1L);
        assertThat(r2.steerSeq()).isEqualTo(2L);
        assertThat(kv.get("slp:as:steer:" + runId)).contains("补一个等价类例子").contains("改为先用表格对比");

        // 严格单键 JSON 操作，绝无 RPUSH / LPOP
        verify(redis, never()).opsForList();
        verify(valueOps, never()).multiGet(any());

        // AgentLoopRuntimeMiddleware.onReasoning 消费并注入 <user_steering_update>
        AgentLoopRuntimeMiddleware runtimeMw = new AgentLoopRuntimeMiddleware(props, ckptStore, coordinator, obs);
        AgentState state = AgentState.builder().userId("101").sessionId("sess-s").build();
        RuntimeContext rc = RuntimeContext.builder()
                .userId("101").sessionId("sess-s").agentState(state).put(StudentRequestContext.class, reqCtx).build();

        AtomicReference<ReasoningInput> seenInput = new AtomicReference<>();
        runtimeMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("解释黑盒测试").build()),
                List.of(),
                GenerateOptions.builder().build()),
                in -> {
                    seenInput.set(in);
                    return Flux.just(new AgentResultEvent(
                            AssistantMessage.builder().content(List.of(TextBlock.builder().text("中间草稿").build())).build()));
                }).collectList().block();

        assertThat(seenInput.get().messages()).hasSize(2);
        Msg injected = seenInput.get().messages().getLast();
        assertThat(injected.getRole()).isEqualTo(MsgRole.USER);
        assertThat(injected.getTextContent()).contains("<user_steering_update>").contains("改为先用表格对比");

        // 消费后再次 APPEND，seq 保持单调递增到 3
        SteerReceipt r3 = coordinator.submitSteer(runId, "101", new SteerRequest(SteerAction.ABORT, ""));
        assertThat(r3.steerSeq()).isEqualTo(3L);
        assertThat(r3.appliedImmediately()).isTrue();
        assertThat(cancelled.get()).isTrue();
        assertThat(reqCtx.isSteerAbortRequested()).isTrue();

        // 注销并落盘终态后，再 submitSteer 返回 409
        registry.unregister(runId);
        ckptStore.saveRunMetadata(new RunMetadataEnvelope(
                runId, "101", "sess-s", "q", false, "CONCEPT_QA",
                AgentLoopState.CONVERGED, AgentStopReason.FINAL_ANSWER, 2, 1, false, true,
                "2026-12-18T10:01:00Z", 0L), Duration.ofHours(1));
        assertThatThrownBy(() -> coordinator.submitSteer(runId, "101", new SteerRequest(SteerAction.APPEND, "晚了")))
                .isInstanceOf(AiFailure.class)
                .satisfies(e -> assertThat(((AiFailure) e).status()).isEqualTo(HttpStatus.CONFLICT));
    }

    @Test
    void supportsResumeStepBudgetOffsetAndPreventsWrongLeaseDeletion() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getRuntime().setMaxLoopSteps(2);

        BoundedInMemoryAgentRunCheckpointStore ckptStore = new BoundedInMemoryAgentRunCheckpointStore(16, Clock.systemUTC());
        AgentObservabilityStore obs = new AgentObservabilityStore();
        AgentLoopRuntimeMiddleware runtimeMw = new AgentLoopRuntimeMiddleware(props, ckptStore, null, obs);

        // 断点从 stepIndex = 6 续跑：因为 initialStepIndex=6，stepsSinceStart = 0 < maxLoopSteps(2)，绝不会刚恢复就误触步数上限
        StudentRequestContext resumeCtx = new StudentRequestContext(
                "101", "Bearer x", "tr-res", "s-res", false, Duration.ofSeconds(30), null,
                "run_resume001", "继续讲完", AgentLoopState.PAUSED_FOR_STEER, 6);
        AgentState state = AgentState.builder().userId("101").sessionId("s-res").build();
        RuntimeContext rc = RuntimeContext.builder()
                .userId("101").sessionId("s-res").agentState(state).put(StudentRequestContext.class, resumeCtx).build();

        runtimeMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("继续").build()), List.of(), GenerateOptions.builder().build()),
                in -> Flux.empty()).collectList().block();
        assertThat(resumeCtx.stateMachine().currentStepIndex()).isEqualTo(7);

        // 真实循环经过 onActing -> OBSERVING 后进入下一步 REASONING (stepIndex=8)
        runtimeMw.onActing(null, rc, new io.agentscope.core.middleware.ActingInput(List.of()), in -> Flux.empty())
                .collectList().block();

        runtimeMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("下一步").build()), List.of(), GenerateOptions.builder().build()),
                in -> Flux.empty()).collectList().block();
        assertThat(resumeCtx.stateMachine().currentStepIndex()).isEqualTo(8);

        // 第 3 次（stepsSinceStart == 2 >= maxLoopSteps）触发安全停止并落盘
        assertThatThrownBy(() -> runtimeMw.onReasoning(null, rc, new ReasoningInput(
                List.of(UserMessage.builder().textContent("超步数").build()), List.of(), GenerateOptions.builder().build()),
                in -> Flux.empty()).collectList().block())
                .isInstanceOf(AgentLoopStoppedException.class)
                .satisfies(ex -> {
                    AgentLoopStoppedException s = (AgentLoopStoppedException) ex;
                    assertThat(s.stopReason()).isEqualTo(AgentStopReason.MAX_STEPS_EXCEEDED);
                    assertThat(s.targetState()).isEqualTo(AgentLoopState.STOPPED_BY_BUDGET);
                });

        // 租约 ownerToken 防误删校验：旧节点 releaseLease 若检测到 Redis value 已变更，绝不调用 DEL
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.setIfAbsent(anyString(), anyString(), any(Duration.class))).thenReturn(true);
        DistributedSessionLeaseManager leaseMgr = new DistributedSessionLeaseManager(redis, props);
        LeaseHandle handle = leaseMgr.acquireRunResumeLease("run_resume001", "101");
        assertThat(handle).isNotNull();

        when(valueOps.get(handle.key())).thenReturn("101:newerOwnerToken999");
        assertThat(leaseMgr.renewLease(handle)).isFalse();
        leaseMgr.releaseLease(handle);
        verify(redis, never()).delete(handle.key());
    }

    @Test
    void runControllerEnforcesCrossStudent403AndConcurrentResumeConflict409() throws Exception {
        BoundedInMemoryAgentRunCheckpointStore ckptStore = new BoundedInMemoryAgentRunCheckpointStore(16, Clock.systemUTC());
        String runId = "run_ctrlTest001";
        ckptStore.saveRunMetadata(new RunMetadataEnvelope(
                runId, "101", "sess-ctrl", "问题", false, "CONCEPT_QA",
                AgentLoopState.PAUSED_FOR_STEER, AgentStopReason.USER_STEER_ABORT, 1, 1, true, false,
                "2026-12-18T10:00:00Z", 0L), Duration.ofHours(1));
        CheckpointEnvelope ckpt = new CheckpointEnvelope(
                runId, "101", "sess-ctrl", "问题", false, "CONCEPT_QA",
                1, AgentLoopState.PAUSED_FOR_STEER, AgentStopReason.USER_STEER_ABORT,
                null, "摘要", List.of(), List.of(), "部分回答", null, "2026-12-18T10:00:00Z", 0L);
        ckptStore.saveCheckpoint(ckpt, ckpt.toSummary(50, 20L, "已暂停"), Duration.ofHours(1), 8);

        TutorAgentOrchestrator mockOrch = mock(TutorAgentOrchestrator.class);
        when(mockOrch.prepareResume(anyString(), anyString(), any(ResumeRequest.class)))
                .thenThrow(new AiFailure(HttpStatus.CONFLICT, "RUN_RESUME_CONFLICT", "并发续跑冲突", true));

        AgentRunController controller = new AgentRunController(null, ckptStore, mockOrch, null, null, null);
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new AiExceptionHandler())
                .build();

        // 跨学生查询快照 -> 403
        mvc.perform(get("/api/ai/runs/{runId}/checkpoints", runId)
                        .principal(new TestingAuthenticationToken("202", "N/A", "ROLE_STUDENT")))
                .andExpect(status().isForbidden());

        // 本人查询快照 -> 200
        mvc.perform(get("/api/ai/runs/{runId}/checkpoints", runId)
                        .principal(new TestingAuthenticationToken("101", "N/A", "ROLE_STUDENT")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.resumable").value(true))
                .andExpect(jsonPath("$.checkpoints[0].stepIndex").value(1));

        // 并发续跑锁冲突 -> 409
        mvc.perform(post("/api/ai/runs/{runId}/resume", runId)
                        .principal(new TestingAuthenticationToken("101", "N/A", "ROLE_STUDENT"))
                        .contentType("application/json")
                        .content("{}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("RUN_RESUME_CONFLICT"));
    }

    @Test
    void resumeAbortsImmediatelyWithoutStartingStreamWhenFirstStatusSendFails() throws Exception {
        String runId = "run_io_fail_1";
        RunMetadataEnvelope meta = new RunMetadataEnvelope(
                runId, "101", "sess-io", "问题", false, "CONCEPT_QA",
                AgentLoopState.PAUSED_FOR_STEER, AgentStopReason.USER_STEER_ABORT, 1, 1, true, false,
                "2026-12-18T10:00:00Z", 0L);
        CheckpointEnvelope ckpt = new CheckpointEnvelope(
                runId, "101", "sess-io", "问题", false, "CONCEPT_QA",
                1, AgentLoopState.PAUSED_FOR_STEER, AgentStopReason.USER_STEER_ABORT,
                null, "摘要", List.of(), List.of(), "部分回答", null, "2026-12-18T10:00:00Z", 0L);
        PreparedResume prepared = new PreparedResume(meta, ckpt, null, null, null, null);
        TutorAgentOrchestrator mockOrch = mock(TutorAgentOrchestrator.class);
        AgentRunController controller = new AgentRunController(null, null, mockOrch, null, null, null);

        org.springframework.web.servlet.mvc.method.annotation.SseEmitter brokenEmitter =
                mock(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class);
        doThrow(new java.io.IOException("client disconnected")).when(brokenEmitter).send(any(org.springframework.web.servlet.mvc.method.annotation.SseEmitter.SseEventBuilder.class));

        java.util.concurrent.atomic.AtomicInteger releaseCalls = new java.util.concurrent.atomic.AtomicInteger(0);
        Runnable releaseAll = () -> {
            releaseCalls.incrementAndGet();
            mockOrch.releasePreparedResume(prepared);
        };

        Class<?> sessionClass = Class.forName(AgentRunController.class.getName() + "$ResumeSseSession");
        var ctor = sessionClass.getDeclaredConstructor(
                TutorAgentOrchestrator.class, PreparedResume.class, String.class, String.class,
                String.class, Duration.class, org.springframework.web.servlet.mvc.method.annotation.SseEmitter.class,
                java.util.concurrent.ScheduledExecutorService.class, Runnable.class);
        ctor.setAccessible(true);
        Object session = ctor.newInstance(
                mockOrch, prepared, "101", null, "trace-1", Duration.ofSeconds(30),
                brokenEmitter, null, releaseAll);
        var startMethod = sessionClass.getDeclaredMethod("start");
        startMethod.setAccessible(true);
        startMethod.invoke(session);

        verify(mockOrch, never()).startResumeStream(any(), any(), any(), any(), any(), any(), any(), any(), any());
        assertThat(releaseCalls.get()).isEqualTo(1);
    }
}
