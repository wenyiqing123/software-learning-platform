package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.ChoiceOption;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.Stage1Step;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.util.List;

public final class FadedExampleModels {
    private FadedExampleModels() { }

    public record FadedGenerateRequest(
            @NotBlank(message = "请提供知识点主题") @Size(max = 120) String topic
    ) { }

    public record FadedGenerateResponse(
            String sessionId,
            String topic,
            boolean graphAvailable,
            List<Stage1Step> stage1Chain,
            String stage2Prompt,
            List<ChoiceOption> stage2Options,
            String stage3Prompt,
            List<ChoiceOption> stage3Options,
            String academicNote
    ) { }

    public record FadedVerifyRequest(
            @NotBlank @Size(max = 80) String sessionId,
            @Min(2) @Max(3) int stage,
            @NotBlank @Size(max = 4) String selectedKey
    ) { }

    public record FadedVerifyResponse(
            String sessionId,
            int stage,
            boolean correct,
            String feedback,
            String expectedHint
    ) { }

    public record StoredFadedSession(
            String ownerUserId,
            String topic,
            String stage2AnchorSubject,
            String stage2AnchorPredicate,
            String stage2AnchorObject,
            String stage2AnswerKey,
            String stage2Hint,
            String stage3AnswerKey,
            String stage3Hint
    ) {
        public StoredFadedSession(
                String ownerUserId,
                String stage2AnswerKey,
                String stage2Hint,
                String stage3AnswerKey,
                String stage3Hint
        ) {
            this(ownerUserId, "", "", "", "", stage2AnswerKey, stage2Hint, stage3AnswerKey, stage3Hint);
        }
    }
}
