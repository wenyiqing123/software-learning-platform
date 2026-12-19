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
}
