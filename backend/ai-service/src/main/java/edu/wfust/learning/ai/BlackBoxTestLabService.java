package edu.wfust.learning.ai;

import edu.wfust.learning.ai.BlackBoxTestLabModels.BlackBoxEvaluateRequest;
import edu.wfust.learning.ai.BlackBoxTestLabModels.BlackBoxEvaluateResponse;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisDialogueTrajectoryStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.ai.agent.runtime.AgentBulkheadDispatcher;
import edu.wfust.learning.ai.agent.runtime.BulkheadDomain;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.BlackBoxCasePublicView;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.BlackBoxEvaluationResult;
import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.TestCaseSubmission;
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
 * 黑盒等价类划分（EP）与边界值分析（BVA）实验台服务（纯确定性评测 + 图谱证据 + 记忆/轨迹/观测闭环）。
 */
@Service
public class BlackBoxTestLabService {
    private static final Logger log = LoggerFactory.getLogger(BlackBoxTestLabService.class);

    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final AgentBulkheadDispatcher bulkheadDispatcher;
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AclSafeRedisDialogueTrajectoryStore trajectoryStore;
    private final AgentObservabilityStore observabilityStore;

    public BlackBoxTestLabService(KnowledgeRetrievalEnhancer retrievalEnhancer) {
        this(retrievalEnhancer,
                (AgentBulkheadDispatcher) null,
                (AclSafeRedisEpisodicMemoryStore) null,
                (AclSafeRedisDialogueTrajectoryStore) null,
                (AgentObservabilityStore) null);
    }

    @Autowired
    public BlackBoxTestLabService(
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

    public BlackBoxTestLabService(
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

    public List<BlackBoxCasePublicView> listCases() {
        return BlackBoxTestLabEvaluator.listPublicCases();
    }

    public BlackBoxEvaluateResponse evaluate(BlackBoxEvaluateRequest request, String userId) {
        long t0 = System.nanoTime();
        if (!BlackBoxTestLabEvaluator.exists(request.caseId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "未找到指定的黑盒测试规格用例");
        }
        List<TestCaseSubmission> submissions = request.testCases().stream()
                .map(tc -> new TestCaseSubmission(tc.inputText(), tc.expectedBehavior()))
                .toList();
        BlackBoxEvaluationResult eval = BlackBoxTestLabEvaluator.evaluate(request.caseId(), submissions);

        List<String> concepts = BlackBoxTestLabEvaluator.relatedConceptsFor(request.caseId());
        String queryConcept = concepts.isEmpty() ? "等价类划分" : concepts.getFirst();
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
                log.debug("BlackBox lab graph retrieval degraded: {}", ex.getMessage());
            }
        }

        if (userId != null && !userId.isBlank() && !"__anon__".equals(userId)) {
            if (episodicMemoryStore != null && !eval.passed()) {
                try {
                    episodicMemoryStore.recordMisconception(
                            userId,
                            queryConcept,
                            "覆盖缺口",
                            eval.bvaCoverage() < 0.7 ? "边界值上/离/内点" : "等价类划分",
                            queryConcept,
                            MisconceptionSource.BLACKBOX_TEST_LAB
                    );
                } catch (RuntimeException ex) {
                    log.debug("BlackBox episodic sync skipped: {}", ex.getMessage());
                }
            }
            if (trajectoryStore != null) {
                try {
                    trajectoryStore.recordObservation(userId, queryConcept, eval.score() / 100.0, "BLACKBOX_TEST_LAB");
                } catch (RuntimeException ex) {
                    log.debug("BlackBox trajectory sync skipped: {}", ex.getMessage());
                }
            }
        }

        if (observabilityStore != null) {
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            observabilityStore.recordPedagogyLabRun(
                    "BLACKBOX_TEST_LAB", "黑盒 EP/BVA 测试台", eval.score(), eval.passed(), !graphAvailable, ms);
        }

        String coachingNote = eval.passed()
                ? "建议将本次边界值上点/离点思路迁移至单元测试断言，形成自动化回归。"
                : "先补齐每个区间的上点与离点，再剔除落在同一等价类内部且无边界贡献的重复用例。";

        return new BlackBoxEvaluateResponse(eval, graphAvailable, evidence, coachingNote);
    }
}
