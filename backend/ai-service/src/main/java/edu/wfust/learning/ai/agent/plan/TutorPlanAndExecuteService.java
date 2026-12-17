package edu.wfust.learning.ai.agent.plan;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.WorkspaceArtifactIntent;
import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentJsonHelper;
import edu.wfust.learning.ai.agent.AgentScopeModelFactory;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor;
import edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor.FanoutExecutionResult;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanStep;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels.ExecutionPlanView;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntent.ToolGroup;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceWriteResult;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonTriple;
import io.agentscope.core.ReActAgent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Plan-and-Execute 多步学习规划器与步骤执行调度服务：
 * 1. 基于意图路由决策生成 2~4 步有序执行计划（优先命中确定性模板，显式 /plan 或开放复杂目标可选调用 LLM JSON 规划并优雅回退）；
 * 2. 负责协调执行前置聚合步骤（如 AgentFanoutExecutor 并行查证），并严格透传图谱/Bridge 503 异常；
 * 3. 在完成/异常退出前保证所有计划步骤收敛至终态（COMPLETED / SKIPPED / FAILED），杜绝前端加载态卡死。
 */
@Component
public class TutorPlanAndExecuteService {
    private static final Logger log = LoggerFactory.getLogger(TutorPlanAndExecuteService.class);
    public static final int AUTO_ARCHIVE_MIN_CHARS = 300;
    private static final String DEFAULT_PLAN_ARCHIVE_FILENAME = "学习规划.md";

    private static final Set<String> VALID_TARGETS = Set.of(
            TutorPlanModels.TARGET_FANOUT_DUAL,
            TutorPlanModels.TARGET_LEARNER_CONTEXT,
            TutorPlanModels.TARGET_GRAPH_EVIDENCE,
            TutorPlanModels.TARGET_WORKSPACE_FILE,
            TutorPlanModels.TARGET_HITL_WRITE,
            TutorPlanModels.TARGET_SYNTHESIZE
    );

    private static final String LLM_PLANNER_SYSTEM_PROMPT = """
            你是智能化学习平台的学习执行规划器。请围绕学生目标拆解 2 到 4 个清晰执行步骤，并严格输出纯 JSON（禁止解释文字与 Markdown 围栏）。
            允许的 targetGroup 仅限：
            - FANOUT_DUAL: 并行读取学生学情画像与课程知识图谱证据
            - LEARNER_CONTEXT: 读取学生掌握度、错题本、薄弱点或学习计划
            - GRAPH_EVIDENCE: 检索课程知识图谱先修路径与证据三元组
            - WORKSPACE_FILE: 生成或局部修订沙箱工作区学习产物(.md/.mmd/.csv)
            - HITL_WRITE: 起草等待学生人工确认的笔记/闪卡/计划提案
            - SYNTHESIZE: 最后一步综合生成教学回答与建议（必须且仅放最后一步）
            JSON 格式：{"strategy":"CUSTOM_PLAN","steps":[{"title":"简短中文步骤名","targetGroup":"FANOUT_DUAL","objective":"一句内部执行目标"}]}
            每步 title 不超过 20 字。""";

    @FunctionalInterface
    public interface LlmPlanner {
        String generatePlanJson(String systemPrompt, String userPrompt, Duration timeout, int maxTokens);
    }

    public record GatheringResult(
            FanoutExecutionResult fanoutResult,
            String coordinatorPromptSuffix
    ) {
    }

    private record PlanDraft(String strategy, String plannerSource, List<ExecutionPlanStep> steps) {
    }

    private final AgentScopeProperties properties;
    private final AgentFanoutExecutor fanoutExecutor;
    private final ObjectMapper objectMapper;
    private final LlmPlanner llmPlanner;

    @Autowired
    public TutorPlanAndExecuteService(
            AgentScopeProperties properties,
            AgentFanoutExecutor fanoutExecutor,
            ObjectMapper objectMapper,
            ObjectProvider<AgentScopeModelFactory> modelFactoryProvider,
            ObjectProvider<ModelSettings> modelSettingsProvider
    ) {
        this(
                properties,
                fanoutExecutor,
                objectMapper,
                buildDefaultLlmPlanner(
                        modelFactoryProvider == null ? null : modelFactoryProvider.getIfAvailable(),
                        modelSettingsProvider == null ? null : modelSettingsProvider.getIfAvailable()
                )
        );
    }

