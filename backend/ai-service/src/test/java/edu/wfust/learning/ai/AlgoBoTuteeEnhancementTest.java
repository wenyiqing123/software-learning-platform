package edu.wfust.learning.ai;

import edu.wfust.learning.ai.FeynmanTuteeModels.FeynmanTuteeSessionState;
import edu.wfust.learning.ai.FeynmanTuteeModels.QuizOptionView;
import edu.wfust.learning.ai.FeynmanTuteeModels.TeachingHelperFeedback;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeBeliefEdge;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeChallengeRequest;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeChallengeResponse;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeQuizItemResult;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeQuizRequest;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeQuizResponse;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeVerifyRequest;
import edu.wfust.learning.ai.FeynmanTuteeModels.TuteeVerifyResponse;
import edu.wfust.learning.ai.agent.BoundedInMemoryAgentStateStore;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.ai.security.AiJwtFilter;
import edu.wfust.learning.ai.security.AiJwtService;
import edu.wfust.learning.ai.security.AiSecurityConfig;
import edu.wfust.learning.ai.security.AiTokenRevocationChecker;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockServletContext;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.web.FilterChainProxy;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.support.AnnotationConfigWebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AlgoBoTuteeEnhancementTest {

    private final ObjectMapper objectMapper = JsonMapper.builder().build();

    private FeynmanEvaluationService buildServiceWithFourTriples(BoundedInMemoryAgentStateStore stateStore) {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        AiModelClient model = mock(AiModelClient.class);
        when(model.settings()).thenReturn(new ModelSettings(
                "https://api.example.com/v1", "k", "m", 0.2, 512, Duration.ofSeconds(10)));
        // 让模型走确定性降级，确保输出稳定可断言
        when(model.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("非JSON回退")))));

        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean())).thenReturn(
                new PythonKnowledgeResponse(
                        "黑盒测试",
                        List.of(new PythonEntity("黑盒测试", "黑盒测试", "space3", 0.96)),
                        List.of(
                                new PythonTriple("等价类划分", "前置于", "边界值分析", 0.96),
                                new PythonTriple("决策表法", "解决", "多条件组合逻辑测试", 0.93),
                                new PythonTriple("因果图法", "导出", "判定表", 0.91),
                                new PythonTriple("黑盒测试", "依据", "软件需求规格说明书", 0.89)
                        ),
                        "",
                        true,
                        ""
                )
        );
        return new FeynmanEvaluationService(enhancer, model, objectMapper, stateStore);
    }

    @Test
    void challengeBeliefGraphMasksUntestedObjectsAndShowsOnlyMisconceivedClaimWithoutGroundTruthLeak() throws Exception {
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        FeynmanEvaluationService service = buildServiceWithFourTriples(stateStore);

        TuteeChallengeResponse challenge = service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-algobo-1", false),
                "9"
        );

        assertThat(challenge.available()).isTrue();
        assertThat(challenge.beliefGraph()).isNotEmpty().hasSizeBetween(3, 5);
        assertThat(challenge.totalEdgeCount()).isEqualTo(challenge.beliefGraph().size());

        List<TuteeBeliefEdge> misconceived = challenge.beliefGraph().stream()
                .filter(e -> "MISCONCEIVED".equals(e.status()))
                .toList();
        List<TuteeBeliefEdge> learned = challenge.beliefGraph().stream()
                .filter(e -> "LEARNED".equals(e.status()))
                .toList();
        List<TuteeBeliefEdge> untested = challenge.beliefGraph().stream()
                .filter(e -> "UNTESTED".equals(e.status()))
                .toList();

        assertThat(misconceived).hasSize(1);
        assertThat(learned.size()).isLessThanOrEqualTo(1);
        assertThat(untested).isNotEmpty();
        assertThat(challenge.masteredEdgeCount()).isEqualTo(learned.size());

        // 核验保存的真实答案，确认 MISCONCEIVED 边展示的是错误信念，且 UNTESTED 边宾语严格脱敏不剧透
        FeynmanTuteeSessionState saved = stateStore.get(
                "9", "feynman_tutee:sess-algobo-1", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();

        TuteeBeliefEdge misEdge = misconceived.getFirst();
        assertThat(misEdge.subject()).isEqualTo(saved.corruptedTriple().subject());
        assertThat(misEdge.predicate()).isEqualTo(saved.corruptedTriple().predicate());
        assertThat(misEdge.object()).isEqualTo(saved.corruptedTriple().object());
        assertThat(misEdge.currentClaim()).isEqualTo(saved.corruptedStatement());
        // 错误三元组绝不等于真实三元组
        assertThat(misEdge.subject() + "|" + misEdge.predicate() + "|" + misEdge.object())
                .isNotEqualTo(saved.groundTruth().subject() + "|" + saved.groundTruth().predicate() + "|" + saved.groundTruth().object());

        for (TuteeBeliefEdge u : untested) {
            assertThat(u.object()).isEqualTo("？(待你讲解点亮)");
            assertThat(u.currentClaim()).isEqualTo("关于「" + u.subject() + "」的「" + u.predicate() + "」关联，我还没学明白");
        }

        // 序列化 JSON 严禁泄露未测边的真值宾语以及 groundTruth/corruptedTriple 字段名
        String serialized = objectMapper.writeValueAsString(challenge);
        assertThat(serialized)
                .doesNotContain("groundTruth")
                .doesNotContain("corruptedTriple")
                .doesNotContain("flawType");
        for (FeynmanSessionState.TripleItem truth : saved.groundTruthTriples()) {
            boolean isUntestedTruth = untested.stream()
                    .anyMatch(u -> u.subject().equals(truth.subject()) && u.predicate().equals(truth.predicate()));
            if (isUntestedTruth) {
                assertThat(serialized).doesNotContain(truth.object());
            }
        }
    }

    @Test
    void cumulativeBeliefGraphLightsUpRepairedAndBonusUntestedEdgesAndPreservesAcrossNextRound() {
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        FeynmanEvaluationService service = buildServiceWithFourTriples(stateStore);

        TuteeChallengeResponse r1 = service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-algobo-cum", false),
                "9"
        );
        int initialMastered = r1.masteredEdgeCount();

        FeynmanTuteeSessionState s1 = stateStore.get(
                "9", "feynman_tutee:sess-algobo-cum", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();

        // 找一条当前处于 UNTESTED 的边，让学生在纠偏时顺带也把它讲清楚
        TuteeBeliefEdge bonusUntested = r1.beliefGraph().stream()
                .filter(e -> "UNTESTED".equals(e.status()))
                .findFirst()
                .orElseThrow();
        FeynmanSessionState.TripleItem bonusTruth = s1.groundTruthTriples().stream()
                .filter(t -> t.subject().equals(bonusUntested.subject()) && t.predicate().equals(bonusUntested.predicate()))
                .findFirst()
                .orElseThrow();

        String richCritique = "你这句笔记方向搞反了！因为按照测试设计原理，"
                + s1.groundTruth().subject() + s1.groundTruth().predicate() + s1.groundTruth().object()
                + "；此外在复杂规则场景下，" + bonusTruth.subject() + bonusTruth.predicate() + bonusTruth.object() + "。";

        TuteeVerifyResponse v1 = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-algobo-cum", "黑盒测试", richCritique),
                "9"
        );

        assertThat(v1.conceptRepaired()).isTrue();
        // 原本迷思边 + 顺带讲对的 UNTESTED 边双双升级为 LEARNED
        assertThat(v1.masteredEdgeCount()).isGreaterThanOrEqualTo(initialMastered + 2);
        assertThat(v1.beliefGraph())
                .filteredOn(e -> "LEARNED".equals(e.status()))
                .extracting(e -> e.subject() + "|" + e.predicate() + "|" + e.object())
                .contains(
                        s1.groundTruth().subject() + "|" + s1.groundTruth().predicate() + "|" + s1.groundTruth().object(),
                        bonusTruth.subject() + "|" + bonusTruth.predicate() + "|" + bonusTruth.object()
                );

        // 开启下一轮 nextRound=true：保留已点亮的 LEARNED 边，从尚未点亮的边中注入新迷思
        TuteeChallengeResponse r2 = service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-algobo-cum", true),
                "9"
        );
        assertThat(r2.round()).isEqualTo(2);
        assertThat(r2.masteredEdgeCount()).isEqualTo(v1.masteredEdgeCount());
        assertThat(r2.beliefGraph())
                .filteredOn(e -> "LEARNED".equals(e.status()))
                .extracting(e -> e.subject() + "|" + e.predicate() + "|" + e.object())
                .contains(
                        s1.groundTruth().subject() + "|" + s1.groundTruth().predicate() + "|" + s1.groundTruth().object(),
                        bonusTruth.subject() + "|" + bonusTruth.predicate() + "|" + bonusTruth.object()
                );
        assertThat(r2.beliefGraph().stream().filter(e -> "MISCONCEIVED".equals(e.status())).count()).isEqualTo(1);
    }

    @Test
    void teachingHelperClassifiesUnderTeachingCommandingAndConstructiveAndProvidesSocraticFollowUp() {
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        FeynmanEvaluationService service = buildServiceWithFourTriples(stateStore);

        service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-helper-1", false),
                "9"
        );
        FeynmanTuteeSessionState state = stateStore.get(
                "9", "feynman_tutee:sess-helper-1", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();
        String gtSentence = state.groundTruth().subject() + state.groundTruth().predicate() + state.groundTruth().object();

        // 1. UNDER_TEACHING：只说“不对”，尚未把正确概念关系修复闭环
        TuteeVerifyResponse under = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-helper-1", "黑盒测试", "你这里写得不对，概念关系明显记错了，再去核对一下讲义吧。"),
                "9"
        );
        assertThat(under.conceptRepaired()).isFalse();
        assertThat(under.teachingHelper()).isNotNull();
        assertThat(under.teachingHelper().patternCode()).isEqualTo("UNDER_TEACHING");
        assertThat(under.teachingHelper().patternLabel()).isEqualTo("纠偏尚未闭环");
        assertThat(under.teachingHelper().tone()).isEqualTo("warning");
        assertThat(under.teachingHelper().suggestedPrompts()).isNotEmpty();
        assertThat(under.followUpThoughtQuestion()).isNotBlank();

        // 2. COMMANDING：虽然给出了正确结论，但只是冷冰冰下达指令/结论而缺乏因果原理解释词
        service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-helper-2", false),
                "9"
        );
        FeynmanTuteeSessionState state2 = stateStore.get(
                "9", "feynman_tutee:sess-helper-2", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();
        String commandingText = "错了，直接改成"
                + state2.groundTruth().subject() + state2.groundTruth().predicate() + state2.groundTruth().object();
        TuteeVerifyResponse commanding = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-helper-2", "黑盒测试", commandingText),
                "9"
        );
        assertThat(commanding.conceptRepaired()).isTrue();
        TeachingHelperFeedback cmdHelper = commanding.teachingHelper();
        assertThat(cmdHelper).isNotNull();
        assertThat(cmdHelper.patternCode()).isEqualTo("COMMANDING");
        assertThat(cmdHelper.patternLabel()).isEqualTo("指令灌输倾向");
        assertThat(cmdHelper.tone()).isEqualTo("warning");
        assertThat(cmdHelper.suggestedPrompts()).hasSize(2);

        // 3. CONSTRUCTIVE：准确纠偏且包含“因为/原理/作用”等深度建构阐释
        service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-helper-3", false),
                "9"
        );
        FeynmanTuteeSessionState state3 = stateStore.get(
                "9", "feynman_tutee:sess-helper-3", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();
        String constructiveText = "这里顺序反了，因为按照测试设计的先后原理，"
                + state3.groundTruth().subject() + state3.groundTruth().predicate() + state3.groundTruth().object()
                + "，这样才能在划分有效域的作用基础上精准补测边界。";
        TuteeVerifyResponse constructive = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-helper-3", "黑盒测试", constructiveText),
                "9"
        );
        assertThat(constructive.conceptRepaired()).isTrue();
        assertThat(constructive.teachingHelper().patternCode()).isEqualTo("CONSTRUCTIVE");
        assertThat(constructive.teachingHelper().patternLabel()).isEqualTo("建构式深度讲解");
        assertThat(constructive.teachingHelper().tone()).isEqualTo("positive");
        assertThat(constructive.followUpThoughtQuestion()).containsAnyOf("为什么", "如果");
    }

    @Test
    void tuteeQuizAnswersStrictlyByBeliefStatelearnedMisconceivedUntestedWithoutSpoilerAndIsolatesUsers() {
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        FeynmanEvaluationService service = buildServiceWithFourTriples(stateStore);

        // 生成初始挑战：此时必包含 1 条 MISCONCEIVED，至多 1 条 LEARNED，以及若干 UNTESTED
        TuteeChallengeResponse challenge = service.createTuteeChallenge(
                new TuteeChallengeRequest("黑盒测试", "sess-quiz-1", false),
                "9"
        );
        assertThat(challenge.beliefGraph()).hasSizeGreaterThanOrEqualTo(3);

        // 跨学生访问 -> 404 TUTEE_CHALLENGE_NOT_FOUND
        assertThatThrownBy(() -> service.runTuteeQuiz(
                new TuteeQuizRequest("sess-quiz-1", "黑盒测试"),
                "10"
        )).isInstanceOfSatisfying(AiFailure.class, ex -> {
            assertThat(ex.status()).isEqualTo(HttpStatus.NOT_FOUND);
            assertThat(ex.code()).isEqualTo("TUTEE_CHALLENGE_NOT_FOUND");
        });

        // 尚未全部教会前派学伴去随堂小测：LEARNED 题答对，MISCONCEIVED 与 UNTESTED 题必答错！
        TuteeQuizResponse quizBeforeTeach = service.runTuteeQuiz(
                new TuteeQuizRequest("sess-quiz-1", "黑盒测试"),
                "9"
        );
        assertThat(quizBeforeTeach.sessionId()).isEqualTo("sess-quiz-1");
        assertThat(quizBeforeTeach.totalQuestions()).isEqualTo(3);
        assertThat(quizBeforeTeach.items()).hasSize(3);
        assertThat(quizBeforeTeach.allPassed()).isFalse();

        for (TuteeQuizItemResult item : quizBeforeTeach.items()) {
            assertThat(item.options()).hasSize(4);
            assertThat(item.options()).extracting(QuizOptionView::key).containsExactly("A", "B", "C", "D");
            if ("LEARNED".equals(item.beliefStatusUsed())) {
                assertThat(item.tuteeCorrect()).isTrue();
            } else if ("MISCONCEIVED".equals(item.beliefStatusUsed())) {
                assertThat(item.tuteeCorrect()).isFalse();
                assertThat(item.tuteeReasoning()).isNotBlank();
                // remediationTip 不直接剧透“正确答案是 A/B/C/D”
                assertThat(item.remediationTip())
                        .doesNotContain("正确答案是A", "正确答案是B", "正确答案是C", "正确答案是D",
                                "选A", "选B", "选C", "选D");
            } else if ("UNTESTED".equals(item.beliefStatusUsed())) {
                assertThat(item.tuteeCorrect()).isFalse();
                assertThat(item.tuteeReasoning()).contains("还没");
            }
        }

        // 现在学生把所有未掌握的边全部向学伴讲清楚！
        FeynmanTuteeSessionState state = stateStore.get(
                "9", "feynman_tutee:sess-quiz-1", "feynman_tutee_session", FeynmanTuteeSessionState.class
        ).orElseThrow();
        StringBuilder teachAll = new StringBuilder("这里关系写反了，因为从测试设计原理来看：");
        for (FeynmanSessionState.TripleItem t : state.groundTruthTriples()) {
            teachAll.append(t.subject()).append(t.predicate()).append(t.object()).append("；");
        }
        TuteeVerifyResponse verifiedAll = service.verifyTuteeCritique(
                new TuteeVerifyRequest("sess-quiz-1", "黑盒测试", teachAll.toString()),
                "9"
        );
        assertThat(verifiedAll.masteredEdgeCount()).isEqualTo(verifiedAll.totalEdgeCount());

        // 再次派学伴参加随堂小测：全部考察边均为 LEARNED，3 题全对（100%）！且正确选项按索引轮转不全为 A
        TuteeQuizResponse quizAfterTeach = service.runTuteeQuiz(
                new TuteeQuizRequest("sess-quiz-1", "黑盒测试"),
                "9"
        );
        assertThat(quizAfterTeach.totalQuestions()).isEqualTo(3);
        assertThat(quizAfterTeach.correctCount()).isEqualTo(3);
        assertThat(quizAfterTeach.masteryScorePercent()).isEqualTo(100);
        assertThat(quizAfterTeach.allPassed()).isTrue();
        assertThat(quizAfterTeach.items()).allSatisfy(item -> {
            assertThat(item.tuteeCorrect()).isTrue();
            assertThat(item.beliefStatusUsed()).isEqualTo("LEARNED");
        });
        assertThat(quizAfterTeach.items().stream().map(TuteeQuizItemResult::tuteeSelectedKey).distinct().count())
                .isGreaterThan(1L);
    }

    @Test
    void feynmanControllerExposesTuteeQuizEndpointWithStudentOnlySecurityAndLegacyConstructorCompatibility() throws Exception {
        // 验证旧版构造器重载 100% 向后兼容
        TuteeChallengeResponse legacyChallenge = new TuteeChallengeResponse(
                true, "s1", 1, "主题", "笔记", "请教", "提示");
        assertThat(legacyChallenge.beliefGraph()).isEmpty();
        assertThat(legacyChallenge.totalEdgeCount()).isZero();

        TuteeVerifyResponse legacyVerify = new TuteeVerifyResponse(
                "s1", 1, "主题", true, true, 2, 0, 0, 100.0,
                "方向颠倒", new FeynmanEvaluateResponse.TripleEvidence("A", "前置于", "B", 1.0),
                "回应", "诊断", true);
        assertThat(legacyVerify.beliefGraph()).isEmpty();
        assertThat(legacyVerify.teachingHelper()).isNull();

        FeynmanTuteeSessionState legacyState = new FeynmanTuteeSessionState(
                "s1", "9", "主题", 1, "DIRECTION_REVERSAL", "方向颠倒",
                new FeynmanSessionState.TripleItem("A", "前置于", "B"),
                new FeynmanSessionState.TripleItem("B", "前置于", "A"),
                "「B」前置于「A」", "提示", "笔记");
        assertThat(legacyState.beliefEdges()).isEmpty();
        assertThat(legacyState.groundTruthTriples()).isEmpty();

        // 验证 Controller /api/ai/feynman/tutee/quiz 路由与 STUDENT 鉴权
        try (AnnotationConfigWebApplicationContext ctx = new AnnotationConfigWebApplicationContext()) {
            ctx.setServletContext(new MockServletContext());
            ctx.register(QuizControllerWebConfig.class);
            ctx.refresh();
            FeynmanEvaluationService mockSvc = ctx.getBean(FeynmanEvaluationService.class);
            MockMvc mvc = MockMvcBuilders.webAppContextSetup(ctx)
                    .addFilters(ctx.getBean(FilterChainProxy.class))
                    .build();

            String payload = "{\"sessionId\":\"sess-quiz-1\",\"knowledgePoint\":\"黑盒测试\"}";
            mvc.perform(post("/api/ai/feynman/tutee/quiz")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isUnauthorized());

            mvc.perform(post("/api/ai/feynman/tutee/quiz")
                            .header("Authorization", "Bearer admin-jwt")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isForbidden());

            when(mockSvc.runTuteeQuiz(any(), eq("9"))).thenReturn(new TuteeQuizResponse(
                    "sess-quiz-1",
                    "黑盒测试",
                    1,
                    1,
                    100,
                    true,
                    "学伴全部答对！",
                    List.of(new TuteeQuizItemResult(
                            1,
                            "等价类划分 — 前置于",
                            "关于「等价类划分」在「前置于」关系上的正确表述是？",
                            List.of(
                                    new QuizOptionView("A", "等价类划分前置于边界值分析"),
                                    new QuizOptionView("B", "边界值分析前置于等价类划分"),
                                    new QuizOptionView("C", "等价类划分并不前置于边界值分析"),
                                    new QuizOptionView("D", "等价类划分前置于判定表")
                            ),
                            "A",
                            true,
                            "LEARNED",
                            "你刚才教过我等价类划分前置于边界值分析，所以我选 A。",
                            "已掌握该关联。"
                    ))
            ));

            mvc.perform(post("/api/ai/feynman/tutee/quiz")
                            .header("Authorization", "Bearer student-jwt")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(payload))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.sessionId").value("sess-quiz-1"))
                    .andExpect(jsonPath("$.allPassed").value(true))
                    .andExpect(jsonPath("$.items[0].beliefStatusUsed").value("LEARNED"));
        }
    }

    @EnableWebSecurity
    @EnableWebMvc
    @Import({AiSecurityConfig.class, AiExceptionHandler.class})
    static class QuizControllerWebConfig {
        @Bean
        AiJwtFilter algoBoQuizTestJwtFilter() {
            AiJwtService jwt = mock(AiJwtService.class);
            when(jwt.parse("admin-jwt")).thenReturn(Jwts.claims().subject("1").add("role", "ADMIN").build());
            when(jwt.parse("student-jwt")).thenReturn(Jwts.claims().subject("9").add("role", "STUDENT").build());
            AiTokenRevocationChecker checker = mock(AiTokenRevocationChecker.class);
            return new AiJwtFilter(jwt, checker, "internal-secret");
        }

        @Bean
        FeynmanEvaluationService algoBoQuizTestEvaluationService() {
            return mock(FeynmanEvaluationService.class);
        }

        @Bean
        FeynmanController algoBoQuizTestFeynmanController(FeynmanEvaluationService service) {
            return new FeynmanController(service);
        }
    }
}
