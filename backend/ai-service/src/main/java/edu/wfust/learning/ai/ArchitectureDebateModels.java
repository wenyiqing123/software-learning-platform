package edu.wfust.learning.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * OpenMAIC 课程证据驱动的双视角工程架构微研讨沙盒契约模型。
 */
public final class ArchitectureDebateModels {

    private ArchitectureDebateModels() {
    }

    public record DebateTopicOption(
            String topicId,
            String title,
            String proConcept,
            String conConcept,
            String tradeOffPrompt
    ) {
    }

    public record StartDebateRequest(
            @NotBlank(message = "正方概念不能为空") @Size(max = 80) String proConcept,
            @NotBlank(message = "反方概念不能为空") @Size(max = 80) String conConcept,
            @Size(max = 200) String title
    ) {
    }

    public record SpeakerStatement(
            String roleName,
            String stanceConcept,
            String argumentText,
            List<String> evidenceTriples
    ) {
        public SpeakerStatement {
            evidenceTriples = evidenceTriples == null ? List.of() : List.copyOf(evidenceTriples);
        }
    }

    public record StartDebateResponse(
            String debateId,
            String title,
            SpeakerStatement advocate,
            SpeakerStatement reviewer,
            String guidingQuestion,
            String source
    ) {
    }

    public record StoredDebate(
            String debateId,
            String userId,
            String title,
            String proConcept,
            String conConcept,
            List<String> allTriples
    ) {
    }

    public record DebateVerdictRequest(
            @NotBlank(message = "debateId 不能为空") @Size(max = 80) String debateId,
            @NotBlank(message = "请填写你的工程权衡裁决") @Size(min = 10, max = 2000) String verdictText
    ) {
    }

    public record DebateVerdictResponse(
            String debateId,
            int tradeOffScore,
            boolean mentionsPro,
            boolean mentionsCon,
            int citedEvidenceCount,
            List<String> uncoveredConstraints,
            String feedback,
            String source
    ) {
    }
}
