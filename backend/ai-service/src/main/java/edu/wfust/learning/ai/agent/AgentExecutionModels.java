package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanStep;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteView;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;

import java.time.Duration;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;

/**
 * AgentScope 轨迹 DTO 与单次请求上下文隔离对象（通过 RuntimeContext 类型安全注入）。
 */
public final class AgentExecutionModels {
    private AgentExecutionModels() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record AgentTraceStep(
            String id,
            String kind,
            String agentName,
            String toolName,
            String phase,
            String status,
            String summary,
            Long durationMs,
            String executionMode,
            String parallelGroupId,
            Long wallClockMs
    ) {
        public AgentTraceStep(
                String id,
                String kind,
                String agentName,
                String toolName,
                String phase,
                String status,
                String summary,
                Long durationMs
        ) {
            this(id, kind, agentName, toolName, phase, status, summary, durationMs, null, null, null);
        }
    }

    /** 权限引擎为单一写提案工具 call 签发的一次性只读回执凭证。 */
    public record ProposalReceipt(String receiptText, boolean created) {
    }

    /**
     * 单轮交互请求的隔离上下文 POJO，绝不在 LLM Tool Schema 中暴露。
     */
    public static final class StudentRequestContext {
        private final String userId;
        private final String authorizationHeader;
        private final String traceId;
        private final String rawSessionId;
        private final boolean socraticMode;
        private final long deadlineNanos;
        private final BiConsumer<String, Map<String, Object>> traceConsumer;
        private final CopyOnWriteArrayList<AgentTraceStep> traceSteps = new CopyOnWriteArrayList<>();
        private final CopyOnWriteArrayList<HitlProposalView> hitlProposals = new CopyOnWriteArrayList<>();
        private final ConcurrentHashMap<String, Deque<ProposalReceipt>> proposalReceipts = new ConcurrentHashMap<>();
        private final CopyOnWriteArrayList<PythonTriple> allowedTriples = new CopyOnWriteArrayList<>();
        private final Set<String> tripleKeys = ConcurrentHashMap.newKeySet();
        private final CopyOnWriteArrayList<PythonEntity> entities = new CopyOnWriteArrayList<>();
        private final Set<String> entityKeys = ConcurrentHashMap.newKeySet();
        private final AtomicBoolean hasEvidence = new AtomicBoolean(false);
        private final AtomicBoolean knowledgeMatched = new AtomicBoolean(false);
        private final AtomicBoolean learnerToolsUsed = new AtomicBoolean(false);
        private final AtomicBoolean graphToolCalled = new AtomicBoolean(false);
        private final AtomicBoolean parallelFanoutUsed = new AtomicBoolean(false);
        private final AtomicLong fanoutWallClockMs = new AtomicLong(0L);
        private final AtomicBoolean workspaceWriteCalled = new AtomicBoolean(false);
        private final CopyOnWriteArrayList<String> workspaceFileSummaries = new CopyOnWriteArrayList<>();
        private final AtomicReference<KnowledgeServiceUnavailableException> knowledgeUnavailable = new AtomicReference<>();
        private final AtomicReference<IntentRouteDecision> intentRoute = new AtomicReference<>();
        private volatile String activePlanId;
        private volatile String activePlanGoal;
        private volatile String activePlanStrategy;
        private volatile String activePlanSource;
        private volatile String activePlanStatus;
        private final CopyOnWriteArrayList<ExecutionPlanStep> planSteps = new CopyOnWriteArrayList<>();
        private final Map<String, Long> planStepStartNanos = new ConcurrentHashMap<>();
        private volatile long planStartedNanos;

        public StudentRequestContext(
                String userId,
                String authorizationHeader,
                String traceId,
                boolean socraticMode,
                Duration budget,
                BiConsumer<String, Map<String, Object>> traceConsumer
        ) {
            this(userId, authorizationHeader, traceId, null, socraticMode, budget, traceConsumer);
        }

