package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.*;
import org.junit.jupiter.api.*;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.metadata.*;
import org.springframework.ai.chat.model.*;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Hooks;
import reactor.core.publisher.Sinks;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AnswerStreamSessionTest {
    private final ChatModel model = mock(ChatModel.class);
    private final PythonKnowledgeClient python = mock(PythonKnowledgeClient.class);
    private final ExecutorService workers = Executors.newSingleThreadExecutor();
    private final ScheduledThreadPoolExecutor deadlines = new ScheduledThreadPoolExecutor(1);
    private final RecordingEmitter emitter = new RecordingEmitter();
    private final List<Throwable> dropped = new CopyOnWriteArrayList<>();
    private final ComparisonExecutor comparisons = new ComparisonExecutor(Duration.ofSeconds(150));
    private AnswerService service;

    @BeforeEach void setUp() {
        deadlines.setRemoveOnCancelPolicy(true);
        Hooks.onErrorDropped(dropped::add);
        var client = new AiModelClient(new ModelSettings("https://provider.example/v1", "test-key",
                "fixed-model", 0.2, 128, Duration.ofSeconds(2)), model);
        var json = JsonMapper.builder().build();
        service = new AnswerService(client, python, new PromptStrategy(json), comparisons, new GroundedRankedAnswer(client, json));
    }
    @AfterEach void close() throws Exception {
        comparisons.close(); workers.shutdownNow(); deadlines.shutdownNow();
        workers.awaitTermination(2, TimeUnit.SECONDS);
        deadlines.awaitTermination(2, TimeUnit.SECONDS);
        Hooks.resetOnErrorDropped();
    }
    private void start(QaMode mode, Duration timeout) {
        new AnswerStreamSession(service, new AnswerRequest("question", mode), emitter, workers, deadlines, timeout).start();
    }
    private void await(CountDownLatch latch) throws Exception { assertThat(latch.await(3, TimeUnit.SECONDS)).isTrue(); }
    private ChatResponse text(String text) { return new ChatResponse(List.of(new Generation(new AssistantMessage(text)))); }
    private AnswerService withDedicatedRankedModel(ChatModel rankedModel) {
        var defaultClient = new AiModelClient(new ModelSettings("https://provider.example/v1", "test-key",
                "fixed-model", 0.2, 128, Duration.ofSeconds(2)), model);
        var rankedClient = new AiModelClient(new ModelSettings("http://127.0.0.1:8998/v1", "qwen-secret",
                "qwen35-ranked-lora", 0.0, 512, Duration.ofSeconds(2)), rankedModel);
        var json = JsonMapper.builder().build();
        return new AnswerService(defaultClient, python, new PromptStrategy(json), comparisons,
                new GroundedRankedAnswer(defaultClient, json), new GroundedRankedAnswer(rankedClient, json), rankedClient);
    }

    private PythonKnowledgeResponse singleFactEvidence() {
        return new PythonKnowledgeResponse("question", List.of(),
                List.of(new PythonTriple("raw first", "rel", "high", 0.9)),
                "ORIGINAL PROMPT", true, "make_qa4ft.prompt_template");
    }

    private ChatResponse modelText(String value) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(value))),
                ChatResponseMetadata.builder().model("qwen35-ranked-lora").usage(new DefaultUsage(12, 6, 18)).build());
    }

    @Test void qwenRankedSseBuffersTheAnswerUntilEvidenceValidationPasses() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        ChatModel rankedModel = mock(ChatModel.class);
        CountDownLatch generationEntered = new CountDownLatch(1), releaseGeneration = new CountDownLatch(1);
        when(rankedModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            String system = prompt.getInstructions().getFirst().getText();
            if (system.contains("[EVIDENCE_SELECTION_V1]")) {
                return modelText("{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T1\"]}");
            }
            generationEntered.countDown();
            assertThat(releaseGeneration.await(2, TimeUnit.SECONDS)).isTrue();
            return modelText("{\"answer\":\"raw firstrel：high。\",\"usedIds\":[\"T1\"]}");
        });
        service = withDedicatedRankedModel(rankedModel);

        start(QaMode.RANKED, Duration.ofSeconds(3));
        await(generationEntered);
        assertThat(emitter.names()).containsExactly("status", "knowledge");

        releaseGeneration.countDown();
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");
        assertThat(((Map<?, ?>) emitter.events.get(2).payload()).get("content")).isEqualTo("raw firstrel：high。");
        AnswerResponse result = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(result.provenance().model()).isEqualTo("qwen35-ranked-lora");
        assertThat(result.grounding().status()).isEqualTo("EVIDENCE_CHECK_PASSED");
        verify(rankedModel, times(2)).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    @Test void qwenRankedSseEmitsNoAnswerDeltaWhenEvidenceValidationFails() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        ChatModel rankedModel = mock(ChatModel.class);
        when(rankedModel.call(any(Prompt.class))).thenAnswer(invocation -> {
            Prompt prompt = invocation.getArgument(0);
            String system = prompt.getInstructions().getFirst().getText();
            return system.contains("[EVIDENCE_SELECTION_V1]")
                    ? modelText("{\"status\":\"SUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[\"T1\"]}")
                    : modelText("{\"answer\":\"unsupported claim\",\"usedIds\":[\"T1\"]}");
        });
        service = withDedicatedRankedModel(rankedModel);

        start(QaMode.RANKED, Duration.ofSeconds(3));
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "knowledge", "error");
        assertThat(emitter.names()).doesNotContain("delta", "done");
        verify(rankedModel, times(2)).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    @Test void qwenRankedSseEmitsHonestAssistantDoneWhenSelectionReportsInsufficient() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        ChatModel rankedModel = mock(ChatModel.class);
        when(rankedModel.call(any(Prompt.class)))
                .thenReturn(modelText("{\"status\":\"INSUFFICIENT\",\"taskType\":\"SINGLE_FACT\",\"selectedIds\":[]}"));
        service = withDedicatedRankedModel(rankedModel);

        start(QaMode.RANKED, Duration.ofSeconds(3));
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");
        AnswerResponse donePayload = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(donePayload.errorCode()).isNull();
        assertThat(donePayload.answer()).contains("现有课程证据不足");
        verify(rankedModel, times(1)).call(any(Prompt.class));
        verifyNoInteractions(model);
    }

    @Test void interactiveStreamPassesBoundarySystemPromptWhenDedicatedRankedIsDisabled() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(text("不能，原文限定了航班有余票。")));

        start(QaMode.RANKED, Duration.ofSeconds(3));
        await(emitter.finished);

        var captor = org.mockito.ArgumentCaptor.forClass(Prompt.class);
        verify(model).stream(captor.capture());
        assertThat(captor.getValue().getInstructions()).hasSize(2);
        assertThat(captor.getValue().getInstructions().getFirst().getText()).contains("严禁只截取一半", "现有课程证据未说明具体处理方式");
        assertThat(captor.getValue().getInstructions().get(1).getText())
                .contains("【主题组 1：raw first（核心概念）】", "[1] raw first — rel — high", "问题：question");
        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");
    }

    @Test void synchronousFailureHasOneSafeErrorNoDoneAndNoDroppedReactiveError() throws Exception {
        when(model.stream(any(Prompt.class))).thenReturn(Flux.error(new IllegalStateException("Bearer sk-sensitive")));
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(emitter.finished);
        assertThat(emitter.names()).containsExactly("status", "knowledge", "error");
        assertThat(emitter.events.getLast().payload().toString()).doesNotContain("sk-sensitive");
        assertThat(emitter.completions).isEqualTo(1);
        assertThat(dropped).isEmpty();
        assertThat(deadlines.getQueue()).isEmpty();
        verifyNoInteractions(python);
    }

    @Test void clientCompletionCancelsSubscriptionAndRemovesDeadline() throws Exception {
        Sinks.Many<ChatResponse> source = Sinks.many().unicast().onBackpressureBuffer();
        CountDownLatch subscribed = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        when(model.stream(any(Prompt.class))).thenReturn(source.asFlux()
                .doOnSubscribe(subscription -> subscribed.countDown()).doOnCancel(cancelled::countDown));
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(subscribed);
        emitter.completionCallback.run();
        await(cancelled);
        assertThat(emitter.names()).doesNotContain("done", "error");
        assertThat(deadlines.getQueue()).isEmpty();
    }

    @Test void absoluteDeadlineCancelsAnActiveStreamAndEmitsOnlyError() throws Exception {
        CountDownLatch cancelled = new CountDownLatch(1);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.<ChatResponse>never().doOnCancel(cancelled::countDown));
        start(QaMode.DIRECT, Duration.ofMillis(250));
        await(emitter.finished); await(cancelled);
        assertThat(emitter.names()).contains("error").doesNotContain("done");
        assertThat(((Map<?, ?>) emitter.events.getLast().payload()).get("code")).isEqualTo("STREAM_TIMEOUT");
        assertThat(emitter.completions).isEqualTo(1);
        emitter.timeoutCallback.run();
        assertThat(emitter.completions).isEqualTo(1);
    }

    @Test void failedDeltaSendCancelsUpstreamAndNeverProducesDone() throws Exception {
        Sinks.Many<ChatResponse> source = Sinks.many().unicast().onBackpressureBuffer();
        CountDownLatch subscribed = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        when(model.stream(any(Prompt.class))).thenReturn(source.asFlux()
                .doOnSubscribe(subscription -> subscribed.countDown()).doOnCancel(cancelled::countDown));
        emitter.failEvent = "delta";
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(subscribed);
        source.tryEmitNext(text("chunk"));
        await(cancelled); await(emitter.finished);
        assertThat(emitter.names()).doesNotContain("done");
        assertThat(deadlines.getQueue()).isEmpty();
        assertThat(dropped).isEmpty();
    }

    @Test void finalUsageOnlyChunkIsKeptInDoneWithoutAnEmptyDelta() throws Exception {
        ChatResponse usageOnly = new ChatResponse(List.of(), ChatResponseMetadata.builder()
                .usage(new DefaultUsage(12, 4, 16)).build());
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(text("hello"), usageOnly));
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(emitter.finished);
        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");
        AnswerResponse result = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(result.answer()).isEqualTo("hello");
        assertThat(result.usage().totalTokens()).isEqualTo(16);
        assertThat(result.timings().totalMs()).isEqualTo(result.latencyMs());
        assertThat(deadlines.getQueue()).isEmpty();
    }

    @Test void streamWithNoTextEmitsStructuredModelEmptyErrorInsteadOfSuccessfulBlankDone() throws Exception {
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(new ChatResponse(List.of())));
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(emitter.finished);
        assertThat(emitter.names()).containsExactly("status", "knowledge", "error");
        assertThat(((Map<?, ?>) emitter.events.getLast().payload()).get("code")).isEqualTo("MODEL_EMPTY");
    }

    @Test void deadlineInterruptsPendingRetrievalBeforeAnyModelSubscription() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), interrupted = new CountDownLatch(1);
        when(python.retrieve(anyString(), anyList(), anyList())).thenAnswer(invocation -> {
            entered.countDown();
            try { new CountDownLatch(1).await(5, TimeUnit.SECONDS); }
            catch (InterruptedException exception) { interrupted.countDown(); Thread.currentThread().interrupt(); }
            throw new IllegalStateException("retrieval stopped");
        });
        start(QaMode.RANKED, Duration.ofMillis(250));
        await(entered); await(emitter.finished); await(interrupted);
        verifyNoInteractions(model);
        assertThat(emitter.names()).containsExactly("status", "error");
    }

    @Test void cancellationBeforeSubscribeReturnsDisposesTheLateSubscription() throws Exception {
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1), cancelled = new CountDownLatch(1);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.create(sink -> {
            sink.onCancel(cancelled::countDown);
            entered.countDown();
            try { release.await(2, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
        }));
        start(QaMode.DIRECT, Duration.ofSeconds(2));
        await(entered);
        emitter.completionCallback.run();
        release.countDown();
        await(cancelled);
        assertThat(emitter.names()).doesNotContain("done", "error");
        assertThat(deadlines.getQueue()).isEmpty();
    }

    @Test void zeroTripleOnlineResponseStreamsDoneWithEmptyTriplesAndKnowledgeMatchedFalse() throws Exception {
        var emptyKnowledge = new PythonKnowledgeResponse("前沿软件度量如何设计？", List.of(), List.of(), "", false, "make_qa4ft.prompt_template");
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(emptyKnowledge);
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(text("目前课程图谱暂无该专题记录，可结合通用工程原则理解。")));

        new AnswerStreamSession(service, new AnswerRequest("前沿软件度量如何设计？", QaMode.RANKED), emitter, workers, deadlines, Duration.ofSeconds(3)).start();
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");
        var knowledgePayload = (Map<?, ?>) emitter.events.get(1).payload();
        assertThat(knowledgePayload.get("knowledgeMatched")).isEqualTo(false);
        assertThat((List<?>) knowledgePayload.get("triples")).isEmpty();

        AnswerResponse donePayload = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(donePayload.triples()).isEmpty();
        assertThat(donePayload.hasEvidence()).isFalse();
        assertThat(donePayload.knowledgeMatched()).isFalse();
    }

    @Test void offlineKnowledgeServiceEmitsErrorWithoutDoneSoClientDoesNotEscalate() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenThrow(new KnowledgeServiceUnavailableException("503 down"));

        start(QaMode.RANKED, Duration.ofSeconds(3));
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "error");
        assertThat(emitter.names()).doesNotContain("done");
        assertThat(((Map<?, ?>) emitter.events.getLast().payload()).get("code")).isEqualTo("KNOWLEDGE_UNAVAILABLE");
    }

    @Test void streamWorkerAndDeadlineInheritCallerTraceIdAndIncludeItInSseError() throws Exception {
        CountDownLatch workerSeen = new CountDownLatch(1);
        java.util.concurrent.atomic.AtomicReference<String> retrievalTrace = new java.util.concurrent.atomic.AtomicReference<>();
        when(python.retrieve(anyString(), anyList(), anyList())).thenAnswer(invocation -> {
            retrievalTrace.set(org.slf4j.MDC.get(edu.wfust.learning.common.TraceHeaders.MDC_KEY));
            workerSeen.countDown();
            throw new KnowledgeServiceUnavailableException("503 down");
        });

        org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, "trace-sse-worker-1");
        try {
            start(QaMode.RANKED, Duration.ofSeconds(3));
        } finally {
            org.slf4j.MDC.clear();
        }
        await(workerSeen);
        await(emitter.finished);

        assertThat(retrievalTrace.get()).isEqualTo("trace-sse-worker-1");
        var errorPayload = (Map<?, ?>) emitter.events.getLast().payload();
        assertThat(errorPayload.get("code")).isEqualTo("KNOWLEDGE_UNAVAILABLE");
        assertThat(errorPayload.get("traceId")).isEqualTo("trace-sse-worker-1");
    }

    @Test void deadlineTimeoutErrorEmitsCallerTraceId() throws Exception {
        CountDownLatch entered = new CountDownLatch(1);
        when(python.retrieve(anyString(), anyList(), anyList())).thenAnswer(invocation -> {
            entered.countDown();
            try { new CountDownLatch(1).await(5, TimeUnit.SECONDS); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            throw new IllegalStateException("stopped");
        });

        org.slf4j.MDC.put(edu.wfust.learning.common.TraceHeaders.MDC_KEY, "trace-sse-timeout-2");
        try {
            start(QaMode.RANKED, Duration.ofMillis(120));
        } finally {
            org.slf4j.MDC.clear();
        }
        await(entered);
        await(emitter.finished);

        var errorPayload = (Map<?, ?>) emitter.events.getLast().payload();
        assertThat(errorPayload.get("code")).isEqualTo("STREAM_TIMEOUT");
        assertThat(errorPayload.get("traceId")).isEqualTo("trace-sse-timeout-2");
    }

    @Test void agentScopeStreamEmitsTraceEventsAndDoneWithEngineMetadata() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        var settings = new ModelSettings("https://provider.example/v1", "test-key", "deepseek-chat", 0.2, 512, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        io.agentscope.core.model.Model agentModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                boolean hasToolResult = messages.stream().anyMatch(m -> m.getRole() == io.agentscope.core.message.MsgRole.TOOL);
                boolean isCoordinator = tools != null && tools.stream().anyMatch(t -> "call_graph_evidence_coach".equals(t.getName()));
                if (isCoordinator) {
                    if (!hasToolResult) {
                        return Flux.just(io.agentscope.core.model.ChatResponse.builder()
                                .content(List.of(io.agentscope.core.message.ToolUseBlock.builder()
                                        .id("sub-graph-1").name("call_graph_evidence_coach")
                                        .input(Map.of("message", "核验知识点")).build()))
                                .build());
                    }
                    return Flux.just(io.agentscope.core.model.ChatResponse.builder()
                            .content(List.of(io.agentscope.core.message.TextBlock.builder().text("流式多智能体回答[1]").build()))
                            .usage(new io.agentscope.core.model.ChatUsage(80, 20, 0.1))
                            .build());
                }
                if (!hasToolResult) {
                    return Flux.just(io.agentscope.core.model.ChatResponse.builder()
                            .content(List.of(io.agentscope.core.message.ToolUseBlock.builder()
                                    .id("leaf-graph-1").name("retrieve_course_knowledge_graph")
                                    .input(Map.of("query", "question")).build()))
                            .build());
                }
                return Flux.just(io.agentscope.core.model.ChatResponse.builder()
                        .content(List.of(io.agentscope.core.message.TextBlock.builder().text("已核验三元组").build()))
                        .build());
            }
            @Override public String getModelName() { return "deepseek-chat"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, agentModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props,
                modelFactory,
                enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        AnswerRequest req = new AnswerRequest("question", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), "sess-sse", true);
        new AnswerStreamSession(service, req, emitter, workers, deadlines, Duration.ofSeconds(4), () -> { }, "42", "Bearer stu").start();
        await(emitter.finished);

        assertThat(emitter.names()).contains("status", "knowledge", "agent_step", "tool_call", "tool_result", "delta", "done");
        assertThat(emitter.events.getFirst().payload()).isEqualTo(Map.of("stage", "orchestrating"));
        assertThat(emitter.events.stream().filter(e -> "status".equals(e.name())).map(RecordingEmitter.Event::payload))
                .contains(Map.of("stage", "generating"));
        AnswerResponse donePayload = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(donePayload.engine()).isEqualTo("agentscope-v3");
        assertThat(donePayload.socraticMode()).isTrue();
        assertThat(donePayload.prompt()).isNull();
        assertThat(donePayload.agentTrace()).isNotEmpty();
        assertThat(dropped).isEmpty();
    }

    @Test void agentScopeStreamClientDisconnectCancelsReactiveSubscription() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        var settings = new ModelSettings("https://provider.example/v1", "test-key", "deepseek-chat", 0.2, 512, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        Sinks.Many<io.agentscope.core.model.ChatResponse> sink = Sinks.many().unicast().onBackpressureBuffer();
        CountDownLatch subscribed = new CountDownLatch(1);
        CountDownLatch cancelled = new CountDownLatch(1);
        io.agentscope.core.model.Model slowModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return sink.asFlux().doOnSubscribe(s -> subscribed.countDown()).doOnCancel(cancelled::countDown);
            }
            @Override public String getModelName() { return "deepseek-chat"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, slowModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props, modelFactory, enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        var released = new java.util.concurrent.atomic.AtomicBoolean(false);
        new AnswerStreamSession(service, new AnswerRequest("question", QaMode.RANKED),
                emitter, workers, deadlines, Duration.ofSeconds(4), () -> released.set(true), "42", "Bearer stu").start();
        await(subscribed);

        emitter.completionCallback.run();
        await(cancelled);
        assertThat(released.get()).isTrue();
        assertThat(deadlines.getQueue()).isEmpty();
        assertThat(dropped).isEmpty();
    }

    @Test void agentScopeModelBadRequestDoesNotMisclassifyAsKnowledgeUnavailable() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        var settings = new ModelSettings("https://provider.example/v1", "test-key", "deepseek-chat", 0.2, 512, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        io.agentscope.core.model.Model badRequestModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.error(new IllegalStateException("400 invalid_request_error: unsupported parameter temperature"));
            }
            @Override public String getModelName() { return "deepseek-chat"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, badRequestModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props, modelFactory, enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        new AnswerStreamSession(service, new AnswerRequest("question", QaMode.RANKED),
                emitter, workers, deadlines, Duration.ofSeconds(4), () -> { }, "42", "Bearer stu").start();
        await(emitter.finished);

        assertThat(emitter.names()).startsWith("status", "knowledge").endsWith("error");
        @SuppressWarnings("unchecked")
        Map<String, Object> errorPayload = (Map<String, Object>) emitter.events.getLast().payload();
        assertThat(errorPayload.get("code")).isEqualTo("MODEL_REQUEST_INVALID");
        assertThat(String.valueOf(errorPayload.get("message"))).doesNotContain("知识检索服务暂不可用");
    }

    @Test void agentScopeFallsBackToToollessStreamForAttachmentWhenModelRejectsTools() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("optional enrichment offline", null));
        when(python.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("optional enrichment offline", null));
        when(model.stream(any(Prompt.class)))
                .thenReturn(Flux.just(text("已将 test.txt 改写为 MySQL 面试题：\n1. B+ 树索引原理。")));

        var settings = new ModelSettings("http://127.0.0.1:8998/v1", "local-key", "qwen35-base", 0.2, 1024, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        props.setFallbackToToollessOnUnsupportedTools(true);
        var agentCalls = new java.util.concurrent.atomic.AtomicInteger();
        io.agentscope.core.model.Model toolRejectingModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                agentCalls.incrementAndGet();
                return Flux.error(new IllegalStateException(
                        "400 invalid_request_error: only one text completion without tools is supported"));
            }
            @Override public String getModelName() { return "qwen35-base"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, toolRejectingModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props, modelFactory, enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        var attachment = new AnswerRequest.AttachmentInput(
                "att-txt", "test.txt", "text", "txt", "text/plain", "原文档：索引与事务整理", null);
        AnswerRequest req = new AnswerRequest(
                "将文档内容修改成mysql相关的面试题",
                QaMode.RANKED,
                List.of(),
                List.of(),
                List.of("上一轮问题"),
                List.of(attachment),
                "sess-att-1",
                true
        );

        new AnswerStreamSession(service, req, emitter, workers, deadlines, Duration.ofSeconds(4),
                () -> { }, "42", "Bearer stu").start();
        await(emitter.finished);

        assertThat(emitter.names()).contains("status", "knowledge", "agent_step", "delta", "done");
        assertThat(emitter.names()).doesNotContain("error");
        AnswerResponse donePayload = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(donePayload.engine()).isEqualTo("agentscope-v3-toolless-fallback");
        assertThat(donePayload.prompt()).isNull();
        assertThat(donePayload.socraticMode()).isTrue();
        assertThat(donePayload.answer()).contains("MySQL 面试题");
        assertThat(donePayload.agentTrace()).singleElement()
                .satisfies(step -> assertThat(step.agentName()).isEqualTo("TutorFallback"));
        assertThat(agentCalls.get()).isEqualTo(1);

        // 第 2 次请求直接命中实例级能力缓存，跳过 AgentScope 工具调用
        var secondEmitter = new RecordingEmitter();
        new AnswerStreamSession(service, req, secondEmitter, workers, deadlines, Duration.ofSeconds(4),
                () -> { }, "42", "Bearer stu").start();
        await(secondEmitter.finished);

        assertThat(secondEmitter.names()).contains("status", "agent_step", "knowledge", "delta", "done");
        assertThat(secondEmitter.names()).doesNotContain("error");
        assertThat(agentCalls.get()).isEqualTo(1);
    }

    @Test void agentScopeStillReportsKnowledgeUnavailableWhenGraphBridgeIsDown() throws Exception {
        when(python.retrieve(anyString(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("Bridge down", null));
        when(python.retrieve(anyString(), anyList(), anyList(), anyList()))
                .thenThrow(new KnowledgeServiceUnavailableException("Bridge down", null));
        var settings = new ModelSettings("https://provider.example/v1", "test-key", "deepseek-chat", 0.2, 512, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        io.agentscope.core.model.Model unusedModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.empty();
            }
            @Override public String getModelName() { return "deepseek-chat"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, unusedModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props, modelFactory, enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        new AnswerStreamSession(service, new AnswerRequest("什么是边界值分析", QaMode.RANKED),
                emitter, workers, deadlines, Duration.ofSeconds(4), () -> { }, "42", "Bearer stu").start();
        await(emitter.finished);

        assertThat(emitter.names()).containsExactly("status", "error");
        @SuppressWarnings("unchecked")
        Map<String, Object> errorPayload = (Map<String, Object>) emitter.events.getLast().payload();
        assertThat(errorPayload.get("code")).isEqualTo("KNOWLEDGE_UNAVAILABLE");
    }

    @Test void agentScopeToollessFallbackWritesMarkdownArtifactToWorkspaceAndEmitsEvent(
            @org.junit.jupiter.api.io.TempDir java.nio.file.Path wsDir
    ) throws Exception {
        PythonKnowledgeResponse mysqlEvidence = new PythonKnowledgeResponse(
                "MySQL",
                List.of(new PythonEntity("MySQL", "MySQL", "CONCEPT", 0.96)),
                List.of(
                        new PythonTriple("MySQL", "使用索引", "B+树索引", 0.95),
                        new PythonTriple("InnoDB", "支持特性", "事务ACID与行级锁", 0.92)
                ),
                "RAW PROMPT",
                true,
                "make_qa4ft.prompt_template"
        );
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(mysqlEvidence);
        when(python.retrieve(anyString(), anyList(), anyList(), anyList())).thenReturn(mysqlEvidence);

        List<Prompt> capturedPrompts = new CopyOnWriteArrayList<>();
        when(model.stream(any(Prompt.class))).thenAnswer(invocation -> {
            capturedPrompts.add(invocation.getArgument(0));
            return Flux.just(text("# MySQL高频面试题清单\n\n## 一、索引与存储引擎\n1. 为什么 MySQL 使用 B+ 树作为索引？[1]\n2. InnoDB 支持事务 ACID 与行级锁。[2]\n"));
        });

        var settings = new ModelSettings("http://127.0.0.1:8998/v1", "local-key", "qwen35-base", 0.2, 1024, Duration.ofSeconds(5));
        var props = new edu.wfust.learning.ai.agent.AgentScopeProperties();
        props.setEnabled(true);
        props.setFallbackToToollessOnUnsupportedTools(true);
        props.getWorkspace().setBaseDir(wsDir.toString());

        var wsService = new edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService(
                props, null, java.time.Clock.systemUTC());
        service.setWorkspaceFileService(wsService);
        service.setAgentScopeProperties(props);

        io.agentscope.core.model.Model toolRejectingModel = new io.agentscope.core.model.Model() {
            @Override
            public Flux<io.agentscope.core.model.ChatResponse> stream(
                    List<io.agentscope.core.message.Msg> messages,
                    List<io.agentscope.core.model.ToolSchema> tools,
                    io.agentscope.core.model.GenerateOptions options) {
                return Flux.error(new IllegalStateException(
                        "400 invalid_request_error: only one text completion without tools is supported"));
            }
            @Override public String getModelName() { return "qwen35-base"; }
        };

        var enhancer = new KnowledgeRetrievalEnhancer(python);
        var ctxClient = mock(edu.wfust.learning.ai.agent.LearningContextClient.class);
        var modelFactory = edu.wfust.learning.ai.agent.AgentScopeModelFactory.forTesting(settings, toolRejectingModel);
        var orchestrator = new edu.wfust.learning.ai.agent.TutorAgentOrchestrator(
                props, modelFactory, enhancer,
                new edu.wfust.learning.ai.agent.LearnerContextTools(ctxClient),
                new edu.wfust.learning.ai.agent.GraphEvidenceTools(enhancer, ctxClient),
                settings
        );
        service.setTutorAgentOrchestrator(orchestrator);

        AnswerRequest req = new AnswerRequest(
                "请把MySQL相关知识点整理成 高频面试题清单，导出为md文件写入工作区",
                QaMode.RANKED,
                List.of(),
                List.of(),
                List.of(),
                List.of(),
                "sess-ws-1",
                false
        );
        new AnswerStreamSession(service, req, emitter, workers, deadlines, Duration.ofSeconds(4),
                () -> { }, "42", "Bearer stu").start();
        await(emitter.finished);

        assertThat(capturedPrompts).hasSize(1);
        String sysPrompt = capturedPrompts.getFirst().getInstructions().getFirst().getText();
        assertThat(sysPrompt).contains("Markdown 学习产物").doesNotContain("无法订票").doesNotContain("跳转登录");

        assertThat(emitter.names()).contains("status", "knowledge", "agent_step", "delta", "workspace_file_updated", "done");
        assertThat(emitter.names()).doesNotContain("error");

        @SuppressWarnings("unchecked")
        Map<String, Object> wsEvent = (Map<String, Object>) emitter.events.stream()
                .filter(e -> "workspace_file_updated".equals(e.name()))
                .findFirst().orElseThrow().payload();
        assertThat(wsEvent.get("filename")).isEqualTo("MySQL高频面试题清单.md");

        var savedFiles = wsService.listFiles("42", "sess-ws-1").files();
        assertThat(savedFiles).hasSize(1);
        assertThat(savedFiles.getFirst().filename()).isEqualTo("MySQL高频面试题清单.md");
        assertThat(savedFiles.getFirst().content()).contains("B+ 树");

        AnswerResponse donePayload = (AnswerResponse) emitter.events.getLast().payload();
        assertThat(donePayload.agentTrace())
                .anySatisfy(step -> {
                    assertThat(step.toolName()).isEqualTo("workspace_write_file");
                    assertThat(step.status()).isEqualTo("success");
                });
    }

    @Test void sseSemanticCacheFastPathHitsEquivalentObjectiveQueryAndRecordsMetrics() throws Exception {
        var cache = new edu.wfust.learning.ai.cache.SemanticTutorCache();
        var obsStore = new edu.wfust.learning.ai.agent.AgentObservabilityStore();
        service.setSemanticTutorCache(cache);
        service.setObservabilityStore(obsStore);
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(text("黑盒测试关注功能规格与输入输出 [1]。")));

        var req1 = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED);
        new AnswerStreamSession(service, req1, emitter, workers, deadlines, Duration.ofSeconds(3)).start();
        await(emitter.finished);
        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");

        var secondEmitter = new RecordingEmitter();
        var req2 = new AnswerRequest("解释一下黑盒测试", QaMode.RANKED);
        new AnswerStreamSession(service, req2, secondEmitter, workers, deadlines, Duration.ofSeconds(3)).start();
        await(secondEmitter.finished);

        assertThat(secondEmitter.names()).containsExactly("status", "knowledge", "delta", "done");
        AnswerResponse hitDone = (AnswerResponse) secondEmitter.events.getLast().payload();
        assertThat(hitDone.semanticCacheHit()).isTrue();
        assertThat(hitDone.answer()).contains("黑盒测试");
        verify(python, times(1)).retrieve(anyString(), anyList(), anyList());
        verify(model, times(1)).stream(any(Prompt.class));
        assertThat(obsStore.getOverview(10).semanticCache().hits()).isEqualTo(1L);
        assertThat(obsStore.getOverview(10).semanticCache().misses()).isEqualTo(1L);
    }

    @Test void sseSemanticCacheBypassesSocraticAndMultiTurnRequests() throws Exception {
        var cache = new edu.wfust.learning.ai.cache.SemanticTutorCache();
        service.setSemanticTutorCache(cache);
        when(python.retrieve(anyString(), anyList(), anyList())).thenReturn(singleFactEvidence());
        when(python.retrieve(anyString(), anyList(), anyList(), anyList())).thenReturn(singleFactEvidence());
        when(model.stream(any(Prompt.class))).thenReturn(Flux.just(text("你觉得输入边界应该怎么划分？")));

        var socraticReq = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED, List.of(), List.of(), List.of(), List.of(), null, true);
        new AnswerStreamSession(service, socraticReq, emitter, workers, deadlines, Duration.ofSeconds(3)).start();
        await(emitter.finished);
        assertThat(emitter.names()).containsExactly("status", "knowledge", "delta", "done");

        var secondEmitter = new RecordingEmitter();
        var historyReq = new AnswerRequest("请问什么是黑盒测试？", QaMode.RANKED, List.of("上一轮讨论"), List.of());
        new AnswerStreamSession(service, historyReq, secondEmitter, workers, deadlines, Duration.ofSeconds(3)).start();
        await(secondEmitter.finished);
        assertThat(secondEmitter.names()).containsExactly("status", "knowledge", "delta", "done");

        verify(model, times(2)).stream(any(Prompt.class));
        assertThat(cache.hitCount()).isZero();
    }

    private static class RecordingEmitter extends SseEmitter {
        record Event(String name, Object payload) { }
        final List<Event> events = new CopyOnWriteArrayList<>();
        final CountDownLatch finished = new CountDownLatch(1);
        volatile Runnable completionCallback, timeoutCallback;
        volatile Consumer<Throwable> errorCallback;
        volatile int completions;
        volatile String failEvent;
        @Override public void onCompletion(Runnable callback) { completionCallback = callback; }
        @Override public void onTimeout(Runnable callback) { timeoutCallback = callback; }
        @Override public void onError(Consumer<Throwable> callback) { errorCallback = callback; }
        @Override public void send(SseEventBuilder builder) throws IOException {
            String name = null; Object payload = null;
            for (var part : builder.build()) {
                if (part.getData() instanceof String framing && framing.startsWith("event:"))
                    name = framing.substring(6).split("\n")[0];
                else if (!(part.getData() instanceof String)) payload = part.getData();
            }
            if (name != null && name.equals(failEvent)) { finished.countDown(); throw new IOException("client disconnected"); }
            events.add(new Event(name, payload));
        }
        List<String> names() { return events.stream().map(Event::name).toList(); }
        @Override public void complete() { completions++; completionCallback.run(); finished.countDown(); }
        @Override public void completeWithError(Throwable error) {
            completions++; errorCallback.accept(error); finished.countDown();
        }
    }
}
