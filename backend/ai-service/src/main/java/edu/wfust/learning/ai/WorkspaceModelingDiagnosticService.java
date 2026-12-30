package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseRequest;
import edu.wfust.learning.ai.WorkspaceModelingDiagnosticModels.MmdDiagnoseResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.GraphTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.ModelingDiagnosticResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * 工作区 .mmd 建模图 × 课程知识图谱语义双诊断服务（支持离线纯结构降级）。
 */
@Service
public class WorkspaceModelingDiagnosticService {
    private static final Logger log = LoggerFactory.getLogger(WorkspaceModelingDiagnosticService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;

    public WorkspaceModelingDiagnosticService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this(retrievalEnhancer,
                (edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher) null,
                (AclSafeRedisEpisodicMemoryStore) null,
                (AclSafeRedisDialogueTrajectoryStore) null,
                (AgentObservabilityStore) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public WorkspaceModelingDiagnosticService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            org.springframework.beans.factory.ObjectProvider<edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher> bulkheadProvider,
            org.springframework.beans.factory.ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            org.springframework.beans.factory.ObjectProvider<AclSafeRedisDialogueTrajectoryStore> trajectoryProvider,
            org.springframework.beans.factory.ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                retrievalEnhancer,
                bulkheadProvider == null ? null : bulkheadProvider.getIfAvailable(),
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                trajectoryProvider == null ? null : trajectoryProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    public WorkspaceModelingDiagnosticService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher
    ) {
        this(retrievalEnhancer, bulkheadDispatcher, null, null, null);
    }

    public WorkspaceModelingDiagnosticService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher,
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AclSafeRedisDialogueTrajectoryStore trajectoryStore,
            AgentObservabilityStore observabilityStore
    ) {
        this.retrievalEnhancer = retrievalEnhancer;
        this.bulkheadDispatcher = bulkheadDispatcher;
        this.episodicMemoryStore = episodicMemoryStore;
        this.trajectoryStore = trajectoryStore;
        this.observabilityStore = observabilityStore;
    }

    public MmdDiagnoseResponse diagnose(MmdDiagnoseRequest request) {
        return diagnose(request, "__anon__");
    }

    public MmdDiagnoseResponse diagnose(MmdDiagnoseRequest request, String userId) {
        long startNanos = System.nanoTime();
        String code = request == null || request.mermaidCode() == null ? "" : request.mermaidCode();
        String topic = resolveTopic(request);
        List<GraphTriple> graphTriples = new ArrayList<>();
        List<String> evidenceLabels = new ArrayList<>();
        boolean graphAvailable = false;

        if (!topic.isEmpty() && retrievalEnhancer != null) {
            try {
                PythonKnowledgeResponse resp = bulkheadDispatcher != null
                        ? bulkheadDispatcher.executeBlocking(
                        edu.wfust.learning.ai.agent.runtime.BulkheadDomain.INTERACTIVE_QA,
                        () -> retrievalEnhancer.retrieve(topic, List.of(topic), List.of(), List.of(), true))
                        : retrievalEnhancer.retrieve(topic, List.of(topic), List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
                        String s = t.subject().strip();
                        String p = t.predicate().strip();
                        String o = t.object().strip();
                        if (!s.isEmpty() && !o.isEmpty()) {
                            graphTriples.add(new GraphTriple(s, p, o));
                            if (evidenceLabels.size() < 8) {
                                evidenceLabels.add(s + " — " + p + " — " + o);
                            }
                        }
                    }
                }
            } catch (Exception ex) {
                log.debug("Workspace Mermaid diagnostic graph lookup degraded (topic={}): {}", topic, ex.getMessage());
            }
        }

        ModelingDiagnosticResult result = MermaidModelingEvaluator.evaluate(code, graphTriples);
        String cleanUser = userId == null ? "__anon__" : userId.trim();
        if (!"__anon__".equals(cleanUser) && !cleanUser.isEmpty()) {
            if (episodicMemoryStore != null) {
                try {
                    for (var issue : result.issues()) {
                        if (("RELATION_DIRECTION_REVERSED".equals(issue.code()) || "LAYER_REVERSE_DEPENDENCY".equals(issue.code()))
                                && issue.relatedNodes() != null && issue.relatedNodes().size() >= 2) {
                            episodicMemoryStore.recordMisconception(
                                    cleanUser, issue.relatedNodes().get(0), "建模方向", issue.relatedNodes().get(1),
                                    topic.isEmpty() ? "Mermaid建模" : topic, MisconceptionSource.MERMAID_MODELING);
                        }
                    }
                } catch (RuntimeException ex) {
                    log.debug("MMD episodic sync skipped: {}", ex.getMessage());
                }
            }
            if (trajectoryStore != null && !topic.isEmpty()) {
                try {
                    trajectoryStore.recordObservation(cleanUser, topic, result.score() / 100.0, "MERMAID_MODELING");
                } catch (RuntimeException ex) {
                    log.debug("MMD trajectory sync skipped: {}", ex.getMessage());
                }
            }
        }
        if (observabilityStore != null) {
            long ms = (System.nanoTime() - startNanos) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "MERMAID_MODELING", "建模语义诊断", result.score(), result.score() >= 70, !graphAvailable, ms);
        }
        return new MmdDiagnoseResponse(
                topic.isEmpty() ? "未指定主题（纯结构诊断）" : topic,
                graphAvailable,
                graphTriples.size(),
                evidenceLabels,
                result
        );
    }

    private static String resolveTopic(MmdDiagnoseRequest request) {
        if (request == null) return "";
        if (request.topic() != null && !request.topic().strip().isEmpty()) {
            return request.topic().strip();
        }
        if (request.filename() != null && !request.filename().strip().isEmpty()) {
            String name = request.filename().strip();
            int dot = name.lastIndexOf('.');
            if (dot > 0) name = name.substring(0, dot);
            return name.replace('_', ' ').replace('-', ' ').strip();
        }
        return "";
    }
}
