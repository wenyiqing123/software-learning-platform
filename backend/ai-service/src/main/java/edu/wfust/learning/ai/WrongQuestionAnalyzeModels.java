package edu.wfust.learning.ai;

import jakarta.validation.constraints.NotBlank;

import java.util.List;

/**
 * 错题 AI+三元组归因分析请求与响应模型。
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

    public record WrongQuestionAnalyzeResponse(
            String errorType,
            String rootCause,
            String conceptContrast,
            List<TripleInsight> relatedTriples,
            List<String> remediationSteps,
            String source
    ) { }
}
