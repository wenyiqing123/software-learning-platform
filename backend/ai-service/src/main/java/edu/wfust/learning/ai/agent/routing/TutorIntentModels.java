package edu.wfust.learning.ai.agent.routing;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 混合意图路由内部决策与面向 SSE / AnswerResponse 的脱敏视图模型。
 */
public final class TutorIntentModels {
    private TutorIntentModels() {
    }

    public enum RouteSource {
        EXPLICIT,
        RULE,
        LLM,
        FALLBACK
    }

    public record IntentRouteDecision(
            TutorIntent intent,
            RouteSource source,
            double confidence,
            String reason,
            Set<TutorIntent.ToolGroup> activeToolGroups,
            Set<String> activeCoordinatorTools,
            Set<String> prunedCoordinatorTools,
            int prunedToolCount,
            int totalToolCount,
            boolean parallelFanout,
            boolean requiresPlan,
            boolean planExplicitlyRequested,
            boolean suggestFeynmanTab
    ) {
        public IntentRouteView toView() {
            List<String> groups = activeToolGroups == null
                    ? List.of()
                    : activeToolGroups.stream().map(Enum::name).toList();
            return new IntentRouteView(
                    intent.name(),
                    intent.label(),
                    source.name(),
                    Math.round(confidence * 100.0) / 100.0,
                    reason,
                    groups,
                    prunedToolCount,
                    totalToolCount,
                    parallelFanout,
                    requiresPlan,
                    suggestFeynmanTab
            );
        }
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record IntentRouteView(
            String intent,
            String label,
            String source,
            double confidence,
            String reason,
            List<String> activeToolGroups,
            int prunedToolCount,
            int totalToolCount,
            boolean parallelFanout,
            boolean requiresPlan,
            Boolean suggestFeynmanTab
    ) {
        public IntentRouteView {
            activeToolGroups = activeToolGroups == null ? List.of() : List.copyOf(activeToolGroups);
        }

        public Map<String, Object> toSseMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("intent", intent);
            map.put("label", label);
            map.put("source", source);
            map.put("confidence", confidence);
            map.put("reason", reason);
            map.put("activeToolGroups", activeToolGroups);
            map.put("prunedToolCount", prunedToolCount);
            map.put("totalToolCount", totalToolCount);
            map.put("parallelFanout", parallelFanout);
            map.put("requiresPlan", requiresPlan);
            if (Boolean.TRUE.equals(suggestFeynmanTab)) {
                map.put("suggestFeynmanTab", true);
            }
            return Map.copyOf(map);
        }
    }
}
