package edu.wfust.learning.ai.agent.plan;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Plan-and-Execute 多步学习规划模型与 SSE 进度载荷契约。
 */
public final class TutorPlanModels {
    private TutorPlanModels() {
    }

    public static final String TARGET_FANOUT_DUAL = "FANOUT_DUAL";
    public static final String TARGET_LEARNER_CONTEXT = "LEARNER_CONTEXT";
    public static final String TARGET_GRAPH_EVIDENCE = "GRAPH_EVIDENCE";
    public static final String TARGET_WORKSPACE_FILE = "WORKSPACE_FILE";
    public static final String TARGET_HITL_WRITE = "HITL_WRITE";
    public static final String TARGET_SYNTHESIZE = "SYNTHESIZE";

    public static final String STATUS_PENDING = "PENDING";
    public static final String STATUS_RUNNING = "RUNNING";
    public static final String STATUS_COMPLETED = "COMPLETED";
    public static final String STATUS_SKIPPED = "SKIPPED";
    public static final String STATUS_FAILED = "FAILED";

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExecutionPlanStep(
            String stepId,
            int order,
            String title,
            String targetGroup,
            String objective,
            String status,
            Long durationMs,
            String summary
    ) {
        public ExecutionPlanStep withStatus(String nextStatus, Long nextDurationMs, String nextSummary) {
            return new ExecutionPlanStep(
                    stepId,
                    order,
                    title,
                    targetGroup,
                    objective,
                    nextStatus,
                    nextDurationMs != null ? nextDurationMs : durationMs,
                    nextSummary != null ? nextSummary : summary
            );
        }

        public ExecutionPlanStep toPublicView() {
            // objective 仅限内部调度指引，不对前端或历史持久化透出细节，保持界面简洁安全
            return new ExecutionPlanStep(stepId, order, title, targetGroup, null, status, durationMs, summary);
        }

        public Map<String, Object> toStepUpdateSseMap(String planId) {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("planId", planId);
            map.put("stepId", stepId);
            map.put("order", order);
            map.put("title", title);
            map.put("targetGroup", targetGroup);
            map.put("status", status);
            if (durationMs != null) {
                map.put("durationMs", durationMs);
            }
            if (summary != null && !summary.isBlank()) {
                map.put("summary", summary);
            }
            return Map.copyOf(map);
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record ExecutionPlanView(
            String planId,
            String goal,
            String strategy,
            String plannerSource,
            String status,
            Long totalDurationMs,
            List<ExecutionPlanStep> steps
    ) {
        public ExecutionPlanView {
            steps = steps == null ? List.of() : List.copyOf(steps);
        }

        public Map<String, Object> toCreatedSseMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("planId", planId);
            map.put("goal", goal);
            map.put("strategy", strategy);
            map.put("plannerSource", plannerSource);
            map.put("status", status);
            map.put("steps", steps.stream().map(ExecutionPlanStep::toPublicView).toList());
            return Map.copyOf(map);
        }
    }
}
