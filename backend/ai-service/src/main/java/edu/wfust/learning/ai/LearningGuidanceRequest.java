package edu.wfust.learning.ai;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 个性化学习路径循证导学建议生成请求。
 */
public record LearningGuidanceRequest(
        @NotBlank @Size(max = 80) String profileLabel,
        @Size(max = 300) String profileReason,
        @NotEmpty @Size(max = 8) List<@Valid StepInput> steps,
        List<@Size(max = 120) String> weakSummary,
        List<@Size(max = 80) String> recentErrorTypes
) {
    public LearningGuidanceRequest(
            String profileLabel,
            String profileReason,
            List<StepInput> steps,
            List<String> weakSummary
    ) {
        this(profileLabel, profileReason, steps, weakSummary, List.of());
    }

    public LearningGuidanceRequest {
        steps = steps == null ? List.of() : List.copyOf(steps);
        weakSummary = weakSummary == null ? List.of() : List.copyOf(weakSummary);
        recentErrorTypes = recentErrorTypes == null ? List.of() : List.copyOf(recentErrorTypes);
    }

    public record StepInput(
            @NotBlank @Size(max = 160) String knowledgePoint,
            @Size(max = 160) String graphEntity,
            double masteryPercent,
            @Size(max = 60) String roleLabel,
            List<@Size(max = 160) String> prerequisites,
            @Size(max = 200) String recommendedResource,
            int estimatedMinutes
    ) {
        public StepInput {
            prerequisites = prerequisites == null ? List.of() : List.copyOf(prerequisites);
        }
    }
}
