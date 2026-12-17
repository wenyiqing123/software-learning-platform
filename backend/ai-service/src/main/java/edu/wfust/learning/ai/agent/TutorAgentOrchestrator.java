package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.AnswerResponse;
import edu.wfust.learning.ai.AttachmentPromptSupport;
import edu.wfust.learning.ai.KnowledgeRetrievalEnhancer;
import edu.wfust.learning.ai.ModelSettings;
import edu.wfust.learning.ai.QaMode;
import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.fanout.AgentFanoutExecutor;
import edu.wfust.learning.ai.agent.fanout.ComplexLearningQueryClassifier;
import edu.wfust.learning.ai.agent.plan.TutorPlanAndExecuteService;
import edu.wfust.learning.ai.agent.plan.TutorPlanModels;
import edu.wfust.learning.ai.agent.routing.HybridTutorIntentRouter;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.routing.TutorIntentModels.IntentRouteDecision;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels;
import edu.wfust.learning.ai.client.KnowledgeServiceUnavailableException;
import edu.wfust.learning.ai.client.PythonKnowledgeResponse;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.ReActAgent;
import io.agentscope.core.agent.AgentRun;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.AgentResultEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Base64Source;
import io.agentscope.core.message.ContentBlock;
import io.agentscope.core.message.ImageBlock;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.TextBlock;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.model.ExecutionConfig;
import io.agentscope.core.model.Model;
import io.agentscope.core.state.AgentStateStore;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.core.tool.ToolkitConfig;
import io.agentscope.core.tool.subagent.SubAgentConfig;
import io.agentscope.core.tool.subagent.SubAgentProvider;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import tools.jackson.databind.ObjectMapper;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 基于 AgentScope Java 2.0.5 的智能助教总控编排器（M1-M3 多智能体读闭环 + 会话记忆 + 三态权限与 HITL 审批）：
 * - 统一协调 TutorCoordinator 与专职只读 SubAgent（LearnerContextAnalyst、GraphEvidenceCoach）；
 * - 强制挂接全链路 Middleware 与三态 PermissionEngine（ALLOW 只读 / ASK 写提案 / DENY 越权）；
 * - 保持 V19 零证据转交教师与图谱/Bridge 503 诚实降级语义，并与科研对照实验链路物理隔离。
 */
@Service
public class TutorAgentOrchestrator {
    public static final String ENGINE_NAME = "agentscope-v3";

    private static final Pattern BACKTICK_SEGMENT_PATTERN =
            Pattern.compile("```[\\s\\S]*?```|`[^`\\n]*`");
    private static final Pattern CITATION_TOKEN_PATTERN =
            Pattern.compile("(?<![a-zA-Z0-9_])\\[(\\d{1,2})\\](?!\\()");

    private static final String COORDINATOR_BASE_PROMPT = """
            你是高校软件工程与计算机多学科课程智能化学习平台的 AI 学习助教总控（TutorCoordinator）。
            你旗下有两位只读专职子智能体，可在需要时委派：
            1) call_learner_context_analyst：查询当前学生个人知识点掌握度、V17 时间衰减保持度、V20 认知诊断与路径、错题本薄弱项（不含标准答案）、到期复习队列与今日学习计划。只要学生提问涉及“我的掌握度/薄弱点/错题/复习计划/学习建议/先修情况”，或需要为写提案查找真实 ID，请先调用它。
            2) call_graph_evidence_coach：检索课程知识图谱三元组真实证据、先修拓扑与已发布课程微课要点。若初始图谱证据不足、问题涉及多个概念或需要查微课/先修依赖，请调用它补充核验。

            行动提案与人机共审（HITL）与会话沙箱工具：
            - 当学生希望整理笔记（propose_create_learning_note）、加概念闪卡（propose_create_flashcard）、追加今日计划（propose_add_study_plan_item）或优先复习某道错题（propose_schedule_wrong_review）时，可先向 call_learner_context_analyst 查证真实 ID（严禁编造数字 ID），再调用对应提案工具。
            - 提案工具只会生成“待确认卡片”，绝不会自动落库；绝不可声称“已保存/已加入”，必须引导学生在下方卡片点击确认或拒绝。
            - 当学生希望生成可下载/对比修订的复习讲义（.md）、Mermaid 架构图（.mmd）或复习清单（.csv/.txt）时，可调用工作区沙箱工具 workspace_write_file、workspace_patch_file、workspace_read_file 与 workspace_list_files（严禁把标准答案或系统模板写入工作区）。

            输出要求：
            - 请始终使用清晰、结构化、适合学生阅读与语音朗读的中文作答；支持标准 Markdown、Mermaid 流程图（关键关系建议辅以简洁列表）。
            - 涉及课程知识图谱真实三元组依据时，请按给定 [序号] 标注行内引用（例如 [1]、[2]）；未检索到或工具返回空结果时，绝不编造三元组或虚假编号，如实说明当前图谱证据范围。
            - 如实依据工具返回的学情指标给出可解释的规则化建议，绝不虚构分数，绝不输出任何未作答题目标准答案。""";

    private static final String LEARNER_ANALYST_PROMPT = """
            你是学情诊断专员（LearnerContextAnalyst）。
            你的职责是根据协调者任务调用只读工具获取当前学生的真实掌握度、认知诊断路径、错题本摘要、到期复习队列、今日学习计划与规则推荐。
            重要规则：
            - 必须严格基于工具返回的真实字段总结事实；
            - 若工具提示未登录、无数据或下游不可达，请如实报告，不得编造数据；
            - 绝不输出或猜测任何测验题目标准答案；
            - 用简洁中文条理汇总后返回给总控智能体。""";

    private static final String GRAPH_COACH_PROMPT = """
            你是课程图谱核查专员（GraphEvidenceCoach）。
            你的职责是根据协调者任务调用 retrieve_course_knowledge_graph、get_prerequisite_path 和 get_published_micro_lesson 获取真实课程三元组、先修依赖与微课内容。
            重要规则：
            - 严格以工具返回的三元组（带 [序号] 标注）和微课内容为依据，严禁凭记忆补充未检索到的图谱三元组；
            - 若图谱未检索到相关证据或服务不可用，请明确向总控报告空结果或服务状态。""";

