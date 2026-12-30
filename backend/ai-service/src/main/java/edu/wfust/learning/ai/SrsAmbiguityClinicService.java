package edu.wfust.learning.ai;

import edu.wfust.learning.ai.SrsAmbiguityClinicModels.SrsEvaluateRequest;
import edu.wfust.learning.ai.SrsAmbiguityClinicModels.SrsEvaluateResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator;
import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator.SrsCasePublicView;
import edu.wfust.learning.common.pedagogy.SrsAmbiguityClinicEvaluator.SrsEvaluationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/**
 * SRS / User Story 需求歧义诊所服务（IEEE 830 & INVEST 确定性评测 + 记忆/轨迹/观测闭环）。
 */
@Service
public class SrsAmbiguityClinicService {
    private static final Logger log = LoggerFactory.getLogger(SrsAmbiguityClinicService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;

    public SrsAmbiguityClinicService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this(retrievalEnhancer,
                (AgentBulkheadDispatcher) null,
                (AclSafeRedisEpisodicMemoryStore) null,
                (AclSafeRedisDialogueTrajectoryStore) null,
                (AgentObservabilityStore) null);
    }

    @Autowired
    public SrsAmbiguityClinicService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            ObjectProvider<AgentBulkheadDispatcher> bulkheadProvider,
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            ObjectProvider<AclSafeRedisDialogueTrajectoryStore> trajectoryProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                retrievalEnhancer,
                bulkheadProvider == null ? null : bulkheadProvider.getIfAvailable(),
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                trajectoryProvider == null ? null : trajectoryProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    public SrsAmbiguityClinicService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            AgentBulkheadDispatcher bulkheadDispatcher,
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

    public List<SrsCasePublicView> listCases() {
        return SrsAmbiguityClinicEvaluator.listPublicCases();
    }

    public SrsEvaluateResponse evaluate(SrsEvaluateRequest request, String userId) {
        long t0 = System.nanoTime();
        if (!SrsAmbiguityClinicEvaluator.exists(request.caseId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到指定的 SRS 需求病例");
        }
        SrsEvaluationResult eval = SrsAmbiguityClinicEvaluator.evaluate(
                request.caseId(), request.selectedTags(), request.rewriteText());

        List<String> concepts = SrsAmbiguityClinicEvaluator.relatedConceptsFor(request.caseId());
        String queryConcept = concepts.isEmpty() ? "需求分析" : concepts.getFirst();
        List<String> evidence = new ArrayList<>();
        boolean graphAvailable = false;
        if (retrievalEnhancer != null) {
            try {
                PythonKnowledgeResponse resp = bulkheadDispatcher != null
                        ? bulkheadDispatcher.executeBlocking(
                                BulkheadDomain.INTERACTIVE_QA,
                                () -> retrievalEnhancer.retrieve(queryConcept, concepts, List.of(), List.of(), true))
                        : retrievalEnhancer.retrieve(queryConcept, concepts, List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples().stream().limit(4).toList()) {
                        if (t != null && t.subject() != null && t.predicate() != null && t.object() != null) {
                            evidence.add(t.subject().strip() + " — " + t.predicate().strip() + " → " + t.object().strip());
                        }
                    }
                }
            } catch (Exception ex) {
                log.debug("SRS clinic graph retrieval degraded: {}", ex.getMessage());
            }
        }

        if (userId != null && !userId.isBlank() && !"__anon__".equals(userId)) {
            if (episodicMemoryStore != null && !eval.passed()) {
                try {
                    episodicMemoryStore.recordMisconception(
                            userId,
                            queryConcept,
                            "可验证性规范",
                            "量化指标与验收条件",
                            queryConcept,
                            MisconceptionSource.SRS_AMBIGUITY_CLINIC
                    );
                } catch (RuntimeException ex) {
                    log.debug("SRS clinic episodic sync skipped: {}", ex.getMessage());
                }
            }
            if (trajectoryStore != null) {
                try {
                    trajectoryStore.recordObservation(userId, queryConcept, eval.score() / 100.0, "SRS_AMBIGUITY_CLINIC");
                } catch (RuntimeException ex) {
                    log.debug("SRS clinic trajectory sync skipped: {}", ex.getMessage());
                }
            }
        }

        if (observabilityStore != null) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "SRS_AMBIGUITY_CLINIC", "SRS 需求歧义诊所", eval.score(), eval.passed(), !graphAvailable, ms);
        }

        String note = eval.passed()
                ? "改写条款已具备可测试验收标准，可直接作为黑盒测试设计的规格输入。"
                : "建议采用 Given-When-Then 结构，并将模糊形容词替换为带单位的数值阈值与异常分支响应。";

        return new SrsEvaluateResponse(eval, graphAvailable, evidence, note);
    }
}
