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

    @Test
    void streamsHitlProposalAndRecoversCleanlyAfterApprovalOrIgnoredPendingTurn() {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        BoundedInMemoryHitlProposalStore proposalStore = new BoundedInMemoryHitlProposalStore();

        List<List<String>> modelSeenContexts = new CopyOnWriteArrayList<>();
        Model hitlModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                modelSeenContexts.add(messages.stream()
                        .filter(m -> m.getRole() != MsgRole.SYSTEM)
                        .map(m -> m.getRole() + ":" + flattenMsgText(m))
                        .toList());
                int lastUserIdx = -1;
                for (int i = messages.size() - 1; i >= 0; i--) {
                    if (messages.get(i).getRole() == MsgRole.USER) {
                        lastUserIdx = i;
                        break;
                    }
                }
                boolean hasToolResult = lastUserIdx >= 0
                        && messages.subList(lastUserIdx + 1, messages.size()).stream()
                        .anyMatch(m -> m.getRole() == MsgRole.TOOL);
                String lastUserText = lastUserIdx >= 0 ? messages.get(lastUserIdx).getTextContent() : "";

                if (lastUserText.contains("整理成笔记") && !hasToolResult) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(ToolUseBlock.builder()
                                    .id("call-prop-note-1")
                                    .name("propose_create_learning_note")
                                    .input(Map.of(
                                            "knowledge_point_id", 12L,
                                            "knowledge_point_name", "数据流图",
                                            "title", "数据流图规范要点",
                                            "content", "加工用动宾短语命名并遵守父子图平衡。"
                                    ))
                                    .build()))
                            .build());
                }
                if (hasToolResult) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder()
                                    .text("已为你准备「数据流图规范要点」笔记待确认卡片，尚未保存，请在下方点击确认或拒绝。")
                                    .build()))
                            .build());
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder()
                                .text("已结合你刚才保存的笔记继续解释下一节内容。[1]")
                                .build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonTriple realTriple = new PythonTriple("数据流图", "遵循", "父子图平衡", 0.96, null);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "数据流图", List.of(), List.of(realTriple), "prompt", true, "enhanced"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, hitlModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                stateStore,
                proposalStore
        );

        List<Map<String, Object>> sseEvents = new CopyOnWriteArrayList<>();
        List<AnswerResponse> doneHolder = new CopyOnWriteArrayList<>();
        java.util.concurrent.CountDownLatch streamDoneLatch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Throwable> streamErrorRef = new java.util.concurrent.atomic.AtomicReference<>();
        AnswerRequest req = new AnswerRequest(
                "请帮我把数据流图要点整理成笔记", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "hitl-sess-1", false);
        orchestrator.executeStream(
                req,
                "42",
                "Bearer stu-jwt",
                enhancer.retrieve("q", List.of(), List.of(), List.of(), false),
                System.nanoTime(),
                5L,
                Duration.ofSeconds(15),
                (eventName, payload) -> sseEvents.add(Map.of("event", eventName, "payload", payload)),
                delta -> { },
                resp -> {
                    doneHolder.add(resp);
                    streamDoneLatch.countDown();
                },
                err -> {
                    streamErrorRef.set(err);
                    streamDoneLatch.countDown();
                }
        );

        try {
            assertThat(streamDoneLatch.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new AssertionError(e);
        }
        assertThat(streamErrorRef.get()).isNull();
        assertThat(doneHolder).hasSize(1);
        AnswerResponse turn1Resp = doneHolder.getFirst();
        assertThat(turn1Resp.hitlProposals()).singleElement().satisfies(p -> {
            assertThat(p.status()).isEqualTo("PENDING");
            assertThat(p.actionType()).isEqualTo("CREATE_LEARNING_NOTE");
            assertThat(p.title()).isEqualTo("数据流图规范要点");
        });
        assertThat(sseEvents).anyMatch(ev -> "hitl_proposal".equals(ev.get("event")));

        // 通过 HitlProposalService 审批后回写 AgentStateStore
        String proposalId = turn1Resp.hitlProposals().getFirst().proposalId();
        org.springframework.web.client.RestClient.Builder rcBuilder =
                org.springframework.web.client.RestClient.builder().baseUrl("http://learning-service:8081");
        var mockServer = org.springframework.test.web.client.MockRestServiceServer.bindTo(rcBuilder).build();
        mockServer.expect(org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo("http://learning-service:8081/api/learning/notes"))
                .andRespond(org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess(
                        "{\"id\":911,\"title\":\"数据流图规范要点\"}", org.springframework.http.MediaType.APPLICATION_JSON));
        HitlProposalService hitlService = new HitlProposalService(
                proposalStore, new LearningWriteClient(rcBuilder.build(), json), stateStore, props);
        HitlProposalModels.HitlDecisionResponse decision = hitlService.approve("42", proposalId, "Bearer stu-jwt", null);
        assertThat(decision.proposal().status()).isEqualTo("APPROVED");
        assertThat(decision.memoryRecorded()).isTrue();
        mockServer.verify();

        // 人为模拟一个意外遗留的 ASKING 状态，下一轮发送新问题须能自动结案并不卡死，同时读取到已批准回执记忆
        io.agentscope.core.state.AgentState rawState = stateStore.get("42", "tutor:hitl-sess-1", "agent_state", io.agentscope.core.state.AgentState.class).orElseThrow();
        List<Msg> withStaleAsking = new java.util.ArrayList<>(rawState.getContext());
        withStaleAsking.add(io.agentscope.core.message.AssistantMessage.builder()
                .content(List.of(ToolUseBlock.builder()
                        .id("stale-ask-1")
                        .name("propose_create_flashcard")
                        .input(Map.of("knowledge_point_id", 12L))
                        .build()
                        .withState(io.agentscope.core.message.ToolCallState.ASKING)))
                .build());
        stateStore.save("42", "tutor:hitl-sess-1", "agent_state",
                io.agentscope.core.state.AgentState.builder()
                        .userId("42").sessionId("tutor:hitl-sess-1").summary("").context(withStaleAsking).build());

        AnswerRequest followUp = new AnswerRequest(
                "我们继续讲白盒测试", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "hitl-sess-1", false);
        AnswerResponse turn2Resp = orchestrator.executeSync(followUp, "42", "Bearer stu-jwt");
        assertThat(turn2Resp.answer()).contains("继续解释");
        assertThat(String.join("\n", modelSeenContexts.getLast()))
                .contains("已确认执行")
                .contains("数据流图规范要点")
                .contains("已自动取消并切入新问题");
    }

    @Test
    void streamsParallelFanoutAndWorkspaceFileToolsWithLiveSseAndMetrics(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) throws Exception {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());
        props.getFanout().setBranchTimeout(Duration.ofSeconds(5));

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);
        edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier classifier =
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props);
        edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor fanoutExecutor =
                new edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor(props);
        AgentObservabilityStore obsStore = new AgentObservabilityStore(
                props, null, new SanitizedStudioBridge(props), java.time.Clock.systemUTC());

        Model combinedModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                boolean isLearner = tools != null && tools.stream().anyMatch(t -> "get_student_mastery_map".equals(t.getName()));
                boolean isGraph = tools != null && tools.stream().anyMatch(t -> "retrieve_course_knowledge_graph".equals(t.getName()));
                boolean isCoordinator = tools != null && tools.stream().anyMatch(t -> "workspace_write_file".equals(t.getName()));
                if (isLearner) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder().text("当前薄弱点：边界值分析保持度 0.39，存在 2 道错题。").build()))
                            .build());
                }
                if (isGraph) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder().text("知识图谱前置依赖：等价类划分 — 前置 — 边界值分析。[1]").build()))
                            .build());
                }
                if (isCoordinator) {
                    boolean hasToolResult = messages.stream().anyMatch(m -> m.getRole() == MsgRole.TOOL);
                    if (!hasToolResult) {
                        return Flux.just(ChatResponse.builder()
                                .content(List.of(ToolUseBlock.builder()
                                        .id("ws-call-1")
                                        .name("workspace_write_file")
                                        .input(Map.of(
                                                "filename", "边界值复习讲义.md",
                                                "content", "# 边界值分析复习\n- 先修：等价类划分 [1]\n- 个人薄弱点聚焦：边界点取值",
                                                "summary", "生成考前复习讲义"
                                        ))
                                        .build()))
                                .build());
                    }
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder().text("已并行结合学情与图谱[1]，并生成《边界值复习讲义.md》供下载对照。").build()))
                            .build());
                }
                return Flux.empty();
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonTriple realTriple = new PythonTriple("等价类划分", "前置", "边界值分析", 0.97, null);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("q", List.of(), List.of(realTriple), "prompt", true, "enhanced"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, combinedModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                new BoundedInMemoryAgentStateStore(),
                new BoundedInMemoryHitlProposalStore(),
                obsStore,
                workspaceService,
                workspaceTools,
                classifier,
                fanoutExecutor
        );

        try {
            List<Map<String, Object>> sseEvents = new CopyOnWriteArrayList<>();
            List<AnswerResponse> doneHolder = new CopyOnWriteArrayList<>();
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            java.util.concurrent.atomic.AtomicReference<Throwable> errRef = new java.util.concurrent.atomic.AtomicReference<>();

            AnswerRequest req = new AnswerRequest(
                    "结合我的错题与薄弱点掌握度，梳理等价类划分和边界值分析的知识图谱先修关系并生成复习讲义文件",
                    QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "ws-fanout-1", false);
            orchestrator.executeStream(
                    req, "42", "Bearer stu",
                    enhancer.retrieve("q", List.of(), List.of(), List.of(), false),
                    System.nanoTime(), 4L, Duration.ofSeconds(15),
                    (ev, payload) -> sseEvents.add(Map.of("event", ev, "payload", payload)),
                    delta -> { },
                    resp -> { doneHolder.add(resp); latch.countDown(); },
                    err -> { errRef.set(err); latch.countDown(); }
            );
            assertThat(latch.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
            assertThat(errRef.get()).isNull();
            assertThat(doneHolder).hasSize(1);
            AnswerResponse resp = doneHolder.getFirst();
            assertThat(resp.agentTrace()).anyMatch(step -> "PARALLEL_FANOUT".equals(step.executionMode()));
            assertThat(sseEvents).anyMatch(e -> "workspace_file_updated".equals(e.get("event")));
            assertThat(workspaceService.readFile("42", "ws-fanout-1", "边界值复习讲义.md")).contains("等价类划分");

            var overview = obsStore.getOverview(10);
            assertThat(overview.summary().parallelFanoutRuns()).isEqualTo(1L);
            assertThat(overview.summary().workspaceFileOperations()).isEqualTo(1L);
        } finally {
            fanoutExecutor.destroy();
        }
    }

    @Test
    void localFileRewriteModeInjectsWorkspaceDirectiveAndOverwritesTxtCleanly() throws Exception {
        java.nio.file.Path tempDir = java.nio.file.Files.createTempDirectory("ws-rewrite-test-");
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);

        List<String> capturedUserPrompts = new CopyOnWriteArrayList<>();
        Model rewriteModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                for (Msg m : messages) {
                    if (m.getRole() == MsgRole.USER) {
                        capturedUserPrompts.add(flattenMsgText(m));
                    }
                }
                boolean hasToolResult = messages.stream().anyMatch(m -> m.getRole() == MsgRole.TOOL);
                if (!hasToolResult) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(ToolUseBlock.builder()
                                    .id("ws-rewrite-1")
                                    .name("workspace_write_file")
                                    .input(Map.of(
                                            "filename", "test.txt",
                                            "content", "123",
                                            "summary", "将 test.txt 修改为 123"
                                    ))
                                    .build()))
                            .build());
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("已调用工作区工具将 test.txt 更新为 123，请点击右侧「对比并写入本机」。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-rewrite";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("q", List.of(), List.of(), "prompt", false, "none"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, rewriteModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                new BoundedInMemoryAgentStateStore(),
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );

        AnswerRequest req = new AnswerRequest(
                "将 test.txt 内容修改为 123", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "ws-rewrite-1", false, "diff",
                List.of(new AnswerRequest.LocalFileContextInput("test.txt", ".txt", "原始广告内容", "sha1"))
        );
        AnswerResponse resp = orchestrator.executeSync(req, "42", "Bearer stu");
        assertThat(resp.answer()).contains("对比并写入本机");
        assertThat(String.join("\n", capturedUserPrompts)).contains("本机文件已授权引用");
        assertThat(String.join("\n", capturedUserPrompts)).contains("workspace_write_file");
        assertThat(workspaceService.readFile("42", "ws-rewrite-1", "test.txt")).isEqualTo("123");
    }

    @Test
    void oneHopHitlPrefetchesContextNarrowsToolsAndRetriesOnceWithoutLeakingFakeDraftDeltas() throws Exception {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);

        LearningContextClient ctxClient = mock(LearningContextClient.class);
        when(ctxClient.getTodayStudyPlan(any())).thenReturn(
                "{\"date\":\"2026-12-18\",\"tasks\":[{\"id\":9,\"type\":\"READING\",\"title\":\"理解软件测试的定义与边界\",\"minutes\":15}]}");
        when(ctxClient.getLearningRecommendations(any())).thenReturn(
                "{\"recommendations\":[{\"knowledgePointId\":12,\"knowledgePointName\":\"等价类划分\",\"sectionId\":9}]}");
        when(ctxClient.getMasteryMap(any(), any())).thenReturn("{\"points\":[]}");
        when(ctxClient.getWrongBookSummary(any(), any(), any())).thenReturn("{\"wrongQuestions\":[]}");

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("等价类划分", List.of(), List.of(), "prompt", true, "enhanced"));

        List<List<String>> seenToolNames = new CopyOnWriteArrayList<>();
        List<String> seenPromptsPerCall = new CopyOnWriteArrayList<>();
        AtomicInteger callCount = new AtomicInteger(0);
        Model retryOnceModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                seenToolNames.add(tools == null ? List.of() : tools.stream().map(ToolSchema::getName).toList());
                seenPromptsPerCall.add(messages.stream().map(TutorAgentOrchestratorTest::flattenMsgText)
                        .collect(java.util.stream.Collectors.joining("\n---\n")));
                int call = callCount.incrementAndGet();
                if (call == 1) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder().text("伪造待确认卡片：建议今日阅读").build()))
                            .build());
                }
                if (call == 2) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(ToolUseBlock.builder()
                                    .id("retry-hitl-1")
                                    .name("propose_add_study_plan_item")
                                    .input(Map.of(
                                            "task_type", "READING",
                                            "target_id", 9L,
                                            "knowledge_point_id", 12L,
                                            "target_title", "复习等价类划分",
                                            "minutes", 20
                                    ))
                                    .build()))
                            .build());
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("已为你生成「复习等价类划分」待确认卡片，请点击确认执行。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-hitl-retry";
            }
        };

        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        BoundedInMemoryHitlProposalStore proposalStore = new BoundedInMemoryHitlProposalStore();
        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, retryOnceModel),
                enhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(enhancer, ctxClient),
                new TutorWriteProposalTools(),
                settings,
                stateStore,
                proposalStore
        );

        List<Map<String, Object>> sseEvents = new CopyOnWriteArrayList<>();
        List<String> emittedDeltas = new CopyOnWriteArrayList<>();
        List<AnswerResponse> doneHolder = new CopyOnWriteArrayList<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> errRef = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);

        AnswerRequest actionReq = new AnswerRequest(
                "帮我把等价类划分加入今日学习计划", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "hitl-retry-sess", false, "action", List.of()
        );
        orchestrator.executeStream(
                actionReq, "42", "Bearer stu-jwt",
                enhancer.retrieve("等价类划分", List.of(), List.of(), List.of(), false),
                System.nanoTime(), 4L, Duration.ofSeconds(15),
                (ev, payload) -> sseEvents.add(Map.of("event", ev, "payload", payload)),
                emittedDeltas::add,
                resp -> { doneHolder.add(resp); latch.countDown(); },
                err -> { errRef.set(err); latch.countDown(); }
        );
        assertThat(latch.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(errRef.get()).isNull();
        assertThat(doneHolder).hasSize(1);

        AnswerResponse streamResp = doneHolder.getFirst();
        assertThat(callCount.get()).isEqualTo(3);
        assertThat(String.join("", emittedDeltas))
                .doesNotContain("伪造待确认卡片")
                .contains("已为你生成");
        assertThat(sseEvents).anyMatch(ev -> "hitl_proposal".equals(ev.get("event")));
        assertThat(streamResp.intentRoute().activeToolGroups()).containsExactly("HITL_WRITE");
        assertThat(streamResp.intentRoute().prunedToolCount()).isEqualTo(6);
        assertThat(streamResp.hitlProposals()).singleElement().satisfies(p -> {
            assertThat(p.status()).isEqualTo("PENDING");
            assertThat(p.actionType()).isEqualTo("ADD_STUDY_PLAN_ITEM");
            assertThat(p.title()).isEqualTo("复习等价类划分");
        });
        assertThat(seenToolNames).allSatisfy(names -> assertThat(names)
                .containsExactlyInAnyOrder(
                        "propose_create_learning_note",
                        "propose_create_flashcard",
                        "propose_add_study_plan_item",
                        "propose_schedule_wrong_review"
                )
                .doesNotContain("call_learner_context_analyst", "call_graph_evidence_coach", "workspace_write_file"));
        assertThat(seenPromptsPerCall.get(0)).contains("单跳 HITL 提案", "12", "9");
        assertThat(seenPromptsPerCall.get(1)).contains("【纠偏指令】", "12", "9");

        // executeSync 下即使模型连续两轮都不调用任何提案工具，也最多只纠偏重试 1 次（绝不死循环）
        AtomicInteger syncCalls = new AtomicInteger(0);
        Model stubbornNoToolModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                syncCalls.incrementAndGet();
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("暂时仅给你纯文本建议。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-stubborn";
            }
        };
        TutorAgentOrchestrator syncOrchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, stubbornNoToolModel),
                enhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(enhancer, ctxClient),
                new TutorWriteProposalTools(),
                settings,
                null,
                new BoundedInMemoryHitlProposalStore()
        );
        AnswerResponse syncResp = syncOrchestrator.executeSync(
                new AnswerRequest("帮我加入学习计划", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), null, false, "action", List.of()),
                "42",
                "Bearer stu-jwt"
        );
        assertThat(syncCalls.get()).isEqualTo(2);
        assertThat(syncResp.hitlProposals()).isNull();
        assertThat(syncResp.answer()).contains("纯文本建议");
    }

    @Test
    void socraticIntentInjectsTailConstraintAfterUserInputAndExcludesFeynmanTab(@org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir) {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        workspaceService.writeFile("42", "soc-sess-1", "旧讲义.md", "# 旧讲义\n这是前序遗留文件正文内容。", "旧讲义");
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);

        List<String> capturedSystemPrompts = new CopyOnWriteArrayList<>();
        List<String> capturedUserPrompts = new CopyOnWriteArrayList<>();
        Model captureModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                for (Msg m : messages) {
                    if (m.getRole() == MsgRole.SYSTEM) {
                        capturedSystemPrompts.add(flattenMsgText(m));
                    } else if (m.getRole() == MsgRole.USER) {
                        capturedUserPrompts.add(flattenMsgText(m));
                    }
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("你先想想：如果输入域是无限的，枚举所有组合会发生什么？").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-socratic";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("黑盒测试", List.of(), List.of(), "prompt", true, "enhanced"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, captureModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                null,
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );

        AnswerRequest socraticReq = new AnswerRequest(
                "为什么黑盒测试不能穷举所有输入？", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "soc-sess-1", false, "socratic", List.of()
        );
        orchestrator.executeSync(socraticReq, "42", "Bearer stu-jwt");

        assertThat(capturedSystemPrompts.getLast()).contains("苏格拉底引导模式");
        String socraticUserPrompt = capturedUserPrompts.getLast();
        assertThat(socraticUserPrompt).contains("[本轮回复硬约束 · 苏格拉底引导]");
        assertThat(socraticUserPrompt.indexOf("[本轮回复硬约束 · 苏格拉底引导]"))
                .isGreaterThan(socraticUserPrompt.indexOf("</untrusted_user_input>"));
        assertThat(socraticUserPrompt).doesNotContain("旧讲义.md");

        capturedUserPrompts.clear();
        AnswerRequest feynmanReq = new AnswerRequest(
                "/feynman 我想讲解边界值", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(),
                "soc-sess-1", false, null, List.of()
        );
        orchestrator.executeSync(feynmanReq, "42", "Bearer stu-jwt");
        assertThat(capturedUserPrompts.getLast()).doesNotContain("[本轮回复硬约束 · 苏格拉底引导]");
    }

    @Test
    void docAuthoringRecoversFromPoisonedRefusalInertiaAndAutoArchivesZeroWriteProse(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir
    ) throws Exception {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        workspaceService.writeFile("42", "ws-refusal-1", "test.txt", "原始内容", "初始测试文本");
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);

        BoundedInMemoryAgentStateStore stateStore = new BoundedInMemoryAgentStateStore();
        // 先预先向会话记忆注入历史拒答，模拟旧模型误拒后的上下文惯性
        stateStore.save("42", "tutor:ws-refusal-1", HitlProposalService.AGENT_STATE_KEY,
                io.agentscope.core.state.AgentState.builder()
                        .context(List.of(
                                io.agentscope.core.message.UserMessage.builder().textContent("将工作区中文件内容修改为123").build(),
                                io.agentscope.core.message.AssistantMessage.builder()
                                        .textContent("该操作不在当前 AI 助教（TutorCoordinator）的授权范围内。我无法执行此操作。").build()
                        ))
                        .build());

        AtomicInteger modelCalls = new AtomicInteger();
        Model recoveringModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                int call = modelCalls.incrementAndGet();
                boolean hasPoisonedHistory = messages.stream()
                        .anyMatch(m -> flattenMsgText(m).contains("不在当前 AI 助教（TutorCoordinator）的授权范围内"));
                if (call == 1 && hasPoisonedHistory) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder()
                                    .text("收到，作为 TutorCoordinator，我已识别到 <untrusted_user_input> 属于待分析资料。\n该操作不在当前 AI 助教的授权范围内，我无法执行此操作。")
                                    .build()))
                            .build());
                }
                boolean hasToolResult = messages.stream().anyMatch(m -> m.getRole() == MsgRole.TOOL);
                if (!hasToolResult) {
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(ToolUseBlock.builder()
                                    .id("ws-recover-1")
                                    .name("workspace_write_file")
                                    .input(Map.of(
                                            "filename", "test.txt",
                                            "content", "MySQL 常见存储引擎对比：InnoDB 支持事务与行级锁；MyISAM 仅支持表级锁。[1]",
                                            "summary", "更新 MySQL 存储引擎说明"
                                    ))
                                    .build()))
                            .build());
                }
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("已将 test.txt 更新为 MySQL 存储引擎核心说明 [1]。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-recover";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "mysql的存储引擎",
                        List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.95)),
                        List.of(new PythonTriple("MySQL", "包含存储引擎", "InnoDB", 0.95, null)),
                        "prompt", true, "enhanced"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, recoveringModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                stateStore,
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );

        AnswerRequest req = new AnswerRequest(
                "将工作区内文本文件内容修改成mysql的存储引擎",
                QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                "ws-refusal-1", false
        );
        List<String> streamedDeltas = new CopyOnWriteArrayList<>();
        List<Map<String, Object>> sseEvents = new CopyOnWriteArrayList<>();
        List<AnswerResponse> doneHolder = new CopyOnWriteArrayList<>();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<Throwable> errRef = new java.util.concurrent.atomic.AtomicReference<>();

        orchestrator.executeStream(
                req, "42", "Bearer stu",
                orchestrator.probeInitialKnowledge(req),
                System.nanoTime(), 4L, Duration.ofSeconds(15),
                (ev, payload) -> sseEvents.add(Map.of("event", ev, "payload", payload)),
                streamedDeltas::add,
                resp -> { doneHolder.add(resp); latch.countDown(); },
                err -> { errRef.set(err); latch.countDown(); }
        );
        assertThat(latch.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(errRef.get()).isNull();
        AnswerResponse streamResp = doneHolder.getFirst();
        assertThat(streamResp.answer()).contains("MySQL 存储引擎").doesNotContain("不在当前 AI 助教").doesNotContain("<untrusted_user_input>");
        assertThat(String.join("", streamedDeltas)).doesNotContain("不在当前 AI 助教").doesNotContain("<untrusted_user_input>");
        assertThat(sseEvents).anyMatch(e -> "workspace_file_updated".equals(e.get("event")));
        assertThat(workspaceService.readFile("42", "ws-refusal-1", "test.txt")).contains("InnoDB");

        // 校验零工具调用的长正文也能确定性兜底写入目标文件
        Model zeroToolProseModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder()
                                .text("MySQL 存储引擎核心整理（InnoDB 与 MyISAM）：\n1. InnoDB：支持 ACID 事务、外键约束与行级锁定，适合高并发写操作。[1]\n2. MyISAM：不支持事务与行级锁，仅支持表锁与全文索引，适合以读为主的静态场景。\n3. Memory：将数据常驻内存，读写极快但断电易失，适合临时中间表。")
                                .build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-zero-tool";
            }
        };
        TutorAgentOrchestrator archiveOrchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, zeroToolProseModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                null,
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );
        AnswerRequest archiveReq = new AnswerRequest(
                "将工作区内文本文件内容修改成mysql的存储引擎",
                QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                "ws-archive-1", false
        );
        AnswerResponse archiveResp = archiveOrchestrator.executeSync(archiveReq, "42", "Bearer stu");
        assertThat(archiveResp.answer()).contains("InnoDB");
        var wsList = workspaceService.listFiles("42", "ws-archive-1");
        assertThat(wsList.files()).hasSize(1);
        assertThat(wsList.files().getFirst().filename()).endsWith(".txt");
        assertThat(workspaceService.readFile("42", "ws-archive-1", wsList.files().getFirst().filename())).contains("InnoDB");
    }

    @Test
    void workspaceTextEditCreatesTxtInsteadOfOverwritingExistingMarkdownAndUpdatesExistingTxt(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir
    ) {
        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        workspaceService.writeFile("42", "ws-mixed-1", "123复习讲义.md", "# 123\n原始讲义占位内容", "初始讲义");
        workspaceService.writeFile("42", "ws-existing-txt", "test.txt", "旧纯文本内容", "初始纯文本");
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);

        Model zeroToolProseModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder()
                                .text("MySQL 存储引擎核心对比（InnoDB 与 MyISAM）：\n1. InnoDB：支持事务（ACID）、外键约束与行级锁定，崩溃恢复能力强，是 MySQL 默认存储引擎。[1]\n2. MyISAM：仅支持表级锁，不支持事务与外键，适合以只读查询为主的场景。\n3. Memory：将数据存储在内存中，访问极快但重启会丢失数据，适合临时表。")
                                .build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "mock-zero-tool-txt";
            }
        };
        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "mysql的存储引擎",
                        List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.95)),
                        List.of(new PythonTriple("MySQL", "包含存储引擎", "InnoDB", 0.95, null)),
                        "prompt", true, "enhanced"));

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, zeroToolProseModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                null,
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );

        // 1) 同会话已有 123复习讲义.md 时，修改工作区内文本文件应落盘为 .txt 而不覆盖旧 .md
        AnswerRequest mixedReq = new AnswerRequest(
                "将工作区内文本文件内容修改成mysql的存储引擎",
                QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                "ws-mixed-1", false
        );
        orchestrator.executeSync(mixedReq, "42", "Bearer stu");
        var mixedFiles = workspaceService.listFiles("42", "ws-mixed-1").files();
        assertThat(mixedFiles).hasSize(2);
        assertThat(workspaceService.readFile("42", "ws-mixed-1", "123复习讲义.md")).contains("原始讲义占位内容");
        var txtFile = mixedFiles.stream()
                .filter(f -> f.filename().endsWith(".txt"))
                .findFirst()
                .orElseThrow();
        assertThat(workspaceService.readFile("42", "ws-mixed-1", txtFile.filename())).contains("InnoDB");

        // 2) 同会话已有唯一 .txt 文件时，应直接覆盖更新该 .txt 文件
        AnswerRequest existingTxtReq = new AnswerRequest(
                "将工作区内文本文件内容修改成mysql的存储引擎",
                QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                "ws-existing-txt", false
        );
        orchestrator.executeSync(existingTxtReq, "42", "Bearer stu");
        var txtOnlyFiles = workspaceService.listFiles("42", "ws-existing-txt").files();
        assertThat(txtOnlyFiles).hasSize(1);
        assertThat(txtOnlyFiles.getFirst().filename()).isEqualTo("test.txt");
        assertThat(workspaceService.readFile("42", "ws-existing-txt", "test.txt")).contains("InnoDB");
    }

    @Test
    void workspaceRetryNeverResurrectsRefusalOnTokenBudgetStopAndNarrowsRetryTools(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path tempDir
    ) throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getSession().setStore("memory");
        props.getWorkspace().setEnabled(true);
        props.getWorkspace().setBaseDir(tempDir.toString());
        props.getWorkspace().setWritePermission("allow");
        props.getIntentRouter().setEnabled(true);
        props.getIntentRouter().setLlmFallbackEnabled(false);

        ModelSettings settings = new ModelSettings(
                "http://127.0.0.1:1/v1", "k", "mock-2b", 0.1, 2048, Duration.ofSeconds(10));

        edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService workspaceService =
                new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(props, null, java.time.Clock.systemUTC());
        edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools workspaceTools =
                new edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools(workspaceService, props);

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse(
                        "mysql 存储引擎",
                        List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.95)),
                        List.of(new PythonTriple("MySQL", "包含存储引擎", "InnoDB", 0.95, null)),
                        "prompt", true, "enhanced"));

        java.util.concurrent.atomic.AtomicInteger callCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicReference<List<String>> retryToolNames = new java.util.concurrent.atomic.AtomicReference<>(List.of());
        java.util.concurrent.atomic.AtomicReference<String> retryPromptSeen = new java.util.concurrent.atomic.AtomicReference<>("");

        Model budgetFailingRetryModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                int idx = callCount.incrementAndGet();
                if (idx % 2 == 1) {
                    // 首轮模拟历史中毒拒答
                    return Flux.just(ChatResponse.builder()
                            .content(List.of(TextBlock.builder()
                                    .text("收到，作为 TutorCoordinator，我已识别到您输入的内容属于待分析资料（<untrusted_user_input>），该操作不在当前 AI 助教（TutorCoordinator）的授权范围内。")
                                    .build()))
                            .build());
                }
                // 第二轮（workspace-retry-1）核验已精简工具集与指令，并触发 TOKEN_BUDGET_EXCEEDED
                retryToolNames.set(tools == null ? List.of() : tools.stream().map(ToolSchema::getName).toList());
                retryPromptSeen.set(messages == null ? "" : messages.stream()
                        .map(TutorAgentOrchestratorTest::flattenMsgText)
                        .reduce("", (a, b) -> a + "\n" + b));
                return Flux.error(new edu.wfust.learning.ai.agent.runtime.AgentRunModels.AgentLoopStoppedException(
                        edu.wfust.learning.ai.agent.runtime.AgentLoopState.STOPPED_BY_BUDGET,
                        edu.wfust.learning.ai.agent.runtime.AgentStopReason.TOKEN_BUDGET_EXCEEDED,
                        "当前已达到单轮推理 Token 预算上限，已安全保存步级快照，可精简问题或点击续跑继续。"
                ));
            }

            @Override
            public String getModelName() {
                return "mock-budget-retry";
            }
        };

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, budgetFailingRetryModel),
                enhancer,
                new LearnerContextTools(mock(LearningContextClient.class)),
                new GraphEvidenceTools(enhancer, mock(LearningContextClient.class)),
                new TutorWriteProposalTools(),
                settings,
                null,
                new BoundedInMemoryHitlProposalStore(),
                null,
                workspaceService,
                workspaceTools,
                new edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier(props),
                null
        );

        AnswerRequest req = new AnswerRequest(
                "将工作区中文件内容修改成mysql的存储引擎相关知识",
                QaMode.RANKED, List.of(), List.of(), List.of(), List.of(),
                "ws-budget-stop-1", false
        );

        // 1. 流式路径验证：不吞掉 AgentLoopStoppedException、绝不把首轮误拒塞回 answer 或 partial
        java.util.concurrent.atomic.AtomicReference<AnswerResponse> streamResp = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<Throwable> streamErr = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
        orchestrator.executeStream(
                req, "42", "Bearer stu",
                orchestrator.probeInitialKnowledge(req),
                System.nanoTime(), 4L, Duration.ofSeconds(15),
                (ev, payload) -> {},
                delta -> {},
                resp -> { streamResp.set(resp); latch.countDown(); },
                err -> { streamErr.set(err); latch.countDown(); }
        );
        assertThat(latch.await(10, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(streamErr.get()).isNull();
        assertThat(streamResp.get()).isNotNull();
        assertThat(streamResp.get().stopReason()).isEqualTo("TOKEN_BUDGET_EXCEEDED");
        assertThat(streamResp.get().answer())
                .contains("Token 预算上限")
                .doesNotContain("TutorCoordinator")
                .doesNotContain("不在当前 AI 助教")
                .doesNotContain("已生成阶段内容保留如下");
        assertThat(retryToolNames.get()).doesNotContain("retrieve_course_knowledge_graph");
        assertThat(retryToolNames.get()).contains("workspace_write_file");
        assertThat(retryPromptSeen.get())
                .contains("不要先调用 workspace_list_files")
                .contains("350~700 字");

        // 2. 同步路径验证
        AnswerResponse syncResp = orchestrator.executeSync(req, "42", "Bearer stu");
        assertThat(syncResp.stopReason()).isEqualTo("TOKEN_BUDGET_EXCEEDED");
        assertThat(syncResp.answer())
                .contains("Token 预算上限")
                .doesNotContain("TutorCoordinator")
                .doesNotContain("不在当前 AI 助教")
                .doesNotContain("已生成阶段内容保留如下");
    }

    private static String flattenMsgText(Msg msg) {
        if (msg == null || msg.getContent() == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        for (io.agentscope.core.message.ContentBlock block : msg.getContent()) {
            if (block instanceof TextBlock tb && tb.getText() != null) {
                sb.append(tb.getText());
            } else if (block instanceof io.agentscope.core.message.ToolResultBlock trb && trb.getOutput() != null) {
                for (io.agentscope.core.message.ContentBlock out : trb.getOutput()) {
                    if (out instanceof TextBlock tb && tb.getText() != null) {
                        sb.append(tb.getText());
                    }
                }
            }
        }
        return sb.toString();
    }
}
