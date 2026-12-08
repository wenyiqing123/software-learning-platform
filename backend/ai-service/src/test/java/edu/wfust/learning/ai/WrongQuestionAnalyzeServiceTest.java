package edu.wfust.learning.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.OptionItem;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.StaticDiagnosisItem;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.TripleInput;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeRequest;
import edu.wfust.learning.ai.WrongQuestionAnalyzeModels.WrongQuestionAnalyzeResponse;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class WrongQuestionAnalyzeServiceTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    private WrongQuestionAnalyzeRequest sampleRequest() {
        return new WrongQuestionAnalyzeRequest(
                "以下关于用例图（Use Case Diagram）的说法中，哪一项是正确的？",
                List.of(
                        new OptionItem("A", "用例图用于描述系统内部类之间的继承关系"),
                        new OptionItem("B", "用例图从参与者视角描述系统提供的功能需求")
                ),
                List.of("B"),
                List.of("A"),
                "用例图属于需求分析阶段的功能建模工具，关注参与者与系统提供的用例目标。",
                List.of(new StaticDiagnosisItem("A", "混淆了用例图与类图的职责边界")),
                "UML 用例图",
                List.of(new TripleInput("UML用例图", "描述", "参与者与系统功能边界", 0.95))
        );
    }

    @Test
    void analyze_parsesValidLlmJsonResponse() {
        AiModelClient aiClient = mock(AiModelClient.class);
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        String json = """
                {
                  "errorType": "概念混淆",
                  "rootCause": "你将类图描述静态类结构的职责误认为是用例图的职责。",
                  "conceptContrast": "用例图表达外部参与者与功能目标；类图表达静态类与继承关系。",
                  "relatedTriples": [
                    {"subject": "UML用例图", "predicate": "描述", "object": "参与者与系统功能边界", "interpretation": "直接说明用例图关注功能边界而非类继承"}
                  ],
                  "remediationSteps": ["对比用例图与类图的核心要素", "完成2道UML建模辨析题"]
                }
                """;
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(new AssistantMessage(json))));
        when(aiClient.call(anyString(), anyString(), anyInt())).thenReturn(chatResponse);

        WrongQuestionAnalyzeService service = new WrongQuestionAnalyzeService(aiClient, enhancer, objectMapper);
        WrongQuestionAnalyzeResponse response = service.analyze(sampleRequest());

        assertThat(response.source()).isEqualTo("LLM");
        assertThat(response.errorType()).isEqualTo("概念混淆");
        assertThat(response.rootCause()).contains("类图");
        assertThat(response.relatedTriples()).hasSize(1);
        assertThat(response.remediationSteps()).hasSize(2);
    }

    @Test
    void analyze_fallsBackToRuleWhenLlmThrowsOrReturnsInvalidJson() {
        AiModelClient aiClient = mock(AiModelClient.class);
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(aiClient.call(anyString(), anyString(), anyInt())).thenThrow(new IllegalStateException("timeout"));

        WrongQuestionAnalyzeService service = new WrongQuestionAnalyzeService(aiClient, enhancer, objectMapper);
        WrongQuestionAnalyzeResponse response = service.analyze(sampleRequest());

        assertThat(response.source()).isEqualTo("RULE_FALLBACK");
        assertThat(response.errorType()).isEqualTo("概念混淆");
        assertThat(response.rootCause()).contains("A").contains("B").contains("混淆了用例图与类图的职责边界");
        assertThat(response.relatedTriples()).hasSize(1);
        assertThat(response.remediationSteps()).isNotEmpty();
    }

    @Test
    void analyze_dropsFabricatedTriplesWhenGraphEmptyAndFiltersAgainstWhitelist() {
        AiModelClient aiClient = mock(AiModelClient.class);
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        String fabricatedJson = """
                {
                  "errorType": "概念混淆",
                  "rootCause": "概念边界混淆。",
                  "conceptContrast": "对比辨析。",
                  "relatedTriples": [
                    {"subject": "虚构节点", "predicate": "依赖", "object": "不存在概念", "interpretation": "模型编造"},
                    {"subject": "UML用例图", "predicate": "描述", "object": "参与者与系统功能边界", "interpretation": "真实图谱证据"}
                  ],
                  "remediationSteps": ["核对教材定义"]
                }
                """;
        when(aiClient.call(anyString(), anyString(), anyInt()))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(fabricatedJson)))));

        WrongQuestionAnalyzeService service = new WrongQuestionAnalyzeService(aiClient, enhancer, objectMapper);

        // 1) 无图谱三元组输入时，模型编造的 relatedTriples 必须强制过滤为空
        WrongQuestionAnalyzeRequest noTripleReq = new WrongQuestionAnalyzeRequest(
                "题干", List.of(), List.of("B"), List.of("A"), "解析", List.of(), "UML 用例图", List.of());
        WrongQuestionAnalyzeResponse emptyTriplesResp = service.analyze(noTripleReq);
        assertThat(emptyTriplesResp.source()).isEqualTo("LLM");
        assertThat(emptyTriplesResp.relatedTriples()).isEmpty();

        // 2) 有真实三元组输入时，仅保留白名单内的真实三元组
        WrongQuestionAnalyzeResponse groundedResp = service.analyze(sampleRequest());
        assertThat(groundedResp.relatedTriples()).singleElement().satisfies(t -> {
            assertThat(t.subject()).isEqualTo("UML用例图");
            assertThat(t.object()).isEqualTo("参与者与系统功能边界");
            assertThat(t.interpretation()).isEqualTo("真实图谱证据");
        });
    }
}
