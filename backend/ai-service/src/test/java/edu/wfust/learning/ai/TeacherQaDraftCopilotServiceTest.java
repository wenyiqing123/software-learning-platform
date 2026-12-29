package edu.wfust.learning.ai;

import edu.wfust.learning.ai.TeacherQaCopilotModels.TeacherQaDraftRequest;
import edu.wfust.learning.ai.TeacherQaCopilotModels.TeacherQaDraftResponse;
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

class TeacherQaDraftCopilotServiceTest {

    private static ModelSettings configuredSettings() {
        return new ModelSettings("https://example.invalid", "k", "mock-model", 0.2, 640, Duration.ofSeconds(5));
    }

    private static ChatResponse jsonChat(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
    }

    @Test
    void returnsLlmDraftWhenModelOutputIsValidAndConsistentWithGraph() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenReturn(jsonChat("""
                        {"draftReply":"建议先理清需求分析前置于概要设计，想一想如果跳过需求直接画架构会出现什么风险？","pedagogicalMoves":["锚定前置依赖","反问引导思考"]}
                        """));
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(),
                        List.of(new PythonTriple("需求分析", "前置于", "概要设计", 0.92)),
                        "",
                        true,
                        ""
                ));

        TeacherQaDraftCopilotService service = new TeacherQaDraftCopilotService(
                new AiModelClient(configuredSettings(), chatModel), enhancer, new ObjectMapper());
        TeacherQaDraftResponse resp = service.draftReply(new TeacherQaDraftRequest(
                101L, "为什么需求分析要先于概要设计？", "需求分析", "SOCRATIC_PROBE", "先修链掌握偏低"));

        assertThat(resp.source()).isEqualTo(TeacherQaCopilotModels.SOURCE_LLM);
        assertThat(resp.strategy()).isEqualTo(TeacherQaCopilotModels.STRATEGY_SOCRATIC_PROBE);
        assertThat(resp.groundedTriples()).hasSize(1);
        assertThat(resp.pedagogicalMoves()).containsExactly("锚定前置依赖", "反问引导思考");
    }

    @Test
    void fallsBackToRuleDraftWhenModelContradictsGraphTriple() {
        ChatModel chatModel = mock(ChatModel.class);
        // 故意输出方向颠倒的矛盾断言触发 KG-FVA 守卫
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenReturn(jsonChat("""
                        {"draftReply":"其实概要设计前置于需求分析，写完设计再补需求就行。","pedagogicalMoves":["错误说法"]}
                        """));
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "需求分析",
                        List.of(),
                        List.of(new PythonTriple("需求分析", "前置于", "概要设计", 0.95)),
                        "",
                        true,
                        ""
                ));

        TeacherQaDraftCopilotService service = new TeacherQaDraftCopilotService(
                new AiModelClient(configuredSettings(), chatModel), enhancer, new ObjectMapper());
        TeacherQaDraftResponse resp = service.draftReply(new TeacherQaDraftRequest(
                102L, "需求和设计谁先？", "需求分析", "MISCONCEPTION_CONTRAST", null));

        assertThat(resp.source()).isEqualTo(TeacherQaCopilotModels.SOURCE_RULE_FALLBACK);
        assertThat(resp.fallbackReason()).isEqualTo("FAITHFULNESS_CONTRADICTION_GUARD");
        assertThat(resp.draftReply()).contains("易混反例辨析");
    }

    @Test
    void fallsBackGracefullyWhenModelThrowsAndNoEvidenceExists() {
        ChatModel chatModel = mock(ChatModel.class);
        when(chatModel.call(any(org.springframework.ai.chat.prompt.Prompt.class)))
                .thenThrow(new RuntimeException("connection refused"));
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("未知主题", List.of(), List.of(), "", false, ""));

        TeacherQaDraftCopilotService service = new TeacherQaDraftCopilotService(
                new AiModelClient(configuredSettings(), chatModel), enhancer, new ObjectMapper());
        TeacherQaDraftResponse resp = service.draftReply(new TeacherQaDraftRequest(
                103L, "请问冷门知识点怎么理解？", null, "STEPWISE_SCAFFOLD", null));

        assertThat(resp.source()).isEqualTo(TeacherQaCopilotModels.SOURCE_RULE_FALLBACK);
        assertThat(resp.groundedTriples()).isEmpty();
        assertThat(resp.draftReply()).contains("暂未检索到直接对应的三元组证据");
    }
}
