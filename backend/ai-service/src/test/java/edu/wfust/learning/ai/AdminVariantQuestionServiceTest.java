package edu.wfust.learning.ai;

import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsRequest;
import edu.wfust.learning.ai.AdminVariantQuestionModels.GenerateVariantDraftsResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AdminVariantQuestionServiceTest {

    private static ModelSettings configuredSettings() {
        return new ModelSettings("https://example.invalid", "k", "mock-model", 0.2, 768, Duration.ofSeconds(5));
    }

    @Test
    void returnsHonestEmptyNoticeWhenGraphHasNoTriples() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("空白知识点", List.of(), List.of(), "", false, ""));

        AdminVariantQuestionService service = new AdminVariantQuestionService(
                enhancer, new AiModelClient(configuredSettings(), mock(ChatModel.class)), new ObjectMapper());
        GenerateVariantDraftsResponse resp = service.generateDrafts(
                new GenerateVariantDraftsRequest(1L, 99L, "空白知识点", "UNDERSTAND", 3));

        assertThat(resp.drafts()).isEmpty();
        assertThat(resp.graphTripleCount()).isZero();
        assertThat(resp.notice()).contains("暂未检索到可用三元组");
    }

    @Test
    void refinesStemsWhilePreservingAnswerMappingAndV12ImportRows() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "黑盒测试",
                        List.of(),
                        List.of(
                                new PythonTriple("黑盒测试", "包含", "等价类划分", 0.9),
                                new PythonTriple("黑盒测试", "包含", "边界值分析", 0.88),
                                new PythonTriple("白盒测试", "包含", "路径覆盖", 0.86)
                        ),
                        "",
                        true,
                        ""
                ));
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage("""
                        [{"draftId":"vd-1","stem":"在设计登录表单测试用例时，关于黑盒测试的关系判断哪一项正确？"}]
                        """)))));

        AdminVariantQuestionService service = new AdminVariantQuestionService(
                enhancer, new AiModelClient(configuredSettings(), chatModel), new ObjectMapper());
        GenerateVariantDraftsResponse resp = service.generateDrafts(
                new GenerateVariantDraftsRequest(2L, 12L, "黑盒测试", "APPLY", 2));

        assertThat(resp.source()).isEqualTo(AdminVariantQuestionModels.SOURCE_LLM_REFINED);
        assertThat(resp.drafts()).hasSize(2);
        assertThat(resp.drafts().get(0).stem()).contains("登录表单测试用例");
        assertThat(resp.importJsonPreview()).hasSize(2);
        assertThat(resp.importJsonPreview().get(0)).containsEntry("type", "SINGLE");
    }

    @Test
    void fallsBackToDeterministicDraftsWhenLlmFails() {
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(),
                        List.of(
                                new PythonTriple("需求分析", "前置于", "概要设计", 0.9),
                                new PythonTriple("概要设计", "前置于", "详细设计", 0.88)
                        ),
                        "",
                        true,
                        ""
                ));
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenThrow(new RuntimeException("model down"));

        AdminVariantQuestionService service = new AdminVariantQuestionService(
                enhancer, new AiModelClient(configuredSettings(), chatModel), new ObjectMapper());
        GenerateVariantDraftsResponse resp = service.generateDrafts(
                new GenerateVariantDraftsRequest(1L, 5L, "需求分析", "ANALYZE", 2));

        assertThat(resp.source()).isEqualTo(AdminVariantQuestionModels.SOURCE_RULE_FALLBACK);
        assertThat(resp.drafts()).hasSize(2);
    }
}
