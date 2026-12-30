package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor;
import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateRequest;
import edu.wfust.learning.ai.CodeReviewClinicModels.ClinicEvaluateResponse;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicCasePublicView;
import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicEvaluationResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.List;

/**
 * 代码坏味道走查诊所服务（全程纯静态确定性评测，不执行任何用户代码，图谱离线可平滑降级）。
 */
@Service
public class CodeReviewClinicService {
    private static final Logger log = LoggerFactory.getLogger(CodeReviewClinicService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;

    public CodeReviewClinicService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this(retrievalEnhancer,
                (edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher) null,
                (AclSafeRedisEpisodicMemoryStore) null,
                (AclSafeRedisDialogueTrajectoryStore) null,
                (AgentObservabilityStore) null);
    }

    @org.springframework.beans.factory.annotation.Autowired
    public CodeReviewClinicService(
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

    public CodeReviewClinicService(
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher bulkheadDispatcher
    ) {
        this(retrievalEnhancer, bulkheadDispatcher, null, null, null);
    }

    public CodeReviewClinicService(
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

    public List<ClinicCasePublicView> listCases() {
        return CodeReviewClinicEvaluator.listPublicCases();
    }

    public ClinicEvaluateResponse evaluate(ClinicEvaluateRequest request) {
        return evaluate(request, "__anon__");
    }

    public ClinicEvaluateResponse evaluate(ClinicEvaluateRequest request, String userId) {
        long startNanos = System.nanoTime();
        if (request == null || !CodeReviewClinicEvaluator.exists(request.caseId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "代码走查案例不存在");
        }
        ClinicEvaluationResult eval = CodeReviewClinicEvaluator.evaluate(
                request.caseId(),
                request.identifiedLines() == null ? List.of() : request.identifiedLines(),
                request.selectedPrinciple(),
                request.refactorIdea()
        );
        List<String> triples = new ArrayList<>();
        boolean graphAvailable = false;
        List<String> concepts = CodeReviewClinicEvaluator.relatedConceptsFor(request.caseId());
        if (retrievalEnhancer != null && !concepts.isEmpty()) {
            try {
                String primary = concepts.getFirst();
                PythonKnowledgeResponse resp = bulkheadDispatcher != null
                        ? bulkheadDispatcher.executeBlocking(
                        edu.wfust.learning.ai.agent.runtime.BulkheadDomain.INTERACTIVE_QA,
                        () -> retrievalEnhancer.retrieve(primary, concepts, List.of(), List.of(), true))
                        : retrievalEnhancer.retrieve(primary, concepts, List.of(), List.of(), true);
                if (resp != null && !resp.triples().isEmpty()) {
                    graphAvailable = true;
                    for (PythonTriple t : resp.triples()) {
                        if (t == null || t.subject() == null || t.predicate() == null || t.object() == null) continue;
                        triples.add(t.subject().strip() + " — " + t.predicate().strip() + " — " + t.object().strip());
                        if (triples.size() >= 6) break;
                    }
                }
            } catch (Exception ex) {
                log.debug("Code clinic graph grounding degraded (case={}): {}", request.caseId(), ex.getMessage());
            }
        }
        String cleanUser = userId == null ? "__anon__" : userId.trim();
        String primaryConcept = concepts.isEmpty() ? request.caseId() : concepts.getFirst();
        boolean passed = eval.score() >= 70;
        if (!"__anon__".equals(cleanUser) && !cleanUser.isEmpty()) {
            if (episodicMemoryStore != null) {
                try {
                    if (passed) {
                        episodicMemoryStore.recordVerification(cleanUser,
                                UnderstandingEvidenceAssessor.tripleKey(primaryConcept, "违背原则", eval.expectedPrinciple()));
                    } else {
                        episodicMemoryStore.recordMisconception(cleanUser,
                                primaryConcept, "违背原则", eval.expectedPrinciple(),
                                primaryConcept, MisconceptionSource.CODE_REVIEW_CLINIC);
                    }
                } catch (RuntimeException ex) {
                    log.debug("Code clinic episodic sync skipped: {}", ex.getMessage());
                }
            }
            if (trajectoryStore != null) {
                try {
                    trajectoryStore.recordObservation(cleanUser, primaryConcept, eval.score() / 100.0, "CODE_REVIEW_CLINIC");
                } catch (RuntimeException ex) {
                    log.debug("Code clinic trajectory sync skipped: {}", ex.getMessage());
                }
            }
        }
        if (observabilityStore != null) {
            long ms = (System.nanoTime() - startNanos) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "CODE_REVIEW_CLINIC", "代码走查诊所", eval.score(), passed, !graphAvailable, ms);
        }
        return new ClinicEvaluateResponse(eval, graphAvailable, triples);
    }
}