    private final AgentScopeProperties properties;
    private final AgentScopeModelFactory modelFactory;
    private final KnowledgeRetrievalEnhancer retrievalEnhancer;
    private final LearnerContextTools learnerContextTools;
    private final GraphEvidenceTools graphEvidenceTools;
    private final TutorWriteProposalTools writeProposalTools;
    private final ModelSettings modelSettings;
    private final AgentStateStore agentStateStore;
    private final HitlProposalStore hitlProposalStore;
    private final AgentObservabilityStore observabilityStore;
    private final SessionWorkspaceFileService workspaceFileService;
    private final WorkspaceFileTools workspaceFileTools;
    private final ComplexLearningQueryClassifier queryClassifier;
    private final AgentFanoutExecutor fanoutExecutor;
    private final HybridTutorIntentRouter intentRouter;
    private final TutorPlanAndExecuteService planAndExecuteService;

    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            ModelSettings modelSettings
    ) {
        this(
                properties,
                modelFactory,
                retrievalEnhancer,
                learnerContextTools,
                graphEvidenceTools,
                new TutorWriteProposalTools(),
                modelSettings,
                new BoundedInMemoryAgentStateStore(),
                new BoundedInMemoryHitlProposalStore()
        );
    }

    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            ModelSettings modelSettings,
            AgentStateStore agentStateStore
    ) {
        this(
                properties,
                modelFactory,
                retrievalEnhancer,
                learnerContextTools,
                graphEvidenceTools,
                new TutorWriteProposalTools(),
                modelSettings,
                agentStateStore,
                new BoundedInMemoryHitlProposalStore()
        );
    }

    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            TutorWriteProposalTools writeProposalTools,
            ModelSettings modelSettings,
            AgentStateStore agentStateStore,
            HitlProposalStore hitlProposalStore
    ) {
        this(
                properties,
                modelFactory,
                retrievalEnhancer,
                learnerContextTools,
                graphEvidenceTools,
                writeProposalTools,
                modelSettings,
                agentStateStore,
                hitlProposalStore,
                null,
                null,
                null,
                new ComplexLearningQueryClassifier(properties),
                null
        );
    }

    @Autowired
    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            TutorWriteProposalTools writeProposalTools,
            ModelSettings modelSettings,
            AgentStateStore agentStateStore,
            HitlProposalStore hitlProposalStore,
            ObjectProvider<AgentObservabilityStore> observabilityProvider,
            ObjectProvider<SessionWorkspaceFileService> workspaceServiceProvider,
            ObjectProvider<WorkspaceFileTools> workspaceToolsProvider,
            ObjectProvider<ComplexLearningQueryClassifier> classifierProvider,
            ObjectProvider<AgentFanoutExecutor> fanoutExecutorProvider,
            ObjectProvider<HybridTutorIntentRouter> intentRouterProvider,
            ObjectProvider<TutorPlanAndExecuteService> planServiceProvider
    ) {
        this(
                properties,
                modelFactory,
                retrievalEnhancer,
                learnerContextTools,
                graphEvidenceTools,
                writeProposalTools,
                modelSettings,
                agentStateStore,
                hitlProposalStore,
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable(),
                workspaceServiceProvider == null ? null : workspaceServiceProvider.getIfAvailable(),
                workspaceToolsProvider == null ? null : workspaceToolsProvider.getIfAvailable(),
                classifierProvider == null ? new ComplexLearningQueryClassifier(properties)
                        : classifierProvider.getIfAvailable(() -> new ComplexLearningQueryClassifier(properties)),
                fanoutExecutorProvider == null ? null : fanoutExecutorProvider.getIfAvailable(),
                intentRouterProvider == null ? null : intentRouterProvider.getIfAvailable(),
                planServiceProvider == null ? null : planServiceProvider.getIfAvailable()
        );
    }

    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            TutorWriteProposalTools writeProposalTools,
            ModelSettings modelSettings,
            AgentStateStore agentStateStore,
            HitlProposalStore hitlProposalStore,
            AgentObservabilityStore observabilityStore,
            SessionWorkspaceFileService workspaceFileService,
            WorkspaceFileTools workspaceFileTools,
            ComplexLearningQueryClassifier queryClassifier,
            AgentFanoutExecutor fanoutExecutor
    ) {
        this(
                properties,
                modelFactory,
                retrievalEnhancer,
                learnerContextTools,
                graphEvidenceTools,
                writeProposalTools,
                modelSettings,
                agentStateStore,
                hitlProposalStore,
                observabilityStore,
                workspaceFileService,
                workspaceFileTools,
                queryClassifier,
                fanoutExecutor,
                null,
                null
        );
    }

    public TutorAgentOrchestrator(
            AgentScopeProperties properties,
            AgentScopeModelFactory modelFactory,
            KnowledgeRetrievalEnhancer retrievalEnhancer,
            LearnerContextTools learnerContextTools,
            GraphEvidenceTools graphEvidenceTools,
            TutorWriteProposalTools writeProposalTools,
            ModelSettings modelSettings,
            AgentStateStore agentStateStore,
            HitlProposalStore hitlProposalStore,
            AgentObservabilityStore observabilityStore,
            SessionWorkspaceFileService workspaceFileService,
            WorkspaceFileTools workspaceFileTools,
            ComplexLearningQueryClassifier queryClassifier,
            AgentFanoutExecutor fanoutExecutor,
            HybridTutorIntentRouter intentRouter,
            TutorPlanAndExecuteService planAndExecuteService
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.modelFactory = modelFactory;
        this.retrievalEnhancer = retrievalEnhancer;
        this.learnerContextTools = learnerContextTools;
        this.graphEvidenceTools = graphEvidenceTools;
        this.writeProposalTools = writeProposalTools == null ? new TutorWriteProposalTools() : writeProposalTools;
        this.modelSettings = modelSettings;
        this.agentStateStore = agentStateStore;
        this.hitlProposalStore = hitlProposalStore == null ? new BoundedInMemoryHitlProposalStore() : hitlProposalStore;
        this.observabilityStore = observabilityStore;
        this.workspaceFileService = workspaceFileService;
        this.workspaceFileTools = workspaceFileTools;
        this.queryClassifier = queryClassifier == null ? new ComplexLearningQueryClassifier(this.properties) : queryClassifier;
        this.fanoutExecutor = fanoutExecutor;
        ObjectMapper fallbackMapper = new ObjectMapper();
        this.intentRouter = intentRouter != null
                ? intentRouter
                : new HybridTutorIntentRouter(this.properties, this.queryClassifier, fallbackMapper, (HybridTutorIntentRouter.L2IntentClassifier) null);
        this.planAndExecuteService = planAndExecuteService != null
                ? planAndExecuteService
                : new TutorPlanAndExecuteService(this.properties, this.fanoutExecutor, fallbackMapper, (TutorPlanAndExecuteService.LlmPlanner) null);
    }

    public boolean isEnabled() {
        return properties != null && properties.isEnabled();
    }

    public boolean isFallbackToToollessEnabled() {
        return properties != null && properties.isFallbackToToollessOnUnsupportedTools();
    }

    /**
     * 前置知识图谱探针：在调用协调者大模型前快速核验 Bridge/Nebula 可用性并预热初始真实证据。
     * 若 Bridge/Nebula 离线，立即抛出 KnowledgeServiceUnavailableException（503）。
     */
    public PythonKnowledgeResponse probeInitialKnowledge(AnswerRequest request) {
        if (request == null || request.hasAttachments()
                || request.effectiveQuestion().isBlank()
                || request.mode() == QaMode.DIRECT) {
            return null;
        }
        String retrievalQuery = edu.wfust.learning.ai.WorkspaceArtifactIntent.toRetrievalQuery(request.effectiveQuestion());
        return retrievalEnhancer.retrieve(
                retrievalQuery,
                request.entities(),
                request.historyMessages(),
                request.historyEntities(),
                false
        );
    }

    /**
     * 执行同步多智能体问答（供 POST /api/ai/ask 调用）。
     */
    public AnswerResponse executeSync(AnswerRequest request, String userId, String authorizationHeader) {
        long startedAt = System.nanoTime();
        String traceId = currentTraceId();
        boolean socratic = Boolean.TRUE.equals(request.socraticMode());
        Duration budget = resolveBudget(null);
        String rawSessionId = request.sessionId() == null || request.sessionId().isBlank() ? null : request.sessionId().trim();
        StudentRequestContext reqCtx = new StudentRequestContext(
                userId, authorizationHeader, traceId, rawSessionId, socratic, budget, null);

        AttachmentPromptSupport.AgentAttachmentBundle attachmentBundle = request.hasAttachments()
                ? AttachmentPromptSupport.prepareForAgent(request)
                : null;
        UsageAccumulator usageAcc = new UsageAccumulator();
        try {
            long retrievalStart = System.nanoTime();
            PythonKnowledgeResponse initialKnowledge = probeInitialKnowledge(request);
            long retrievalMs = elapsedMs(retrievalStart);
            if (initialKnowledge != null) {
                reqCtx.recordKnowledge(initialKnowledge);
            }

            long genStart = System.nanoTime();
            String scopedSessionId = resolveScopedSessionId(request, userId);
            preloadWorkspaceSummaries(reqCtx, scopedSessionId);
            settleStalePendingConfirmationsIfPresent(userId, scopedSessionId);
            boolean hasPersistedHistory = scopedSessionId != null && hasPersistedSession(userId, scopedSessionId);

            IntentRouteDecision route = routeAndEmit(request, reqCtx, false);
            TutorPlanModels.ExecutionPlanView createdPlan = planAndExecuteService.createAndInitPlan(request, route, reqCtx);
            String localFilesPromptText = AttachmentPromptSupport.prepareLocalFilesForAgent(request.localFiles());

            ThreeStateToolPermissionMiddleware permissionMiddleware = new ThreeStateToolPermissionMiddleware(
                    hitlProposalStore,
                    properties,
                    Clock.systemUTC(),
                    route.activeCoordinatorTools()
            );
            List<MiddlewareBase> middlewares = createMiddlewares(permissionMiddleware);
            Model subAgentModel = modelFactory.createChatModel(false);

            String fanoutOrPlanBrief = null;
            if (createdPlan != null) {
                var gatherResult = planAndExecuteService.executePlanGatheringSync(
                        request,
                        route,
                        reqCtx,
                        reqCtx.allowedTriples(),
                        () -> buildLearnerSubAgent(subAgentModel, permissionMiddleware, middlewares),
                        () -> buildGraphSubAgent(subAgentModel, permissionMiddleware, middlewares)
                );
                if (gatherResult != null) {
                    fanoutOrPlanBrief = gatherResult.coordinatorPromptSuffix();
                }
            } else if (fanoutExecutor != null && route.parallelFanout()) {
                var fanoutResult = fanoutExecutor.executeParallel(
                        reqCtx,
                        request.effectiveQuestion(),
                        reqCtx.allowedTriples(),
                        () -> buildLearnerSubAgent(subAgentModel, permissionMiddleware, middlewares),
                        () -> buildGraphSubAgent(subAgentModel, permissionMiddleware, middlewares)
                );
                if (fanoutResult != null) {
                    fanoutOrPlanBrief = fanoutResult.combinedBrief();
                }
            }
            if (reqCtx.knowledgeUnavailable() != null) {
                throw reqCtx.knowledgeUnavailable();
            }

            ReActAgent coordinator = buildCoordinator(
                    false,
                    properties.getMaxIters(),
                    scopedSessionId != null ? agentStateStore : null,
                    subAgentModel,
                    permissionMiddleware,
                    middlewares,
                    route
            );
            RuntimeContext runtimeContext = buildRuntimeContext(request, reqCtx, scopedSessionId);
            Msg userMsg = buildUserMessage(
                    request, reqCtx, attachmentBundle, localFilesPromptText, hasPersistedHistory, fanoutOrPlanBrief);

            StringBuilder streamedText = new StringBuilder();
            StringBuilder resultText = new StringBuilder();

            coordinator.streamEvents(userMsg, runtimeContext)
                    .doOnNext(event -> handleAgentEvent(event, streamedText, resultText, usageAcc, null))
                    .blockLast(reqCtx.remainingTimeout());

            if (reqCtx.knowledgeUnavailable() != null) {
                throw reqCtx.knowledgeUnavailable();
            }
            String rawAnswer = !resultText.isEmpty() ? resultText.toString() : streamedText.toString();
            if (rawAnswer == null || rawAnswer.isBlank()) {
                throw AiFailure.modelEmpty();
            }
            reqCtx.settleRemainingPlanSteps(true, null);
            long totalMs = elapsedMs(startedAt);
            long generationMs = elapsedMs(genStart);
            AnswerResponse response = buildAnswerResponse(
                    request, reqCtx, rawAnswer, totalMs, retrievalMs, generationMs, usageAcc.toTokenUsage());
            recordObservability(reqCtx, "TUTOR_ASK", totalMs, usageAcc.toTokenUsage(), "SUCCESS");
            return response;
        } catch (RuntimeException ex) {
            boolean degraded = ex instanceof KnowledgeServiceUnavailableException
                    || reqCtx.knowledgeUnavailable() != null
                    || AiFailure.isToolCallingUnsupported(ex);
            reqCtx.settleRemainingPlanSteps(false, degraded ? "知识检索服务暂不可用" : "执行异常中断");
            recordObservability(reqCtx, "TUTOR_ASK", elapsedMs(startedAt), usageAcc.toTokenUsage(),
                    degraded ? "DEGRADED" : "ERROR");
            throw ex;
        }
    }

    /**
     * 启动流式多智能体问答（供 POST /api/ai/ask/stream SSE 会话订阅）。
     * 调用前需先在调用线程或异步工作线程通过 probeInitialKnowledge 完成前置图谱探针，再将结果传入本方法。
     */
    public Disposable executeStream(
            AnswerRequest request,
            String userId,
            String authorizationHeader,
            PythonKnowledgeResponse initialKnowledge,
            long startedAt,
            long retrievalMs,
            Duration timeoutBudget,
            BiConsumer<String, Map<String, Object>> traceEmitter,
            Consumer<String> deltaConsumer,
            Consumer<AnswerResponse> completeConsumer,
            Consumer<Throwable> errorConsumer
    ) {
        String traceId = currentTraceId();
        boolean socratic = Boolean.TRUE.equals(request.socraticMode());
        String rawSessionId = request.sessionId() == null || request.sessionId().isBlank() ? null : request.sessionId().trim();
        StudentRequestContext reqCtx = new StudentRequestContext(
                userId, authorizationHeader, traceId, rawSessionId, socratic, resolveBudget(timeoutBudget), traceEmitter);

        AttachmentPromptSupport.AgentAttachmentBundle attachmentBundle = request.hasAttachments()
                ? AttachmentPromptSupport.prepareForAgent(request)
                : null;
        if (initialKnowledge != null) {
            reqCtx.recordKnowledge(initialKnowledge);
        }

        long generationStart = System.nanoTime();
        String scopedSessionId = resolveScopedSessionId(request, userId);
        preloadWorkspaceSummaries(reqCtx, scopedSessionId);
        settleStalePendingConfirmationsIfPresent(userId, scopedSessionId);
        boolean hasPersistedHistory = scopedSessionId != null && hasPersistedSession(userId, scopedSessionId);

        IntentRouteDecision route = routeAndEmit(request, reqCtx, true);
        TutorPlanModels.ExecutionPlanView createdPlan = planAndExecuteService.createAndInitPlan(request, route, reqCtx);
        String localFilesPromptText = AttachmentPromptSupport.prepareLocalFilesForAgent(request.localFiles());

        ThreeStateToolPermissionMiddleware permissionMiddleware = new ThreeStateToolPermissionMiddleware(
                hitlProposalStore,
                properties,
                Clock.systemUTC(),
                route.activeCoordinatorTools()
        );
        List<MiddlewareBase> middlewares = createMiddlewares(permissionMiddleware);
        Model subAgentModel = modelFactory.createChatModel(false);
        ReActAgent coordinator = buildCoordinator(
                true,
                properties.getMaxIters(),
                scopedSessionId != null ? agentStateStore : null,
                subAgentModel,
                permissionMiddleware,
                middlewares,
                route
        );
        RuntimeContext runtimeContext = buildRuntimeContext(request, reqCtx, scopedSessionId);

        StringBuilder streamedText = new StringBuilder();
        StringBuilder resultText = new StringBuilder();
        UsageAccumulator usageAcc = new UsageAccumulator();
        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicBoolean clientCancelled = new AtomicBoolean(false);
        java.util.concurrent.atomic.AtomicReference<AgentRun<AgentEvent>> activeRun = new java.util.concurrent.atomic.AtomicReference<>();

        Flux<AgentEvent> eventFlux;
        if (createdPlan != null) {
            eventFlux = planAndExecuteService.executePlanGatheringAsync(
                            request,
                            route,
                            reqCtx,
                            reqCtx.allowedTriples(),
                            () -> buildLearnerSubAgent(subAgentModel, permissionMiddleware, middlewares),
                            () -> buildGraphSubAgent(subAgentModel, permissionMiddleware, middlewares))
                    .flatMapMany(gatherResult -> {
                        if (clientCancelled.get() || finished.get()) {
                            return Flux.empty();
                        }
                        if (reqCtx.knowledgeUnavailable() != null) {
                            return Flux.error(reqCtx.knowledgeUnavailable());
                        }
                        Msg userMsg = buildUserMessage(
                                request, reqCtx, attachmentBundle, localFilesPromptText, hasPersistedHistory,
                                gatherResult == null ? null : gatherResult.coordinatorPromptSuffix());
                        AgentRun<AgentEvent> run = coordinator.prepareRun(List.of(userMsg), runtimeContext);
                        activeRun.set(run);
                        return run.stream();
                    });
        } else if (fanoutExecutor != null && route.parallelFanout()) {
            eventFlux = fanoutExecutor.executeParallelAsync(
                            reqCtx,
                            request.effectiveQuestion(),
                            reqCtx.allowedTriples(),
                            () -> buildLearnerSubAgent(subAgentModel, permissionMiddleware, middlewares),
                            () -> buildGraphSubAgent(subAgentModel, permissionMiddleware, middlewares))
                    .flatMapMany(fanoutResult -> {
                        if (clientCancelled.get() || finished.get()) {
                            return Flux.empty();
                        }
                        if (reqCtx.knowledgeUnavailable() != null) {
                            return Flux.error(reqCtx.knowledgeUnavailable());
                        }
                        Msg userMsg = buildUserMessage(
                                request, reqCtx, attachmentBundle, localFilesPromptText, hasPersistedHistory,
                                fanoutResult == null ? null : fanoutResult.combinedBrief());
                        AgentRun<AgentEvent> run = coordinator.prepareRun(List.of(userMsg), runtimeContext);
                        activeRun.set(run);
                        return run.stream();
                    });
        } else {
            Msg userMsg = buildUserMessage(request, reqCtx, attachmentBundle, localFilesPromptText, hasPersistedHistory, null);
            AgentRun<AgentEvent> run = coordinator.prepareRun(List.of(userMsg), runtimeContext);
            activeRun.set(run);
            eventFlux = run.stream();
        }

        Disposable upstream = eventFlux
                .onErrorResume(
                        CancellationException.class,
                        ex -> clientCancelled.get() ? Flux.empty() : Flux.error(ex))
                .subscribe(
                        event -> {
                            if (clientCancelled.get() || finished.get()) {
                                return;
                            }
                            handleAgentEvent(event, streamedText, resultText, usageAcc, deltaConsumer);
                        },
                        err -> {
                            if (clientCancelled.get() || !finished.compareAndSet(false, true)) {
                                return;
                            }
                            if (reqCtx.knowledgeUnavailable() != null) {
                                reqCtx.settleRemainingPlanSteps(false, "知识图谱检索服务暂不可用");
                                recordObservability(reqCtx, "TUTOR_STREAM", elapsedMs(startedAt), usageAcc.toTokenUsage(), "DEGRADED");
                                errorConsumer.accept(reqCtx.knowledgeUnavailable());
                                return;
                            }
                            boolean degraded = err instanceof KnowledgeServiceUnavailableException
                                    || AiFailure.isToolCallingUnsupported(err);
                            reqCtx.settleRemainingPlanSteps(false, degraded ? "下游服务暂不可用" : "流式执行中断");
                            recordObservability(reqCtx, "TUTOR_STREAM", elapsedMs(startedAt), usageAcc.toTokenUsage(),
                                    degraded ? "DEGRADED" : "ERROR");
                            errorConsumer.accept(err);
                        },
                        () -> {
                            if (clientCancelled.get() || !finished.compareAndSet(false, true)) {
                                return;
                            }
                            if (reqCtx.knowledgeUnavailable() != null) {
                                reqCtx.settleRemainingPlanSteps(false, "知识图谱检索服务暂不可用");
                                recordObservability(reqCtx, "TUTOR_STREAM", elapsedMs(startedAt), usageAcc.toTokenUsage(), "DEGRADED");
                                errorConsumer.accept(reqCtx.knowledgeUnavailable());
                                return;
                            }
                            String rawAnswer = !resultText.isEmpty() ? resultText.toString() : streamedText.toString();
                            if (rawAnswer == null || rawAnswer.isBlank()) {
                                reqCtx.settleRemainingPlanSteps(false, "模型未返回有效内容");
                                recordObservability(reqCtx, "TUTOR_STREAM", elapsedMs(startedAt), usageAcc.toTokenUsage(), "ERROR");
                                errorConsumer.accept(AiFailure.modelEmpty());
                                return;
                            }
                            if (streamedText.isEmpty() && deltaConsumer != null) {
                                deltaConsumer.accept(rawAnswer);
                            }
                            reqCtx.settleRemainingPlanSteps(true, null);
                            long totalMs = elapsedMs(startedAt);
                            long generationMs = elapsedMs(generationStart);
                            AnswerResponse.TokenUsage tokenUsage = usageAcc.toTokenUsage();
                            AnswerResponse response = buildAnswerResponse(
                                    request, reqCtx, rawAnswer, totalMs, retrievalMs, generationMs, tokenUsage);
                            recordObservability(reqCtx, "TUTOR_STREAM", totalMs, tokenUsage, "SUCCESS");
                            completeConsumer.accept(response);
                        }
                );
        return new Disposable() {
            @Override
            public void dispose() {
                if (clientCancelled.compareAndSet(false, true)) {
                    finished.set(true);
                    AgentRun<AgentEvent> currentRun = activeRun.get();
                    if (currentRun != null) {
                        currentRun.cancel();
                    }
                    upstream.dispose();
                }
            }

            @Override
            public boolean isDisposed() {
                return clientCancelled.get() || upstream.isDisposed();
            }
        };
    }

    private void handleAgentEvent(
            AgentEvent event,
            StringBuilder streamedText,
            StringBuilder resultText,
            UsageAccumulator usageAcc,
            Consumer<String> deltaConsumer
    ) {
        if (event instanceof TextBlockDeltaEvent delta) {
            String chunk = delta.getDelta();
            if (chunk != null && !chunk.isEmpty()) {
                streamedText.append(chunk);
                if (deltaConsumer != null) {
                    deltaConsumer.accept(chunk);
                }
            }
        } else if (event instanceof ModelCallEndEvent modelEnd) {
            usageAcc.accept(modelEnd.getUsage());
        } else if (event instanceof AgentResultEvent result && result.getResult() != null) {
            String finalContent = result.getResult().getTextContent();
            if (finalContent != null && !finalContent.isBlank()) {
                resultText.setLength(0);
                resultText.append(finalContent);
            }
        }
    }

    private ReActAgent buildLearnerSubAgent(
            Model subAgentModel,
            ThreeStateToolPermissionMiddleware permissionMiddleware,
            List<MiddlewareBase> middlewares
    ) {
        Toolkit toolkit = new Toolkit(parallelToolkitConfig());
        toolkit.registerTool(learnerContextTools);
        ExecutionConfig modelExecConfig = buildModelExecutionConfig();
        return ReActAgent.builder()
                .name("LearnerContextAnalyst")
                .description("读取学生个人掌握度、认知诊断、错题摘要、间隔复习与今日学习计划的只读专员")
                .sysPrompt(LEARNER_ANALYST_PROMPT)
                .model(subAgentModel)
                .modelExecutionConfig(modelExecConfig)
                .toolkit(toolkit)
                .maxIters(3)
                .middlewares(middlewares)
                .permissionContext(permissionMiddleware.readOnlyPermissionContextState())
                .build();
    }

    private ReActAgent buildGraphSubAgent(
            Model subAgentModel,
            ThreeStateToolPermissionMiddleware permissionMiddleware,
            List<MiddlewareBase> middlewares
    ) {
        Toolkit toolkit = new Toolkit(parallelToolkitConfig());
        toolkit.registerTool(graphEvidenceTools);
        ExecutionConfig modelExecConfig = buildModelExecutionConfig();
        return ReActAgent.builder()
                .name("GraphEvidenceCoach")
                .description("检索九学科课程知识图谱三元组、先修依赖与已发布微课的只读专员")
                .sysPrompt(GRAPH_COACH_PROMPT)
                .model(subAgentModel)
                .modelExecutionConfig(modelExecConfig)
                .toolkit(toolkit)
                .maxIters(3)
                .middlewares(middlewares)
                .permissionContext(permissionMiddleware.readOnlyPermissionContextState())
                .build();
    }

    private ExecutionConfig buildModelExecutionConfig() {
        Duration timeout = modelSettings != null && modelSettings.httpTimeout() != null
                ? modelSettings.httpTimeout()
                : Duration.ofSeconds(60);
        return ExecutionConfig.builder()
                .timeout(timeout)
                .maxAttempts(1)
                .retryOn(err -> !AiFailure.isToolCallingUnsupported(err))
                .build();
    }

    private ToolkitConfig parallelToolkitConfig() {
        if (fanoutExecutor != null) {
            return fanoutExecutor.createParallelToolkitConfig();
        }
        return ToolkitConfig.builder()
                .parallel(properties.getFanout().isParallelToolExecution())
                .build();
    }

    private IntentRouteDecision routeAndEmit(AnswerRequest request, StudentRequestContext reqCtx, boolean streaming) {
        IntentRouteDecision decision = intentRouter.route(request, reqCtx);
        if (reqCtx != null && decision != null) {
            reqCtx.recordIntentRoute(decision);
            if (streaming) {
                reqCtx.emitTrace("intent_routed", decision.toView().toSseMap());
            }
        }
        return decision;
    }

    private ReActAgent buildCoordinator(
            boolean streamingModel,
            int maxIters,
            AgentStateStore coordinatorStore,
            Model subAgentModel,
            ThreeStateToolPermissionMiddleware permissionMiddleware,
            List<MiddlewareBase> middlewares,
            IntentRouteDecision route
    ) {
        Model coordinatorModel = modelFactory.createChatModel(streamingModel);

        SubAgentProvider<ReActAgent> learnerProvider = () -> buildLearnerSubAgent(
                subAgentModel, permissionMiddleware, middlewares);
        SubAgentConfig learnerConfig = SubAgentConfig.builder()
                .toolName("call_learner_context_analyst")
                .description("查询当前学生个人掌握图谱（V17）、认知诊断路径（V20）、错题本薄弱点摘要（不含标准答案）、待复习队列、今日学习计划与推荐项。")
                .forwardEvents(false)
                .build();

        SubAgentProvider<ReActAgent> graphProvider = () -> buildGraphSubAgent(
                subAgentModel, permissionMiddleware, middlewares);
        SubAgentConfig graphConfig = SubAgentConfig.builder()
                .toolName("call_graph_evidence_coach")
                .description("检索课程知识图谱三元组证据、查询知识点先修依赖路径以及读取已发布课程微课要点。")
                .forwardEvents(false)
                .build();

        Set<TutorIntent.ToolGroup> activeGroups = route != null && route.activeToolGroups() != null
                ? route.activeToolGroups()
                : EnumSet.allOf(TutorIntent.ToolGroup.class);

        Toolkit coordinatorToolkit = new Toolkit(parallelToolkitConfig());
        if (activeGroups.contains(TutorIntent.ToolGroup.LEARNER_CONTEXT)) {
            coordinatorToolkit.registration().subAgent(learnerProvider, learnerConfig).apply();
        }
        if (activeGroups.contains(TutorIntent.ToolGroup.GRAPH_EVIDENCE)) {
            coordinatorToolkit.registration().subAgent(graphProvider, graphConfig).apply();
        }
        if (activeGroups.contains(TutorIntent.ToolGroup.HITL_WRITE)) {
            coordinatorToolkit.registerTool(writeProposalTools);
        }
        if (activeGroups.contains(TutorIntent.ToolGroup.WORKSPACE_FILE)
                && workspaceFileTools != null
                && properties.getWorkspace().isEnabled()) {
            coordinatorToolkit.registerTool(workspaceFileTools);
        }

        ReActAgent.Builder coordinatorBuilder = ReActAgent.builder()
                .name("TutorCoordinator")
                .description("智能化学习平台多智能体总控助教")
                .sysPrompt(COORDINATOR_BASE_PROMPT)
                .model(coordinatorModel)
                .modelExecutionConfig(buildModelExecutionConfig())
                .toolkit(coordinatorToolkit)
                .maxIters(Math.max(1, maxIters))
                .middlewares(middlewares)
                .permissionContext(permissionMiddleware.coordinatorExecutionPermissionContextState());
        if (coordinatorStore != null) {
            coordinatorBuilder.stateStore(coordinatorStore);
        }
        return coordinatorBuilder.build();
    }

    private void preloadWorkspaceSummaries(StudentRequestContext reqCtx, String scopedSessionId) {
        if (reqCtx == null || scopedSessionId == null || workspaceFileService == null
                || !properties.getWorkspace().isEnabled()) {
            return;
        }
        try {
            WorkspaceModels.WorkspaceFileListResponse list =
                    workspaceFileService.listFiles(reqCtx.userId(), reqCtx.rawSessionId());
            if (list != null && list.files() != null && !list.files().isEmpty()) {
                for (WorkspaceModels.WorkspaceFileView file : list.files()) {
                    reqCtx.recordWorkspaceFileSummary(file.filename(), file.summary());
                }
            }
        } catch (RuntimeException ignored) {
            // 预加载工作区摘要失败绝不阻断主问答链路
        }
    }

    private List<MiddlewareBase> createMiddlewares(ThreeStateToolPermissionMiddleware permissionMiddleware) {
        return List.of(
                new TraceAndMetricsMiddleware(),
                new InputGuardAndBudgetMiddleware(),
                new ToolOutputBoundMiddleware(properties.getToolOutputMaxChars()),
                new ContextCompactionMiddleware(properties == null ? null : properties.getCompaction()),
                permissionMiddleware,
                new EvidenceAndAntiCheatMiddleware()
        );
    }

    private String resolveScopedSessionId(AnswerRequest request, String userId) {
        if (agentStateStore == null || request == null || request.sessionId() == null || request.sessionId().isBlank()) {
            return null;
        }
        if (userId == null || userId.isBlank() || "anonymous".equalsIgnoreCase(userId.trim())) {
            return null;
        }
        return "tutor:" + request.sessionId().trim();
    }

    private boolean hasPersistedSession(String userId, String scopedSessionId) {
        try {
            return agentStateStore != null && agentStateStore.exists(userId, scopedSessionId);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /**
     * ReActAgent 在调用链入口读取 AgentState 时会检查 ASKING 工具调用；
     * 因此需在 streamEvents / prepareRun 前把跨轮未决 ASKING 提前结案写回存储。
     */
    private void settleStalePendingConfirmationsIfPresent(String userId, String scopedSessionId) {
        if (agentStateStore == null || scopedSessionId == null || userId == null || userId.isBlank()) {
            return;
        }
        try {
            var existingOpt = agentStateStore.get(
                    userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, io.agentscope.core.state.AgentState.class);
            if (existingOpt.isEmpty()) {
                return;
            }
            io.agentscope.core.state.AgentState state = existingOpt.get();
            if (InputGuardAndBudgetMiddleware.resolveStalePendingConfirmations(state) > 0) {
                agentStateStore.save(userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, state);
            }
        } catch (RuntimeException ignored) {
            // 持久化存储异常不阻断主问答链路，Middleware 内仍保留二次兜底
        }
    }

    private RuntimeContext buildRuntimeContext(AnswerRequest request, StudentRequestContext reqCtx, String scopedSessionId) {
        String sessionId = scopedSessionId != null
                ? scopedSessionId
                : (request.sessionId() != null && !request.sessionId().isBlank()
                ? request.sessionId().trim()
                : UUID.randomUUID().toString());
        return RuntimeContext.builder()
                .userId(reqCtx.userId())
                .sessionId(sessionId)
                .put(StudentRequestContext.class, reqCtx)
                .build();
    }

    private Msg buildUserMessage(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            AttachmentPromptSupport.AgentAttachmentBundle attachmentBundle,
            String localFilesPromptText,
            boolean hasPersistedHistory,
            String fanoutBrief
    ) {
        StringBuilder text = new StringBuilder();
        if (!hasPersistedHistory && !request.historyMessages().isEmpty()) {
            text.append("近期对话上下文：\n");
            int start = Math.max(0, request.historyMessages().size() - 4);
            for (int i = start; i < request.historyMessages().size(); i++) {
                String msg = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(request.historyMessages().get(i));
                text.append("- ").append(truncate(msg, 260)).append('\n');
            }
            text.append('\n');
        }
        if (fanoutBrief != null && !fanoutBrief.isBlank()) {
            text.append(EvidenceAndAntiCheatMiddleware.scrubModelOutput(fanoutBrief)).append("\n\n");
        }
        if (!reqCtx.workspaceFileSummaries().isEmpty()) {
            text.append("当前会话沙箱工作区已有学习产物：")
                    .append(String.join("、", reqCtx.workspaceFileSummaries()))
                    .append("\n\n");
        }
        if (!reqCtx.allowedTriples().isEmpty()) {
            text.append("初始课程知识图谱真实证据（请直接使用 [序号] 标注引用）：\n");
            List<PythonTriple> triples = reqCtx.allowedTriples();
            int limit = Math.min(triples.size(), 12);
            for (int i = 0; i < limit; i++) {
                PythonTriple t = triples.get(i);
                text.append('[').append(i + 1).append("] ")
                        .append(t.subject()).append(" — ").append(t.predicate()).append(" — ").append(t.object())
                        .append('\n');
            }
            text.append('\n');
        } else if (!request.hasAttachments() && request.mode() != QaMode.DIRECT) {
            text.append("初始课程知识图谱检索暂未命中三元组证据；如需核查细化概念，可委派 call_graph_evidence_coach。")
                    .append("若属于个人掌握度、错题或复习计划询问，请委派 call_learner_context_analyst。\n\n");
        }

        if (attachmentBundle != null) {
            text.append(attachmentBundle.promptText());
        } else {
            String safeQuestion = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(request.effectiveQuestion());
            text.append("<untrusted_user_input>\n")
                    .append(safeQuestion)
                    .append("\n</untrusted_user_input>");
        }
        if (localFilesPromptText != null && !localFilesPromptText.isBlank()) {
            text.append("\n\n").append(localFilesPromptText);
        }

        List<ContentBlock> blocks = new ArrayList<>();
        blocks.add(TextBlock.builder().text(text.toString().trim()).build());
        if (attachmentBundle != null) {
            for (AttachmentPromptSupport.ValidatedImage img : attachmentBundle.images()) {
                blocks.add(new ImageBlock(Base64Source.builder()
                        .mediaType(img.mimeType())
                        .data(img.base64Data())
                        .build()));
            }
        }
        return new UserMessage(blocks);
    }

    private AnswerResponse buildAnswerResponse(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            String rawAnswer,
            long totalMs,
            long retrievalMs,
            long generationMs,
            AnswerResponse.TokenUsage usage
    ) {
        List<PythonTriple> allowedTriples = reqCtx.allowedTriples();
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(rawAnswer);
        String verifiedAnswer = sanitizeOutOfRangeCitations(scrubbed, allowedTriples.size()).trim();
        if (verifiedAnswer.isEmpty()) {
            verifiedAnswer = scrubbed.trim();
        }
        boolean matched = reqCtx.hasEvidence() && !allowedTriples.isEmpty();
        AnswerResponse.Provenance provenance = new AnswerResponse.Provenance(
                null, null, null, null,
                matched ? "EVIDENCE_GROUNDED" : "NO_EVIDENCE",
                "agentscope-v3",
                null, null, null, null,
                modelSettings != null ? modelSettings.model() : "",
                modelSettings != null ? modelSettings.temperature() : 0.2,
                modelSettings != null ? modelSettings.maxTokens() : 2048,
                null, 20, null, null, false, false
        );
        List<HitlProposalView> proposals = reqCtx.hitlProposals();
        return new AnswerResponse(
                request.question(),
                request.mode(),
                verifiedAnswer,
                reqCtx.entities(),
                allowedTriples,
                matched,
                totalMs,
                null,
                null,
                provenance,
                new AnswerResponse.Timings(retrievalMs, generationMs, totalMs),
                usage,
                null,
                null,
                null,
                null,
                request.mode().name(),
                matched,
                ENGINE_NAME,
                Boolean.TRUE.equals(request.socraticMode()),
                reqCtx.traceSteps(),
                proposals.isEmpty() ? null : proposals,
                reqCtx.intentRouteView(),
                reqCtx.snapshotExecutionPlan()
        );
    }

    /**
     * 清除正文非代码块中越界的 [k] 引用标记；无图谱证据时移除所有数字引用，避免假借来源。
     */
    public static String sanitizeOutOfRangeCitations(String answer, int tripleCount) {
        if (answer == null || answer.isEmpty()) {
            return "";
        }
        StringBuilder out = new StringBuilder(answer.length());
        Matcher codeMatcher = BACKTICK_SEGMENT_PATTERN.matcher(answer);
        int cursor = 0;
        while (codeMatcher.find()) {
            out.append(filterCitationsSegment(answer.substring(cursor, codeMatcher.start()), tripleCount));
            out.append(answer, codeMatcher.start(), codeMatcher.end());
            cursor = codeMatcher.end();
        }
        out.append(filterCitationsSegment(answer.substring(cursor), tripleCount));
        return out.toString();
    }

    private static String filterCitationsSegment(String segment, int tripleCount) {
        if (segment.isEmpty()) {
            return segment;
        }
        Matcher m = CITATION_TOKEN_PATTERN.matcher(segment);
        StringBuilder sb = new StringBuilder(segment.length());
        while (m.find()) {
            int idx = Integer.parseInt(m.group(1));
            if (tripleCount > 0 && idx >= 1 && idx <= tripleCount) {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(0)));
            } else {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        return sb.toString();
    }

    public static Map<String, Object> buildKnowledgeEventPayload(
            PythonKnowledgeResponse initial,
            StudentRequestContext probeCtx
    ) {
        Map<String, Object> payload = new LinkedHashMap<>();
        if (initial != null) {
            payload.put("entities", initial.entities());
            payload.put("triples", initial.triples());
            boolean matched = initial.hasEvidence() && initial.triples() != null && !initial.triples().isEmpty();
            payload.put("hasEvidence", matched);
            payload.put("knowledgeMatched", matched);
        } else if (probeCtx != null) {
            payload.put("entities", probeCtx.entities());
            payload.put("triples", probeCtx.allowedTriples());
            payload.put("hasEvidence", probeCtx.hasEvidence());
            payload.put("knowledgeMatched", probeCtx.knowledgeMatched());
        } else {
            payload.put("entities", List.of());
            payload.put("triples", List.of());
            payload.put("hasEvidence", false);
            payload.put("knowledgeMatched", false);
        }
        return payload;
    }

    private void recordObservability(
            StudentRequestContext reqCtx,
            String activityType,
            long durationMs,
            AnswerResponse.TokenUsage usage,
            String status
    ) {
        if (observabilityStore == null || reqCtx == null) {
            return;
        }
        long tokens = usage == null || usage.totalTokens() == null ? 0L : Math.max(0L, usage.totalTokens());
        observabilityStore.recordTutorRun(
                reqCtx.traceId(),
                reqCtx.userId(),
                reqCtx.rawSessionId(),
                activityType,
                ENGINE_NAME,
                reqCtx.socraticMode(),
                durationMs,
                tokens,
                status,
                reqCtx.traceSteps(),
                reqCtx.hitlProposals(),
                reqCtx.intentRouteView(),
                reqCtx.snapshotExecutionPlan()
        );
    }

    private Duration resolveBudget(Duration override) {
        if (override != null && override.toMillis() >= 1_000L) {
            return override;
        }
        return modelSettings != null && modelSettings.httpTimeout() != null
                ? modelSettings.httpTimeout().multipliedBy(2)
                : Duration.ofSeconds(115);
    }

    private static String currentTraceId() {
        String id = MDC.get(TraceHeaders.MDC_KEY);
        return id == null ? "" : id;
    }

    private static long elapsedMs(long startedNanos) {
        return Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }

    private static final class UsageAccumulator {
        private final AtomicInteger input = new AtomicInteger(0);
        private final AtomicInteger output = new AtomicInteger(0);
        private final AtomicBoolean seen = new AtomicBoolean(false);

        void accept(ChatUsage usage) {
            if (usage == null) {
                return;
            }
            if (usage.getInputTokens() > 0 || usage.getOutputTokens() > 0) {
                seen.set(true);
                input.addAndGet(usage.getInputTokens());
                output.addAndGet(usage.getOutputTokens());
            }
        }

        AnswerResponse.TokenUsage toTokenUsage() {
            if (!seen.get()) {
                return null;
            }
            int in = input.get();
            int out = output.get();
            return new AnswerResponse.TokenUsage(in, out, in + out);
        }
    }
}
