package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.SanitizedStudioBridge;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.RouteSource;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class AdaptiveMetacognitiveScaffoldPolicyTest {

    private static IntentRouteDecision route(TutorIntent intent) {
        return new IntentRouteDecision(
                intent, RouteSource.RULE, 1.0, "test",
                intent.defaultToolGroups(), TutorIntent.expandTools(intent.defaultToolGroups()),
                Set.of(), 0, 10, false, false, false, false);
    }

    @Test
    void exemptsWorkspaceDocLocalFilesHitlPlanAndFeynman() {
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(
                new AclSafeRedisScaffoldStateStore(), Clock.systemUTC());
        List<PythonTriple> triples = List.of(new PythonTriple("黑盒测试", "定义", "关注输入输出", 0.9));

        assertThat(policy.evaluate(
                new AnswerRequest("帮我整理复习讲义.md", QaMode.RANKED),
                "u1", "s1", route(TutorIntent.DOC_AUTHORING), false, false, triples).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        assertThat(policy.evaluate(
                new AnswerRequest("修改 test.txt", QaMode.RANKED),
                "u1", "s1", route(TutorIntent.LOCAL_FILE_INSPECT), false, false, triples).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        assertThat(policy.evaluate(
                new AnswerRequest("帮我加入闪卡", QaMode.RANKED),
                "u1", "s1", route(TutorIntent.STUDY_ACTION_HITL), false, false, triples).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        assertThat(policy.evaluate(
                new AnswerRequest("/plan 制定学习规划", QaMode.RANKED),
                "u1", "s1", route(TutorIntent.DIAGNOSIS_AND_PLAN), true, true, triples).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        // /feynman 切页不注入苏格拉底反问支架
        assertThat(policy.evaluate(
                new AnswerRequest("/feynman 边界值分析", QaMode.RANKED),
                "u1", "s1", route(TutorIntent.SOCRATIC_OR_FEYNMAN), false, false, triples).stage())
                .isEqualTo(MetacognitiveStage.NONE);
    }

    @Test
    void guardsAutomationBiasAndRunsFullPlanningMonitoringAdjustingFadingCycle() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-19T09:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);
        List<PythonTriple> triples = List.of(
                new PythonTriple("白盒测试", "定义", "依据程序内部控制流设计用例", 0.9),
                new PythonTriple("黑盒测试", "定义", "依据外部功能规约设计用例", 0.85)
        );

        // Turn 1: 整题粘贴 + 直接索要答案 -> 触发防自动化偏见，进入 PLANNING
        AnswerRequest q1 = new AnswerRequest(
                "下面哪项描述正确？\nA. 白盒测试不关心代码\nB. 黑盒测试关注输入输出\nC. 两者完全相同\nD. 都不需要用例\n直接告诉我答案选哪个",
                QaMode.RANKED);
        ScaffoldDecision d1 = policy.evaluate(q1, "42", "sess-ams", route(TutorIntent.CONCEPT_QA), false, false, triples);
        assertThat(d1.stage()).isEqualTo(MetacognitiveStage.PLANNING);
        assertThat(d1.automationBiasGuarded()).isTrue();
        assertThat(d1.tailPromptConstraint()).contains("最小帮助原则");

        // Turn 2: 尝试初步思路 -> MONITORING
        AnswerRequest q2 = new AnswerRequest("我觉得可能看代码内部", QaMode.RANKED);
        ScaffoldDecision d2 = policy.evaluate(q2, "42", "sess-ams", route(TutorIntent.CONCEPT_QA), false, false, triples);
        assertThat(d2.stage()).isEqualTo(MetacognitiveStage.MONITORING);
        assertThat(d2.automationBiasGuarded()).isTrue();

        // Turn 3: 表达卡壳 -> ADJUSTING，stallCount++
        AnswerRequest q3 = new AnswerRequest("我还是不太明白，给点提示吧", QaMode.RANKED);
        ScaffoldDecision d3 = policy.evaluate(q3, "42", "sess-ams", route(TutorIntent.CONCEPT_QA), false, false, triples);
        assertThat(d3.stage()).isEqualTo(MetacognitiveStage.ADJUSTING);
        assertThat(d3.stallCount()).isEqualTo(1);

        // Turn 4: 给出实质性概念推导 -> FADED，completedCycles == 1
        AnswerRequest q4 = new AnswerRequest(
                "明白了，黑盒测试只依据外部功能规约来设计测试用例，白盒测试才依据程序内部控制流，所以选B",
                QaMode.RANKED);
        ScaffoldDecision d4 = policy.evaluate(q4, "42", "sess-ams", route(TutorIntent.CONCEPT_QA), false, false, triples);
        assertThat(d4.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(d4.fadedThisTurn()).isTrue();
        assertThat(d4.completedCycles()).isEqualTo(1);
        assertThat(d4.stallCount()).isZero();
        assertThat(d4.tailPromptConstraint()).contains("已理解消退");
    }

    @Test
    void enforcesSingleKeyRedisAclAndFallsBackGracefullyOnRedisError() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");

        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:ams:42:s1")).thenReturn(null);

        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore(props, redis);
        var state = new MetacognitiveScaffoldModels.ScaffoldSessionState(
                "PLANNING", 0, 1, 0, true, "黑盒测试", "2026-12-19T09:00:00Z");
        store.save("42", "s1", state);
        store.load("42", "s1");

        verify(valueOps).set(eq("slp:as:ams:42:s1"), anyString(), eq(Duration.ofHours(24)));
        verify(valueOps).get("slp:as:ams:42:s1");
        verifyNoMoreInteractions(valueOps);

        // Redis 报错时自动降级到内存，不抛异常
        StringRedisTemplate broken = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> brokenOps = mock(ValueOperations.class);
        when(broken.opsForValue()).thenReturn(brokenOps);
        when(brokenOps.get(any())).thenThrow(new RuntimeException("NOPERM"));
        org.mockito.Mockito.doThrow(new RuntimeException("NOPERM"))
                .when(brokenOps).set(anyString(), anyString(), any(Duration.class));

        AclSafeRedisScaffoldStateStore fallback = new AclSafeRedisScaffoldStateStore(props, broken);
        fallback.save("42", "s2", state);
        assertThat(fallback.load("42", "s2")).isPresent()
                .get().extracting(MetacognitiveScaffoldModels.ScaffoldSessionState::stage).isEqualTo("PLANNING");
    }

    @Test
    void observabilityAggregatesScaffoldingMetricsAndReadsLegacySnapshots() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("redis");
        StringRedisTemplate redis = mock(StringRedisTemplate.class);
        @SuppressWarnings("unchecked")
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redis.opsForValue()).thenReturn(valueOps);
        // 模拟旧版无 scaffolding 字段的快照
        String legacySnapshot = """
                {
                  "totalRuns": 3,
                  "successRuns": 3,
                  "failedRuns": 0,
                  "degradedRuns": 0,
                  "durationSumMs": 300,
                  "totalEstimatedTokens": 500,
                  "socraticRuns": 1
                }
                """;
        when(valueOps.get("slp:as:obs:overview")).thenReturn(legacySnapshot);

        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<StringRedisTemplate> redisProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);
        when(redisProvider.getIfAvailable()).thenReturn(redis);
        AgentObservabilityStore obs = new AgentObservabilityStore(
                props, redisProvider, new SanitizedStudioBridge(props));
        obs.recordScaffoldDecision(MetacognitiveStage.PLANNING, true, false);
        obs.recordScaffoldDecision(MetacognitiveStage.MONITORING, true, false);
        obs.recordScaffoldDecision(MetacognitiveStage.ADJUSTING, false, false);
        obs.recordScaffoldDecision(MetacognitiveStage.FADED, false, true);

        OverviewResponse overview = obs.getOverview(10);
        assertThat(overview.summary().totalRuns()).isEqualTo(3L);
        assertThat(overview.scaffolding()).isNotNull();
        assertThat(overview.scaffolding().planningTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().monitoringTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().adjustingTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().fadedTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().automationBiasInterceptions()).isEqualTo(1L);
        assertThat(overview.scaffolding().completedPmaLoops()).isEqualTo(1L);

        // 旧版 JSON 序列化仍可反序列化为 OverviewResponse
        String legacyOverview = new ObjectMapper().writeValueAsString(overview);
        assertThat(legacyOverview).contains("\"automationBiasInterceptions\":1");
    }

    @Test
    void appliesDualChannelLearnerAwareRulesAndExemptsWriteTools() {
        AclSafeRedisScaffoldStateStore store = new AclSafeRedisScaffoldStateStore();
        Clock fixed = Clock.fixed(Instant.parse("2026-12-23T09:00:00Z"), ZoneOffset.UTC);
        AdaptiveMetacognitiveScaffoldPolicy policy = new AdaptiveMetacognitiveScaffoldPolicy(store, fixed);
        List<PythonTriple> triples = List.of(
                new PythonTriple("黑盒测试", "包括", "边界值分析与等价类划分", 0.92)
        );

        // 规则 1：高主观负荷预警 -> 常规概念问答激活 LOAD_REDUCED_CHUNKED
        LearnerScaffoldSignal highLoadSignal = new LearnerScaffoldSignal(
                "FOUNDATION_WEAK", "基础知识薄弱型", "RED", "黑盒测试", 0.38, true,
                List.of("边界值与等价类混淆"), true, "HIGH_SUPPORT", "基于个人规则掌握度(38%)与近期较高主观负荷自评");
        ScaffoldDecision dLoad = policy.evaluate(
                new AnswerRequest("请解释黑盒测试", QaMode.RANKED),
                "u-load", "s-load", route(TutorIntent.CONCEPT_QA), false, false, triples, highLoadSignal);
        assertThat(dLoad.stage()).isEqualTo(MetacognitiveStage.PLANNING);
        assertThat(dLoad.previousStage()).isEqualTo(MetacognitiveStage.NONE);
        assertThat(dLoad.adaptationMode()).isEqualTo("LOAD_REDUCED_CHUNKED");
        assertThat(dLoad.tailPromptConstraint()).contains("分段降载", "不超过 3 个核心要点");
        assertThat(dLoad.learnerSignalBasis()).contains("38%");

        // 规则 2：历史易错标签命中当前概念 -> MISCONCEPTION_TARGETED（不泄露题库答案）
        LearnerScaffoldSignal miscSignal = new LearnerScaffoldSignal(
                "APPLICATION_GAP", "应用迁移不足型", "YELLOW", "黑盒测试", 0.62, false,
                List.of("边界值与等价类混淆"), false, "BALANCED", "基于近期错题易错标签");
        ScaffoldDecision dMisc = policy.evaluate(
                new AnswerRequest("边界值分析怎么设计？", QaMode.RANKED),
                "u-misc", "s-misc", route(TutorIntent.CONCEPT_QA), false, false, triples, miscSignal);
        assertThat(dMisc.stage()).isEqualTo(MetacognitiveStage.MONITORING);
        assertThat(dMisc.adaptationMode()).isEqualTo("MISCONCEPTION_TARGETED");
        assertThat(dMisc.tailPromptConstraint()).contains("边界值与等价类混淆").doesNotContain("answer_json");

        // 规则 3：绿区高掌握 (>=0.80) 且非整题索答/非强开苏格拉底 -> EXPERTISE_FAST_FADE
        LearnerScaffoldSignal expertSignal = new LearnerScaffoldSignal(
                "STEADY_MASTERED", "稳固掌握进阶型", "GREEN", "黑盒测试", 0.88, false,
                List.of(), false, "MINIMAL_FADE", "基于个人规则掌握度(88%)");
        ScaffoldDecision dExpert = policy.evaluate(
                new AnswerRequest("黑盒测试有哪些进阶边界？", QaMode.RANKED),
                "u-exp", "s-exp", route(TutorIntent.CONCEPT_QA), false, false, triples, expertSignal);
        assertThat(dExpert.stage()).isEqualTo(MetacognitiveStage.FADED);
        assertThat(dExpert.adaptationMode()).isEqualTo("EXPERTISE_FAST_FADE");
        assertThat(dExpert.tailPromptConstraint()).contains("高阶快退");

        // 规则 4：DOC_AUTHORING / LOCAL_FILE_INSPECT / STUDY_ACTION_HITL / Plan 仍 100% 豁免
        assertThat(policy.evaluate(
                new AnswerRequest("整理讲义.md", QaMode.RANKED),
                "u-load", "s-ex", route(TutorIntent.DOC_AUTHORING), false, false, triples, highLoadSignal).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        assertThat(policy.evaluate(
                new AnswerRequest("加入闪卡", QaMode.RANKED),
                "u-load", "s-ex", route(TutorIntent.STUDY_ACTION_HITL), false, false, triples, highLoadSignal).stage())
                .isEqualTo(MetacognitiveStage.NONE);
        assertThat(policy.evaluate(
                new AnswerRequest("/plan 制定规划", QaMode.RANKED),
                "u-load", "s-ex", route(TutorIntent.DIAGNOSIS_AND_PLAN), true, false, triples, highLoadSignal).stage())
                .isEqualTo(MetacognitiveStage.NONE);
    }

    @Test
    void learningContextClientReturnsNullOnTimeoutWithoutBlocking() throws Exception {
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(
                new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/diagnosis/learner-scaffold-signal", exchange -> {
            try {
                Thread.sleep(700L);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            byte[] body = "{}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        try {
            var client = new edu.wfust.learning.ai.agent.LearningContextClient(
                    "http://127.0.0.1:" + server.getAddress().getPort(),
                    Duration.ofMillis(400),
                    Duration.ofMillis(400),
                    tools.jackson.databind.json.JsonMapper.builder().build()
            );
            var ctx = new edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext(
                    "42", "Bearer mock", "trace-timeout", "sess-1", false, Duration.ofSeconds(5), null);
            long t0 = System.nanoTime();
            LearnerScaffoldSignal result = client.fetchLearnerScaffoldSignal(ctx, "黑盒测试");
            long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
            assertThat(result).isNull();
            assertThat(elapsedMs).isLessThan(1500L);
        } finally {
            server.stop(0);
        }
    }
}