        public StudentRequestContext(
                String userId,
                String authorizationHeader,
                String traceId,
                String rawSessionId,
                boolean socraticMode,
                Duration budget,
                BiConsumer<String, Map<String, Object>> traceConsumer
        ) {
            this.userId = userId == null || userId.isBlank() ? "anonymous" : userId;
            this.authorizationHeader = authorizationHeader;
            this.traceId = traceId == null ? "" : traceId;
            this.rawSessionId = rawSessionId == null || rawSessionId.isBlank() ? null : rawSessionId.trim();
            this.socraticMode = socraticMode;
            long timeoutMs = budget == null ? 115_000L : Math.max(1_000L, budget.toMillis());
            this.deadlineNanos = System.nanoTime() + Duration.ofMillis(timeoutMs).toNanos();
            this.traceConsumer = traceConsumer;
        }

        public String userId() {
            return userId;
        }

        public String authorizationHeader() {
            return authorizationHeader;
        }

        public String traceId() {
            return traceId;
        }

        public String rawSessionId() {
            return rawSessionId;
        }

        public boolean socraticMode() {
            return socraticMode;
        }

        public Duration remainingTimeout() {
            long remainingMs = (deadlineNanos - System.nanoTime()) / 1_000_000L;
            return Duration.ofMillis(Math.max(100L, remainingMs));
        }

        public void emitTrace(String sseEventName, Map<String, Object> payload) {
            if (traceConsumer != null && sseEventName != null && payload != null) {
                traceConsumer.accept(sseEventName, payload);
            }
        }

        public void addOrUpdateStep(AgentTraceStep step) {
            if (step == null || step.id() == null) {
                return;
            }
            for (int i = 0; i < traceSteps.size(); i++) {
                if (step.id().equals(traceSteps.get(i).id())) {
                    traceSteps.set(i, step);
                    return;
                }
            }
            traceSteps.add(step);
        }

        public List<AgentTraceStep> traceSteps() {
            return List.copyOf(traceSteps);
        }

        public void recordHitlProposal(HitlProposalView proposal) {
            if (proposal != null && proposal.proposalId() != null) {
                hitlProposals.addIfAbsent(proposal);
            }
        }

        public List<HitlProposalView> hitlProposals() {
            return List.copyOf(hitlProposals);
        }

        public int hitlProposalCount() {
            return hitlProposals.size();
        }

        public void enqueueProposalReceipt(String toolName, String receiptText, boolean created) {
            if (toolName == null || receiptText == null) {
                return;
            }
            proposalReceipts.computeIfAbsent(toolName, k -> new ConcurrentLinkedDeque<>())
                    .addLast(new ProposalReceipt(receiptText, created));
        }

        public ProposalReceipt consumeProposalReceipt(String toolName) {
            if (toolName == null) {
                return null;
            }
            Deque<ProposalReceipt> queue = proposalReceipts.get(toolName);
            return queue == null ? null : queue.pollFirst();
        }

        public void recordKnowledge(PythonKnowledgeResponse response) {
            if (response == null) {
                return;
            }
            if (response.entities() != null) {
                for (PythonEntity entity : response.entities()) {
                    if (entity == null || entity.canonicalName() == null || entity.canonicalName().isBlank()) {
                        continue;
                    }
                    if (entityKeys.add(entity.canonicalName().trim())) {
                        entities.add(entity);
                    }
                }
            }
            if (response.triples() != null) {
                for (PythonTriple triple : response.triples()) {
                    if (triple == null) {
                        continue;
                    }
                    String key = tripleKey(triple);
                    if (tripleKeys.add(key)) {
                        allowedTriples.add(triple);
                    }
                }
            }
            if (response.hasEvidence() && !allowedTriples.isEmpty()) {
                hasEvidence.set(true);
                knowledgeMatched.set(true);
            }
        }

