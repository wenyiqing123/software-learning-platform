package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.CodeReviewClinicEvaluator.ClinicEvaluationResult;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class CodeReviewClinicModels {
    private CodeReviewClinicModels() { }

    public record ClinicEvaluateRequest(
            @NotBlank(message = "请指定走查案例 ID") @Size(max = 80) String caseId,
            @Size(max = 20) List<Integer> identifiedLines,
            @NotBlank(message = "请选择违背的设计原则") @Size(max = 80) String selectedPrinciple,
            @Size(max = 1000) String refactorIdea
    ) { }

    public record ClinicEvaluateResponse(
            ClinicEvaluationResult evaluation,
            boolean graphAvailable,
            List<String> evidenceTriples
    ) { }
}
