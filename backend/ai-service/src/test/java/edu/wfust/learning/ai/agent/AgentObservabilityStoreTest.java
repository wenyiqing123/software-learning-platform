package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerAction;
import edu.wfust.learning.ai.agent.runtime.ToolErrorCategory;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class AgentObservabilityStoreTest {

    @Test
    void aggregatesRunsSubAgentsToolsP95AndHitlConservationWithoutSensitiveLeaks() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        props.getObservability().setMaxRecentTraces(20);
        Clock fixed = Clock.fixed(Instant.parse("2026-12-15T06:00:00Z"), ZoneOffset.UTC);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, null, new SanitizedStudioBridge(props), fixed);

        HitlProposalView p1 = new HitlProposalView(
                "hitl_101", "8", "CREATE_LEARNING_NOTE", "保存学习笔记", "propose_create_learning_note",
                "总结数据流图", "整理易错点", Map.of(), List.of("title"),
                "PENDING", "2026-12-15T06:00:00Z", "2026-12-15T06:15:00Z", 900L, "/notes",
                null, null, null, null);
        HitlProposalView p2 = new HitlProposalView(
                "hitl_102", "8", "ADD_STUDY_PLAN_ITEM", "追加今日学习计划", "propose_add_study_plan_item",
                "复习数据流图", "安排15分钟", Map.of(), List.of("minutes"),
                "PENDING", "2026-12-15T06:00:00Z", "2026-12-15T06:15:00Z", 900L, "/study-plan",
                null, null, null, null);

        List<AgentTraceStep> steps1 = List.of(
                new AgentTraceStep("c1", "agent", "TutorCoordinator", "call_learner_context_analyst", "delegated", "success", "学情", 120L, "PARALLEL_FANOUT", "fanout-a1", 160L),
                new AgentTraceStep("c2", "agent", "TutorCoordinator", "call_graph_evidence_coach", "delegated", "success", "图谱", 160L, "PARALLEL_FANOUT", "fanout-a1", 160L),
                new AgentTraceStep("t1", "tool", "LearnerContextAnalyst", "get_student_mastery_map", "completed", "success", "掌握度", 30L),
                new AgentTraceStep("t2", "tool", "GraphEvidenceCoach", "retrieve_course_knowledge_graph", "completed", "success", "图谱", 80L),
                new AgentTraceStep("t3", "tool", "TutorCoordinator", "propose_create_learning_note", "asking", "asking", "待确认", 12L),
                new AgentTraceStep("t4", "tool", "TutorCoordinator", "workspace_write_file", "completed", "success", "写入工作区", 18L)
        );
        store.recordTutorRun("trace-1", "9", "sess-1", "TUTOR_STREAM", "agentscope-v3",
                true, 400L, 650L, "SUCCESS", steps1, List.of(p1, p2));

        store.recordTutorRun("trace-2", "9", "sess-1", "TUTOR_ASK", "agentscope-v3",
                false, 200L, 320L, "DEGRADED",
                List.of(new AgentTraceStep("t4", "tool", "GraphEvidenceCoach", "retrieve_course_knowledge_graph", "completed", "error", "离线", 150L)),
                List.of());

        store.recordFeynmanRound("trace-3", "11", "feyn-1", 1, 300L, false, false, false);
        store.recordFeynmanRound("trace-4", "11", "feyn-1", 2, 100L, true, false, false);

        // 2 个提案中 1 个批准、1 个拒绝，检查状态桶守恒与通过率
        store.recordHitlDecision("trace-5", "9", "sess-1", "CREATE_LEARNING_NOTE", "PENDING", "APPROVED", 45L);
        store.recordHitlDecision("trace-6", "9", "sess-1", "ADD_STUDY_PLAN_ITEM", "PENDING", "REJECTED", 20L);

        OverviewResponse overview = store.getOverview(10);
        assertThat(overview.runtime().agentscopeEnabled()).isTrue();
        assertThat(overview.runtime().sessionStoreMode()).isEqualTo("memory");
        assertThat(overview.runtime().studioEnabled()).isFalse();
        assertThat(overview.runtime().studioStatus()).isEqualTo("DISABLED");

        assertThat(overview.summary().totalRuns()).isEqualTo(4L);
        assertThat(overview.summary().successRuns()).isEqualTo(3L);
        assertThat(overview.summary().degradedRuns()).isEqualTo(1L);
        assertThat(overview.summary().failedRuns()).isZero();
        assertThat(overview.summary().avgDurationMs()).isEqualTo(250L);
        assertThat(overview.summary().p95DurationMs()).isEqualTo(400L);
        assertThat(overview.summary().totalEstimatedTokens()).isEqualTo(970L);
        assertThat(overview.summary().socraticRuns()).isEqualTo(1L);
        assertThat(overview.summary().socraticRatio()).isEqualTo(25.0);
        assertThat(overview.summary().feynmanRuns()).isEqualTo(2L);
        assertThat(overview.summary().feynmanConvergedCount()).isEqualTo(1L);
        assertThat(overview.summary().parallelFanoutRuns()).isEqualTo(1L);
        assertThat(overview.summary().avgFanoutWallClockMs()).isEqualTo(160L);
        assertThat(overview.summary().workspaceFileOperations()).isEqualTo(1L);

        assertThat(overview.subAgents()).extracting(AgentObservabilityModels.SubAgentStat::agentName)
                .contains("LearnerContextAnalyst", "GraphEvidenceCoach", "FeynmanDialogueAgent");

        assertThat(overview.hitl().totalProposals()).isEqualTo(2L);
        assertThat(overview.hitl().pendingCount()).isZero();
        assertThat(overview.hitl().approvedCount()).isEqualTo(1L);
        assertThat(overview.hitl().rejectedCount()).isEqualTo(1L);
        assertThat(overview.hitl().approvalRate()).isEqualTo(50.0);

        assertThat(overview.recentTraces()).hasSize(6);
        assertThat(overview.recentTraces().getFirst().traceId()).isEqualTo("trace-6");
        assertThat(overview.recentTraces().getFirst().anonSessionTag()).startsWith("STU-").doesNotContain("9");
        assertThat(overview.complianceNotice()).doesNotContain("系统提示词");
    }

    @Test
    void enforcesBoundedRecentTracesAndAclSafeRedisGetSetOnlyWithGracefulFallback() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getObservability().setMaxRecentTraces(20);
        props.getObservability().setRetentionSeconds(3600);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(null);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());

        for (int i = 0; i < 25; i++) {
            store.recordTutorRun("trace-" + i, "user-" + i, "s-" + i, "TUTOR_ASK", "agentscope-v3",
                    false, 50L + i, 100L, "SUCCESS", List.of(), List.of());
        }

        OverviewResponse bounded = store.getOverview(100);
        assertThat(bounded.recentTraces()).hasSize(20);
        assertThat(bounded.recentTraces().getFirst().traceId()).isEqualTo("trace-24");

        verify(valueOps).get("slp:as:obs:overview");
        verify(valueOps, atLeastOnce()).set(eq("slp:as:obs:overview"), anyString(), eq(Duration.ofSeconds(3600)));
        verifyNoMoreInteractions(valueOps);

        // Redis 临时异常绝不影响读取与写入
        StringRedisTemplate brokenRedis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> brokenOps = mock(ValueOperations.class);
        when(brokenRedis.opsForValue()).thenReturn(brokenOps);
        when(brokenOps.get(any())).thenThrow(new RuntimeException("NOPERM simulated"));

        AgentObservabilityStore fallbackStore = new AgentObservabilityStore(
                props, brokenRedis, new SanitizedStudioBridge(props), Clock.systemUTC());
        fallbackStore.recordTutorRun("trace-ok", "u1", "s1", "TUTOR_ASK", "agentscope-v3",
                false, 80L, 120L, "SUCCESS", List.of(), List.of());
        assertThat(fallbackStore.getOverview(10).summary().totalRuns()).isEqualTo(1L);
    }

    @Test
    void restoresLegacyOverviewJsonSnapshotWithoutNewFieldsAndTracksRuntimeResilience() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        String legacyJson = """
                {
                  "totalRuns": 7,
                  "successRuns": 6,
                  "failedRuns": 0,
                  "degradedRuns": 1,
                  "durationSumMs": 1400,
                  "totalEstimatedTokens": 2100,
                  "socraticRuns": 2,
                  "feynmanRuns": 1,
                  "feynmanConvergedCount": 1,
                  "durationSamples": [180, 220],
                  "totalProposals": 3,
                  "pendingCount": 1,
                  "approvedCount": 2,
                  "rejectedCount": 0,
                  "expiredCount": 0,
                  "failedCount": 0,
                  "subAgentInvocations": {"GraphEvidenceCoach": 4},
                  "tools": [],
                  "recentTraces": []
                }
                """;
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(legacyJson);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());
        AgentBulkheadDispatcher bulkhead = new AgentBulkheadDispatcher(props);
        try {
            store.setBulkheadDispatcher(bulkhead);
            OverviewResponse restored = store.getOverview(10);
            assertThat(restored.summary().totalRuns()).isEqualTo(7L);
            assertThat(restored.summary().socraticRuns()).isEqualTo(2L);
            assertThat(restored.runtimeResilience()).isNotNull();
            assertThat(restored.runtimeResilience().bulkheads()).hasSize(4);

            store.recordPreValidationReject();
            store.recordToolErrorCategory(ToolErrorCategory.TRANSIENT);
            store.recordToolRetryAttempt();
            store.recordToolRetrySuccess();
            store.recordLoopDetection();
            store.recordCircuitBreak();
            store.recordOffloadWrite(2048);
            store.recordOffloadRead();
            store.recordCheckpointSave();
            store.recordSteer(SteerAction.APPEND);
            store.recordSteer(SteerAction.REDIRECT);
            store.recordSteer(SteerAction.ABORT);
            store.recordResumeAttempt();
            store.recordResumeSuccess();
            store.recordTutorRun("trace-resilience", "9", "sess-r", "TUTOR_ASK", "agentscope-v3",
                    false, 95L, 210L, "SUCCESS", List.of(), List.of(), null, null,
                    "run_obs_99", "FINAL_ANSWER");

            OverviewResponse updated = store.getOverview(10);
            var res = updated.runtimeResilience();
            assertThat(res.toolGovernance().preValidationRejects()).isEqualTo(1L);
            assertThat(res.toolGovernance().transientErrors()).isEqualTo(1L);
            assertThat(res.toolGovernance().retryAttempts()).isEqualTo(1L);
            assertThat(res.toolGovernance().retrySuccesses()).isEqualTo(1L);
            assertThat(res.toolGovernance().loopDetections()).isEqualTo(1L);
            assertThat(res.toolGovernance().circuitBreaks()).isEqualTo(1L);
            assertThat(res.contextOffload().offloadCount()).isEqualTo(1L);
            assertThat(res.contextOffload().offloadReadCount()).isEqualTo(1L);
            assertThat(res.contextOffload().totalOffloadedChars()).isEqualTo(2048L);
            assertThat(res.checkpointAndSteer().checkpointSaves()).isEqualTo(1L);
            assertThat(res.checkpointAndSteer().steerAppendCount()).isEqualTo(1L);
            assertThat(res.checkpointAndSteer().steerRedirectCount()).isEqualTo(1L);
            assertThat(res.checkpointAndSteer().steerAbortCount()).isEqualTo(1L);
            assertThat(res.checkpointAndSteer().resumeAttempts()).isEqualTo(1L);
            assertThat(res.checkpointAndSteer().resumeSuccesses()).isEqualTo(1L);
            assertThat(res.stopReasons().get("FINAL_ANSWER")).isEqualTo(1L);
            assertThat(updated.recentTraces().getFirst().runId()).isEqualTo("run_obs_99");
            assertThat(updated.recentTraces().getFirst().stopReason()).isEqualTo("FINAL_ANSWER");
        } finally {
            bulkhead.destroy();
        }
    }

    @Test
    void aggregatesFaithfulnessMetricsAndMetacognitiveTransitionsFromLegacySnapshot() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        String legacyJson = """
                {
                  "totalRuns": 2,
                  "successRuns": 2,
                  "failedRuns": 0,
                  "degradedRuns": 0,
                  "durationSumMs": 400,
                  "totalEstimatedTokens": 600,
                  "socraticRuns": 1,
                  "scaffoldPlanningTurns": 1,
                  "scaffoldAdjustingTurns": 1
                }
                """;
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(legacyJson);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());

        store.recordScaffoldDecision(new edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.ADJUSTING,
                "降负荷线索 · A", false, false, 1, 0, "", "卡壳",
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.MONITORING, "LOAD_REDUCED_CHUNKED", "负荷预警"));
        store.recordScaffoldDecision(new edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.FADED,
                "支架消退 · 完整归纳", false, true, 0, 1, "", "恢复",
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.ADJUSTING, "EXPERTISE_FAST_FADE", "掌握稳固"));

        var report = new edu.wfust.learning.common.faithfulness.FaithfulnessModels.FaithfulnessAuditReport(
                "CONTRADICTION_ALERT", 0.5, 0.5, 0.0, 0.75, 0.0,
                2, 1, 0, 0, 1, List.of("声明#2：方向反转"),
                List.of(
                        new edu.wfust.learning.common.faithfulness.FaithfulnessModels.ClaimVerdict(
                                1, "c1", "SUPPORTED", List.of(1), 1, List.of(), "ok"),
                        new edu.wfust.learning.common.faithfulness.FaithfulnessModels.ClaimVerdict(
                                2, "c2", "CONTRADICTED", List.of(1), 1,
                                List.of("DIRECTION_INVERSION", "QUALIFIER_OMITTED"), "bad")
                )
        );
        store.recordFaithfulnessAudit(report);

        OverviewResponse overview = store.getOverview(10);
        assertThat(overview.scaffolding().stageTransitions())
                .containsEntry("MONITORING->ADJUSTING", 1L)
                .containsEntry("ADJUSTING->FADED", 1L);
        assertThat(overview.scaffolding().loadReducedTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().expertiseFastFadeTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().stallRecoveryRate()).isEqualTo(0.5);

        assertThat(overview.faithfulness()).isNotNull();
        assertThat(overview.faithfulness().auditedRuns()).isEqualTo(1L);
        assertThat(overview.faithfulness().contradictionAlertRuns()).isEqualTo(1L);
        assertThat(overview.faithfulness().avgSymbolicEntailment()).isEqualTo(0.5);
        assertThat(overview.faithfulness().avgContradictionRate()).isEqualTo(0.5);
        assertThat(overview.faithfulness().avgNetFidelity()).isZero();
        assertThat(overview.faithfulness().avgTripleCoverage()).isEqualTo(0.75);
        assertThat(overview.faithfulness().directionInversionCount()).isEqualTo(1L);
        assertThat(overview.faithfulness().qualifierOmittedCount()).isEqualTo(1L);

        // 仅允许单键 GET / SET EX
        verify(valueOps).get("slp:as:obs:overview");
        verify(valueOps, atLeastOnce()).set(eq("slp:as:obs:overview"), anyString(), any(Duration.class));
        verifyNoMoreInteractions(valueOps);
    }

    @Test
    void tracksFivePedagogicalMovesSelfBridgedRateAndAvgTurnsToConvergence() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        AgentObservabilityStore store = new AgentObservabilityStore(
                props, null, new SanitizedStudioBridge(props), Clock.systemUTC());

        // 周期 1：定点追问 (第 1 轮) -> 自主补齐收敛 (共 2 轮交互)
        store.recordScaffoldDecision(edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision.ofEapd(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.PLANNING,
                "任务拆解 · P", false, false, 0, 0, "", "追问",
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.NONE, "NONE", "",
                edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove.TARGETED_LINK_PROBE,
                0.45, 0.15, 1, 2, "「两阶段锁」与关联概念", List.of("尝试串联"), true, false, false, false, 1
        ));
        store.recordScaffoldDecision(edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision.ofEapd(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.FADED,
                "支架消退", false, true, 0, 1, "", "自主补齐",
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.PLANNING, "NONE", "",
                edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove.DIRECT_EXPLAIN,
                0.82, 0.30, 0, 2, null, List.of(), false, true, false, false, 2
        ));

        // 周期 2：定点追问 -> 二选一线索 -> 预算熔断直讲 (共 3 轮交互)
        store.recordScaffoldDecision(edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision.ofEapd(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.FADED,
                "负荷熔断", false, true, 0, 2, "", "熔断直讲",
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.ADJUSTING, "NONE", "",
                edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove.BUDGET_BAILOUT_EXPLAIN,
                0.40, 0.85, 0, 2, null, List.of(), false, false, true, false, 3
        ));

        OverviewResponse overview = store.getOverview(10);
        var scaf = overview.scaffolding();
        assertThat(scaf.pedagogicalMoves())
                .containsEntry("TARGETED_LINK_PROBE", 1L)
                .containsEntry("DIRECT_EXPLAIN", 1L)
                .containsEntry("BUDGET_BAILOUT_EXPLAIN", 1L);
        assertThat(scaf.selfBridgedLoops()).isEqualTo(1L);
        assertThat(scaf.budgetBailoutLoops()).isEqualTo(1L);
        assertThat(scaf.selfBridgedRate()).isEqualTo(0.5);
        assertThat(scaf.avgTurnsToConvergence()).isEqualTo(2.5);
    }

    @Test
    void doesNotOverwriteRedisHistoryWhenInitialLoadFails() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        String historical = """
                {
                  "totalRuns": 15,
                  "successRuns": 14,
                  "failedRuns": 1,
                  "degradedRuns": 0,
                  "durationSumMs": 3000,
                  "totalEstimatedTokens": 4500,
                  "socraticRuns": 3
                }
                """;
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview"))
                .thenThrow(new RuntimeException("transient redis down"))
                .thenReturn(historical);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());

        // 首次加载失败时，写操作不得用空内存快照覆盖 Redis 历史
        store.recordScaffoldDecision(
                edu.wfust.learning.ai.agent.scaffold.MetacognitiveStage.PLANNING,
                false,
                false);
        verify(valueOps, never()).set(eq("slp:as:obs:overview"), anyString(), any(Duration.class));

        // 冷却期结束后再次读恢复应加载到 15 条历史记录（将 retry 时间拨回过去模拟 10s 后）
        var field = AgentObservabilityStore.class.getDeclaredField("nextLoadRetryEpochMs");
        field.setAccessible(true);
        field.setLong(store, 0L);

        OverviewResponse recovered = store.getOverview(10);
        assertThat(recovered.summary().totalRuns()).isEqualTo(15L);
        assertThat(recovered.summary().successRuns()).isEqualTo(14L);
    }

    @Test
    void coalescesBurstRedisWritesAndFlushesLatestSnapshot() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getObservability().setPersistDebounceMs(1500L);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(null);

        AgentObservabilityStore store = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());

        for (int i = 0; i < 30; i++) {
            store.recordTutorRun("burst-" + i, "u-" + i, "s-" + i, "TUTOR_ASK", "agentscope-v3",
                    false, 20L, 40L, "SUCCESS", List.of(), List.of());
        }
        // leading 落盘至多 1 次，剩余 29 次突发写被合并
        verify(valueOps, org.mockito.Mockito.atMost(2))
                .set(eq("slp:as:obs:overview"), anyString(), any(Duration.class));

        store.flushPendingSnapshotNow();
        verify(valueOps, org.mockito.Mockito.atMost(3))
                .set(eq("slp:as:obs:overview"), org.mockito.ArgumentMatchers.contains("\"totalRuns\":30"), any(Duration.class));
        store.flushAndShutdown();
    }

    @Test
    void persistsAndRestoresPedagogyLabStatsInsideSingleOverviewKey() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        props.getObservability().setRetentionSeconds(3600);

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn(null);

        org.mockito.ArgumentCaptor<String> jsonCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        AgentObservabilityStore writer = new AgentObservabilityStore(
                props, redis, new SanitizedStudioBridge(props), Clock.systemUTC());
        writer.recordPedagogyLabRun("CODE_REVIEW_CLINIC", "代码走查诊所", 85, true, false, 42L);
        verify(valueOps).get("slp:as:obs:overview");
        verify(valueOps).set(eq("slp:as:obs:overview"), jsonCaptor.capture(), eq(Duration.ofSeconds(3600)));
        verifyNoMoreInteractions(valueOps);

        StringRedisTemplate redis2 = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps2 = mock(ValueOperations.class);
        when(redis2.opsForValue()).thenReturn(valueOps2);
        when(valueOps2.get("slp:as:obs:overview")).thenReturn(jsonCaptor.getValue());

        AgentObservabilityStore reader = new AgentObservabilityStore(
                props, redis2, new SanitizedStudioBridge(props), Clock.systemUTC());
        OverviewResponse overview = reader.getOverview(10);
        assertThat(overview.pedagogyLabStats()).hasSize(1);
        assertThat(overview.pedagogyLabStats().getFirst().labKey()).isEqualTo("CODE_REVIEW_CLINIC");
        assertThat(overview.pedagogyLabStats().getFirst().avgScore()).isEqualTo(85.0);
        assertThat(overview.pedagogyLabStats().getFirst().passRate()).isEqualTo(100.0);
    }
}