        public List<PythonTriple> allowedTriples() {
            return List.copyOf(allowedTriples);
        }

        public List<PythonEntity> entities() {
            return List.copyOf(entities);
        }

        public boolean hasEvidence() {
            return hasEvidence.get() && !allowedTriples.isEmpty();
        }

        public boolean knowledgeMatched() {
            return knowledgeMatched.get() && !allowedTriples.isEmpty();
        }

        public void markLearnerToolsUsed() {
            learnerToolsUsed.set(true);
        }

        public boolean learnerToolsUsed() {
            return learnerToolsUsed.get();
        }

        public void markGraphToolCalled() {
            graphToolCalled.set(true);
        }

        public boolean graphToolCalled() {
            return graphToolCalled.get();
        }

        public void markKnowledgeUnavailable(KnowledgeServiceUnavailableException ex) {
            if (ex != null) {
                knowledgeUnavailable.compareAndSet(null, ex);
            }
        }

        public KnowledgeServiceUnavailableException knowledgeUnavailable() {
            return knowledgeUnavailable.get();
        }

        public void markParallelFanout(long wallClockMs) {
            parallelFanoutUsed.set(true);
            if (wallClockMs >= 0L) {
                fanoutWallClockMs.set(wallClockMs);
            }
        }

        public boolean parallelFanoutUsed() {
            return parallelFanoutUsed.get();
        }

        public long fanoutWallClockMs() {
            return fanoutWallClockMs.get();
        }

        public void markWorkspaceWriteCalled() {
            workspaceWriteCalled.set(true);
        }

        public boolean workspaceWriteCalled() {
            return workspaceWriteCalled.get();
        }

        public void setWorkspaceFileSummaries(List<String> summaries) {
            workspaceFileSummaries.clear();
            if (summaries != null) {
                for (String item : summaries) {
                    if (item != null && !item.isBlank()) {
                        workspaceFileSummaries.addIfAbsent(item.trim());
                    }
                }
            }
        }

        public void recordWorkspaceFileSummary(String filename, String summary) {
            if (filename == null || filename.isBlank()) {
                return;
            }
            String cleanName = filename.trim();
            String entry = (summary == null || summary.isBlank())
                    ? cleanName
                    : cleanName + "（" + summary.trim() + "）";
            workspaceFileSummaries.removeIf(existing ->
                    existing.equals(cleanName) || existing.startsWith(cleanName + "（"));
            workspaceFileSummaries.add(entry);
        }

        public List<String> workspaceFileSummaries() {
            return List.copyOf(workspaceFileSummaries);
        }

        public void recordIntentRoute(IntentRouteDecision decision) {
            intentRoute.set(decision);
        }

        public IntentRouteDecision intentRoute() {
            return intentRoute.get();
        }

        public IntentRouteView intentRouteView() {
            IntentRouteDecision decision = intentRoute.get();
            return decision == null ? null : decision.toView();
        }

        public synchronized void initExecutionPlan(
                String planId,
                String goal,
                String strategy,
                String plannerSource,
                List<ExecutionPlanStep> initialSteps
        ) {
            this.activePlanId = planId;
            this.activePlanGoal = goal;
            this.activePlanStrategy = strategy;
            this.activePlanSource = plannerSource;
            this.activePlanStatus = "RUNNING";
            this.planStartedNanos = System.nanoTime();
            this.planSteps.clear();
            this.planStepStartNanos.clear();
            if (initialSteps != null) {
                for (ExecutionPlanStep step : initialSteps) {
                    if (step != null && step.stepId() != null) {
                        this.planSteps.add(step);
                    }
                }
            }
        }

        public boolean hasExecutionPlan() {
            return activePlanId != null && !planSteps.isEmpty();
        }

