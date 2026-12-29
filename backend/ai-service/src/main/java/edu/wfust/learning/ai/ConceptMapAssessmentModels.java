package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ConceptMapEvaluation;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ReferenceEdge;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.StudentEdge;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 学生自建概念图与课程标准图谱双对齐评估接口契约。
 */
public final class ConceptMapAssessmentModels {

    private ConceptMapAssessmentModels() {
    }

    public record ConceptMapChallengeResponse(
            String challengeId,
            String topic,
            String anchorConcept,
            List<String> conceptNodes,
            List<String> suggestedRelations,
            int referenceEdgeCount,
            boolean available,
            String notice
    ) {
        public ConceptMapChallengeResponse {
            conceptNodes = conceptNodes == null ? List.of() : List.copyOf(conceptNodes);
            suggestedRelations = suggestedRelations == null ? List.of() : List.copyOf(suggestedRelations);
            notice = notice == null ? "" : notice;
        }
    }

    public record StoredChallenge(
            String challengeId,
            String userId,
            String topic,
            List<String> conceptNodes,
            List<ReferenceEdge> referenceEdges
    ) {
    }

    public record EvaluateConceptMapRequest(
            @NotBlank(message = "challengeId 不能为空")
            @Size(max = 80, message = "challengeId 长度无效")
            String challengeId,
            @Size(max = 24, message = "单次连线数不能超过 24 条")
            List<@Valid StudentEdge> edges
    ) {
    }

    public record EvaluateConceptMapResponse(
            String challengeId,
            String topic,
            ConceptMapEvaluation evaluation,
            int feynmanCompatibleCovered,
            int feynmanCompatibleMissing,
            int feynmanCompatibleMisconceptions
    ) {
    }
}
