package edu.wfust.learning.ai.agent.scaffold;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 自适应元认知支架（AMS）与理解证据驱动追问—解释（EAPD）状态、单轮决策与脱敏响应模型。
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
            String updatedAt,
            int probeTurnCount,
            int userDirectSkipCount,
            String pendingTargetLinkKey,
            List<String> verifiedLinkKeys,
            String lastPedagogicalMove
    ) {
        public ScaffoldSessionState {
            verifiedLinkKeys = verifiedLinkKeys == null ? List.of() : List.copyOf(verifiedLinkKeys);
        }

        public ScaffoldSessionState(
                String stage,
                int stallCount,
                int turnsInCycle,
                int completedCycles,
                boolean automationBiasGuarded,
                String lastEntity,
                String updatedAt
        ) {
            this(stage, stallCount, turnsInCycle, completedCycles, automationBiasGuarded, lastEntity, updatedAt,
                    0, 0, null, List.of(), null);
        }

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
            String learnerSignalBasis,
            String pedagogicalMove,
            String pedagogicalMoveLabel,
            Double understandingScore,
            Double interactionLoadScore,
            Integer probeTurnCount,
            Integer maxProbeTurns,
            String targetLinkHint,
            List<String> quickReplyChips,
            Boolean canBailoutToExplain,
            Boolean selfBridgedThisTurn
    ) {
        public MetacognitiveScaffoldView(
                String stage,
                String stageLabel,
                boolean automationBiasGuarded,
                int stallCount,
                int completedCycles,
                String summary,
                String adaptationMode,
                String learnerSignalBasis
        ) {
            this(stage, stageLabel, automationBiasGuarded, stallCount, completedCycles, summary,
                    adaptationMode, learnerSignalBasis, null, null, null, null, null, null, null, null, null, null);
        }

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
            String learnerSignalBasis,
            PedagogicalMove pedagogicalMove,
            Double understandingScore,
            Double interactionLoadScore,
            int probeTurnCount,
            int maxProbeTurns,
            String targetLinkHint,
            List<String> quickReplyChips,
            boolean canBailoutToExplain,
            boolean selfBridgedThisTurn,
            boolean budgetBailoutThisTurn,
            boolean userDirectSkipThisTurn,
            int turnsInConvergedLoop
    ) {
        public ScaffoldDecision {
            quickReplyChips = quickReplyChips == null ? List.of() : List.copyOf(quickReplyChips);
        }

        public ScaffoldDecision(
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
            this(stage, stageLabel, automationBiasGuarded, fadedThisTurn, stallCount, completedCycles,
                    tailPromptConstraint, summary, previousStage, adaptationMode, learnerSignalBasis,
                    null, null, null, 0, 2, null, List.of(), false, false, false, false, 0);
        }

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

        public static ScaffoldDecision ofEapd(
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
                String learnerSignalBasis,
                PedagogicalMove pedagogicalMove,
                Double understandingScore,
                Double interactionLoadScore,
                int probeTurnCount,
                int maxProbeTurns,
                String targetLinkHint,
                List<String> quickReplyChips,
                boolean canBailoutToExplain,
                boolean selfBridgedThisTurn,
                boolean budgetBailoutThisTurn,
                boolean userDirectSkipThisTurn,
                int turnsInConvergedLoop
        ) {
            return new ScaffoldDecision(
                    stage, stageLabel, automationBiasGuarded, fadedThisTurn, stallCount, completedCycles,
                    tailPromptConstraint, summary, previousStage, adaptationMode, learnerSignalBasis,
                    pedagogicalMove, understandingScore, interactionLoadScore, probeTurnCount, maxProbeTurns,
                    targetLinkHint, quickReplyChips, canBailoutToExplain, selfBridgedThisTurn,
                    budgetBailoutThisTurn, userDirectSkipThisTurn, turnsInConvergedLoop
            );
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
            String moveCode = pedagogicalMove == null ? null : pedagogicalMove.name();
            String moveLabel = pedagogicalMove == null ? null : pedagogicalMove.label();
            String cleanHint = (targetLinkHint == null || targetLinkHint.isBlank()) ? null : targetLinkHint;
            List<String> chips = (quickReplyChips == null || quickReplyChips.isEmpty()) ? null : quickReplyChips;
            return new MetacognitiveScaffoldView(
                    stage.name(),
                    stageLabel == null || stageLabel.isBlank() ? stage.label() : stageLabel,
                    automationBiasGuarded,
                    Math.max(0, stallCount),
                    Math.max(0, completedCycles),
                    summary == null ? "" : summary,
                    mode,
                    basis,
                    moveCode,
                    moveLabel,
                    understandingScore,
                    interactionLoadScore,
                    pedagogicalMove == null ? null : Math.max(0, probeTurnCount),
                    pedagogicalMove == null ? null : Math.max(1, maxProbeTurns),
                    cleanHint,
                    chips,
                    pedagogicalMove == null ? null : canBailoutToExplain,
                    pedagogicalMove == null ? null : selfBridgedThisTurn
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
            if (pedagogicalMove != null) {
                map.put("pedagogicalMove", pedagogicalMove.name());
                map.put("pedagogicalMoveLabel", pedagogicalMove.label());
                map.put("probeTurnCount", Math.max(0, probeTurnCount));
                map.put("maxProbeTurns", Math.max(1, maxProbeTurns));
                map.put("canBailoutToExplain", canBailoutToExplain);
                map.put("selfBridgedThisTurn", selfBridgedThisTurn);
            }
            if (understandingScore != null && Double.isFinite(understandingScore)) {
                map.put("understandingScore", understandingScore);
            }
            if (interactionLoadScore != null && Double.isFinite(interactionLoadScore)) {
                map.put("interactionLoadScore", interactionLoadScore);
            }
            if (targetLinkHint != null && !targetLinkHint.isBlank()) {
                map.put("targetLinkHint", targetLinkHint);
            }
            if (quickReplyChips != null && !quickReplyChips.isEmpty()) {
                map.put("quickReplyChips", quickReplyChips);
            }
            return map;
        }
    }
}
