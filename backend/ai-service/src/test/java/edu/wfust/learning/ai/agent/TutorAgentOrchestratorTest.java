package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.AnswerService;
import edu.wfust.learning.ai.AiModelClient;
import edu.wfust.learning.ai.ComparisonExecutor;
import edu.wfust.learning.ai.GroundedRankedAnswer;
import edu.wfust.learning.ai.KnowledgeRetrievalEnhancer;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.PromptStrategy;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeClient;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.prompt.Prompt;
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class TutorAgentOrchestratorTest {
    private final JsonMapper json = JsonMapper.builder().build();

    @Test
    void executesCoordinatorSubAgentAndToolsStripsOutOfRangeCitationsAndPreservesSocraticPrompt() {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);

        List<Msg> seenCoordinatorMessages = new CopyOnWriteArrayList<>();
        Model mockModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                boolean hasToolResult = messages.stream().anyMatch(m -> m.getRole() == MsgRole.TOOL);
                boolean isLearnerSubAgent = tools != null && tools.stream().anyMatch(t -> "get_student_mastery_map".equals(t.getName()));
                boolean isCoordinator = tools != null && tools.stream().anyMatch(t -> "call_learner_context_analyst".equals(t.getName()));

                if (isLearnerSubAgent) {
                    if (!hasToolResult) {
                        return Flux.just(ChatResponse.builder()
                                .content(List.of(ToolUseBlock.builder()
                                        .id("leaf-mastery-1")
                                        .name("get_student_mastery_map")
                                        .input(Map.of())
                                        .build()))
                                .build());
                    }
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder().text("当前薄弱点是软件测试（保持度 0.41）。").build()))
                            .build());
                }

                if (isCoordinator) {
                    seenCoordinatorMessages.addAll(messages);
                    if (!hasToolResult) {
                        return Flux.just(ChatResponse.builder()
                                .content(List.of(ToolUseBlock.builder()
                                        .id("sub-call-1")
                                        .name("call_learner_context_analyst")
                                        .input(Map.of("message", "分析学生个人掌握度与薄弱点"))
                                        .build()))
                                .build());
                    }
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder()
                                    .text("你的软件测试概念[1]还需要继续巩固[9]，建议先思考等价类与边界值的联系？")
                                    .build()))
                            .usage(new ChatUsage(100, 40, 0.2))
                            .build());
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("直接作答").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonTriple realTriple = new PythonTriple("软件测试", "包含", "边界值分析", 0.96, null);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "分析我的薄弱点",
                        List.of(new PythonEntity("软件测试", "软件测试", "Concept", 0.96)),
                        List.of(realTriple),
                        "prompt",
                        true,
                        "enhanced"
                ));

        LearningContextClient contextClient = mock(LearningContextClient.class);
        when(contextClient.getMasteryMap(any(), any())).thenReturn("{\"points\":[{\"name\":\"软件测试\",\"effectiveMastery\":0.41}]}");

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, mockModel),
                enhancer,
                new LearnerContextTools(contextClient),
                new GraphEvidenceTools(enhancer, contextClient),
                settings
        );

        AnswerRequest request = new AnswerRequest(
                "分析我的软件测试薄弱点", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "sess-1", true);
        AnswerResponse response = orchestrator.executeSync(request, "42", "Bearer stu-jwt");

        assertThat(response.engine()).isEqualTo("agentscope-v3");
        assertThat(response.socraticMode()).isTrue();
        assertThat(response.prompt()).isNull();
        assertThat(response.triples()).containsExactly(realTriple);
        assertThat(response.answer()).contains("[1]").doesNotContain("[9]");
        assertThat(response.usage()).isNotNull();
        assertThat(response.usage().totalTokens()).isEqualTo(140);
        assertThat(response.agentTrace()).extracting(AgentExecutionModels.AgentTraceStep::agentName)
                .contains("TutorCoordinator", "LearnerContextAnalyst");
        assertThat(response.agentTrace()).extracting(AgentExecutionModels.AgentTraceStep::toolName)
                .contains("call_learner_context_analyst", "get_student_mastery_map");
        assertThat(seenCoordinatorMessages.stream()
                .filter(m -> m.getRole() == MsgRole.SYSTEM)
                .map(Msg::getTextContent)
                .findFirst().orElse(""))
                .contains("苏格拉底引导模式");
    }

    @Test
    void preservesV19ZeroEvidenceAndThrows503WhenKnowledgeBridgeOffline() {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 512, Duration.ofSeconds(10));
        AgentScopeProperties props = new AgentScopeProperties();

        Model plainModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("当前课程图谱证据暂未覆盖该问题，建议结合课程重点复核。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer onlineEmptyEnhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(onlineEmptyEnhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("超纲概念", List.of(), List.of(), "prompt", false, "none"));
        LearningContextClient ctxClient = mock(LearningContextClient.class);

        TutorAgentOrchestrator emptyOrchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, plainModel),
                onlineEmptyEnhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(onlineEmptyEnhancer, ctxClient),
                settings
        );

        AnswerResponse zeroResp = emptyOrchestrator.executeSync(
                new AnswerRequest("超纲概念", QaMode.RANKED), "7", "Bearer stu");
        assertThat(zeroResp.triples()).isEmpty();
        assertThat(zeroResp.hasEvidence()).isFalse();
        assertThat(zeroResp.knowledgeMatched()).isFalse();

        KnowledgeRetrievalEnhancer offlineEnhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(offlineEnhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenThrow(new KnowledgeServiceUnavailableException("Bridge down", null));
        AtomicBoolean modelInvokedWhenOffline = new AtomicBoolean(false);
        Model failIfCalledModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                modelInvokedWhenOffline.set(true);
                return Flux.empty();
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };
        TutorAgentOrchestrator offlineOrchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, failIfCalledModel),
                offlineEnhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(offlineEnhancer, ctxClient),
                settings
        );
        assertThatThrownBy(() -> offlineOrchestrator.executeSync(new AnswerRequest("软件工程", QaMode.RANKED), "7", "Bearer stu"))
                .isInstanceOf(KnowledgeServiceUnavailableException.class);
        assertThat(modelInvokedWhenOffline.get()).isFalse();
    }

    @Test
    void respectsRollbackSwitchAndIsolatesResearchCompareEndpoint() {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "fixed-model", 0.2, 512, Duration.ofSeconds(10));
        var legacyChatModel = mock(org.springframework.ai.chat.model.ChatModel.class);
        when(legacyChatModel.call(any(Prompt.class)))
                .thenReturn(new org.springframework.ai.chat.model.ChatResponse(
                        List.of(new org.springframework.ai.chat.model.Generation(new AssistantMessage("经典链路回答")))));
        AiModelClient legacyClient = new AiModelClient(settings, legacyChatModel);
        PythonKnowledgeClient python = mock(PythonKnowledgeClient.class);
        when(python.retrieve(anyString(), anyList(), anyList()))
                .thenReturn(new PythonKnowledgeResponse("什么是瀑布模型", List.of(), List.of(), "", false, "none"));
        ComparisonExecutor comparisons = new ComparisonExecutor(Duration.ofSeconds(30));

        try {
            AnswerService service = new AnswerService(
                    legacyClient, python, new PromptStrategy(json), comparisons, new GroundedRankedAnswer(legacyClient, json));

            TutorAgentOrchestrator mockOrchestrator = mock(TutorAgentOrchestrator.class);
            when(mockOrchestrator.isEnabled()).thenReturn(false);
            // 通过 reflection 或包可见 setter 注入同包仅需直接模拟 AnswerService 暴露行为，此处直接在同包调或用 ReflectionTestUtils
            org.springframework.test.util.ReflectionTestUtils.setField(service, "tutorAgentOrchestrator", mockOrchestrator);

            AnswerResponse disabledResp = service.answer(new AnswerRequest("什么是瀑布模型", QaMode.DIRECT), "1", null);
            assertThat(disabledResp.engine()).isNull();
            assertThat(disabledResp.answer()).isEqualTo("经典链路回答");
            verify(mockOrchestrator, never()).executeSync(any(), any(), any());
            verify(mockOrchestrator, never()).probeInitialKnowledge(any());

            // 打开开关后调用科研对比接口，仍绝对隔离，不触碰 TutorAgentOrchestrator
            when(mockOrchestrator.isEnabled()).thenReturn(true);
            List<AnswerResponse> compareResponses = service.compare("什么是瀑布模型", false);
            assertThat(compareResponses).hasSize(3);
            verify(mockOrchestrator, never()).executeSync(any(), any(), any());
            verify(mockOrchestrator, never()).probeInitialKnowledge(any());
        } finally {
            comparisons.close();
        }
    }

    @Test
    void persistsCoordinatorMemoryAcrossTurnsAndIsolatesDifferentUsersWithSameSessionId() {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        BoundedInMemoryAgentStateStore sharedStore = new BoundedInMemoryAgentStateStore();

        List<List<String>> capturedUserTextsPerCall = new CopyOnWriteArrayList<>();
        AtomicInteger turnCounter = new AtomicInteger(0);
        Model multiTurnModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                capturedUserTextsPerCall.add(messages.stream()
                        .filter(m -> m.getRole() != MsgRole.SYSTEM)
                        .map(m -> m.getRole() + ":" + m.getTextContent())
                        .toList());
                int call = turnCounter.incrementAndGet();
                String reply = switch (call) {
                    case 1 -> "黑盒测试主要依据外部规格设计等价类和边界值测试。[1]";
                    case 2 -> "结合前文[1]，边界值分析聚焦于输入域边界两侧的典型值。";
                    default -> "已为你开启全新测试会话（学生88独立会话）。";
                };
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text(reply).build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonTriple realTriple = new PythonTriple("黑盒测试", "包括", "边界值分析", 0.95, null);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "黑盒测试", List.of(), List.of(realTriple), "prompt", true, "enhanced"));
        LearningContextClient ctxClient = mock(LearningContextClient.class);

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, multiTurnModel),
                enhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(enhancer, ctxClient),
                settings,
                sharedStore
        );

        AnswerRequest turn1 = new AnswerRequest("什么是黑盒测试？", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "shared-sess-1", false);
        orchestrator.executeSync(turn1, "77", "Bearer stu-77");

        AnswerRequest turn2 = new AnswerRequest("边界值分析具体怎么选点？", QaMode.RANKED, List.of(), List.of(), List.of("客户端旧历史不应重复拼入"), List.of(), "shared-sess-1", false);
        AnswerResponse resp2 = orchestrator.executeSync(turn2, "77", "Bearer stu-77");
        assertThat(resp2.answer()).contains("边界值分析");

        // 第二轮应自动加载学生 77 的第一轮持久记忆，且不重复拼入 historyMessages
        assertThat(capturedUserTextsPerCall).hasSize(2);
        assertThat(String.join("\n", capturedUserTextsPerCall.get(1)))
                .contains("什么是黑盒测试")
                .contains("黑盒测试主要依据外部规格")
                .doesNotContain("客户端旧历史不应重复拼入");

        // 学生 88 即使使用完全相同的 sessionId，也绝对看不到学生 77 的任何历史
        AnswerRequest otherUserTurn = new AnswerRequest("解释白盒测试", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "shared-sess-1", false);
        orchestrator.executeSync(otherUserTurn, "88", "Bearer stu-88");
        assertThat(capturedUserTextsPerCall).hasSize(3);
        assertThat(String.join("\n", capturedUserTextsPerCall.get(2)))
                .contains("解释白盒测试")
                .doesNotContain("黑盒测试主要依据外部规格")
                .doesNotContain("什么是黑盒测试");
    }
}
