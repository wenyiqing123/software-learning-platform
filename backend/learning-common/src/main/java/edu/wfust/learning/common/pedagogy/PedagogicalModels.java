package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;

import java.util.List;
import java.util.Set;

/**
 * 纯 JDK 21 理解证据驱动的自适应追问—解释对话（EAPD）共享模型。
 * 零外部依赖，供 ai-service 实时支架决策与 learning-service 离线三臂策略实验共享。
 */
public final class PedagogicalModels {
    private PedagogicalModels() {
    }

    public static final String MISCONCEPTION_DIRECTION_INVERSION = "DIRECTION_INVERSION";
    public static final String MISCONCEPTION_NEGATION_CONFLICT = "NEGATION_CONFLICT";
    public static final String MISCONCEPTION_HISTORICAL = "HISTORICAL_MISCONCEPTION";

    public enum PedagogicalMove {
        DIRECT_EXPLAIN("直接结构化精讲"),
        FOUNDATION_EXPLAIN_THEN_CHECK("垫脚石讲解与微确认"),
        TARGETED_LINK_PROBE("遗漏联系定点追问"),
        CONTRASTIVE_CHOICE_HINT("二选一线索辨析"),
        BUDGET_BAILOUT_EXPLAIN("负荷预算熔断直讲");

        private final String label;

        PedagogicalMove(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record MisconceptionFinding(
            int tripleIndex,
            String kind,
            String summary
    ) {
        public MisconceptionFinding {
            kind = kind == null ? "" : kind.strip();
            summary = summary == null ? "" : summary.strip();
        }
    }

    public record TargetMissingLink(
            int tripleIndex,
            String tripleKey,
            String subject,
            String predicate,
            String object,
            String nonSpoilerHint,
            String selectionReason
    ) {
        public TargetMissingLink {
            tripleKey = tripleKey == null ? "" : tripleKey.strip();
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
            nonSpoilerHint = nonSpoilerHint == null ? "" : nonSpoilerHint.strip();
            selectionReason = selectionReason == null ? "" : selectionReason.strip();
        }
    }

    public record UnderstandingAssessmentInput(
            String studentUtterance,
            String lastFocusEntity,
            List<EvidenceTripleInput> rankedTriples,
            Set<String> priorVerifiedLinkKeys,
            List<String> feynmanMissingLinkKeys,
            Double focusConceptMastery,
            boolean prerequisiteBlocked,
            boolean recentHighLoadAlert,
            List<String> recentMisconceptionTags
    ) {
        public UnderstandingAssessmentInput {
            studentUtterance = studentUtterance == null ? "" : studentUtterance.strip();
            lastFocusEntity = lastFocusEntity == null ? "" : lastFocusEntity.strip();
            rankedTriples = rankedTriples == null ? List.of() : List.copyOf(rankedTriples);
            priorVerifiedLinkKeys = priorVerifiedLinkKeys == null ? Set.of() : Set.copyOf(priorVerifiedLinkKeys);
            feynmanMissingLinkKeys = feynmanMissingLinkKeys == null ? List.of() : List.copyOf(feynmanMissingLinkKeys);
            recentMisconceptionTags = recentMisconceptionTags == null ? List.of() : List.copyOf(recentMisconceptionTags);
        }
    }

    public record UnderstandingAssessmentResult(
            double understandingScore,
            double turnEvidenceScore,
            List<String> verifiedLinkKeys,
            List<String> newlyVerifiedLinkKeys,
            List<String> isolatedEntities,
            List<MisconceptionFinding> misconceptions,
            TargetMissingLink targetMissingLink,
            boolean singleFactLookup,
            boolean explicitUnderstoodConfirmed,
            String evidenceBasisSummary
    ) {
        public UnderstandingAssessmentResult {
            verifiedLinkKeys = verifiedLinkKeys == null ? List.of() : List.copyOf(verifiedLinkKeys);
            newlyVerifiedLinkKeys = newlyVerifiedLinkKeys == null ? List.of() : List.copyOf(newlyVerifiedLinkKeys);
            isolatedEntities = isolatedEntities == null ? List.of() : List.copyOf(isolatedEntities);
            misconceptions = misconceptions == null ? List.of() : List.copyOf(misconceptions);
            evidenceBasisSummary = evidenceBasisSummary == null ? "" : evidenceBasisSummary.strip();
        }

        public static UnderstandingAssessmentResult empty() {
            return new UnderstandingAssessmentResult(
                    0.0, 0.0, List.of(), List.of(), List.of(), List.of(),
                    null, false, false, "暂无图谱三元组可供对齐理解证据"
            );
        }
    }
}
