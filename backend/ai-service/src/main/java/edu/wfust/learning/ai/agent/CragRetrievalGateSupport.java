package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.faithfulness.CragEvidenceGate;
import edu.wfust.learning.common.faithfulness.CragEvidenceGate.CragGateResult;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * 在线问答链路的 CRAG（Corrective RAG）图谱证据充分度门控协作器。
 * 严格与 /api/ai/compare* 实验对照链路物理隔离：仅服务日常 /tutor 检索前门控与单次受控查询改写。
 * - Bridge/Nebula 离线（KnowledgeServiceUnavailableException）原样抛出，维持 HTTP 503 诚实降级；
 * - INCORRECT 改写重检后仍无有效证据时返回空三元组 hasEvidence=false，确保 V19 在线 0 三元组转交教师红线不受影响。
 */
public final class CragRetrievalGateSupport {

    public static final String ACTION_CORRECT = "CORRECT";
    public static final String ACTION_AMBIGUOUS = "AMBIGUOUS";
    public static final String ACTION_INCORRECT_REWRITTEN = "INCORRECT_REWRITTEN";
    public static final String ACTION_INCORRECT_FALLBACK = "INCORRECT_FALLBACK";

    private CragRetrievalGateSupport() {
    }

    public record GatedOutcome(
            PythonKnowledgeResponse response,
            String action,
            double sufficiencyScore,
            int originalCount,
            int keptCount,
            int prunedCount,
            String rewriteQuery,
            String reason
    ) {
        public Map<String, Object> toSseMap(String traceId) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("traceId", traceId == null ? "" : traceId);
            map.put("action", action);
            map.put("sufficiencyScore", sufficiencyScore);
            map.put("originalCount", originalCount);
            map.put("keptCount", keptCount);
            map.put("prunedCount", prunedCount);
            if (rewriteQuery != null && !rewriteQuery.isBlank()) {
                map.put("rewriteQuery", rewriteQuery);
            }
            map.put("reason", reason == null ? "" : reason);
            return map;
        }
    }

    public static GatedOutcome apply(
            String question,
            List<String> requestedEntities,
            PythonKnowledgeResponse initial,
            AgentScopeProperties.Faithfulness cfg,
            Function<String, PythonKnowledgeResponse> rewriteRetriever
    ) {
        if (initial == null) {
            return new GatedOutcome(null, ACTION_INCORRECT_FALLBACK, 0.0, 0, 0, 0, "", "知识响应为空");
        }
        if (cfg == null || !cfg.isCragEnabled()) {
            int count = initial.triples() == null ? 0 : initial.triples().size();
            return new GatedOutcome(initial, ACTION_CORRECT, count > 0 ? 1.0 : 0.0, count, count, 0, "", "CRAG 门控未启用");
        }

        List<PythonTriple> rawTriples = initial.triples() == null ? List.of() : initial.triples();
        List<EvidenceTripleInput> gateInputs = toGateInputs(rawTriples);
        CragGateResult initialGate = CragEvidenceGate.evaluate(
                question, requestedEntities, gateInputs,
                cfg.getCragCorrectThreshold(), cfg.getCragAmbiguousThreshold(), CragEvidenceGate.DEFAULT_PRUNE_FLOOR);

        if (initialGate.isCorrect()) {
            return new GatedOutcome(
                    initial,
                    ACTION_CORRECT,
                    initialGate.sufficiencyScore(),
                    rawTriples.size(),
                    rawTriples.size(),
                    0,
                    "",
                    initialGate.reason()
            );
        }

        if (initialGate.isAmbiguous()) {
            List<PythonTriple> kept = new ArrayList<>(initialGate.keptOriginalIndices().size());
            for (int idx : initialGate.keptOriginalIndices()) {
                if (idx >= 0 && idx < rawTriples.size()) {
                    kept.add(rawTriples.get(idx));
                }
            }
            PythonKnowledgeResponse filtered = new PythonKnowledgeResponse(
                    initial.question(),
                    initial.entities(),
                    kept,
                    initial.prompt(),
                    !kept.isEmpty(),
                    initial.promptTemplate()
            );
            return new GatedOutcome(
                    filtered,
                    ACTION_AMBIGUOUS,
                    initialGate.sufficiencyScore(),
                    rawTriples.size(),
                    kept.size(),
                    initialGate.prunedCount(),
                    initialGate.rewriteQuery(),
                    initialGate.reason()
            );
        }

        // INCORRECT：若改写词有效且不同于原问题，执行最多 1 次受控重检
        String rewriteQuery = initialGate.rewriteQuery();
        if (rewriteRetriever != null && rewriteQuery != null && !rewriteQuery.isBlank()
                && !rewriteQuery.equalsIgnoreCase(question == null ? "" : question.strip())) {
            PythonKnowledgeResponse retried;
            try {
                retried = rewriteRetriever.apply(rewriteQuery);
            } catch (KnowledgeServiceUnavailableException unavailable) {
                throw unavailable;
            } catch (RuntimeException ex) {
                retried = null;
            }
            if (retried != null && retried.triples() != null && !retried.triples().isEmpty()) {
                List<PythonTriple> retriedTriples = retried.triples();
                CragGateResult retriedGate = CragEvidenceGate.evaluate(
                        question, requestedEntities, toGateInputs(retriedTriples),
                        cfg.getCragCorrectThreshold(), cfg.getCragAmbiguousThreshold(), CragEvidenceGate.DEFAULT_PRUNE_FLOOR);
                if (!retriedGate.isIncorrect() && retriedGate.sufficiencyScore() > initialGate.sufficiencyScore()) {
                    List<PythonTriple> selected = retriedGate.isCorrect()
                            ? retriedTriples
                            : retriedGate.keptOriginalIndices().stream()
                            .filter(i -> i >= 0 && i < retriedTriples.size())
                            .map(retriedTriples::get)
                            .toList();
                    PythonKnowledgeResponse upgraded = new PythonKnowledgeResponse(
                            retried.question(),
                            retried.entities(),
                            selected,
                            retried.prompt(),
                            !selected.isEmpty(),
                            retried.promptTemplate()
                    );
                    return new GatedOutcome(
                            upgraded,
                            ACTION_INCORRECT_REWRITTEN,
                            retriedGate.sufficiencyScore(),
                            rawTriples.size(),
                            selected.size(),
                            Math.max(0, retriedTriples.size() - selected.size()),
                            rewriteQuery,
                            "初始证据相关性不足，已完成单次改写重检并采纳更优证据"
                    );
                }
            }
        }

        // 重检后仍无充分证据：诚实降级为空证据（保留 V19 在线 0 三元组转交教师逻辑）
        PythonKnowledgeResponse honestEmpty = new PythonKnowledgeResponse(
                initial.question(),
                initial.entities(),
                List.of(),
                initial.prompt(),
                false,
                initial.promptTemplate()
        );
        return new GatedOutcome(
                honestEmpty,
                ACTION_INCORRECT_FALLBACK,
                initialGate.sufficiencyScore(),
                rawTriples.size(),
                0,
                rawTriples.size(),
                rewriteQuery,
                "初始及改写重检均未命中充分图谱证据，保持诚实降级"
        );
    }

    private static List<EvidenceTripleInput> toGateInputs(List<PythonTriple> triples) {
        if (triples == null || triples.isEmpty()) {
            return List.of();
        }
        List<EvidenceTripleInput> inputs = new ArrayList<>(triples.size());
        for (int i = 0; i < triples.size(); i++) {
            PythonTriple t = triples.get(i);
            if (t == null) {
                continue;
            }
            String quote = t.provenance() != null && t.provenance().evidenceQuote() != null
                    ? t.provenance().evidenceQuote()
                    : "";
            inputs.add(new EvidenceTripleInput(i + 1, t.subject(), t.predicate(), t.object(), quote, List.of()));
        }
        return inputs;
    }
}
