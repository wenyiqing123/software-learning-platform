package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 自适应元认知支架（AMS）状态、单轮决策与脱敏响应模型。
 */
public final class MetacognitiveScaffoldModels {
    private MetacognitiveScaffoldModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ScaffoldSessionState(
            String stage,
            int stallCount,
            int turnsInCycle,
            int completedCycles,
            boolean automationBiasGuarded,
            String lastEntity,
            String updatedAt
    ) {
        public MetacognitiveStage stageEnum() {
            if (stage == null || stage.isBlank()) {
                return MetacognitiveStage.NONE;
            }
            try {
                return MetacognitiveStage.valueOf(stage.trim().toUpperCase());
            } catch (IllegalArgumentException ignored) {
                return MetacognitiveStage.NONE;
            }
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record MetacognitiveScaffoldView(
            String stage,
            String stageLabel,
            boolean automationBiasGuarded,
            int stallCount,
            int completedCycles,
            String summary,
            String adaptationMode,
            String learnerSignalBasis
    ) {
        public MetacognitiveScaffoldView(
                String stage,
                String stageLabel,
                boolean automationBiasGuarded,
                int stallCount,
                int completedCycles,
                String summary
        ) {
            this(stage, stageLabel, automationBiasGuarded, stallCount, completedCycles, summary, null, null);
        }
    }

    public record ScaffoldDecision(
            MetacognitiveStage stage,
            String stageLabel,
            boolean automationBiasGuarded,
            boolean fadedThisTurn,
            int stallCount,
            int completedCycles,
            String tailPromptConstraint,
            String summary,
            MetacognitiveStage previousStage,
            String adaptationMode,
            String learnerSignalBasis
    ) {
        public ScaffoldDecision(
                MetacognitiveStage stage,
                String stageLabel,
                boolean automationBiasGuarded,
                boolean fadedThisTurn,
                int stallCount,
                int completedCycles,
                String tailPromptConstraint,
                String summary
        ) {
            this(stage, stageLabel, automationBiasGuarded, fadedThisTurn, stallCount, completedCycles,
                    tailPromptConstraint, summary, MetacognitiveStage.NONE, "NONE", "");
        }

        public static ScaffoldDecision none() {
            return new ScaffoldDecision(
                    MetacognitiveStage.NONE,
                    MetacognitiveStage.NONE.label(),
                    false,
                    false,
                    0,
                    0,
                    "",
                    "",
                    MetacognitiveStage.NONE,
                    "NONE",
                    ""
            );
        }

        public MetacognitiveScaffoldView toView() {
            if (stage == null || stage == MetacognitiveStage.NONE) {
                return null;
            }
            String mode = (adaptationMode == null || adaptationMode.isBlank() || "NONE".equalsIgnoreCase(adaptationMode))
                    ? null : adaptationMode;
            String basis = (learnerSignalBasis == null || learnerSignalBasis.isBlank())
                    ? null : learnerSignalBasis;
            return new MetacognitiveScaffoldView(
                    stage.name(),
                    stageLabel == null || stageLabel.isBlank() ? stage.label() : stageLabel,
                    automationBiasGuarded,
                    Math.max(0, stallCount),
                    Math.max(0, completedCycles),
                    summary == null ? "" : summary,
                    mode,
                    basis
            );
        }

        public Map<String, Object> toSseMap(String traceId) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("traceId", traceId == null ? "" : traceId);
            map.put("stage", (stage == null ? MetacognitiveStage.NONE : stage).name());
            map.put("stageLabel", stageLabel == null || stageLabel.isBlank()
                    ? (stage == null ? MetacognitiveStage.NONE : stage).label() : stageLabel);
            map.put("previousStage", (previousStage == null ? MetacognitiveStage.NONE : previousStage).name());
            map.put("automationBiasGuarded", automationBiasGuarded);
            map.put("fadedThisTurn", fadedThisTurn);
            map.put("stallCount", Math.max(0, stallCount));
            map.put("completedCycles", Math.max(0, completedCycles));
            map.put("summary", summary == null ? "" : summary);
            map.put("adaptationMode", adaptationMode == null || adaptationMode.isBlank() ? "NONE" : adaptationMode);
            if (learnerSignalBasis != null && !learnerSignalBasis.isBlank()) {
                map.put("learnerSignalBasis", learnerSignalBasis);
            }
            return map;
        }
    }
}
