package edu.wfust.learning.ai.agent.runtime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Agent 运行时步级快照、断点续跑与中途干预（Mid-run Steering）契约模型。
 */
public final class AgentRunModels {
    public static final Pattern SAFE_RUN_ID_PATTERN = Pattern.compile("^run_[A-Za-z0-9_-]{6,64}$");

    private AgentRunModels() {
    }

    public enum SteerAction {
        APPEND,
        REDIRECT,
        ABORT
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SteerRequest(
            @NotNull SteerAction action,
            @Size(max = 1000) String instruction
    ) {
        public SteerRequest {
            instruction = instruction == null ? "" : instruction.trim();
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SteerDirective(
            long seq,
            SteerAction action,
            String instruction,
            long createdAtEpochMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record SteerEnvelope(
            String runId,
            String studentId,
            long latestSeq,
            List<SteerDirective> pendingDirectives,
            long expiresAtEpochMs
    ) {
        public SteerEnvelope {
            pendingDirectives = pendingDirectives == null ? List.of() : List.copyOf(pendingDirectives);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record SteerReceipt(
            String runId,
            long steerSeq,
            SteerAction action,
            boolean accepted,
            boolean appliedImmediately,
            String message,
            String timestamp
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CheckpointSummary(
            int stepIndex,
            AgentLoopState loopState,
            AgentStopReason stopReason,
            String summary,
            int tokenEstimate,
            long durationMs,
            boolean hasAgentStateSnapshot,
            String timestamp
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CheckpointEnvelope(
            String runId,
            String studentId,
            String sessionId,
            String questionDigest,
            boolean socraticMode,
            String routedIntent,
            int stepIndex,
            AgentLoopState loopState,
            AgentStopReason stopReason,
            String sanitizedAgentStateJson,
            String warmSummary,
            List<String> offloadedArtifactIds,
            List<String> steeringInstructions,
            String partialAnswerSnapshot,
            TutorPlanModels.ExecutionPlanView executionPlan,
            String timestamp,
            long expiresAtEpochMs
    ) {
        public CheckpointEnvelope {
            offloadedArtifactIds = offloadedArtifactIds == null ? List.of() : List.copyOf(offloadedArtifactIds);
            steeringInstructions = steeringInstructions == null ? List.of() : List.copyOf(steeringInstructions);
        }

        public CheckpointSummary toSummary(int tokenEstimate, long durationMs, String summaryText) {
            return new CheckpointSummary(
                    stepIndex,
                    loopState,
                    stopReason,
                    summaryText == null ? "" : summaryText,
                    Math.max(0, tokenEstimate),
                    Math.max(0L, durationMs),
                    sanitizedAgentStateJson != null && !sanitizedAgentStateJson.isBlank(),
                    timestamp
            );
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunMetadataEnvelope(
            String runId,
            String studentId,
            String sessionId,
            String questionDigest,
            boolean socraticMode,
            String routedIntent,
            AgentLoopState latestState,
            AgentStopReason stopReason,
            int latestStepIndex,
            int checkpointCount,
            boolean resumable,
            boolean completed,
            String updatedAt,
            long expiresAtEpochMs
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record RunCheckpointsResponse(
            String runId,
            String sessionId,
            AgentLoopState currentState,
            AgentStopReason stopReason,
            boolean resumable,
            List<CheckpointSummary> checkpoints
    ) {
        public RunCheckpointsResponse {
            checkpoints = checkpoints == null ? List.of() : List.copyOf(checkpoints);
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ResumeRequest(
            Integer fromStepIndex,
            @Size(max = 1000) String extraInstruction
    ) {
        public ResumeRequest {
            extraInstruction = extraInstruction == null ? "" : extraInstruction.trim();
        }
    }

    /**
     * 运行时受控停止异常：用于从 ReAct 推理/行动循环安全退出并触发断点快照落盘与优雅收敛。
     */
    public static final class AgentLoopStoppedException extends RuntimeException {
        private final AgentLoopState targetState;
        private final AgentStopReason stopReason;
        private final String userMessage;

        public AgentLoopStoppedException(AgentLoopState targetState, AgentStopReason stopReason, String userMessage) {
            super(userMessage);
            this.targetState = targetState == null ? AgentLoopState.STOPPED_BY_BUDGET : targetState;
            this.stopReason = stopReason == null ? AgentStopReason.UNRECOVERABLE_ERROR : stopReason;
            this.userMessage = userMessage == null ? this.stopReason.label() : userMessage;
        }

        public AgentLoopState targetState() {
            return targetState;
        }

        public AgentStopReason stopReason() {
            return stopReason;
        }

        public String userMessage() {
            return userMessage;
        }
    }
}
