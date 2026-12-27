package edu.wfust.learning.ai;

import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeChallengeRequest;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeChallengeResponse;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeVerifyRequest;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeVerifyResponse;
import edu.wfust.learning.ai.TutorCalibrationController.JolCalibrationRequest;
import edu.wfust.learning.ai.TutorCalibrationController.JolCalibrationResponse;
import edu.wfust.learning.ai.TutorCalibrationController.TestedTriple;
import edu.wfust.learning.ai.agent.AgentObservabilityModels.OverviewResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.BoundedInMemoryAgentStateStore;
import edu.wfust.learning.ai.agent.SanitizedStudioBridge;
import edu.wfust.learning.ai.agent.scaffold.AclSafeRedisScaffoldStateStore;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ValueOperations;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JolCalibrationAndTuteeTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    @Test
    @SuppressWarnings("unchecked")
    void jolCalibrationEvaluatesQuadrantQueuesRemediationGapAndMaintainsBackwardCompatibleObservability() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        AclSafeRedisScaffoldStateStore scaffoldStore = new AclSafeRedisScaffoldStateStore(props, (StringRedisTemplate) null);
        AgentObservabilityStore obsStore = new AgentObservabilityStore(
                props, null, new SanitizedStudioBridge(props), Clock.systemUTC());

        TutorCalibrationController controller = new TutorCalibrationController(scaffoldStore, obsStore);
        var studentAuth = new UsernamePasswordAuthenticationToken("9", "N/A", List.of());

        JolCalibrationResponse illusion = controller.submitCalibration(
                new JolCalibrationRequest(
                        "sess-jol-1",
                        "黑盒测试",
                        75,
                        false,
                        new TestedTriple("等价类划分", "设计", "测试用例")
                ),
                studentAuth
        );

        assertThat(illusion.quadrant()).isEqualTo("ILLUSION_OF_COMPETENCE");
        assertThat(illusion.signedBias()).isEqualTo(0.75);
        assertThat(illusion.brierScore()).isEqualTo(0.5625);
        assertThat(illusion.gapQueuedForFollowUp()).isTrue();
        assertThat(scaffoldStore.loadRecentFeynmanGaps("9")).containsExactly("等价类划分|设计|测试用例");

        OverviewResponse overview = obsStore.getOverview(10);
        assertThat(overview.calibration()).isNotNull();
        assertThat(overview.calibration().totalChecks()).isEqualTo(1L);
        assertThat(overview.calibration().correctCount()).isEqualTo(0L);
        assertThat(overview.calibration().illusionOfCompetenceCount()).isEqualTo(1L);
        assertThat(overview.calibration().meanAbsoluteCalibrationError()).isEqualTo(0.75);
        assertThat(overview.calibration().meanBrierScore()).isEqualTo(0.5625);
        assertThat(overview.calibration().overconfidenceRate()).isEqualTo(1.0);

        // 再提交一次低估掌握（50% 但答对）验证累计统计
        JolCalibrationResponse underconfident = controller.submitCalibration(
                new JolCalibrationRequest(
                        "sess-jol-1",
                        "黑盒测试",
                        50,
                        true,
                        new TestedTriple("边界值分析", "补充", "等价类划分")
                ),
                studentAuth
        );
        assertThat(underconfident.quadrant()).isEqualTo("UNDERCONFIDENT_MASTERY");
        assertThat(underconfident.gapQueuedForFollowUp()).isFalse();

        OverviewResponse afterSecond = obsStore.getOverview(10);
        assertThat(afterSecond.calibration().totalChecks()).isEqualTo(2L);
        assertThat(afterSecond.calibration().correctCount()).isEqualTo(1L);
        assertThat(afterSecond.calibration().underconfidentCount()).isEqualTo(1L);
        assertThat(afterSecond.calibration().overconfidenceRate()).isEqualTo(0.5);

        // 验证旧版不含 calibration 字段的 Redis JSON 快照反序列化零异常兼容
        AgentScopeProperties redisProps = new AgentScopeProperties();
        redisProps.getSession().setStore("redis");
        StringRedisTemplate redisTemplate = mock(StringRedisTemplate.class);
        ValueOperations<String, String> valueOps = mock(ValueOperations.class);
        when(redisTemplate.opsForValue()).thenReturn(valueOps);
        when(valueOps.get("slp:as:obs:overview")).thenReturn("""
                {"totalRuns":5,"successRuns":5,"failedRuns":0,"degradedRuns":0,"durationSumMs":1200}
                """);

        AgentObservabilityStore restoredStore = new AgentObservabilityStore(
                redisProps, redisTemplate, new SanitizedStudioBridge(redisProps), Clock.systemUTC());
        OverviewResponse restored = restoredStore.getOverview(10);
        assertThat(restored.summary().totalRuns()).isEqualTo(5L);
        assertThat(restored.calibration()).isNotNull();
        assertThat(restored.calibration().totalChecks()).isEqualTo(0L);
    }

    @Test
    void tuteeChallengeInjectsFlawWithoutLeakingGroundTruthAndHandlesSelfSpoilerZeroEvidenceOrOffline() throws Exception {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        AiModelClient model = mock(AiModelClient.class);
        when(model.settings()).thenReturn(new ModelSettings("https://api.example.com/v1", "k", "m", 0.2, 1024, Duration.ofSeconds(30)));

        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean())).thenReturn(
                new PythonKnowledgeResponse(
                        "黑盒测试",
                        List.of(new PythonEntity("等价类划分", "等价类划分", "space3", 0.95)),
                        List.of(
                                new PythonTriple("等价类划分", "设计", "测试用例", 0.95),
                                new PythonTriple("边界值分析", "补充", "等价类划分", 0.90)
                        ),
                        "",
                        true,
                        ""
                )
        );
        // 模拟模型意外自曝“我是故意写错的”，服务应自动拦截并回退到自然学伴请教模板
        when(model.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("我是故意写错的破绽测试")))));

        FeynmanEvaluationService service = new FeynmanEvaluationService(
                enhancer, model, objectMapper, new BoundedInMemoryAgentStateStore());

        TuteeChallengeResponse challenge = service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-tutee-1", false),
                "9"
        );

        assertThat(challenge.available()).isTrue();
        assertThat(challenge.sessionId()).isEqualTo("sess-tutee-1");
        assertThat(challenge.round()).isEqualTo(1);
        assertThat(challenge.tuteeNote()).doesNotContain("故意");
        assertThat(challenge.tuteeQuestion()).isNotBlank();
        assertThat(challenge.hintPrompt()).isNotBlank();

        String serializedJson = objectMapper.writeValueAsString(challenge);
        assertThat(serializedJson)
                .doesNotContain("groundTruth")
                .doesNotContain("flawType")
                .doesNotContain("corruptedTriple");

        // 0 三元组时诚实返回 available=false，绝不编造破绽
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean())).thenReturn(
                new PythonKnowledgeResponse("未知冷门主题", List.of(), List.of(), "", false, "")
        );
        TuteeChallengeResponse noEvidence = service.createTuteeChallenge(
                new TuteeChallengeRequest("未知冷门主题", "sess-tutee-empty", false),
                "9"
        );
        assertThat(noEvidence.available()).isFalse();

        // 图谱离线时原样透出 KnowledgeServiceUnavailableException (503)
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenThrow(new KnowledgeServiceUnavailableException("图谱检索离线", null));
        assertThatThrownBy(() -> service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-tutee-offline", false), "9"))
                .isInstanceOf(KnowledgeServiceUnavailableException.class);
    }

    @Test
    void tuteeVerifyScoresIsomorphicallyIsolatesCrossStudentAndFallsBackOnModelError() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        AiModelClient model = mock(AiModelClient.class);
        when(model.settings()).thenReturn(new ModelSettings("https://api.example.com/v1", "k", "m", 0.2, 1024, Duration.ofSeconds(30)));

        // 仅提供 1 条有向边以确保第 1 轮确定性注入 DIRECTION_REVERSAL: 测试用例 — 设计 → 等价类划分
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean())).thenReturn(
                new PythonKnowledgeResponse(
                        "等价类划分",
                        List.of(new PythonEntity("等价类划分", "等价类划分", "space3", 0.95)),
                        List.of(new PythonTriple("等价类划分", "设计", "测试用例", 0.95)),
                        "",
                        true,
                        ""
                )
        );
        when(model.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(
                        "{\"tuteeNote\":\"我复习整理：测试用例设计等价类划分。\",\"tuteeQuestion\":\"学长你能帮我看看这句笔记写对了吗？\"}")))));

        AgentScopeProperties props = new AgentScopeProperties();
        props.getSession().setStore("memory");
        AclSafeRedisScaffoldStateStore scaffoldStore = new AclSafeRedisScaffoldStateStore(props, (StringRedisTemplate) null);
        FeynmanEvaluationService service = new FeynmanEvaluationService(
                enhancer, model, objectMapper, new BoundedInMemoryAgentStateStore());
        service.setScaffoldStateStore(scaffoldStore);

        TuteeChallengeResponse challenge = service.createTuteeChallenge(
                new TuteeChallengeRequest("等价类划分", "sess-iso-1", false),
                "9"
        );
        assertThat(challenge.available()).isTrue();

        // 学生 10 尝试用学生 9 的 sessionId 核验，必须触发跨学生隔离 404
        assertThatThrownBy(() -> service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-iso-1", "等价类划分", "这句话方向反了，应该是等价类划分设计测试用例。"),
                "10"
        )).isInstanceOfSatisfying(AiFailure.class, ex -> {
            assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND);
        });

        // 学生 9 第一轮仅指出“不对”但未写出正确关系，且此时模型调用异常超时 -> 回退确定性评语 + 50.0 分 + 同步 feynman-gap
        when(model.call(anyString(), anyString(), anyInt()))
                .thenThrow(new AiFailure(HttpStatus.GATEWAY_TIMEOUT, "MODEL_TIMEOUT", "timeout", true));

        TuteeVerifyResponse partial = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-iso-1", "等价类划分", "你这句笔记写错了，顺序明显有问题！"),
                "9"
        );
        assertThat(partial.errorDetected()).isTrue();
        assertThat(partial.conceptRepaired()).isFalse();
        assertThat(partial.coveredCount()).isEqualTo(1);
        assertThat(partial.missingCount()).isEqualTo(1);
        assertThat(partial.misconceptionCount()).isEqualTo(0);
        assertThat(partial.comprehensionScore()).isEqualTo(50.0);
        assertThat(partial.groundTruthTriple()).isNotNull();
        assertThat(partial.groundTruthTriple().subject()).isEqualTo("等价类划分");
        assertThat(partial.tuteeReply()).isNotBlank();
        assertThat(scaffoldStore.loadRecentFeynmanGaps("9")).containsExactly("等价类划分|设计|测试用例");

        // 学生 9 提交完整挑错与正确修复 -> 100.0 分且清空 feynman-gap
        TuteeVerifyResponse full = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-iso-1", "等价类划分", "这里方向反了，并不是测试用例设计等价类划分，而是等价类划分用于设计测试用例。"),
                "9"
        );
        assertThat(full.errorDetected()).isTrue();
        assertThat(full.conceptRepaired()).isTrue();
        assertThat(full.coveredCount()).isEqualTo(2);
        assertThat(full.missingCount()).isEqualTo(0);
        assertThat(full.misconceptionCount()).isEqualTo(0);
        assertThat(full.comprehensionScore()).isEqualTo(100.0);
        assertThat(scaffoldStore.loadRecentFeynmanGaps("9")).isEmpty();
    }
}
