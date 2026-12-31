package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.memory.AclSafeRedisEpisodicMemoryStore;
import edu.wfust.learning.ai.agent.memory.EpisodicMemoryModels.MisconceptionSource;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.BreakpointInspectResult;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.DebugCaseSummary;
import edu.wfust.learning.common.pedagogy.InteractiveDebugLabEvaluator.DebugVerifyResult;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 白盒交互式断点调试实训服务（零代码沙箱，联动观测台指标与双时态情景记忆）。
 */
@Service
public class InteractiveDebugLabService {
    private final AclSafeRedisEpisodicMemoryStore episodicMemoryStore;
    private final AgentObservabilityStore observabilityStore;

    public InteractiveDebugLabService() {
        this((AclSafeRedisEpisodicMemoryStore) null, null);
    }

    @Autowired
    public InteractiveDebugLabService(
            ObjectProvider<AclSafeRedisEpisodicMemoryStore> episodicProvider,
            ObjectProvider<AgentObservabilityStore> observabilityProvider
    ) {
        this(
                episodicProvider == null ? null : episodicProvider.getIfAvailable(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable()
        );
    }

    InteractiveDebugLabService(
            AclSafeRedisEpisodicMemoryStore episodicMemoryStore,
            AgentObservabilityStore observabilityStore
    ) {
        this.episodicMemoryStore = episodicMemoryStore;
        this.observabilityStore = observabilityStore;
    }

    public List<DebugCaseSummary> listCases() {
        return InteractiveDebugLabEvaluator.listCases();
    }

    public BreakpointInspectResult inspect(String caseId, List<Integer> lines) {
        return InteractiveDebugLabEvaluator.inspectBreakpoints(caseId, lines);
    }

    public DebugVerifyResult verify(String userId, String caseId, int suspectedLine, String fixOptionId, List<Integer> inspectedLines) {
        long t0 = System.nanoTime();
        DebugVerifyResult result = InteractiveDebugLabEvaluator.verify(caseId, suspectedLine, fixOptionId, inspectedLines);
        long ms = Math.max(1L, (System.nanoTime() - t0) / 1_000_000L);
        if (observabilityStore != null) {
            observabilityStore.recordPedagogyLabRun(
                    "INTERACTIVE_DEBUG", "白盒交互断点调试", result.score(), result.passed(), false, ms);
        }
        if (episodicMemoryStore != null && userId != null && !userId.isBlank() && !"__anon__".equals(userId)) {
            if (!result.passed()) {
                episodicMemoryStore.recordMisconception(
                        userId,
                        result.kgSubject(),
                        result.kgPredicate(),
                        result.kgObject(),
                        result.kgSubject(),
                        MisconceptionSource.INTERACTIVE_DEBUG_LAB
                );
            } else {
                String tripleKey = edu.wfust.learning.common.pedagogy.UnderstandingEvidenceAssessor.tripleKey(
                        result.kgSubject(), result.kgPredicate(), result.kgObject());
                episodicMemoryStore.recordVerification(userId, tripleKey);
            }
        }
        return result;
    }
}
