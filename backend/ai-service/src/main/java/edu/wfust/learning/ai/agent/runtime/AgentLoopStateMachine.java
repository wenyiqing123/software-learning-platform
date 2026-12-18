package edu.wfust.learning.ai.agent.runtime;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 显式 Agent Loop 状态机守卫：
 * - 维护严格的合法状态跃迁图，终态集合（CONVERGED / STOPPED_* / CANCELLED）严禁回跳；
 * - 记录每步数据流与状态跃迁轨迹，供 SSE loop_state 与步级快照消费；
 * - 锁内绝不执行任何外部 IO 或回调，避免虚拟线程 Pinning。
 */
public final class AgentLoopStateMachine {

    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AgentLoopTransition(
            int stepIndex,
            AgentLoopState fromState,
            AgentLoopState toState,
            AgentStopCategory stopCategory,
            AgentStopReason stopReason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved,
            String timestamp
    ) {
        public Map<String, Object> toSseMap(String runId) {
            Map<String, Object> payload = new LinkedHashMap<>();
            if (runId != null && !runId.isBlank()) {
                payload.put("runId", runId);
            }
            payload.put("stepIndex", stepIndex);
            payload.put("fromState", fromState == null ? null : fromState.name());
            payload.put("toState", toState == null ? null : toState.name());
            if (stopCategory != null) {
                payload.put("stopCategory", stopCategory.name());
            }
            if (stopReason != null) {
                payload.put("stopReason", stopReason.name());
                payload.put("stopReasonLabel", stopReason.label());
            }
            if (toolName != null && !toolName.isBlank()) {
                payload.put("toolName", toolName);
            }
            payload.put("tokenEstimate", tokenEstimate);
            payload.put("durationMs", durationMs);
            if (summary != null && !summary.isBlank()) {
                payload.put("summary", summary);
            }
            payload.put("checkpointSaved", checkpointSaved);
            payload.put("timestamp", timestamp);
            return payload;
        }
    }

    private static final Map<AgentLoopState, Set<AgentLoopState>> ALLOWED_TRANSITIONS = buildTransitions();

    private final ReentrantLock lock = new ReentrantLock();
    private final Clock clock;
    private final List<AgentLoopTransition> history = new ArrayList<>();
    private AgentLoopState currentState;
    private AgentStopReason stopReason;
    private int currentStepIndex;

    public AgentLoopStateMachine() {
        this(AgentLoopState.CREATED, 0, Clock.systemUTC());
    }

    public AgentLoopStateMachine(Clock clock) {
        this(AgentLoopState.CREATED, 0, clock);
    }

    public AgentLoopStateMachine(AgentLoopState initialState, int initialStepIndex, Clock clock) {
        this.currentState = initialState == null ? AgentLoopState.CREATED : initialState;
        this.currentStepIndex = Math.max(0, initialStepIndex);
        this.clock = clock == null ? Clock.systemUTC() : clock;
    }

