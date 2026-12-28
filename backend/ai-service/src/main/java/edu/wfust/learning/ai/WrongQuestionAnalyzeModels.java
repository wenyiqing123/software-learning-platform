package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 错题 AI+三元组归因分析请求与响应模型（含 KG-FVA 声明级图谱矛盾守卫摘要）。
 */
public final class WrongQuestionAnalyzeModels {
    private WrongQuestionAnalyzeModels() { }

    public record OptionItem(String key, String text) { }

    public record StaticDiagnosisItem(String optionKey, String rationale) { }

    public record TripleInput(String subject, String predicate, String object, double score) { }

    public record WrongQuestionAnalyzeRequest(
            @NotBlank String questionStem,
            List<OptionItem> options,
            List<String> correctOptions,
            List<String> wrongOptions,
            String standardExplanation,
            List<StaticDiagnosisItem> staticDiagnoses,
            String knowledgePointName,
            List<TripleInput> triples
    ) { }

    public record TripleInsight(
            String subject,
            String predicate,
            String object,
            String interpretation
    ) { }

    public record FaithfulnessGuardSummary(
            String verdict,
            double supportRate,
            int contradictedClaims,
            int checkedTriples,
            boolean guardTriggered
    ) { }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record WrongQuestionAnalyzeResponse(
            String errorType,
            String rootCause,
            String conceptContrast,
            List<TripleInsight> relatedTriples,
            List<String> remediationSteps,
            String source,
            FaithfulnessGuardSummary faithfulnessAudit
    ) {
        public WrongQuestionAnalyzeResponse(
                String errorType,
                String rootCause,
                String conceptContrast,
                List<TripleInsight> relatedTriples,
                List<String> remediationSteps,
                String source
        ) {
            this(errorType, rootCause, conceptContrast, relatedTriples, remediationSteps, source, null);
        }
    }
}
