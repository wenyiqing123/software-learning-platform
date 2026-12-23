package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;

/**
 * 自 learning-service GET /api/diagnosis/learner-scaffold-signal 读取的脱敏学情与近期主观负荷信号。
 * 字段与 DiagnosisModels.LearnerScaffoldSignal 严格保持一一对应。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record LearnerScaffoldSignal(
        String profileType,
        String profileLabel,
        String autonomyLevel,
        String focusConceptName,
        Double focusConceptMastery,
        boolean prerequisiteBlocked,
        List<String> recentMisconceptionTags,
        boolean recentHighLoadAlert,
        String recommendedHintIntensity,
        String signalBasis
) {
    public LearnerScaffoldSignal {
        recentMisconceptionTags = recentMisconceptionTags == null
                ? List.of()
                : List.copyOf(recentMisconceptionTags);
    }
}