    public TutorPlanAndExecuteService(
            AgentScopeProperties properties,
            AgentFanoutExecutor fanoutExecutor,
            ObjectMapper objectMapper,
            LlmPlanner llmPlanner
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.fanoutExecutor = fanoutExecutor;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.llmPlanner = llmPlanner;
    }

    private static LlmPlanner buildDefaultLlmPlanner(
            AgentScopeModelFactory modelFactory,
            ModelSettings modelSettings
    ) {
        if (modelFactory == null || modelSettings == null || !modelSettings.configured()) {
            return null;
        }
        return (sysPrompt, userPrompt, timeout, maxTokens) -> AgentJsonHelper.invokeSingleTurnText(
                modelFactory,
                modelSettings,
                maxTokens,
                1,
                "TutorPlanGenerator",
                sysPrompt,
                userPrompt,
                "tutor-planner",
                "plan-gen",
                timeout
        );
    }

    public ExecutionPlanView createAndInitPlan(
            AnswerRequest request,
            IntentRouteDecision route,
            StudentRequestContext reqCtx
    ) {
        if (route == null || !route.requiresPlan() || !properties.getPlanner().isEnabled() || reqCtx == null) {
            return null;
        }
        int maxSteps = Math.max(2, Math.min(4, properties.getPlanner().getMaxSteps()));
        String goal = summarizeGoal(request);
        String planId = "plan-" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);

        PlanDraft draft = buildPlanDraft(request, route, reqCtx, maxSteps);
        List<ExecutionPlanStep> normalizedSteps = normalizeStepOrder(draft.steps(), maxSteps);

