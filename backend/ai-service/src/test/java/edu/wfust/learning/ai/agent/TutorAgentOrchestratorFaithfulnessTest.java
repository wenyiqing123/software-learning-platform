package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.KnowledgeRetrievalEnhancer;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.scaffold.AdaptiveMetacognitiveScaffoldPolicy;
import edu.wfust.learning.ai.agent.scaffold.LearnerScaffoldSignal;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.model.ChatResponse;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.GenerateOptions;
import io.agentscope.core.model.Model;
import io.agentscope.core.model.ToolSchema;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 验证 TutorAgentOrchestrator 实时声明级忠实度审计（KG-FVA）、faithfulness_audited SSE 推送、
 * 零三元组 V19 豁免、以及 LAS-SRL 学情支架信号读取与观测台跃迁记录。
 */
class TutorAgentOrchestratorFaithfulnessTest {

    @Test
    void emitsFaithfulnessAuditedSseBeforeDoneAndRecordsContradictionAlertWithoutLeakingPrompts() throws Exception {
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getSession().setStore("memory");
        props.getFaithfulness().setEnabled(true);
        props.getScaffolding().setSignalEnabled(true);

        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        // 故意反转先修关系以触发 CONTRADICTION_ALERT
        Model mockModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("算法分析前置于数据结构，这是先修顺序[1]。").build()))
                        .usage(new ChatUsage(60, 20, 0.1))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        PythonTriple realTriple = new PythonTriple("数据结构", "前置于", "算法分析", 0.96,
                new PythonTriple.TripleProvenance("课件.pptx", "总论", List.of(1), "数据结构前置于算法分析。", List.of()));
        PythonKnowledgeResponse initial = new PythonKnowledgeResponse(
                "先修关系",
                List.of(new PythonEntity("数据结构", "数据结构", "Concept", 0.96)),
                List.of(realTriple),
                "raw",
                true,
                "enhanced"
        );
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean())).thenReturn(initial);

        LearningContextClient ctxClient = mock(LearningContextClient.class);
        when(ctxClient.fetchLearnerScaffoldSignal(any(), any())).thenReturn(new LearnerScaffoldSignal(
                "FOUNDATION_WEAK", "基础知识薄弱型", "RED", "数据结构", 0.35, true,
                List.of("先修顺序混淆"), true, "HIGH_SUPPORT", "基于个人规则掌握度(35%)与近期较高主观负荷自评"));

        AgentObservabilityStore obsStore = new AgentObservabilityStore();
        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, mockModel),
                enhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(enhancer, ctxClient),
                new TutorWriteProposalTools(),
                settings,
                new BoundedInMemoryAgentStateStore(),
                new BoundedInMemoryHitlProposalStore(),
                obsStore,
                null,
                null,
                null,
                null
        );
        orchestrator.setLearningContextClient(ctxClient);
        orchestrator.setScaffoldPolicy(new AdaptiveMetacognitiveScaffoldPolicy(null));

        List<String> eventOrder = new CopyOnWriteArrayList<>();
        AtomicReference<Map<String, Object>> auditEventPayload = new AtomicReference<>();
        AtomicReference<AnswerResponse> doneResponse = new AtomicReference<>();
        AtomicReference<Throwable> streamError = new AtomicReference<>();
        CountDownLatch latch = new CountDownLatch(1);

        AnswerRequest request = new AnswerRequest("数据结构和算法分析的先修关系？", QaMode.RANKED,
                List.of(), List.of(), List.of(), List.of(), "sess-fva", false);

        orchestrator.executeStream(
                request,
                "42",
                "Bearer stu-token",
                initial,
                System.nanoTime(),
                10L,
                Duration.ofSeconds(15),
                (eventName, payload) -> {
                    eventOrder.add(eventName);
                    if ("faithfulness_audited".equals(eventName)) {
                        auditEventPayload.set(payload);
                    }
                },
                delta -> { },
                resp -> {
                    doneResponse.set(resp);
                    eventOrder.add("done");
                    latch.countDown();
                },
                err -> {
                    streamError.set(err);
                    latch.countDown();
                }
        );

        assertThat(latch.await(10, TimeUnit.SECONDS)).isTrue();
        assertThat(streamError.get()).isNull();
        assertThat(eventOrder).contains("scaffold_state", "faithfulness_audited", "done");
        assertThat(eventOrder.indexOf("faithfulness_audited")).isLessThan(eventOrder.indexOf("done"));

        Map<String, Object> auditPayload = auditEventPayload.get();
        assertThat(auditPayload).isNotNull();
        assertThat(auditPayload.get("riskLevel")).isEqualTo("CONTRADICTION_ALERT");
        assertThat(auditPayload.toString()).doesNotContain("[GROUNDED_ANSWER_V3]", "每条答案必须明确包含对应三元组");

        AnswerResponse resp = doneResponse.get();
        assertThat(resp.faithfulnessAudit()).isNotNull();
        assertThat(resp.faithfulnessAudit().contradictedClaims()).isEqualTo(1);
        assertThat(resp.metacognitiveScaffold()).isNotNull();
        assertThat(resp.metacognitiveScaffold().adaptationMode()).isEqualTo("LOAD_REDUCED_CHUNKED");

        var overview = obsStore.getOverview(10);
        assertThat(overview.faithfulness()).isNotNull();
        assertThat(overview.faithfulness().auditedRuns()).isEqualTo(1L);
        assertThat(overview.faithfulness().contradictionAlertRuns()).isEqualTo(1L);
        assertThat(overview.faithfulness().directionInversionCount()).isEqualTo(1L);
        assertThat(overview.scaffolding().loadReducedTurns()).isEqualTo(1L);
        assertThat(overview.scaffolding().stageTransitions()).containsEntry("NONE->PLANNING", 1L);
    }

    @Test
    void skipsFaithfulnessAuditWhenNoTriplesArePresentPreservingV19Path() {
        AgentScopeProperties props = new AgentScopeProperties();
        props.setEnabled(true);
        props.getSession().setStore("memory");
        props.getFaithfulness().setEnabled(true);

        ModelSettings settings = new ModelSettings(
                "https://provider.example/v1", "sk-test", "deepseek-chat", 0.2, 1024, Duration.ofSeconds(15));
        Model mockModel = new Model() {
            @Override
            public Flux<ChatResponse> stream(List<Msg> messages, List<ToolSchema> tools, GenerateOptions options) {
                return Flux.just(ChatResponse.builder()
                        .content(List.of(TextBlock.builder().text("当前课程图谱未收录该知识点，建议转交教师解答。").build()))
                        .build());
            }

            @Override
            public String getModelName() {
                return "deepseek-chat";
            }
        };

        KnowledgeRetrievalEnhancer enhancer = mock(KnowledgeRetrievalEnhancer.class);
        when(enhancer.retrieve(anyString(), anyList(), anyList(), anyList(), anyBoolean()))
                .thenReturn(new PythonKnowledgeResponse("冷门问题", List.of(), List.of(), "", false, "empty"));
        LearningContextClient ctxClient = mock(LearningContextClient.class);

        TutorAgentOrchestrator orchestrator = new TutorAgentOrchestrator(
                props,
                new AgentScopeModelFactory(settings, mockModel),
                enhancer,
                new LearnerContextTools(ctxClient),
                new GraphEvidenceTools(enhancer, ctxClient),
                settings
        );

        AnswerResponse resp = orchestrator.executeSync(
                new AnswerRequest("一个图谱没有收录的冷门问题", QaMode.RANKED), "42", "Bearer stu-token");
        assertThat(resp.hasEvidence()).isFalse();
        assertThat(resp.faithfulnessAudit()).isNull();
    }
}
