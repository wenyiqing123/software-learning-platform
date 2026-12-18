package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.AgentInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import org.reactivestreams.Publisher;
import org.slf4j.MDC;
import reactor.core.publisher.Flux;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * 第 1 阶段守卫中间件（order=600）：全链路 X-Request-Id MDC 透传与脱敏执行轨迹采集。
 */
public final class TraceAndMetricsMiddleware implements MiddlewareBase {
    private static final Map<String, String> TOOL_LABELS = Map.ofEntries(
            Map.entry("call_learner_context_analyst", "委派学情诊断智能体分析个人学习状态"),
            Map.entry("call_graph_evidence_coach", "委派图谱核查智能体检索权威证据"),
            Map.entry("retrieve_course_knowledge_graph", "检索九学科课程知识图谱"),
            Map.entry("get_prerequisite_path", "查询知识点先修依赖路径"),
            Map.entry("get_published_micro_lesson", "读取已发布课程微课要点"),
            Map.entry("get_student_mastery_map", "读取知识点时间衰减掌握度"),
            Map.entry("get_cognitive_learning_pathway", "读取认知诊断与路径建议"),
            Map.entry("get_wrong_book_summary", "检索个人错题本薄弱点摘要"),
            Map.entry("get_due_spaced_reviews", "读取待复习间隔队列"),
            Map.entry("get_today_study_plan", "读取今日学习计划任务"),
            Map.entry("get_learning_recommendations", "读取规则推荐知识点列表"),
            Map.entry(HitlActionType.CREATE_LEARNING_NOTE.toolName(), "生成「保存学习笔记」待确认建议卡片"),
            Map.entry(HitlActionType.CREATE_FLASHCARD.toolName(), "生成「加入概念闪卡」待确认建议卡片"),
            Map.entry(HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(), "生成「追加今日学习计划」待确认建议卡片"),
            Map.entry(HitlActionType.SCHEDULE_WRONG_REVIEW.toolName(), "生成「优先安排错题复习」待确认建议卡片"),
            Map.entry("workspace_write_file", "写入会话工作区学习产物"),
            Map.entry("workspace_patch_file", "局部修订工作区学习产物"),
            Map.entry("workspace_read_file", "读取会话工作区文件"),
            Map.entry("workspace_list_files", "查看会话工作区文件清单"),
            Map.entry("read_offloaded_context", "分段读取冷外存上下文")
    );

    @Override
    public int order() {
        return 600;
    }

