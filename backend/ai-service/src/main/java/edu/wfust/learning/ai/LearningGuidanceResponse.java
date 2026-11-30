package edu.wfust.learning.ai;

import java.util.List;

/**
 * 个性化学习路径自然语言导学建议响应。
 */
public record LearningGuidanceResponse(
        String overview,
        List<StepAdvice> stepAdvice,
        String encouragement,
        String source,
        List<String> evidenceHighlights
) {
    public LearningGuidanceResponse {
        stepAdvice = stepAdvice == null ? List.of() : List.copyOf(stepAdvice);
        evidenceHighlights = evidenceHighlights == null ? List.of() : List.copyOf(evidenceHighlights);
    }

    public record StepAdvice(String knowledgePoint, String focus, String resourceTip) { }
}
