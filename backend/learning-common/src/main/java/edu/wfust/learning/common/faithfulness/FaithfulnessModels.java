package edu.wfust.learning.common.faithfulness;

import java.util.List;

/**
 * 纯 JDK 21 声明级知识图谱忠实度核验模型（KG-FVA）。
 * 严格零外部依赖，供 ai-service 实时核验与 learning-service 离线实验评估共享。
 */
public final class FaithfulnessModels {
    private FaithfulnessModels() {
    }

    public static final String STATUS_SUPPORTED = "SUPPORTED";
    public static final String STATUS_PARTIAL = "PARTIAL";
    public static final String STATUS_UNSUPPORTED = "UNSUPPORTED";
    public static final String STATUS_CONTRADICTED = "CONTRADICTED";

    public static final String FLAG_DIRECTION_INVERSION = "DIRECTION_INVERSION";
    public static final String FLAG_NEGATION_CONFLICT = "NEGATION_CONFLICT";
    public static final String FLAG_QUALIFIER_OMITTED = "QUALIFIER_OMITTED";
    public static final String FLAG_UNSUPPORTED_NUMBER = "UNSUPPORTED_NUMBER";
    public static final String FLAG_CITATION_MISMATCH = "CITATION_MISMATCH";

    public static final String RISK_VERIFIED = "VERIFIED";
    public static final String RISK_CAUTION = "CAUTION";
    public static final String RISK_CONTRADICTION_ALERT = "CONTRADICTION_ALERT";

    public record QualifierInput(String kind, String text) {
        public QualifierInput {
            kind = normalize(kind);
            text = normalize(text);
        }

        private static String normalize(String value) {
            return value == null ? "" : value.strip();
        }
    }

    public record EvidenceTripleInput(
            int index,
            String subject,
            String predicate,
            String object,
            String evidenceQuote,
            List<QualifierInput> qualifiers
    ) {
        public EvidenceTripleInput {
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
            evidenceQuote = evidenceQuote == null ? "" : evidenceQuote.strip();
            qualifiers = qualifiers == null
                    ? List.of()
                    : qualifiers.stream()
                    .filter(q -> q != null && !q.text().isEmpty())
                    .toList();
        }

        public EvidenceTripleInput(int index, String subject, String predicate, String object) {
            this(index, subject, predicate, object, "", List.of());
        }
    }

    public record ClaimVerdict(
            int claimIndex,
            String claimText,
            String status,
            List<Integer> citedIndices,
            Integer matchedTripleIndex,
            List<String> issueFlags,
            String reason
    ) {
        public ClaimVerdict {
            claimText = claimText == null ? "" : claimText;
            status = status == null ? STATUS_UNSUPPORTED : status;
            citedIndices = citedIndices == null ? List.of() : List.copyOf(citedIndices);
            issueFlags = issueFlags == null ? List.of() : List.copyOf(issueFlags);
            reason = reason == null ? "" : reason;
        }
    }

    public record FaithfulnessAuditReport(
            String riskLevel,
            double symbolicEntailment,
            double contradictionRate,
            double netFidelity,
            double tripleCoverage,
            Double qualifierPreservation,
            int totalClaims,
            int supportedClaims,
            int partialClaims,
            int unsupportedClaims,
            int contradictedClaims,
            List<String> warningSummaries,
            List<ClaimVerdict> claimVerdicts
    ) {
        public FaithfulnessAuditReport {
            riskLevel = riskLevel == null ? RISK_CAUTION : riskLevel;
            warningSummaries = warningSummaries == null ? List.of() : List.copyOf(warningSummaries);
            claimVerdicts = claimVerdicts == null ? List.of() : List.copyOf(claimVerdicts);
        }
    }
}
