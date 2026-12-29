package edu.wfust.learning.ai.agent.memory;

import java.util.List;

/**
 * Dialogue-KT 对话隐式概念理解证据轨迹模型（仅作学习反思辅助，不替代正式测验掌握度）。
 */
public final class DialogueMasteryTrajectoryModels {

    public static final String TREND_IMPROVING = "IMPROVING";
    public static final String TREND_STABLE = "STABLE";
    public static final String TREND_NEEDS_REINFORCEMENT = "NEEDS_REINFORCEMENT";
    public static final String METHODOLOGY_NOTE =
            "基于自由问答轮次中的概念关联证据规则统计，仅作学习反思辅助，不替代正式测验掌握度。";

    private DialogueMasteryTrajectoryModels() {
    }

    public record ConceptTrajectoryEntry(
            String conceptName,
            int turnsObserved,
            double latestUnderstandingScore,
            double emaUnderstandingScore,
            String trend,
            String lastAction,
            String updatedAt
    ) {
    }

    public record DialogueTrajectorySnapshot(
            List<ConceptTrajectoryEntry> entries,
            int totalConceptsTracked,
            String methodologyNote,
            String updatedAt
    ) {
        public DialogueTrajectorySnapshot {
            entries = entries == null ? List.of() : List.copyOf(entries);
            methodologyNote = (methodologyNote == null || methodologyNote.isBlank())
                    ? METHODOLOGY_NOTE
                    : methodologyNote;
            updatedAt = updatedAt == null ? "" : updatedAt;
        }
    }
}