    private static Map<AgentLoopState, Set<AgentLoopState>> buildTransitions() {
        Map<AgentLoopState, Set<AgentLoopState>> map = new EnumMap<>(AgentLoopState.class);
        map.put(AgentLoopState.CREATED, EnumSet.of(
                AgentLoopState.ROUTING,
                AgentLoopState.REASONING,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.ROUTING, EnumSet.of(
                AgentLoopState.PLANNING,
                AgentLoopState.REASONING,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.PLANNING, EnumSet.of(
                AgentLoopState.REASONING,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.REASONING, EnumSet.of(
                AgentLoopState.ACTING,
                AgentLoopState.CONVERGED,
                AgentLoopState.PAUSED_FOR_HITL,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.ACTING, EnumSet.of(
                AgentLoopState.OBSERVING,
                AgentLoopState.PAUSED_FOR_HITL,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.OBSERVING, EnumSet.of(
                AgentLoopState.REASONING,
                AgentLoopState.PAUSED_FOR_HITL,
                AgentLoopState.PAUSED_FOR_STEER,
                AgentLoopState.CONVERGED,
                AgentLoopState.STOPPED_BY_BUDGET,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.PAUSED_FOR_HITL, EnumSet.of(
                AgentLoopState.REASONING,
                AgentLoopState.CONVERGED,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        map.put(AgentLoopState.PAUSED_FOR_STEER, EnumSet.of(
                AgentLoopState.REASONING,
                AgentLoopState.STOPPED_BY_ERROR,
                AgentLoopState.CANCELLED
        ));
        // 终态严格禁止任何回跳或二次跃迁
        map.put(AgentLoopState.CONVERGED, EnumSet.noneOf(AgentLoopState.class));
        map.put(AgentLoopState.STOPPED_BY_BUDGET, EnumSet.noneOf(AgentLoopState.class));
        map.put(AgentLoopState.STOPPED_BY_ERROR, EnumSet.noneOf(AgentLoopState.class));
        map.put(AgentLoopState.CANCELLED, EnumSet.noneOf(AgentLoopState.class));
        return map;
    }

    public static boolean isTransitionAllowed(AgentLoopState from, AgentLoopState to) {
        if (from == null || to == null) {
            return false;
        }
        Set<AgentLoopState> targets = ALLOWED_TRANSITIONS.get(from);
        return targets != null && targets.contains(to);
    }

    public AgentLoopTransition transition(
            AgentLoopState nextState,
            AgentStopReason reason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved
    ) {
        return transitionInternal(nextState, reason, toolName, tokenEstimate, durationMs, summary, checkpointSaved, false);
    }

    public AgentLoopTransition transition(
            int explicitStepIndex,
            AgentLoopState nextState,
            AgentStopReason reason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved
    ) {
        lock.lock();
        try {
            if (explicitStepIndex > this.currentStepIndex) {
                this.currentStepIndex = explicitStepIndex;
            }
            return transitionLocked(nextState, reason, toolName, tokenEstimate, durationMs, summary, checkpointSaved, false);
        } finally {
            lock.unlock();
        }
    }

    /**
     * 幂等安全跃迁：用于异常收敛与断连取消路径；若已处于终态或相同状态则返回 null。
     */
    public AgentLoopTransition tryTransition(
            AgentLoopState nextState,
            AgentStopReason reason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved
    ) {
        return transitionInternal(nextState, reason, toolName, tokenEstimate, durationMs, summary, checkpointSaved, true);
    }

    private AgentLoopTransition transitionInternal(
            AgentLoopState nextState,
            AgentStopReason reason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved,
            boolean ignoreIllegal
    ) {
        lock.lock();
        try {
            return transitionLocked(nextState, reason, toolName, tokenEstimate, durationMs, summary, checkpointSaved, ignoreIllegal);
        } finally {
            lock.unlock();
        }
    }

    private AgentLoopTransition transitionLocked(
            AgentLoopState nextState,
            AgentStopReason reason,
            String toolName,
            int tokenEstimate,
            long durationMs,
            String summary,
            boolean checkpointSaved,
            boolean ignoreIllegal
    ) {
        if (nextState == null) {
            throw new IllegalArgumentException("nextState must not be null");
        }
        AgentLoopState prev = this.currentState;
        if (!isTransitionAllowed(prev, nextState)) {
            if (ignoreIllegal) {
                return null;
            }
            throw new IllegalStateException("Illegal AgentLoopState transition: " + prev + " -> " + nextState);
        }
        if (nextState == AgentLoopState.REASONING && prev != AgentLoopState.REASONING) {
            this.currentStepIndex++;
        }
        this.currentState = nextState;
        if (reason != null) {
            this.stopReason = reason;
        }
        String cleanSummary = sanitizeSummary(summary);
        String cleanTool = toolName == null || toolName.isBlank() ? null : toolName.trim();
        AgentStopCategory cat = reason == null ? null : reason.category();
        AgentLoopTransition transition = new AgentLoopTransition(
                this.currentStepIndex,
                prev,
                nextState,
                cat,
                reason,
                cleanTool,
                Math.max(0, tokenEstimate),
                Math.max(0L, durationMs),
                cleanSummary,
                checkpointSaved,
                Instant.ofEpochMilli(clock.millis()).toString()
        );
        history.add(transition);
        return transition;
    }

    public AgentLoopState currentState() {
        lock.lock();
        try {
            return currentState;
        } finally {
            lock.unlock();
        }
    }

    public AgentStopReason stopReason() {
        lock.lock();
        try {
            return stopReason;
        } finally {
            lock.unlock();
        }
    }

    public int currentStepIndex() {
        lock.lock();
        try {
            return currentStepIndex;
        } finally {
            lock.unlock();
        }
    }

    public List<AgentLoopTransition> history() {
        lock.lock();
        try {
            return List.copyOf(history);
        } finally {
            lock.unlock();
        }
    }

    public boolean isHalted() {
        lock.lock();
        try {
            return currentState.isTerminal() || currentState.isPaused();
        } finally {
            lock.unlock();
        }
    }

    private static String sanitizeSummary(String summary) {
        if (summary == null || summary.isBlank()) {
            return "";
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(summary)).replaceAll("\\s+", " ").trim();
        return scrubbed.length() <= 160 ? scrubbed : scrubbed.substring(0, 160);
    }
}
