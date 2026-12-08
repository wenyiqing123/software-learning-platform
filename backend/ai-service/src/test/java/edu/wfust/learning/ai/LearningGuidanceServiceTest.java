package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LearningGuidanceServiceTest {
    private final JsonMapper json = JsonMapper.builder().build();

    private static AiModelClient modelReturning(String text) {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(text)))));
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "test-key", "test-model", 0.2, 512, Duration.ofSeconds(5));
        return new AiModelClient(settings, chatModel);
    }

    private static LearningGuidanceRequest sampleRequest() {
        return new LearningGuidanceRequest(
                "基础知识薄弱型",
                "数据流图DFD 与 软件需求规格说明书 未达标且共享先修 需求分析 偏弱",
                List.of(
                        new LearningGuidanceRequest.StepInput("需求分析", "需求分析", 32.0, "补齐共享先修", List.of(), "课程小节与证据微课", 20),
                        new LearningGuidanceRequest.StepInput("数据流图DFD", "数据流图DFD", 41.0, "核心薄弱攻坚", List.of("需求分析"), "专项练习", 15)
                ),
                List.of("需求分析 (32%)", "数据流图DFD (41%)")
        );
    }

    @Test
    void parsesJsonStripsThinkBlocksSanitizesExternalUrlsAndIncludesGraphHighlights() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(new PythonEntity("需求分析", "需求分析", "DICT", 1.0)),
                        List.of(
                                new PythonTriple("需求分析", "输出", "软件需求规格说明书", 0.95),
                                new PythonTriple("需求分析", "使用", "数据流图DFD", 0.89)
                        ),
                        "raw-prompt",
                        true,
                        "template"
                ));

        String rawModelOutput = """
                <think>思考先修关系和学习顺序...</think>
                ```json
                {
                  "overview": "先补齐 需求分析 才能打通后续 数据流图DFD 建模逻辑。",
                  "stepAdvice": [
                    {
                      "knowledgePoint": "需求分析",
                      "focus": "梳理系统边界与用户目标验证。",
                      "resourceTip": "结合课程小节与B站视频巩固，避免访问 https://example.com/fake 。"
                    },
                    {
                      "knowledgePoint": "数据流图DFD",
                      "focus": "掌握四类元素与父子图平衡规则。",
                      "resourceTip": "完成专项练习后进入错题巩固。"
                    }
                  ],
                  "encouragement": "循序推进并点击再诊断验证提升！"
                }
                ```
                """;

        LearningGuidanceService service = new LearningGuidanceService(knowledge, modelReturning(rawModelOutput), json);
        LearningGuidanceResponse response = service.generate(sampleRequest());

        assertThat(response.source()).isEqualTo("LLM_GROUNDED");
        assertThat(response.overview()).contains("需求分析", "数据流图DFD");
        assertThat(response.overview()).doesNotContain("<think>");
        assertThat(response.stepAdvice()).hasSize(2);
        assertThat(response.stepAdvice().getFirst().resourceTip())
                .doesNotContain("https://example.com")
                .doesNotContain("B站视频")
                .contains("平台课程资源");
        assertThat(response.evidenceHighlights())
                .containsExactly("需求分析 — 输出 — 软件需求规格说明书", "需求分析 — 使用 — 数据流图DFD");
        assertThat(response.encouragement()).contains("再诊断");
    }

    @Test
    void skipsGraphGracefullyWhenBridgeOfflineAndFallsBackWhenModelOutputIsNonJson() {
        PythonKnowledgeClient knowledge = mock(PythonKnowledgeClient.class);
        when(knowledge.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("Python bridge offline", null));

        LearningGuidanceService service = new LearningGuidanceService(
                knowledge,
                modelReturning("这是一段非结构化纯文本建议，没有按 JSON 格式返回。"),
                json
        );

        LearningGuidanceResponse response = service.generate(sampleRequest());
        assertThat(response.source()).isEqualTo("RULE_FALLBACK");
        assertThat(response.evidenceHighlights()).isEmpty();
        assertThat(response.overview()).contains("基础知识薄弱型", "需求分析", "数据流图DFD");
        assertThat(response.stepAdvice()).hasSize(2);
        assertThat(response.stepAdvice().get(0).knowledgePoint()).isEqualTo("需求分析");
        assertThat(response.stepAdvice().get(1).resourceTip()).contains("专项练习");
    }
}
