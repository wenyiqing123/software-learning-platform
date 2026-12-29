package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricCriterion;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricEvaluationReport;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 开放案例 KG-Rubric 透明采分与逻辑断裂诊断接口契约。
 */
public final class CaseRubricModels {

    private CaseRubricModels() {
    }

    public record GenerateCaseRequest(
            @NotBlank(message = "topic 不能为空")
            @Size(max = 120) String topic
    ) {
    }

    public record PublicCriterionOverview(
            String criterionId,
            String dimensionLabel,
            int maxPoints
    ) {
    }

    public record CasePromptResponse(
            String promptId,
            String topic,
            String scenarioText,
            int maxTotalScore,
            List<PublicCriterionOverview> rubricDimensions,
            boolean available,
            String notice
    ) {
        public CasePromptResponse {
            rubricDimensions = rubricDimensions == null ? List.of() : List.copyOf(rubricDimensions);
            notice = notice == null ? "" : notice;
        }
    }

    public record StoredCasePrompt(
            String promptId,
            String userId,
            String topic,
            String scenarioText,
            List<RubricCriterion> criteria
    ) {
    }

    public record EvaluateCaseRequest(
            @NotBlank(message = "promptId 不能为空")
            @Size(max = 80) String promptId,
            @NotBlank(message = "请填写你的分析作答")
            @Size(min = 5, max = 3000) String answerText
    ) {
    }

    public record EvaluateCaseResponse(
            String promptId,
            String topic,
            RubricEvaluationReport report,
            String coachingNote,
            String coachingSource
    ) {
    }
}
