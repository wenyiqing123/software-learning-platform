package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.BoundedInMemoryAgentStateStore;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.openai.OpenAiChatOptions;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FeynmanEvaluationServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static AiModelClient modelReturning(String text) {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "test-model", 0.2, 512, Duration.ofSeconds(5));
        return new AiModelClient(settings, chatModel);
    }

    @Test
    void returnsStructuredJsonDiagnosisAndFiltersOutHallucinatedTriples() throws Exception {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        PythonTriple realOne = new PythonTriple("需求分析", "输出", "软件需求规格说明书", 0.92);
        PythonTriple realTwo = new PythonTriple("需求分析", "使用", "数据流图DFD", 0.85);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(new PythonEntity("需求分析", "需求分析", "DICT", 1.0)),
                        List.of(realOne, realTwo),
                        "raw-prompt",
                        true,
                        "template"
                ));

        String fencedJson = """
                ```json
                {
                  "coveredPoints": ["明确了需求分析需要梳理用户业务需求。"],
                  "missingTriples": [
                    {"subject": "需求分析", "predicate": "输出", "object": "软件需求规格说明书"},
                    {"subject": "虚构实体", "predicate": "虚构关系", "object": "虚假对象"}
                  ],
                  "misconceptions": ["注意区分 **需求分析** 与后续系统设计阶段。"],
                  "followUpQuestion": "需求分析完成后通常交付什么规范化文档？"
                }
                ```
                """;
        FeynmanEvaluationService service = new FeynmanEvaluationService(knowledge, modelReturning(fencedJson), json);

        FeynmanEvaluateResponse result = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析就是先搞清楚用户想要系统解决什么业务问题。",
                3L
        ));

        assertThat(result.knowledgePoint()).isEqualTo("需求分析");
        assertThat(result.coveredPoints()).containsExactly("明确了需求分析需要梳理用户业务需求。");
        assertThat(result.missingTriples())
                .hasSize(1)
                .first()
                .satisfies(t -> {
                    assertThat(t.subject()).isEqualTo("需求分析");
                    assertThat(t.object()).isEqualTo("软件需求规格说明书");
                    assertThat(t.score()).isEqualTo(0.92);
                });
        assertThat(result.misconceptions()).containsExactly("注意区分 **需求分析** 与后续系统设计阶段。");
        assertThat(result.followUpQuestion()).contains("规范化文档");
        assertThat(result.evidenceTriples()).hasSize(2);

        String serialized = json.writeValueAsString(result);
        assertThat(serialized).doesNotContain("systemPrompt").doesNotContain("只输出一个合法的 JSON 对象");
    }

    @Test
    void degradesGracefullyWhenModelReturnsPlainTextInsteadOfStrictJson() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        PythonTriple realOne = new PythonTriple("数据流图DFD", "组成", "加工", 0.90);
        PythonTriple realTwo = new PythonTriple("数据流图DFD", "组成", "数据存储", 0.88);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "数据流图",
                        List.of(),
                        List.of(realOne, realTwo),
                        "raw-prompt",
                        true,
                        "template"
                ));

        FeynmanEvaluationService service = new FeynmanEvaluationService(
                knowledge,
                modelReturning("你已经提到了数据流图DFD里的加工，不过还没有说明数据存储如何表示。"),
                json
        );

        FeynmanEvaluateResponse result = service.evaluate(new FeynmanEvaluateRequest(
                "数据流图",
                "数据流图DFD里面有加工节点负责处理输入数据流。",
                null
        ));

        assertThat(result.coveredPoints()).isNotEmpty();
        assertThat(result.missingTriples()).extracting(FeynmanEvaluateResponse.TripleEvidence::object)
                .containsExactly("数据存储");
        assertThat(result.misconceptions()).singleElement().asString()
                .contains("结构化诊断结果未完整生成")
                .doesNotContain("没有说明数据存储");
        assertThat(result.followUpQuestion()).isNotBlank();
        assertThat(result.evidenceTriples()).hasSize(2);
    }

    @Test
    void throwsUnavailableWhenGraphServiceFailsAndNeverFakesTriples() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        ChatModel chatModel = mock(ChatModel.class);
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "test-model", 0.2, 512, Duration.ofSeconds(5));
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("Bridge down", null));

        FeynmanEvaluationService service = new FeynmanEvaluationService(
                knowledge, new AiModelClient(settings, chatModel), json);

        assertThatThrownBy(() -> service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析旨在明确软件目标、约束条件与验收标准。",
                3L
        ))).isInstanceOf(KnowledgeServiceUnavailableException.class);
        verifyNoInteractions(chatModel);
    }

    @Test
    void handlesEmptyEvidenceHonestlyWithoutCallingLanguageModel() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        ChatModel chatModel = mock(ChatModel.class);
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "test-model", 0.2, 512, Duration.ofSeconds(5));
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse("未知主题", List.of(), List.of(), "prompt", false, "tpl"));

        FeynmanEvaluationService service = new FeynmanEvaluationService(
                knowledge, new AiModelClient(settings, chatModel), json);

        FeynmanEvaluateResponse result = service.evaluate(new FeynmanEvaluateRequest(
                "未知主题",
                "这是我尝试用自己的话来解释一个未知的软件工程概念。",
                null
        ));

        assertThat(result.evidenceTriples()).isEmpty();
        assertThat(result.missingTriples()).isEmpty();
        assertThat(result.misconceptions()).singleElement().asString().contains("暂未检索到");
        verifyNoInteractions(chatModel);
    }

    @Test
    void passesRaisedMaxTokensBudgetAndSanitizesTruncatedJsonFallback() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        PythonTriple realOne = new PythonTriple("需求分析", "交付文档", "软件需求规格说明书", 0.90);
        PythonTriple realTwo = new PythonTriple("需求分析", "方法", "结构化分析SA", 0.85);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(new PythonEntity("需求分析", "需求分析", "DICT", 1.0)),
                        List.of(realOne, realTwo),
                        "raw-prompt",
                        true,
                        "template"
                ));

        ChatModel chatModel = mock(ChatModel.class);
        String truncatedJson = "{\"coveredPoints\":[\"要点1\"],\"missingTriples\":[{\"subject\":\"需求分析\",\"object";
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(truncatedJson)))));

        // 刻意将默认 settings.maxTokens 设为 512，验证费曼调用显式抬升至 4096
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "deepseek-flash", 0.2, 512, Duration.ofSeconds(5));
        FeynmanEvaluationService service = new FeynmanEvaluationService(
                knowledge, new AiModelClient(settings, chatModel), json);

        FeynmanEvaluateResponse result = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析阶段主要确定软件系统需要具备哪些功能与业务约束条件。",
                1L
        ));

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        OpenAiChatOptions capturedOptions = (OpenAiChatOptions) promptCaptor.getValue().getOptions();
        assertThat(capturedOptions).isNotNull();
        assertThat(capturedOptions.getMaxTokens()).isEqualTo(4096);

        assertThat(result.evidenceTriples()).hasSize(2);
        assertThat(result.followUpQuestion()).isNotBlank();
        assertThat(result.misconceptions())
                .singleElement()
                .asString()
                .contains("结构化诊断结果未完整生成")
                .doesNotContain("{")
                .doesNotContain("\"coveredPoints\"")
                .doesNotContain("\"missingTriples\"")
                .doesNotContain("\"subject\"");
    }

    @Test
    void convergesAcrossMultipleRoundsIsolatesUsersResetsSessionAndRespectsOffline503() throws Exception {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        PythonTriple t1 = new PythonTriple("需求分析", "输出", "软件需求规格说明书", 0.94);
        PythonTriple t2 = new PythonTriple("需求分析", "使用", "数据流图DFD", 0.88);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析", List.of(), List.of(t1, t2), "raw-prompt", true, "template"));

        ChatModel chatModel = mock(ChatModel.class);
        String round1Reply = """
                {
                  "coveredPoints": ["明确了需求分析输出软件需求规格说明书。"],
                  "missingTriples": [{"subject": "需求分析", "predicate": "使用", "object": "数据流图DFD"}],
                  "misconceptions": [],
                  "followUpQuestion": "需求分析通常还会借助哪种图形工具来建模数据流动？"
                }
                """;
        String round2Reply = """
                {
                  "coveredPoints": ["明确了需求分析输出软件需求规格说明书。", "补充说明了数据流图DFD用于刻画数据流向。"],
                  "missingTriples": [],
                  "misconceptions": [],
                  "followUpQuestion": "结合真实工程项目，规格说明书评审通常由哪些角色参与？"
                }
                """;
        String otherStudentReply = """
                {
                  "coveredPoints": ["阐述了需求收集访谈过程。"],
                  "missingTriples": [{"subject": "需求分析", "predicate": "输出", "object": "软件需求规格说明书"}],
                  "misconceptions": [],
                  "followUpQuestion": "访谈结束后形成的正式文档是什么？"
                }
                """;
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(round1Reply)))))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(round2Reply)))))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(otherStudentReply)))))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(round1Reply)))));

        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "deepseek-chat", 0.2, 512, Duration.ofSeconds(5));
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        FeynmanEvaluationService service = new FeynmanEvaluationService(
                new KnowledgeRetrievalEnhancer(knowledge),
                new AiModelClient(settings, chatModel),
                json,
                stateStore
        );

        // 第 1 轮（学生 9）
        FeynmanEvaluateResponse r1 = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析阶段主要把业务边界梳理清楚并最终产出软件需求规格说明书。",
                3L
        ), "9");
        assertThat(r1.sessionId()).startsWith("feyn-");
        assertThat(r1.round()).isEqualTo(1);
        assertThat(r1.newlyCoveredPoints()).containsExactly("明确了需求分析输出软件需求规格说明书。");
        assertThat(r1.cumulativeCoveredPoints()).containsExactly("明确了需求分析输出软件需求规格说明书。");
        assertThat(r1.remainingMissingCount()).isEqualTo(1);
        assertThat(r1.sessionCompleted()).isFalse();

        // 第 2 轮携带同一 sessionId 续讲：保留第 1 轮要点并达成收敛
        FeynmanEvaluateResponse r2 = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "同时还会使用数据流图DFD表达功能之间的数据输入、加工与存储关系。",
                3L,
                r1.sessionId(),
                false
        ), "9");
        assertThat(r2.sessionId()).isEqualTo(r1.sessionId());
        assertThat(r2.round()).isEqualTo(2);
        assertThat(r2.newlyCoveredPoints()).containsExactly("补充说明了数据流图DFD用于刻画数据流向。");
        assertThat(r2.cumulativeCoveredPoints()).containsExactly(
                "明确了需求分析输出软件需求规格说明书。",
                "补充说明了数据流图DFD用于刻画数据流向。"
        );
        assertThat(r2.coveredPoints()).hasSize(2);
        assertThat(r2.remainingMissingCount()).isZero();
        assertThat(r2.sessionCompleted()).isTrue();

        // 验证第 2 轮传入模型的提示词包含前序要点与上一轮追问，且保存的状态不含后台系统提示词
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel, times(2)).call(promptCaptor.capture());
        String secondRoundPromptText = promptCaptor.getAllValues().get(1).getContents();
        assertThat(secondRoundPromptText)
                .contains("前序轮次已确认覆盖要点")
                .contains("明确了需求分析输出软件需求规格说明书")
                .contains("上一轮启发式追问");
        FeynmanSessionState savedState = stateStore.get("9", "feynman:" + r1.sessionId(), "feynman_session", FeynmanSessionState.class)
                .orElseThrow();
        assertThat(savedState.round()).isEqualTo(2);
        assertThat(savedState.history()).hasSize(2);
        assertThat(io.agentscope.core.util.JsonUtils.getJsonCodec().toJson(savedState))
                .doesNotContain("只输出一个合法的紧凑 JSON 对象");

        // 跨用户隔离：学生 10 使用相同 sessionId 仍是第 1 轮，且删除不影响学生 9
        FeynmanEvaluateResponse otherUserResp = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析通过用户访谈了解功能期待并记录核心业务规则。",
                3L,
                r1.sessionId(),
                false
        ), "10");
        assertThat(otherUserResp.round()).isEqualTo(1);
        service.resetSession(r1.sessionId(), "10");
        assertThat(stateStore.exists("9", "feynman:" + r1.sessionId())).isTrue();

        // 学生 9 手动 resetSession 后重新从第 1 轮开始
        service.resetSession(r1.sessionId(), "9");
        FeynmanEvaluateResponse restarted = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "重新开始阐述需求分析的核心目标与最终输出文档形式。",
                3L,
                r1.sessionId(),
                false
        ), "9");
        assertThat(restarted.round()).isEqualTo(1);

        // 切换知识点自动重置轮次 + 离线 503 诚实报错
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("Bridge down", null));
        assertThatThrownBy(() -> service.evaluate(new FeynmanEvaluateRequest(
                "数据流图",
                "数据流图由外部实体、加工、数据流与数据存储组成。",
                3L,
                r1.sessionId(),
                false
        ), "9")).isInstanceOf(KnowledgeServiceUnavailableException.class);
    }

    @Test
    void retriesWithConfiguredMaxTokensWhenLocalServerRejectsOversizedLimit() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        PythonTriple realOne = new PythonTriple("需求分析", "交付文档", "软件需求规格说明书", 0.90);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(new PythonEntity("需求分析", "需求分析", "DICT", 1.0)),
                        List.of(realOne),
                        "raw-prompt",
                        true,
                        "template"
                ));

        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            OpenAiChatOptions options = (OpenAiChatOptions) prompt.getOptions();
            if (options != null && options.getMaxTokens() != null && options.getMaxTokens() > 1024) {
                throw new IllegalStateException(
                        "400 invalid_request_error: max_tokens is outside the configured generation limit");
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage("""
                    {
                      "coveredPoints": ["说明了需求分析形成软件需求规格说明书。"],
                      "missingTriples": [],
                      "misconceptions": [],
                      "followUpQuestion": "规格说明书中非功能需求通常涵盖哪些维度？"
                    }
                    """))));
        });

        ModelSettings settings = new ModelSettings(
                "http://127.0.0.1:8998/v1", "local-key", "qwen35-base", 0.2, 1024, Duration.ofSeconds(5));
        FeynmanEvaluationService service = new FeynmanEvaluationService(
                knowledge, new AiModelClient(settings, chatModel), json);

        FeynmanEvaluateResponse result = service.evaluate(new FeynmanEvaluateRequest(
                "需求分析",
                "需求分析旨在明确需求并产出软件需求规格说明书。",
                1L
        ));

        verify(chatModel, times(2)).call(any(Prompt.class));
        assertThat(result.coveredPoints()).containsExactly("说明了需求分析形成软件需求规格说明书。");
        assertThat(result.missingTriples()).isEmpty();
    }
}