        reqCtx.initExecutionPlan(planId, goal, draft.strategy(), draft.plannerSource(), normalizedSteps);
        ExecutionPlanView created = reqCtx.snapshotExecutionPlan();
        if (created != null) {
            reqCtx.emitTrace("plan_created", created.toCreatedSseMap());
        }
        return created;
    }

    public Mono<GatheringResult> executePlanGatheringAsync(
            AnswerRequest request,
            IntentRouteDecision route,
            StudentRequestContext reqCtx,
            List<PythonTriple> initialTriples,
            Supplier<ReActAgent> learnerAgentSupplier,
            Supplier<ReActAgent> graphAgentSupplier
    ) {
        ExecutionPlanView plan = reqCtx == null ? null : reqCtx.snapshotExecutionPlan();
        if (plan == null) {
            return Mono.just(new GatheringResult(null, ""));
        }
        ExecutionPlanStep fanoutStep = plan.steps().stream()
                .filter(step -> TutorPlanModels.TARGET_FANOUT_DUAL.equals(step.targetGroup()))
                .findFirst()
                .orElse(null);

        if (fanoutStep != null && fanoutExecutor != null && route != null && route.parallelFanout()) {
            reqCtx.transitionPlanStep(
                    fanoutStep.stepId(),
                    TutorPlanModels.STATUS_RUNNING,
                    null,
                    "正在并行调度学情诊断与图谱核查专员"
            );
            String question = request == null ? "" : request.effectiveQuestion();
            return fanoutExecutor.executeParallelAsync(
                            reqCtx,
                            question,
                            initialTriples,
                            learnerAgentSupplier,
                            graphAgentSupplier
                    )
                    .doOnError(KnowledgeServiceUnavailableException.class, ex -> {
                        reqCtx.transitionPlanStep(
                                fanoutStep.stepId(),
                                TutorPlanModels.STATUS_FAILED,
                                null,
                                "知识图谱检索服务暂不可用"
                        );
                        reqCtx.settleRemainingPlanSteps(false, "知识图谱检索服务暂不可用");
                    })
                    .doOnError(ex -> {
                        if (!(ex instanceof KnowledgeServiceUnavailableException)) {
                            reqCtx.transitionPlanStep(
                                    fanoutStep.stepId(),
                                    TutorPlanModels.STATUS_FAILED,
                                    null,
                                    "并行预查证执行异常"
                            );
                        }
                    })
                    .map(fanoutRes -> {
                        boolean partialDegraded = fanoutRes != null
                                && ((fanoutRes.learnerBranch() != null && fanoutRes.learnerBranch().degraded())
                                || (fanoutRes.graphBranch() != null && fanoutRes.graphBranch().degraded()));
                        long wallMs = fanoutRes == null ? 0L : fanoutRes.wallClockMs();
                        String summary = partialDegraded
                                ? "已完成并行查证（部分分支超时降级，耗时 " + wallMs + "ms）"
                                : "已完成个人学情与课程图谱并行核查（耗时 " + wallMs + "ms）";
                        reqCtx.transitionPlanStep(
                                fanoutStep.stepId(),
                                TutorPlanModels.STATUS_COMPLETED,
                                wallMs,
                                summary
                        );
                        return new GatheringResult(fanoutRes, buildCoordinatorPromptSuffix(reqCtx, fanoutRes));
                    });
        }

        return Mono.just(new GatheringResult(null, buildCoordinatorPromptSuffix(reqCtx, null)));
    }

    /**
     * 若规划包含待执行的 WORKSPACE_FILE 步骤且本轮未显式写入工作区，在满足长度及安全条件时零耗时自动归档正文。
     */
    public boolean archiveWorkspaceStepIfNeeded(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            SessionWorkspaceFileService workspaceFileService,
            String verifiedAnswer
    ) {
        if (reqCtx == null
                || reqCtx.workspaceWriteCalled()
                || reqCtx.knowledgeUnavailable() != null
                || reqCtx.userId() == null
                || reqCtx.userId().isBlank()
                || "anonymous".equalsIgnoreCase(reqCtx.userId())
                || reqCtx.rawSessionId() == null
                || reqCtx.rawSessionId().isBlank()
                || workspaceFileService == null
                || !properties.getWorkspace().isEnabled()
                || properties.getWorkspace().isAskBeforeWrite()
                || verifiedAnswer == null) {
            return false;
        }
        String cleaned = EvidenceAndAntiCheatMiddleware.scrubModelOutput(verifiedAnswer).strip();
        if (cleaned.length() < AUTO_ARCHIVE_MIN_CHARS) {
            return false;
        }
        ExecutionPlanView plan = reqCtx.snapshotExecutionPlan();
        if (plan == null || plan.steps().isEmpty()) {
            return false;
        }
        ExecutionPlanStep wsStep = plan.steps().stream()
                .filter(step -> TutorPlanModels.TARGET_WORKSPACE_FILE.equals(step.targetGroup())
                        && (TutorPlanModels.STATUS_PENDING.equals(step.status())
                        || TutorPlanModels.STATUS_RUNNING.equals(step.status())))
                .findFirst()
                .orElse(null);
        if (wsStep == null) {
            return false;
        }
        var detectedOpt = WorkspaceArtifactIntent.detect(
                request == null ? "" : request.effectiveQuestion(),
                reqCtx.entities()
        );
        String filename = detectedOpt.map(WorkspaceArtifactIntent::filename).orElse(DEFAULT_PLAN_ARCHIVE_FILENAME);
        String extension = detectedOpt.map(WorkspaceArtifactIntent::extension).orElse(".md");
        String summary = detectedOpt.isPresent()
                ? "规划收敛自动归档学习产物「" + filename + "」"
                : "规划收敛自动归档学习规划文档";
        String normalized = WorkspaceArtifactIntent.normalizeArtifactContent(cleaned, extension);
        if (normalized.isBlank()) {
            return false;
        }
        try {
            WorkspaceWriteResult result = workspaceFileService.writeFile(
                    reqCtx.userId(), reqCtx.rawSessionId(), filename, normalized, summary);
            reqCtx.markWorkspaceWriteCalled();
            reqCtx.recordWorkspaceFileSummary(result.file().filename(), result.file().summary());
            reqCtx.addOrUpdateStep(new AgentTraceStep(
                    "plan-auto-archive-" + wsStep.stepId(),
                    "tool",
                    "TutorCoordinator",
                    WorkspaceFileTools.TOOL_WRITE_FILE,
                    "completed",
                    "success",
                    "已自动归档学习产物「" + result.file().filename() + "」（v" + result.file().revision() + "）",
                    0L
            ));
            reqCtx.emitTrace("workspace_file_updated", result.sseEvent().toSseMap());
            reqCtx.transitionPlanStep(
                    wsStep.stepId(),
                    TutorPlanModels.STATUS_COMPLETED,
                    0L,
                    "已自动归档正文至工作区「" + result.file().filename() + "」（v" + result.file().revision() + "）"
            );
            return true;
        } catch (RuntimeException ex) {
            log.warn("Plan workspace auto-archive skipped (user={}, session={}, file={}): {}",
                    reqCtx.userId(), reqCtx.rawSessionId(), filename, ex.getMessage());
            return false;
        }
    }

    public GatheringResult executePlanGatheringSync(
            AnswerRequest request,
            IntentRouteDecision route,
            StudentRequestContext reqCtx,
            List<PythonTriple> initialTriples,
            Supplier<ReActAgent> learnerAgentSupplier,
            Supplier<ReActAgent> graphAgentSupplier
    ) {
        Duration timeout = reqCtx != null ? reqCtx.remainingTimeout() : properties.getFanout().getBranchTimeout().plusSeconds(8);
        return executePlanGatheringAsync(request, route, reqCtx, initialTriples, learnerAgentSupplier, graphAgentSupplier)
                .block(timeout);
    }

    public String buildCoordinatorPromptSuffix(StudentRequestContext reqCtx, FanoutExecutionResult fanoutRes) {
        ExecutionPlanView plan = reqCtx == null ? null : reqCtx.snapshotExecutionPlan();
        if (plan == null && fanoutRes == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder();
        if (fanoutRes != null && fanoutRes.combinedBrief() != null && !fanoutRes.combinedBrief().isBlank()) {
            sb.append("\n\n").append(fanoutRes.combinedBrief());
        }
        if (plan != null && !plan.steps().isEmpty()) {
            sb.append("\n\n【多步学习执行计划（").append(plan.strategy()).append("）】\n");
            for (ExecutionPlanStep step : plan.steps()) {
                sb.append(step.order()).append(". [").append(step.status()).append("] ")
                        .append(step.title()).append("（目标域=").append(step.targetGroup()).append("）");
                if (step.objective() != null && !step.objective().isBlank() && !TutorPlanModels.STATUS_COMPLETED.equals(step.status())) {
                    sb.append("：").append(step.objective());
                }
                sb.append("\n");
            }
            sb.append("请基于已完成的前置查证结论继续执行尚未完成的必要步骤（如需要生成工作区学习文档或待确认闭环提案，请仅在当前允许的工具范围内调用相应工具），最后结合真实图谱证据给出结构化回复。");
        }
        return sb.toString();
    }

    private PlanDraft buildPlanDraft(
            AnswerRequest request,
            IntentRouteDecision route,
            StudentRequestContext reqCtx,
            int maxSteps
    ) {
        Set<ToolGroup> groups = route.activeToolGroups() == null ? Set.of() : route.activeToolGroups();
        boolean hasWorkspace = groups.contains(ToolGroup.WORKSPACE_FILE);
        boolean hasHitl = groups.contains(ToolGroup.HITL_WRITE);
        boolean hasLearner = groups.contains(ToolGroup.LEARNER_CONTEXT);
        boolean hasGraph = groups.contains(ToolGroup.GRAPH_EVIDENCE);

        // Template A: DIAGNOSIS + DOC（确定性高速模板，零额外 LLM 调用）
        if (!route.planExplicitlyRequested() && route.parallelFanout() && hasWorkspace && !hasHitl) {
            return templateDiagnosisAndDoc();
        }
        // Template B: DIAGNOSIS + HITL（确定性高速模板，零额外 LLM 调用）
        if (!route.planExplicitlyRequested() && hasHitl && !hasWorkspace && (hasLearner || route.parallelFanout())) {
            return templateDiagnosisAndHitl(route.parallelFanout(), hasLearner);
        }

        // 显式 /plan 或复杂复合目标可尝试 LLM JSON 规划，超时或解析失败时无缝回退至确定性模板
        if (shouldTryLlmPlanner(route, reqCtx)) {
            PlanDraft llmDraft = tryGenerateWithLlm(request, route, maxSteps);
            if (llmDraft != null) {
                return llmDraft;
            }
        }

        // 回退确定性模板
        if (route.parallelFanout() && hasWorkspace && !hasHitl) {
            return templateDiagnosisAndDoc();
        }
        if (hasHitl && !hasWorkspace && (hasLearner || route.parallelFanout())) {
            return templateDiagnosisAndHitl(route.parallelFanout(), hasLearner);
        }
        return templateFullPlan(route, hasWorkspace, hasHitl, hasLearner, hasGraph, maxSteps);
    }

    private boolean shouldTryLlmPlanner(IntentRouteDecision route, StudentRequestContext reqCtx) {
        AgentScopeProperties.Planner cfg = properties.getPlanner();
        if (!cfg.isLlmPlannerEnabled() || llmPlanner == null) {
            return false;
        }
        if (reqCtx != null && reqCtx.remainingTimeout().compareTo(cfg.getPlannerTimeout().plusSeconds(3)) <= 0) {
            return false;
        }
        return route.planExplicitlyRequested()
                || route.intent() == TutorIntent.LOCAL_FILE_INSPECT
                || (route.activeToolGroups() != null
                && route.activeToolGroups().contains(ToolGroup.WORKSPACE_FILE)
                && route.activeToolGroups().contains(ToolGroup.HITL_WRITE));
    }

    private PlanDraft tryGenerateWithLlm(AnswerRequest request, IntentRouteDecision route, int maxSteps) {
        AgentScopeProperties.Planner cfg = properties.getPlanner();
        try {
            String groupsDesc = route.activeToolGroups() == null
                    ? ""
                    : String.join(",", route.activeToolGroups().stream().map(Enum::name).toList());
            String userPrompt = "学生目标：" + summarizeGoal(request)
                    + "\n路由意图：" + route.intent().name()
                    + "\n允许工具域：" + groupsDesc
                    + "\n是否支持并行双查：" + route.parallelFanout()
                    + "\n步骤上限：" + maxSteps;
            String raw = llmPlanner.generatePlanJson(
                    LLM_PLANNER_SYSTEM_PROMPT,
                    userPrompt,
                    cfg.getPlannerTimeout(),
                    cfg.getPlannerMaxTokens()
            );
            JsonNode root = AgentJsonHelper.parseModelJson(objectMapper, raw);
            if (root == null || !root.isObject() || !root.has("steps") || !root.get("steps").isArray()) {
                return null;
            }
            Set<ToolGroup> allowedGroups = route.activeToolGroups() == null ? Set.of() : route.activeToolGroups();
            List<ExecutionPlanStep> parsedSteps = new ArrayList<>();
            Set<String> seenTargets = new LinkedHashSet<>();
            for (JsonNode item : root.get("steps")) {
                if (item == null || !item.isObject()) {
                    continue;
                }
                String rawTarget = AgentJsonHelper.cleanText(item.get("targetGroup")).toUpperCase(Locale.ROOT);
                if (!VALID_TARGETS.contains(rawTarget) || TutorPlanModels.TARGET_SYNTHESIZE.equals(rawTarget)) {
                    continue;
                }
                String mappedTarget = mapTargetToAllowed(rawTarget, allowedGroups, route.parallelFanout());
                if (mappedTarget == null || !seenTargets.add(mappedTarget)) {
                    continue;
                }
                String title = AgentJsonHelper.truncate(AgentJsonHelper.cleanText(item.get("title")), 28);
                if (title.isBlank()) {
                    title = defaultTitleForTarget(mappedTarget);
                }
                String objective = AgentJsonHelper.truncate(AgentJsonHelper.cleanText(item.get("objective")), 100);
                parsedSteps.add(new ExecutionPlanStep(
                        "step-" + (parsedSteps.size() + 1),
                        parsedSteps.size() + 1,
                        title,
                        mappedTarget,
                        objective,
                        TutorPlanModels.STATUS_PENDING,
                        null,
                        null
                ));
                if (parsedSteps.size() >= maxSteps - 1) {
                    break;
                }
            }
            if (parsedSteps.isEmpty()) {
                return null;
            }
            if (allowedGroups.contains(ToolGroup.WORKSPACE_FILE)
                    && !seenTargets.contains(TutorPlanModels.TARGET_WORKSPACE_FILE)
                    && parsedSteps.size() < maxSteps - 1
                    && WorkspaceArtifactIntent.detect(request == null ? "" : request.effectiveQuestion(), List.of()).isPresent()) {
                parsedSteps.add(new ExecutionPlanStep(
                        "step-" + (parsedSteps.size() + 1),
                        parsedSteps.size() + 1,
                        defaultTitleForTarget(TutorPlanModels.TARGET_WORKSPACE_FILE),
                        TutorPlanModels.TARGET_WORKSPACE_FILE,
                        "基于前述查证结论生成并写入工作区学习产物",
                        TutorPlanModels.STATUS_PENDING,
                        null,
                        null
                ));
                seenTargets.add(TutorPlanModels.TARGET_WORKSPACE_FILE);
            }
            parsedSteps.add(new ExecutionPlanStep(
                    "step-" + (parsedSteps.size() + 1),
                    parsedSteps.size() + 1,
                    "综合诊断结论与后续建议",
                    TutorPlanModels.TARGET_SYNTHESIZE,
                    "结合前述查证与产物输出最终教学讲解",
                    TutorPlanModels.STATUS_PENDING,
                    null,
                    null
            ));
            String strategy = AgentJsonHelper.truncate(AgentJsonHelper.cleanText(root.get("strategy")), 32);
            if (strategy.isBlank()) {
                strategy = "LLM_PLANNED";
            }
            return new PlanDraft(strategy, "LLM", parsedSteps);
        } catch (RuntimeException ex) {
            log.debug("LLM planner fell back cleanly: {}", ex.getMessage());
            return null;
        }
    }

    private PlanDraft templateDiagnosisAndDoc() {
        List<ExecutionPlanStep> steps = List.of(
                new ExecutionPlanStep(
                        "step-1", 1, "并行核查学情画像与图谱先修证据", TutorPlanModels.TARGET_FANOUT_DUAL,
                        "并行读取个人薄弱点掌握度/错题高频因，并检索课程知识图谱先修路径与微课",
                        TutorPlanModels.STATUS_PENDING, null, null
                ),
                new ExecutionPlanStep(
                        "step-2", 2, "生成结构化复习讲义并写入沙箱工作区", TutorPlanModels.TARGET_WORKSPACE_FILE,
                        "基于学情短板与真实图谱证据生成结构化学习文档，写入当前会话工作区",
                        TutorPlanModels.STATUS_PENDING, null, null
                ),
                new ExecutionPlanStep(
                        "step-3", 3, "整合诊断结论与学习路径建议", TutorPlanModels.TARGET_SYNTHESIZE,
                        "汇总学情依据、图谱引用与工作区文档要点，输出最终学习指引",
                        TutorPlanModels.STATUS_PENDING, null, null
                )
        );
        return new PlanDraft("PARALLEL_FANOUT_PLUS_DOC", "RULE", steps);
    }

    private PlanDraft templateDiagnosisAndHitl(boolean parallelFanout, boolean hasLearner) {
        String firstTarget = parallelFanout
                ? TutorPlanModels.TARGET_FANOUT_DUAL
                : (hasLearner ? TutorPlanModels.TARGET_LEARNER_CONTEXT : TutorPlanModels.TARGET_GRAPH_EVIDENCE);
        String firstTitle = parallelFanout
                ? "并行核查薄弱点学情与课程图谱"
                : (hasLearner ? "读取个人薄弱点、错题与计划" : "检索课程图谱与先修路径证据");
        List<ExecutionPlanStep> steps = List.of(
                new ExecutionPlanStep(
                        "step-1", 1, firstTitle, firstTarget,
                        "采集薄弱知识点与真实图谱依据，定位可沉淀的复习行动",
                        TutorPlanModels.STATUS_PENDING, null, null
                ),
                new ExecutionPlanStep(
                        "step-2", 2, "起草待人工确认的学习闭环提案", TutorPlanModels.TARGET_HITL_WRITE,
                        "调用写提案工具生成个人笔记、闪卡或复习计划草案等待学生确认",
                        TutorPlanModels.STATUS_PENDING, null, null
                ),
                new ExecutionPlanStep(
                        "step-3", 3, "汇总诊断说明与审批引导", TutorPlanModels.TARGET_SYNTHESIZE,
                        "说明推荐行动理由并提示学生核对确认卡片",
                        TutorPlanModels.STATUS_PENDING, null, null
                )
        );
        return new PlanDraft("DIAGNOSIS_PLUS_HITL", "RULE", steps);
    }

    private PlanDraft templateFullPlan(
            IntentRouteDecision route,
            boolean hasWorkspace,
            boolean hasHitl,
            boolean hasLearner,
            boolean hasGraph,
            int maxSteps
    ) {
        List<ExecutionPlanStep> steps = new ArrayList<>();
        if (route.parallelFanout()) {
            steps.add(new ExecutionPlanStep(
                    "step-1", 1, "并行诊断学情薄弱点与图谱路径", TutorPlanModels.TARGET_FANOUT_DUAL,
                    "同步采集学情画像与知识图谱结构，识别优先补齐节点",
                    TutorPlanModels.STATUS_PENDING, null, null
            ));
        } else {
            if (hasLearner) {
                steps.add(new ExecutionPlanStep(
                        "step-1", 1, "读取个人掌握度、错题与复习进度", TutorPlanModels.TARGET_LEARNER_CONTEXT,
                        "盘点当前课程认知掌握度与错题短板",
                        TutorPlanModels.STATUS_PENDING, null, null
                ));
            }
            if (hasGraph && steps.size() < maxSteps - 1) {
                steps.add(new ExecutionPlanStep(
                        "step-" + (steps.size() + 1), steps.size() + 1,
                        "核查知识图谱先修依赖与微课证据", TutorPlanModels.TARGET_GRAPH_EVIDENCE,
                        "检索关联概念三元组与微课定位信息",
                        TutorPlanModels.STATUS_PENDING, null, null
                ));
            }
        }
        if (hasWorkspace && steps.size() < maxSteps - 1) {
            steps.add(new ExecutionPlanStep(
                    "step-" + (steps.size() + 1), steps.size() + 1,
                    route.intent() == TutorIntent.LOCAL_FILE_INSPECT ? "对照生成本机文件修订补丁与说明" : "生成或修订工作区学习产物",
                    TutorPlanModels.TARGET_WORKSPACE_FILE,
                    "产出或局部更新结构化学习材料并保留 Diff 对比",
                    TutorPlanModels.STATUS_PENDING, null, null
            ));
        }
        if (hasHitl && steps.size() < maxSteps - 1) {
            steps.add(new ExecutionPlanStep(
                    "step-" + (steps.size() + 1), steps.size() + 1,
                    "起草待确认笔记/闪卡/计划提案", TutorPlanModels.TARGET_HITL_WRITE,
                    "构建人工审批学习闭环提案供学生一键确认",
                    TutorPlanModels.STATUS_PENDING, null, null
            ));
        }
        if (steps.isEmpty()) {
            steps.add(new ExecutionPlanStep(
                    "step-1", 1, "检索课程知识图谱关联证据", TutorPlanModels.TARGET_GRAPH_EVIDENCE,
                    "核对概念关系并收集引文证据",
                    TutorPlanModels.STATUS_PENDING, null, null
            ));
        }
        steps.add(new ExecutionPlanStep(
                "step-" + (steps.size() + 1), steps.size() + 1,
                "综合输出分步学习结论与下一步建议", TutorPlanModels.TARGET_SYNTHESIZE,
                "整合前述步骤结果，给出清晰可执行的教学答复",
                TutorPlanModels.STATUS_PENDING, null, null
        ));
        return new PlanDraft("FULL_PLAN", "RULE", steps);
    }

    private String mapTargetToAllowed(String rawTarget, Set<ToolGroup> allowedGroups, boolean parallelFanout) {
        return switch (rawTarget) {
            case TutorPlanModels.TARGET_FANOUT_DUAL -> {
                if (parallelFanout
                        && allowedGroups.contains(ToolGroup.LEARNER_CONTEXT)
                        && allowedGroups.contains(ToolGroup.GRAPH_EVIDENCE)) {
                    yield TutorPlanModels.TARGET_FANOUT_DUAL;
                }
                if (allowedGroups.contains(ToolGroup.LEARNER_CONTEXT)) {
                    yield TutorPlanModels.TARGET_LEARNER_CONTEXT;
                }
                yield allowedGroups.contains(ToolGroup.GRAPH_EVIDENCE) ? TutorPlanModels.TARGET_GRAPH_EVIDENCE : null;
            }
            case TutorPlanModels.TARGET_LEARNER_CONTEXT ->
                    allowedGroups.contains(ToolGroup.LEARNER_CONTEXT) ? TutorPlanModels.TARGET_LEARNER_CONTEXT : null;
            case TutorPlanModels.TARGET_GRAPH_EVIDENCE ->
                    allowedGroups.contains(ToolGroup.GRAPH_EVIDENCE) ? TutorPlanModels.TARGET_GRAPH_EVIDENCE : null;
            case TutorPlanModels.TARGET_WORKSPACE_FILE ->
                    allowedGroups.contains(ToolGroup.WORKSPACE_FILE) ? TutorPlanModels.TARGET_WORKSPACE_FILE : null;
            case TutorPlanModels.TARGET_HITL_WRITE ->
                    allowedGroups.contains(ToolGroup.HITL_WRITE) ? TutorPlanModels.TARGET_HITL_WRITE : null;
            default -> null;
        };
    }

    private static String defaultTitleForTarget(String target) {
        return switch (target) {
            case TutorPlanModels.TARGET_FANOUT_DUAL -> "并行核查学情与图谱证据";
            case TutorPlanModels.TARGET_LEARNER_CONTEXT -> "诊断个人学情与薄弱点";
            case TutorPlanModels.TARGET_GRAPH_EVIDENCE -> "检索图谱先修路径与证据";
            case TutorPlanModels.TARGET_WORKSPACE_FILE -> "生成或修订学习文档";
            case TutorPlanModels.TARGET_HITL_WRITE -> "起草待确认学习闭环提案";
            default -> "整合结论与学习建议";
        };
    }

    private static List<ExecutionPlanStep> normalizeStepOrder(List<ExecutionPlanStep> rawSteps, int maxSteps) {
        if (rawSteps == null || rawSteps.isEmpty()) {
            return List.of();
        }
        int limit = Math.min(rawSteps.size(), maxSteps);
        List<ExecutionPlanStep> result = new ArrayList<>(limit);
        for (int i = 0; i < limit; i++) {
            ExecutionPlanStep src = rawSteps.get(i);
            // 若裁剪到最后一位，保证为 SYNTHESIZE 收尾步骤
            if (i == limit - 1 && !TutorPlanModels.TARGET_SYNTHESIZE.equals(src.targetGroup()) && limit < rawSteps.size()) {
                src = rawSteps.get(rawSteps.size() - 1);
            }
            result.add(new ExecutionPlanStep(
                    "step-" + (i + 1),
                    i + 1,
                    src.title(),
                    src.targetGroup(),
                    src.objective(),
                    TutorPlanModels.STATUS_PENDING,
                    null,
                    null
            ));
        }
        return List.copyOf(result);
    }

    private static String summarizeGoal(AnswerRequest request) {
        if (request == null) {
            return "学习辅导规划";
        }
        String q = request.effectiveQuestion();
        if (q == null || q.isBlank()) {
            return request.hasLocalFiles() ? "对照本机学习文档开展图谱审阅与修订" : "多步学习规划执行";
        }
        String clean = q.replaceAll("\\s+", " ").trim();
        return AgentJsonHelper.truncate(clean, 80);
    }
}