        public synchronized ExecutionPlanStep transitionPlanStep(String stepId, String status, Long explicitDurationMs, String summary) {
            if (stepId == null || !hasExecutionPlan()) {
                return null;
            }
            for (int i = 0; i < planSteps.size(); i++) {
                ExecutionPlanStep current = planSteps.get(i);
                if (!stepId.equals(current.stepId())) {
                    continue;
                }
                if ("RUNNING".equals(status)) {
                    planStepStartNanos.putIfAbsent(stepId, System.nanoTime());
                    ExecutionPlanStep updated = current.withStatus(status, null, summary);
                    planSteps.set(i, updated);
                    emitTrace("plan_step_updated", updated.toStepUpdateSseMap(activePlanId));
                    return updated;
                }
                Long start = planStepStartNanos.remove(stepId);
                long computedMs = explicitDurationMs != null
                        ? Math.max(0L, explicitDurationMs)
                        : (start != null ? Math.max(1L, (System.nanoTime() - start) / 1_000_000L) : 0L);
                ExecutionPlanStep updated = current.withStatus(status, computedMs, summary);
                planSteps.set(i, updated);
                emitTrace("plan_step_updated", updated.toStepUpdateSseMap(activePlanId));
                return updated;
            }
            return null;
        }

        public synchronized ExecutionPlanStep transitionFirstActiveStepByTarget(String targetGroup, String status, Long durationMs, String summary) {
            if (targetGroup == null || !hasExecutionPlan()) {
                return null;
            }
            for (ExecutionPlanStep step : planSteps) {
                if (targetGroup.equals(step.targetGroup())
                        && ("PENDING".equals(step.status()) || "RUNNING".equals(step.status()))) {
                    return transitionPlanStep(step.stepId(), status, durationMs, summary);
                }
            }
            return null;
        }

        public synchronized void settleRemainingPlanSteps(boolean succeeded, String failureSummary) {
            if (!hasExecutionPlan()) {
                return;
            }
            for (int i = 0; i < planSteps.size(); i++) {
                ExecutionPlanStep step = planSteps.get(i);
                if (!"PENDING".equals(step.status()) && !"RUNNING".equals(step.status())) {
                    continue;
                }
                String terminalStatus;
                String terminalSummary;
                if (succeeded) {
                    if ("SYNTHESIZE".equals(step.targetGroup())) {
                        terminalStatus = "COMPLETED";
                        terminalSummary = step.summary() != null && !step.summary().isBlank()
                                ? step.summary()
                                : "已完成综合回答生成";
                    } else {
                        terminalStatus = "SKIPPED";
                        terminalSummary = step.summary() != null && !step.summary().isBlank()
                                ? step.summary()
                                : "本步已按当前问题需要精简跳过";
                    }
                } else {
                    terminalStatus = "FAILED";
                    terminalSummary = failureSummary == null || failureSummary.isBlank()
                            ? "执行中断"
                            : failureSummary;
                }
                transitionPlanStep(step.stepId(), terminalStatus, null, terminalSummary);
            }
            this.activePlanStatus = succeeded ? "COMPLETED" : "FAILED";
        }

        public synchronized ExecutionPlanView snapshotExecutionPlan() {
            if (!hasExecutionPlan()) {
                return null;
            }
            long totalMs = planStartedNanos > 0L
                    ? Math.max(0L, (System.nanoTime() - planStartedNanos) / 1_000_000L)
                    : 0L;
            List<ExecutionPlanStep> publicSteps = planSteps.stream()
                    .map(ExecutionPlanStep::toPublicView)
                    .toList();
            return new ExecutionPlanView(
                    activePlanId,
                    activePlanGoal,
                    activePlanStrategy,
                    activePlanSource,
                    activePlanStatus,
                    totalMs,
                    publicSteps
            );
        }

        private static String tripleKey(PythonTriple t) {
            return safe(t.subject()) + "|" + safe(t.predicate()) + "|" + safe(t.object());
        }

        private static String safe(String value) {
            return value == null ? "" : value.trim();
        }
    }
}
