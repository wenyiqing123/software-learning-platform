package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanStep;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteView;
import edu.wfust.learning.ai.agent.runtime.AgentLoopState;
import edu.wfust.learning.ai.agent.runtime.AgentLoopStateMachine;
import edu.wfust.learning.ai.agent.runtime.AgentStopReason;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadStore;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.MetacognitiveScaffoldView;
import edu.wfust.learning.ai.agent.scaffold.MetacognitiveScaffoldModels.ScaffoldDecision;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonEntity;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;

import java.time.Duration;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedDeque;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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

        private final String runId;
        private final String originalQuestion;
        private final int initialStepIndex;
        private final AgentLoopStateMachine stateMachine;
        private final AtomicBoolean toolGuardEnabled = new AtomicBoolean(false);
        private final AtomicBoolean loopDetected = new AtomicBoolean(false);
        private final AtomicBoolean toolCircuitOpen = new AtomicBoolean(false);
        private final AtomicBoolean steerAbortRequested = new AtomicBoolean(false);
        private final AtomicBoolean redirectRequested = new AtomicBoolean(false);
        private final AtomicInteger consecutiveToolFailures = new AtomicInteger(0);
        private final AtomicInteger estimatedTokens = new AtomicInteger(0);
        private final AtomicInteger checkpointCount = new AtomicInteger(0);
        private final ConcurrentHashMap<String, Integer> identicalToolCallCounts = new ConcurrentHashMap<>();
        private final ConcurrentHashMap<String, ContextOffloadStore.OffloadReceipt> offloadedByCallId = new ConcurrentHashMap<>();
        private final CopyOnWriteArrayList<String> offloadedArtifactIds = new CopyOnWriteArrayList<>();
        private final CopyOnWriteArrayList<String> steeringInstructions = new CopyOnWriteArrayList<>();
        private final AtomicReference<String> partialAnswerSnapshot = new AtomicReference<>("");
        private final AtomicReference<String> loopInterruptionMessage = new AtomicReference<>("");
        private final AtomicReference<ScaffoldDecision> scaffoldDecision = new AtomicReference<>();
        private volatile AgentObservabilityStore observabilityStore;
        private volatile String recalledHistoryBlock;
        private final AtomicLong firstTokenLatencyMs = new AtomicLong(-1L);
        private volatile String promptPrefixHash;
        private final CopyOnWriteArrayList<PythonKnowledgeResponse.CommunitySummaryHit> communitySummaries =
                new CopyOnWriteArrayList<>();
        private final Set<String> communityKeys = ConcurrentHashMap.newKeySet();
        private final CopyOnWriteArrayList<edu.wfust.learning.ai.AnswerResponse.FullTextEvidenceView> fullTextEvidence =
                new CopyOnWriteArrayList<>();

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
            this(userId, authorizationHeader, traceId, rawSessionId, socraticMode, budget, traceConsumer,
                    null, null, AgentLoopState.CREATED, 0);
        }

        public StudentRequestContext(
                String userId,
                String authorizationHeader,
                String traceId,
                String rawSessionId,
                boolean socraticMode,
                Duration budget,
                BiConsumer<String, Map<String, Object>> traceConsumer,
                String runId,
                String originalQuestion,
                AgentLoopState initialState,
                int initialStepIndex
        ) {
            this.userId = userId == null || userId.isBlank() ? "anonymous" : userId;
            this.authorizationHeader = authorizationHeader;
            this.traceId = traceId == null ? "" : traceId;
            this.rawSessionId = rawSessionId == null || rawSessionId.isBlank() ? null : rawSessionId.trim();
            this.socraticMode = socraticMode;
            long timeoutMs = budget == null ? 115_000L : Math.max(1_000L, budget.toMillis());
            this.deadlineNanos = System.nanoTime() + Duration.ofMillis(timeoutMs).toNanos();
            this.traceConsumer = traceConsumer;
            this.runId = (runId == null || runId.isBlank())
                    ? "run_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16)
                    : runId.trim();
            this.originalQuestion = originalQuestion == null ? "" : originalQuestion;
            this.initialStepIndex = Math.max(0, initialStepIndex);
            this.stateMachine = new AgentLoopStateMachine(
                    initialState == null ? AgentLoopState.CREATED : initialState,
                    this.initialStepIndex,
                    java.time.Clock.systemUTC()
            );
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
            if (response.communitySummaries() != null) {
                for (PythonKnowledgeResponse.CommunitySummaryHit hit : response.communitySummaries()) {
                    if (hit == null || hit.summary() == null || hit.summary().isBlank()) {
                        continue;
                    }
                    String key = (hit.communityId() == null ? "" : hit.communityId().strip()) + "|" + hit.title();
                    if (communitySummaries.size() < 3 && communityKeys.add(key)) {
                        communitySummaries.add(hit);
                    }
                }
            }
        }

        public List<PythonKnowledgeResponse.CommunitySummaryHit> communitySummaries() {
            return List.copyOf(communitySummaries);
        }

        public void setFullTextEvidence(List<edu.wfust.learning.ai.AnswerResponse.FullTextEvidenceView> items) {
            fullTextEvidence.clear();
            if (items != null) {
                for (var item : items) {
                    if (item != null && item.title() != null && !item.title().isBlank()) {
                        fullTextEvidence.add(item);
                    }
                }
            }
        }

        public List<edu.wfust.learning.ai.AnswerResponse.FullTextEvidenceView> fullTextEvidence() {
            return List.copyOf(fullTextEvidence);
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

        public String runId() {
            return runId;
        }

        public String originalQuestion() {
            return originalQuestion;
        }

        public int initialStepIndex() {
            return initialStepIndex;
        }

        public AgentLoopStateMachine stateMachine() {
            return stateMachine;
        }

        public AgentLoopStateMachine.AgentLoopTransition transitionLoopState(
                AgentLoopState nextState,
                AgentStopReason stopReason,
                String toolName,
                long durationMs,
                String summary,
                boolean checkpointSaved
        ) {
            AgentLoopStateMachine.AgentLoopTransition tr = stateMachine.transition(
                    nextState, stopReason, toolName, estimatedTokens.get(), durationMs, summary, checkpointSaved);
            if (tr != null) {
                emitTrace("loop_state", tr.toSseMap(runId));
            }
            return tr;
        }

        public AgentLoopStateMachine.AgentLoopTransition tryTransitionLoopState(
                AgentLoopState nextState,
                AgentStopReason stopReason,
                String toolName,
                long durationMs,
                String summary,
                boolean checkpointSaved
        ) {
            AgentLoopStateMachine.AgentLoopTransition tr = stateMachine.tryTransition(
                    nextState, stopReason, toolName, estimatedTokens.get(), durationMs, summary, checkpointSaved);
            if (tr != null) {
                emitTrace("loop_state", tr.toSseMap(runId));
            }
            return tr;
        }

        public void setToolGuardEnabled(boolean enabled) {
            this.toolGuardEnabled.set(enabled);
        }

        public boolean isToolGuardEnabled() {
            return toolGuardEnabled.get();
        }

        public int incrementIdenticalToolCallCount(String canonicalSignature) {
            if (canonicalSignature == null || canonicalSignature.isBlank()) {
                return 0;
            }
            return identicalToolCallCounts.merge(canonicalSignature, 1, Integer::sum);
        }

        public void markLoopDetected(String toolName) {
            if (loopDetected.compareAndSet(false, true)) {
                loopInterruptionMessage.compareAndSet("",
                        "检测到「" + friendlyToolDisplayName(toolName) + "」重复调用无新进展，已自动切换为基于现有证据整理回答。");
            }
        }

        public static String friendlyToolDisplayName(String toolName) {
            if (toolName == null || toolName.isBlank()) {
                return "辅助核查工具";
            }
            return switch (toolName.trim()) {
                case "call_graph_evidence_coach" -> "图谱核查专员";
                case "call_learner_context_analyst" -> "学情诊断专员";
                case "retrieve_course_knowledge_graph" -> "知识图谱检索";
                case "get_prerequisite_path" -> "先修路径查询";
                case "get_published_micro_lesson" -> "课程微课查询";
                case "get_student_mastery_map" -> "个人掌握度查询";
                case "get_cognitive_learning_pathway" -> "认知路径查询";
                case "get_wrong_book_summary" -> "错题摘要查询";
                case "get_due_spaced_reviews" -> "待复习队列查询";
                case "get_today_study_plan" -> "今日计划查询";
                case "get_learning_recommendations" -> "学习推荐查询";
                default -> "辅助核查工具";
            };
        }

        public boolean isLoopDetected() {
            return loopDetected.get();
        }

        public void resetConsecutiveToolFailures() {
            consecutiveToolFailures.set(0);
        }

        public int recordToolFailureAndCheckCircuit(int threshold, String toolName) {
            int count = consecutiveToolFailures.incrementAndGet();
            if (count >= Math.max(2, threshold) && toolCircuitOpen.compareAndSet(false, true)) {
                loopInterruptionMessage.compareAndSet("",
                        "连续多次工具调用均未能恢复（触发熔断保护，最后工具="
                                + (toolName == null ? "tool" : toolName) + "），已安全终止当前循环。");
                if (observabilityStore != null) {
                    observabilityStore.recordCircuitBreak();
                }
            }
            return count;
        }

        public boolean isToolCircuitOpen() {
            return toolCircuitOpen.get();
        }

        public void addEstimatedTokens(int deltaTokens) {
            if (deltaTokens > 0) {
                estimatedTokens.addAndGet(deltaTokens);
            }
        }

        public int estimatedTokens() {
            return estimatedTokens.get();
        }

        public void requestSteerAbort() {
            steerAbortRequested.set(true);
            loopInterruptionMessage.compareAndSet("", "已响应用户中途暂停指令并保存当前步级快照，随时可继续执行。");
        }

        public boolean isSteerAbortRequested() {
            return steerAbortRequested.get();
        }

        public void requestSteerRedirect() {
            redirectRequested.set(true);
        }

        public boolean consumeSteerRedirect() {
            return redirectRequested.getAndSet(false);
        }

        public void recordSteeringInstruction(String instruction) {
            if (instruction != null && !instruction.isBlank()) {
                steeringInstructions.add(instruction.trim());
            }
        }

        public List<String> steeringInstructions() {
            return List.copyOf(steeringInstructions);
        }

        public void appendPartialAnswer(String chunk) {
            if (chunk == null || chunk.isEmpty()) {
                return;
            }
            partialAnswerSnapshot.updateAndGet(prev -> {
                String next = (prev == null ? "" : prev) + chunk;
                return next.length() > 4000 ? next.substring(next.length() - 4000) : next;
            });
        }

        public void setPartialAnswerSnapshot(String text) {
            if (text != null) {
                partialAnswerSnapshot.set(text.length() > 4000 ? text.substring(0, 4000) : text);
            }
        }

        public String partialAnswerSnapshot() {
            return partialAnswerSnapshot.get();
        }

        public String loopInterruptionMessage() {
            return loopInterruptionMessage.get();
        }

        public void setLoopInterruptionMessage(String msg) {
            if (msg != null && !msg.isBlank()) {
                loopInterruptionMessage.set(msg);
            }
        }

        public ContextOffloadStore.OffloadReceipt getOffloadReceiptByCallId(String callId) {
            return callId == null ? null : offloadedByCallId.get(callId);
        }

        public void recordOffloadReceipt(String callId, ContextOffloadStore.OffloadReceipt receipt) {
            if (receipt == null || receipt.artifactId() == null) {
                return;
            }
            if (callId != null && !callId.isBlank()) {
                offloadedByCallId.put(callId, receipt);
            }
            offloadedArtifactIds.addIfAbsent(receipt.artifactId());
        }

        public void restoreOffloadedArtifactIds(List<String> artifactIds) {
            if (artifactIds != null) {
                for (String id : artifactIds) {
                    if (id != null && !id.isBlank()) {
                        offloadedArtifactIds.addIfAbsent(id.trim());
                    }
                }
            }
        }

        public List<String> offloadedArtifactIds() {
            return List.copyOf(offloadedArtifactIds);
        }

        public int incrementCheckpointCount() {
            return checkpointCount.incrementAndGet();
        }

        public void setCheckpointCount(int count) {
            checkpointCount.set(Math.max(0, count));
        }

        public int checkpointCount() {
            return checkpointCount.get();
        }

        public void setObservabilityStore(AgentObservabilityStore store) {
            this.observabilityStore = store;
        }

        public AgentObservabilityStore observabilityStore() {
            return observabilityStore;
        }

        public void setRecalledHistoryBlock(String block) {
            this.recalledHistoryBlock = (block == null || block.isBlank()) ? null : block;
        }

        public String recalledHistoryBlock() {
            return recalledHistoryBlock;
        }

        /** 仅在首段非空正向文本 delta 到达时原子记录 TTFT（毫秒）。 */
        public boolean recordFirstTokenLatencyMs(long latencyMs) {
            long clean = Math.max(0L, latencyMs);
            return firstTokenLatencyMs.compareAndSet(-1L, clean);
        }

        public long firstTokenLatencyMs() {
            return firstTokenLatencyMs.get();
        }

        public void setPromptPrefixHash(String hash) {
            this.promptPrefixHash = (hash == null || hash.isBlank()) ? null : hash;
        }

        public String promptPrefixHash() {
            return promptPrefixHash;
        }

        public void setScaffoldDecision(ScaffoldDecision decision) {
            this.scaffoldDecision.set(decision);
        }

        public ScaffoldDecision scaffoldDecision() {
            return scaffoldDecision.get();
        }

        public MetacognitiveScaffoldView scaffoldView() {
            ScaffoldDecision d = scaffoldDecision.get();
            return d == null ? null : d.toView();
        }

        public static StudentRequestContext from(io.agentscope.core.agent.RuntimeContext ctx) {
            return ctx == null ? null : ctx.get(StudentRequestContext.class);
        }
    }
}