    @Override
    public Flux<AgentEvent> onAgent(
            Agent agent,
            RuntimeContext ctx,
            AgentInput input,
            Function<AgentInput, Flux<AgentEvent>> next
    ) {
        StudentRequestContext reqCtx = ctx != null ? ctx.get(StudentRequestContext.class) : null;
        String agentName = agent == null ? "TutorCoordinator" : agent.getName();
        long startedNanos = System.nanoTime();
        String stepId = "agent-" + agentName + "-" + startedNanos;

        return withMdc(reqCtx, () -> {
            if (reqCtx != null && isTopCoordinator(agentName)) {
                AgentTraceStep running = new AgentTraceStep(
                        stepId, "agent", agentName, null, "reasoning", "running",
                        "正在统筹分析提问并规划查证路径", null);
                reqCtx.addOrUpdateStep(running);
                reqCtx.emitTrace("agent_step", stepPayload(running, reqCtx.traceId()));
            }
            return next.apply(input)
                    .doOnComplete(() -> {
                        if (reqCtx != null && isTopCoordinator(agentName)) {
                            long durationMs = elapsedMs(startedNanos);
                            AgentTraceStep done = new AgentTraceStep(
                                    stepId, "agent", agentName, null, "completed", "success",
                                    "智能体协作与查证已完成", durationMs);
                            reqCtx.addOrUpdateStep(done);
                            reqCtx.emitTrace("agent_step", stepPayload(done, reqCtx.traceId()));
                        }
                    })
                    .doOnError(err -> {
                        if (reqCtx != null && isTopCoordinator(agentName)) {
                            long durationMs = elapsedMs(startedNanos);
                            AgentTraceStep failed = new AgentTraceStep(
                                    stepId, "agent", agentName, null, "failed", "error",
                                    "智能体执行中断", durationMs);
                            reqCtx.addOrUpdateStep(failed);
                            reqCtx.emitTrace("agent_step", stepPayload(failed, reqCtx.traceId()));
                        }
                    });
        });
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next
    ) {
        StudentRequestContext reqCtx = ctx != null ? ctx.get(StudentRequestContext.class) : null;
        String agentName = agent == null ? "TutorCoordinator" : agent.getName();
        Map<String, Long> callStarts = new ConcurrentHashMap<>();

        return withMdc(reqCtx, () -> next.apply(input).doOnNext(event -> {
            if (reqCtx == null) {
                return;
            }
            if (event instanceof ToolResultStartEvent start) {
                String callId = safeId(start.getToolCallId(), start.getToolCallName());
                callStarts.put(callId, System.nanoTime());
                String toolName = start.getToolCallName();
                boolean isSubAgent = toolName != null && toolName.startsWith("call_");
                String label = TOOL_LABELS.getOrDefault(toolName, "调用工具 " + toolName);
                AgentTraceStep step = new AgentTraceStep(
                        callId,
                        isSubAgent ? "agent" : "tool",
                        agentName,
                        toolName,
                        isSubAgent ? "delegating" : "calling",
                        "running",
                        label,
                        null
                );
                reqCtx.addOrUpdateStep(step);
                if (isSubAgent) {
                    reqCtx.emitTrace("agent_step", stepPayload(step, reqCtx.traceId()));
                } else {
                    reqCtx.emitTrace("tool_call", Map.of(
                            "callId", callId,
                            "agentName", agentName,
                            "toolName", toolName == null ? "" : toolName,
                            "inputSummary", label
                    ));
                }
                updatePlanStepOnToolStart(reqCtx, agentName, toolName, label);
            } else if (event instanceof ToolResultEndEvent end) {
                String callId = safeId(end.getToolCallId(), end.getToolCallName());
                Long started = callStarts.remove(callId);
                long durationMs = started == null ? 0L : elapsedMs(started);
                String toolName = end.getToolCallName();
                boolean isSubAgent = toolName != null && toolName.startsWith("call_");
                String status = mapResultStatus(end.getState(), reqCtx, toolName);
                String summary = TOOL_LABELS.getOrDefault(toolName, toolName == null ? "工具调用" : toolName)
                        + statusSuffix(status);
                AgentTraceStep doneStep = new AgentTraceStep(
                        callId,
                        isSubAgent ? "agent" : "tool",
                        agentName,
                        toolName,
                        isSubAgent ? "delegated" : ("asking".equals(status) ? "asking" : "completed"),
                        status,
                        summary,
                        durationMs
                );
                reqCtx.addOrUpdateStep(doneStep);
                if (isSubAgent) {
                    reqCtx.emitTrace("agent_step", stepPayload(doneStep, reqCtx.traceId()));
                } else {
                    reqCtx.emitTrace("tool_result", Map.of(
                            "callId", callId,
                            "agentName", agentName,
                            "toolName", toolName == null ? "" : toolName,
                            "status", status.toUpperCase(),
                            "outputSummary", summary,
                            "durationMs", durationMs
                    ));
                }
                updatePlanStepOnToolEnd(reqCtx, agentName, toolName, status, summary, durationMs);
            }
        }));
    }

    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next
    ) {
        StudentRequestContext reqCtx = ctx != null ? ctx.get(StudentRequestContext.class) : null;
        return withMdc(reqCtx, () -> next.apply(input));
    }

    private static Flux<AgentEvent> withMdc(StudentRequestContext reqCtx, java.util.function.Supplier<Flux<AgentEvent>> supplier) {
        String targetTrace = reqCtx == null ? null : reqCtx.traceId();
        Publisher<AgentEvent> wrapped = subscriber -> {
            String callerPrevious = MDC.get(TraceHeaders.MDC_KEY);
            applyTraceMdc(targetTrace);
            try {
                supplier.get()
                        .doOnEach(signal -> applyTraceMdc(targetTrace))
                        .doFinally(sig -> MDC.remove(TraceHeaders.MDC_KEY))
                        .subscribe(subscriber);
            } finally {
                restoreTraceMdc(callerPrevious);
            }
        };
        return Flux.from(wrapped);
    }

    private static void applyTraceMdc(String traceId) {
        if (traceId != null && !traceId.isBlank()) {
            MDC.put(TraceHeaders.MDC_KEY, traceId);
        }
    }

    private static void restoreTraceMdc(String previous) {
        if (previous == null || previous.isBlank()) {
            MDC.remove(TraceHeaders.MDC_KEY);
        } else {
            MDC.put(TraceHeaders.MDC_KEY, previous);
        }
    }

    private static void updatePlanStepOnToolStart(
            StudentRequestContext reqCtx,
            String agentName,
            String toolName,
            String label
    ) {
        if (reqCtx == null || !reqCtx.hasExecutionPlan() || !isTopCoordinator(agentName)) {
            return;
        }
        String targetGroup = resolvePlanTargetForToolStart(toolName);
        if (targetGroup != null) {
            reqCtx.transitionFirstActiveStepByTarget(targetGroup, TutorPlanModels.STATUS_RUNNING, null, label);
        }
    }

    private static void updatePlanStepOnToolEnd(
            StudentRequestContext reqCtx,
            String agentName,
            String toolName,
            String status,
            String summary,
            long durationMs
    ) {
        if (reqCtx == null || !reqCtx.hasExecutionPlan() || !isTopCoordinator(agentName)) {
            return;
        }
        String targetGroup = resolvePlanTargetForToolCompletion(toolName);
        if (targetGroup == null) {
            return;
        }
        boolean failed = "blocked".equals(status) || "error".equals(status);
        String nextStatus = failed ? TutorPlanModels.STATUS_FAILED : TutorPlanModels.STATUS_COMPLETED;
        String nextSummary = "asking".equals(status)
                ? TOOL_LABELS.getOrDefault(toolName, "学习闭环提案") + "（待确认卡片已生成）"
                : summary;
        reqCtx.transitionFirstActiveStepByTarget(targetGroup, nextStatus, durationMs, nextSummary);

        TutorPlanModels.ExecutionPlanView plan = reqCtx.snapshotExecutionPlan();
        if (plan != null && !failed) {
            boolean pendingGatheringOrWrite = plan.steps().stream()
                    .anyMatch(step -> !TutorPlanModels.TARGET_SYNTHESIZE.equals(step.targetGroup())
                            && (TutorPlanModels.STATUS_PENDING.equals(step.status())
                            || TutorPlanModels.STATUS_RUNNING.equals(step.status())));
            if (!pendingGatheringOrWrite) {
                reqCtx.transitionFirstActiveStepByTarget(
                        TutorPlanModels.TARGET_SYNTHESIZE,
                        TutorPlanModels.STATUS_RUNNING,
                        null,
                        "正在综合各步依据并组织最终回答"
                );
            }
        }
    }

    private static String resolvePlanTargetForToolStart(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return null;
        }
        if (TutorIntent.TOOL_CALL_LEARNER.equals(toolName)) {
            return TutorPlanModels.TARGET_LEARNER_CONTEXT;
        }
        if (TutorIntent.TOOL_CALL_GRAPH.equals(toolName)) {
            return TutorPlanModels.TARGET_GRAPH_EVIDENCE;
        }
        if (WorkspaceFileTools.TOOL_WRITE_FILE.equals(toolName)
                || WorkspaceFileTools.TOOL_PATCH_FILE.equals(toolName)
                || WorkspaceFileTools.TOOL_READ_FILE.equals(toolName)
                || WorkspaceFileTools.TOOL_LIST_FILES.equals(toolName)) {
            return TutorPlanModels.TARGET_WORKSPACE_FILE;
        }
        if (HitlActionType.fromToolName(toolName) != null) {
            return TutorPlanModels.TARGET_HITL_WRITE;
        }
        return null;
    }

    private static String resolvePlanTargetForToolCompletion(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return null;
        }
        if (TutorIntent.TOOL_CALL_LEARNER.equals(toolName)) {
            return TutorPlanModels.TARGET_LEARNER_CONTEXT;
        }
        if (TutorIntent.TOOL_CALL_GRAPH.equals(toolName)) {
            return TutorPlanModels.TARGET_GRAPH_EVIDENCE;
        }
        if (WorkspaceFileTools.TOOL_WRITE_FILE.equals(toolName)
                || WorkspaceFileTools.TOOL_PATCH_FILE.equals(toolName)) {
            return TutorPlanModels.TARGET_WORKSPACE_FILE;
        }
        if (HitlActionType.fromToolName(toolName) != null) {
            return TutorPlanModels.TARGET_HITL_WRITE;
        }
        return null;
    }

    private static boolean isTopCoordinator(String agentName) {
        return "TutorCoordinator".equals(agentName);
    }

    private static String safeId(String callId, String toolName) {
        if (callId != null && !callId.isBlank()) {
            return callId;
        }
        return (toolName == null ? "tool" : toolName) + "-" + System.nanoTime();
    }

    private static String mapResultStatus(ToolResultState state, StudentRequestContext ctx, String toolName) {
        if (state == ToolResultState.DENIED) {
            return "blocked";
        }
        if (state == ToolResultState.ERROR) {
            return "error";
        }
        if (HitlActionType.fromToolName(toolName) != null
                && ctx != null
                && ctx.hitlProposals().stream().anyMatch(p -> toolName.equals(p.toolName()))) {
            return "asking";
        }
        if ("retrieve_course_knowledge_graph".equals(toolName) && ctx != null && !ctx.hasEvidence()) {
            return "empty";
        }
        return "success";
    }

    private static String statusSuffix(String status) {
        return switch (status) {
            case "blocked" -> "（已按权限策略拦截）";
            case "asking" -> "（待学生确认）";
            case "error" -> "（下游暂不可用）";
            case "empty" -> "（未命中证据）";
            default -> "（完成）";
        };
    }

    public static Map<String, Object> stepPayload(AgentTraceStep step, String traceId) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("stepId", step.id());
        payload.put("kind", step.kind());
        payload.put("agentName", step.agentName());
        if (step.toolName() != null) {
            payload.put("toolName", step.toolName());
        }
        if (step.phase() != null) {
            payload.put("phase", step.phase());
        }
        payload.put("status", step.status());
        payload.put("summary", step.summary());
        if (step.durationMs() != null) {
            payload.put("durationMs", step.durationMs());
        }
        if (step.executionMode() != null) {
            payload.put("executionMode", step.executionMode());
        }
        if (step.parallelGroupId() != null) {
            payload.put("parallelGroupId", step.parallelGroupId());
        }
        if (step.wallClockMs() != null) {
            payload.put("wallClockMs", step.wallClockMs());
        }
        if (traceId != null && !traceId.isBlank()) {
            payload.put("traceId", traceId);
        }
        return payload;
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }
}
