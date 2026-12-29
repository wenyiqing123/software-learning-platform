package edu.wfust.learning.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 教师未决答疑人机协同分层草稿副驾驶契约模型（参考 Stanford Tutor CoPilot, 2024）。
 */
public final class TeacherQaCopilotModels {

    public static final String STRATEGY_SOCRATIC_PROBE = "SOCRATIC_PROBE";
    public static final String STRATEGY_MISCONCEPTION_CONTRAST = "MISCONCEPTION_CONTRAST";
    public static final String STRATEGY_STEPWISE_SCAFFOLD = "STEPWISE_SCAFFOLD";

    public static final String SOURCE_LLM = "LLM";
    public static final String SOURCE_RULE_FALLBACK = "RULE_FALLBACK";

    private TeacherQaCopilotModels() {
    }

    public record TeacherQaDraftRequest(
            @Positive(message = "questionId 必须为正整数")
            Long questionId,
            @NotBlank(message = "questionText 不能为空")
            @Size(max = 1200, message = "questionText 长度不能超过 1200 个字符")
            String questionText,
            @Size(max = 160, message = "knowledgePointHint 长度不能超过 160 个字符")
            String knowledgePointHint,
            @Size(max = 32, message = "strategy 长度不能超过 32 个字符")
            String strategy,
            @Size(max = 400, message = "learnerWeakContext 长度不能超过 400 个字符")
            String learnerWeakContext
    ) {
    }

    public record TeacherQaDraftResponse(
            String strategy,
            String strategyLabel,
            String draftReply,
            List<String> pedagogicalMoves,
            List<String> groundedTriples,
            String source,
            String fallbackReason
    ) {
        public TeacherQaDraftResponse {
            strategy = strategy == null || strategy.isBlank() ? STRATEGY_STEPWISE_SCAFFOLD : strategy.strip();
            strategyLabel = strategyLabel == null ? "" : strategyLabel.strip();
            draftReply = draftReply == null ? "" : draftReply.strip();
            pedagogicalMoves = pedagogicalMoves == null ? List.of() : List.copyOf(pedagogicalMoves);
            groundedTriples = groundedTriples == null ? List.of() : List.copyOf(groundedTriples);
            source = source == null || source.isBlank() ? SOURCE_RULE_FALLBACK : source.strip();
            fallbackReason = fallbackReason == null ? "" : fallbackReason.strip();
        }
    }
}
