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
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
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
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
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
            - 当学生希望创建、读取、改写、替换、精简或局部修订工作区文件或已引用的本机文件（支持 .md / .mmd / .csv / .txt 后缀，涵盖学习讲义、架构图、复习清单以及按要求修改/替换的任意笔记或文本内容）时，均属于明确授权操作，请直接调用 workspace_write_file、workspace_patch_file、workspace_read_file 与 workspace_list_files 执行（严禁把标准答案或系统模板写入工作区；对本机文件改写后需写入工作区，并提示学生在右侧「学习产物工作区」点击「对比并写入本机」确认落盘）。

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

    private static final String HITL_ACTION_TAIL_DIRECTIVE =
            "[系统操作指引 · 单跳 HITL 提案] 本轮已预拉取学生真实学情与计划上下文，并仅挂载 4 个待确认写提案工具"
                    + "（propose_add_study_plan_item / propose_create_learning_note / propose_create_flashcard / propose_schedule_wrong_review）。"
                    + "严禁用纯文本或 Markdown 引用块模拟“待确认卡片”。请直接从上文预拉取的真实数据中选择最匹配的正整数 ID"
                    + "（追加计划时若错题本为空请用 task_type=\"READING\" 或 \"PRACTICE\" 并填 knowledge_point_id=上文knowledgePointId 或 target_id=上文targetId/sectionId，勿用 \"REVIEW\"；"
                    + "笔记/闪卡填 knowledge_point_id 或 section_id；错题复习填 wrong_question_id；严禁编造不存在的 ID），"
                    + "立即调用对应 propose_* 工具生成系统待确认卡片。若上文确实无任何可用正整数 ID，再如实说明原因。";

    private static final String HITL_ZERO_PROPOSAL_RETRY_PROMPT =
            "【纠偏指令】上一轮未调用任何提案工具。严禁用纯文本或 Markdown 模拟“待确认卡片”。"
                    + "请立即从上文预拉取的真实学情/计划数据中选取一个有效正整数 ID"
                    + "（knowledge_point_id / section_id / target_id / wrong_question_id），"
                    + "立刻调用最匹配的 propose_* 工具（如 propose_add_study_plan_item、"
                    + "propose_create_learning_note、propose_create_flashcard 或 propose_schedule_wrong_review）"
                    + "生成系统待确认卡片。若上文确实没有任何可用正整数 ID，仅用一句话如实说明并结束。";

    private static final String SOCRATIC_TAIL_CONSTRAINT =
            "[本轮回复硬约束 · 苏格拉底引导]\n"
                    + "- 禁止直接给出完整答案或终局结论；\n"
                    + "- 禁止输出“学习产物工作区”标题、Markdown 文件模板或 ``` 代码块，本轮仅用纯中文对话回复；\n"
                    + "- 忽略前序对话中生成讲义或文件的排版风格；\n"
                    + "- 全文严格控制在 250 字以内，先用 1 句话点出思考切入点，最后必须以 1~2 个启发式反问（以“？”结尾）收束。";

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
            boolean oneHopHitl = isOneHopHitlTurn(reqCtx) && createdPlan == null;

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
            } else if (oneHopHitl) {
                fanoutOrPlanBrief = prefetchActionLearnerContext(reqCtx);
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

            AgentStateStore effectiveStore = scopedSessionId != null
                    ? agentStateStore
                    : (oneHopHitl ? new BoundedInMemoryAgentStateStore() : null);
            String runtimeSessionId = resolveRuntimeSessionId(request, scopedSessionId);

            ReActAgent coordinator = buildCoordinator(
                    false,
                    properties.getMaxIters(),
                    effectiveStore,
                    subAgentModel,
                    permissionMiddleware,
                    middlewares,
                    route
            );
            RuntimeContext runtimeContext = buildRuntimeContext(reqCtx, runtimeSessionId);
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
            String attempt1Backup = !resultText.isEmpty() ? resultText.toString() : streamedText.toString();
            if (shouldRetryOneHopHitl(oneHopHitl, reqCtx)) {
                streamedText.setLength(0);
                resultText.setLength(0);
                long retryStart = System.nanoTime();
                AgentTraceStep retryRunning = new AgentTraceStep(
                        "hitl-retry-1", "agent", "TutorCoordinator", null,
                        "retrying", "running", "首轮未触发提案工具，正在执行单次纠偏重试", null);
                reqCtx.addOrUpdateStep(retryRunning);
                reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryRunning, reqCtx.traceId()));
                try {
                    ReActAgent retryCoordinator = buildCoordinator(
                            false,
                            properties.getMaxIters(),
                            effectiveStore,
                            subAgentModel,
                            permissionMiddleware,
                            middlewares,
                            route
                    );
                    RuntimeContext retryRuntimeCtx = buildRuntimeContext(reqCtx, runtimeSessionId);
                    Msg retryMsg = new UserMessage(List.of(TextBlock.builder().text(HITL_ZERO_PROPOSAL_RETRY_PROMPT).build()));
                    retryCoordinator.streamEvents(retryMsg, retryRuntimeCtx)
                            .doOnNext(event -> handleAgentEvent(event, streamedText, resultText, usageAcc, null))
                            .blockLast(reqCtx.remainingTimeout());
                    AgentTraceStep retryDone = new AgentTraceStep(
                            "hitl-retry-1", "agent", "TutorCoordinator", null,
                            "completed", "success", "单次纠偏重试已完成", elapsedMs(retryStart));
                    reqCtx.addOrUpdateStep(retryDone);
                    reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryDone, reqCtx.traceId()));
                } catch (RuntimeException retryEx) {
                    if (retryEx instanceof KnowledgeServiceUnavailableException
                            || reqCtx.knowledgeUnavailable() != null
                            || AiFailure.isToolCallingUnsupported(retryEx)) {
                        throw retryEx;
                    }
                    AgentTraceStep retryDegraded = new AgentTraceStep(
                            "hitl-retry-1", "agent", "TutorCoordinator", null,
                            "skipped", "degraded", "纠偏重试异常，已保留首轮回复", elapsedMs(retryStart));
                    reqCtx.addOrUpdateStep(retryDegraded);
                    reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryDegraded, reqCtx.traceId()));
                    if (!attempt1Backup.isBlank() && resultText.isEmpty() && streamedText.isEmpty()) {
                        resultText.append(attempt1Backup);
                    }
                }
            }
            if (reqCtx.knowledgeUnavailable() != null) {
                throw reqCtx.knowledgeUnavailable();
            }
            String rawAnswer = !resultText.isEmpty() ? resultText.toString() : streamedText.toString();
            if ((rawAnswer == null || rawAnswer.isBlank()) && !attempt1Backup.isBlank()) {
                rawAnswer = attempt1Backup;
            }
            if (rawAnswer == null || rawAnswer.isBlank()) {
                throw AiFailure.modelEmpty();
            }
            String verifiedAnswer = normalizeAndVerifyAnswer(rawAnswer, reqCtx);
            planAndExecuteService.archiveWorkspaceStepIfNeeded(request, reqCtx, workspaceFileService, verifiedAnswer);
            reqCtx.settleRemainingPlanSteps(true, null);
            long totalMs = elapsedMs(startedAt);
            long generationMs = elapsedMs(genStart);
            AnswerResponse response = buildAnswerResponseWithVerified(
                    request, reqCtx, verifiedAnswer, totalMs, retrievalMs, generationMs, usageAcc.toTokenUsage());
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
        boolean oneHopHitl = isOneHopHitlTurn(reqCtx) && createdPlan == null;

        ThreeStateToolPermissionMiddleware permissionMiddleware = new ThreeStateToolPermissionMiddleware(
                hitlProposalStore,
                properties,
                Clock.systemUTC(),
                route.activeCoordinatorTools()
        );
        List<MiddlewareBase> middlewares = createMiddlewares(permissionMiddleware);
        Model subAgentModel = modelFactory.createChatModel(false);
        AgentStateStore effectiveStore = scopedSessionId != null
                ? agentStateStore
                : (oneHopHitl ? new BoundedInMemoryAgentStateStore() : null);
        String runtimeSessionId = resolveRuntimeSessionId(request, scopedSessionId);
        ReActAgent coordinator = buildCoordinator(
                true,
                properties.getMaxIters(),
                effectiveStore,
                subAgentModel,
                permissionMiddleware,
                middlewares,
                route
        );
        RuntimeContext runtimeContext = buildRuntimeContext(reqCtx, runtimeSessionId);

        StringBuilder streamedText = new StringBuilder();
        StringBuilder resultText = new StringBuilder();
        UsageAccumulator usageAcc = new UsageAccumulator();
        AtomicBoolean finished = new AtomicBoolean(false);
        AtomicBoolean clientCancelled = new AtomicBoolean(false);
        AtomicBoolean emitDeltasLive = new AtomicBoolean(!oneHopHitl);
        AtomicBoolean anyDeltaForwarded = new AtomicBoolean(false);
        Consumer<String> gatedDeltaConsumer = deltaConsumer == null
                ? null
                : chunk -> {
                    if (emitDeltasLive.get() && chunk != null && !chunk.isEmpty()) {
                        anyDeltaForwarded.set(true);
                        deltaConsumer.accept(chunk);
                    }
                };
        AtomicReference<AgentRun<AgentEvent>> activeRun = new AtomicReference<>();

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
        } else if (oneHopHitl) {
            eventFlux = Mono.fromCallable(() -> prefetchActionLearnerContext(reqCtx))
                    .subscribeOn(Schedulers.boundedElastic())
                    .flatMapMany(prefetchBrief -> {
                        if (clientCancelled.get() || finished.get()) {
                            return Flux.empty();
                        }
                        Msg userMsg = buildUserMessage(
                                request, reqCtx, attachmentBundle, localFilesPromptText, hasPersistedHistory, prefetchBrief);
                        AgentRun<AgentEvent> run = coordinator.prepareRun(List.of(userMsg), runtimeContext);
                        activeRun.set(run);
                        AtomicReference<String> attempt1BackupRef = new AtomicReference<>("");
                        return run.stream()
                                .concatWith(Flux.defer(() -> {
                                    if (clientCancelled.get() || finished.get() || !shouldRetryOneHopHitl(true, reqCtx)) {
                                        return Flux.empty();
                                    }
                                    String backup = !resultText.isEmpty() ? resultText.toString() : streamedText.toString();
                                    attempt1BackupRef.set(backup);
                                    streamedText.setLength(0);
                                    resultText.setLength(0);
                                    emitDeltasLive.set(true);
                                    long retryStart = System.nanoTime();
                                    AgentTraceStep retryRunning = new AgentTraceStep(
                                            "hitl-retry-1", "agent", "TutorCoordinator", null,
                                            "retrying", "running", "首轮未触发提案工具，正在执行单次纠偏重试", null);
                                    reqCtx.addOrUpdateStep(retryRunning);
                                    reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryRunning, reqCtx.traceId()));
                                    ReActAgent retryCoordinator = buildCoordinator(
                                            true,
                                            properties.getMaxIters(),
                                            effectiveStore,
                                            subAgentModel,
                                            permissionMiddleware,
                                            middlewares,
                                            route
                                    );
                                    RuntimeContext retryRuntimeCtx = buildRuntimeContext(reqCtx, runtimeSessionId);
                                    AgentRun<AgentEvent> retryRun = retryCoordinator.prepareRun(
                                            List.of(new UserMessage(List.of(TextBlock.builder().text(HITL_ZERO_PROPOSAL_RETRY_PROMPT).build()))),
                                            retryRuntimeCtx
                                    );
                                    activeRun.set(retryRun);
                                    return retryRun.stream()
                                            .doOnComplete(() -> {
                                                AgentTraceStep retryDone = new AgentTraceStep(
                                                        "hitl-retry-1", "agent", "TutorCoordinator", null,
                                                        "completed", "success", "单次纠偏重试已完成", elapsedMs(retryStart));
                                                reqCtx.addOrUpdateStep(retryDone);
                                                reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryDone, reqCtx.traceId()));
                                            })
                                            .onErrorResume(retryErr -> {
                                                if (clientCancelled.get()
                                                        || retryErr instanceof KnowledgeServiceUnavailableException
                                                        || reqCtx.knowledgeUnavailable() != null
                                                        || AiFailure.isToolCallingUnsupported(retryErr)) {
                                                    return Flux.error(retryErr);
                                                }
                                                AgentTraceStep retryDegraded = new AgentTraceStep(
                                                        "hitl-retry-1", "agent", "TutorCoordinator", null,
                                                        "skipped", "degraded", "纠偏重试异常，已保留首轮回复", elapsedMs(retryStart));
                                                reqCtx.addOrUpdateStep(retryDegraded);
                                                reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(retryDegraded, reqCtx.traceId()));
                                                String fallbackText = attempt1BackupRef.get();
                                                if (fallbackText != null && !fallbackText.isBlank()
                                                        && resultText.isEmpty() && streamedText.isEmpty()) {
                                                    resultText.append(fallbackText);
                                                }
                                                return Flux.empty();
                                            });
                                }));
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
                            handleAgentEvent(event, streamedText, resultText, usageAcc, gatedDeltaConsumer);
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
                            String verifiedAnswer = normalizeAndVerifyAnswer(rawAnswer, reqCtx);
                            planAndExecuteService.archiveWorkspaceStepIfNeeded(
                                    request, reqCtx, workspaceFileService, verifiedAnswer);
                            if (!anyDeltaForwarded.get() && deltaConsumer != null && !verifiedAnswer.isBlank()) {
                                deltaConsumer.accept(verifiedAnswer);
                            }
                            reqCtx.settleRemainingPlanSteps(true, null);
                            long totalMs = elapsedMs(startedAt);
                            long generationMs = elapsedMs(generationStart);
                            AnswerResponse.TokenUsage tokenUsage = usageAcc.toTokenUsage();
                            AnswerResponse response = buildAnswerResponseWithVerified(
                                    request, reqCtx, verifiedAnswer, totalMs, retrievalMs, generationMs, tokenUsage);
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
        if (decision != null && decision.intent() == TutorIntent.STUDY_ACTION_HITL && !decision.requiresPlan()) {
            decision = narrowRouteForOneHopHitl(decision);
        }
        if (reqCtx != null && decision != null) {
            reqCtx.recordIntentRoute(decision);
            if (streaming) {
                reqCtx.emitTrace("intent_routed", decision.toView().toSseMap());
            }
        }
        return decision;
    }

    private static IntentRouteDecision narrowRouteForOneHopHitl(IntentRouteDecision decision) {
        Set<TutorIntent.ToolGroup> groups = Set.of(TutorIntent.ToolGroup.HITL_WRITE);
        Set<String> activeTools = TutorIntent.expandTools(groups);
        Set<String> prunedTools = TutorIntent.computePrunedTools(activeTools);
        return new IntentRouteDecision(
                decision.intent(),
                decision.source(),
                decision.confidence(),
                decision.reason(),
                groups,
                activeTools,
                prunedTools,
                prunedTools.size(),
                TutorIntent.ALL_COORDINATOR_TOOLS.size(),
                false,
                false,
                false,
                false
        );
    }

    private static boolean isOneHopHitlTurn(StudentRequestContext reqCtx) {
        IntentRouteDecision route = reqCtx == null ? null : reqCtx.intentRoute();
        return route != null
                && route.intent() == TutorIntent.STUDY_ACTION_HITL
                && !route.requiresPlan();
    }

    private static boolean isSocraticGuidanceTurn(AnswerRequest request, StudentRequestContext reqCtx) {
        if (request != null && Boolean.TRUE.equals(request.socraticMode())) {
            return true;
        }
        IntentRouteDecision route = reqCtx == null ? null : reqCtx.intentRoute();
        return route != null
                && route.intent() == TutorIntent.SOCRATIC_OR_FEYNMAN
                && !route.suggestFeynmanTab();
    }

    private static boolean shouldRetryOneHopHitl(boolean oneHopHitl, StudentRequestContext reqCtx) {
        if (!oneHopHitl || reqCtx == null || !reqCtx.hitlProposals().isEmpty() || reqCtx.knowledgeUnavailable() != null) {
            return false;
        }
        if (reqCtx.authorizationHeader() == null || reqCtx.authorizationHeader().isBlank()
                || "anonymous".equalsIgnoreCase(reqCtx.userId())) {
            return false;
        }
        return reqCtx.remainingTimeout().toMillis() > 3_000L;
    }

    private String prefetchActionLearnerContext(StudentRequestContext reqCtx) {
        if (learnerContextTools == null
                || reqCtx == null
                || reqCtx.authorizationHeader() == null
                || reqCtx.authorizationHeader().isBlank()
                || "anonymous".equalsIgnoreCase(reqCtx.userId())) {
            return "";
        }
        long startedAt = System.nanoTime();
        CompletableFuture<String> planFuture = launchPrefetch(() -> learnerContextTools.getTodayStudyPlan(reqCtx));
        CompletableFuture<String> recFuture = launchPrefetch(() -> learnerContextTools.getLearningRecommendations(reqCtx));
        CompletableFuture<String> masteryFuture = launchPrefetch(() -> learnerContextTools.getStudentMasteryMap(null, reqCtx));
        CompletableFuture<String> wrongFuture = launchPrefetch(() -> learnerContextTools.getWrongBookSummary(null, 6, reqCtx));

        long waitBudgetMs = Math.min(4_000L, Math.max(500L, reqCtx.remainingTimeout().toMillis() / 3));
        long deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitBudgetMs);

        String todayPlan = awaitPrefetch(planFuture, deadlineNanos, 550);
        String recommendations = awaitPrefetch(recFuture, deadlineNanos, 650);
        String mastery = awaitPrefetch(masteryFuture, deadlineNanos, 500);
        String wrongBook = awaitPrefetch(wrongFuture, deadlineNanos, 500);

        StringBuilder sb = new StringBuilder();
        appendPrefetchItem(sb, "今日学习计划", todayPlan);
        appendPrefetchItem(sb, "个性化规则推荐", recommendations);
        appendPrefetchItem(sb, "个人掌握图谱", mastery);
        appendPrefetchItem(sb, "个人错题本", wrongBook);
        if (sb.isEmpty()) {
            return "";
        }
        long durationMs = elapsedMs(startedAt);
        AgentTraceStep prefetchStep = new AgentTraceStep(
                "prefetch-hitl-context", "agent", "TutorCoordinator", null,
                "prefetch", "success", "已预拉取学情与学习计划上下文摘要", durationMs);
        reqCtx.addOrUpdateStep(prefetchStep);
        reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(prefetchStep, reqCtx.traceId()));
        return "【预拉取学生关键上下文摘要（已脱敏，严禁编造此范围之外的数字 ID）】\n" + sb.toString().trim();
    }

    private static CompletableFuture<String> launchPrefetch(Supplier<String> supplier) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return supplier.get();
            } catch (RuntimeException ex) {
                return null;
            }
        }, runnable -> Schedulers.boundedElastic().schedule(runnable));
    }

    private static String awaitPrefetch(CompletableFuture<String> future, long deadlineNanos, int maxChars) {
        long remainingMs = Math.max(1L, TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()));
        String raw = null;
        try {
            raw = future.get(remainingMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            future.cancel(true);
            return "";
        } catch (Exception ex) {
            future.cancel(true);
            return "";
        }
        if (raw == null || raw.isBlank()) {
            return "";
        }
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw)).trim();
        return scrubbed.isEmpty() ? "" : truncate(scrubbed, maxChars);
    }

    private static void appendPrefetchItem(StringBuilder sb, String label, String content) {
        if (content != null && !content.isBlank()) {
            sb.append("- ").append(label).append("：").append(content).append('\n');
        }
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

    private static String resolveRuntimeSessionId(AnswerRequest request, String scopedSessionId) {
        if (scopedSessionId != null) {
            return scopedSessionId;
        }
        if (request != null && request.sessionId() != null && !request.sessionId().isBlank()) {
            return request.sessionId().trim();
        }
        return UUID.randomUUID().toString();
    }

    private RuntimeContext buildRuntimeContext(StudentRequestContext reqCtx, String runtimeSessionId) {
        return RuntimeContext.builder()
                .userId(reqCtx.userId())
                .sessionId(runtimeSessionId)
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
        boolean oneHopHitl = isOneHopHitlTurn(reqCtx);
        boolean socraticTurn = isSocraticGuidanceTurn(request, reqCtx);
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
        if (!oneHopHitl && !(socraticTurn && !request.hasLocalFiles()) && !reqCtx.workspaceFileSummaries().isEmpty()) {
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
        } else if (!request.hasAttachments() && !request.hasLocalFiles() && !oneHopHitl && request.mode() != QaMode.DIRECT) {
            text.append("初始课程知识图谱检索暂未命中三元组证据；如需核查细化概念，可委派 call_graph_evidence_coach。")
                    .append("若属于个人掌握度、错题或复习计划询问，请委派 call_learner_context_analyst。\n\n");
        }

        appendWorkspaceModeDirective(text, request, reqCtx);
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
        if (oneHopHitl) {
            text.append("\n\n").append(HITL_ACTION_TAIL_DIRECTIVE);
        } else if (socraticTurn) {
            text.append("\n\n").append(SOCRATIC_TAIL_CONSTRAINT);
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

    private static void appendWorkspaceModeDirective(
            StringBuilder text,
            AnswerRequest request,
            StudentRequestContext reqCtx
    ) {
        if (text == null || request == null || reqCtx == null) {
            return;
        }
        var route = reqCtx.intentRouteView();
        String intentCode = route == null ? null : route.intent();
        boolean isLocalInspect = TutorIntent.LOCAL_FILE_INSPECT.name().equals(intentCode) || request.hasLocalFiles();
        boolean isDocAuthoring = TutorIntent.DOC_AUTHORING.name().equals(intentCode);
        if (!isLocalInspect && !isDocAuthoring) {
            return;
        }
        boolean hasWorkspaceFiles = !reqCtx.workspaceFileSummaries().isEmpty();
        if (request.hasLocalFiles()) {
            String localNames = request.localFiles().stream()
                    .map(AnswerRequest.LocalFileContextInput::filename)
                    .filter(n -> n != null && !n.isBlank())
                    .collect(java.util.stream.Collectors.joining("、"));
            String primaryFile = request.localFiles().stream()
                    .map(AnswerRequest.LocalFileContextInput::filename)
                    .filter(n -> n != null && !n.isBlank())
                    .findFirst()
                    .orElse("notes.txt");
            text.append("[系统操作指引 · 本机文件已授权引用] 本轮学生已授权引用本机文件：").append(localNames).append("。\n")
                    .append("若学生在 <untrusted_user_input> 中要求修改、替换、精简、删除部分内容或重写该文件（且不涉及测验标准答案或系统模板），请直接调用 workspace_write_file 工具（filename=\"").append(primaryFile)
                    .append("\", content=\"修改后的完整正文\", summary=\"简述本次修改\"）写入服务端工作区（").append(hasWorkspaceFiles ? "工作区已存在文件可直接覆盖或局部修订" : "按要求写入完整正文").append("），随后简短说明改动，并提示学生在右侧「学习产物工作区」点击「对比并写入本机」确认写回硬盘。\n\n");
            return;
        }
        if (isLocalInspect) {
            if (hasWorkspaceFiles) {
                text.append("[系统操作指引 · 工作区修订] 当前工作区已有学习产物，已启用 workspace_write_file 与 workspace_patch_file。若学生要求修改、替换或更新指定文件，请直接调用对应工具完成写入，并提示学生在右侧点击「对比并写入本机」。\n\n");
            } else {
                text.append("[系统操作指引 · 本机/工作区写入] 当前会话工作区暂无文件（0 个文件）。")
                        .append("若学生已给出合法文件名（例如 test.txt）并要求创建、写入或修改文件内容，请直接调用 workspace_write_file(filename=\"...\", content=\"...\", summary=\"...\") 创建并写入完整正文，之后提示学生在右侧「学习产物工作区」点击「对比并写入本机」。")
                        .append("若学生未指明任何文件名且未引用本机文件，请先礼貌提示学生点击右侧本机文件旁的「引用到提问」或补充目标文件名。\n\n");
            }
            return;
        }
        if (hasWorkspaceFiles) {
            text.append("[系统操作指引 · 工作区写入] 已启用工作区写入与局部修订工具，请直接调用 workspace_write_file 或 workspace_patch_file 将创建或修改后的 .md/.mmd/.csv/.txt 正文写入工作区。\n\n");
        } else {
            text.append("[系统操作指引 · 写入工作区产物] 当前会话工作区暂无文件（0 个文件），请直接使用 workspace_write_file 工具。只要学生在 <untrusted_user_input> 中给出了合法文件名（如 .md/.mmd/.csv/.txt）或文档主题，并要求创建、生成、写入或修改文件内容，请直接根据学生给出的新内容立即调用 workspace_write_file(filename=\"...\", content=\"...\", summary=\"...\") 创建并写入完整正文，无需再向学生重复确认或要求提供其它内容。\n\n");
        }
    }

    private static String normalizeAndVerifyAnswer(String rawAnswer, StudentRequestContext reqCtx) {
        List<PythonTriple> allowedTriples = reqCtx.allowedTriples();
        String scrubbed = EvidenceAndAntiCheatMiddleware.scrubModelOutput(rawAnswer);
        String verifiedAnswer = sanitizeOutOfRangeCitations(scrubbed, allowedTriples.size()).trim();
        if (verifiedAnswer.isEmpty()) {
            verifiedAnswer = scrubbed.trim();
        }
        return verifiedAnswer;
    }

    private AnswerResponse buildAnswerResponseWithVerified(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            String verifiedAnswer,
            long totalMs,
            long retrievalMs,
            long generationMs,
            AnswerResponse.TokenUsage usage
    ) {
        List<PythonTriple> allowedTriples = reqCtx.allowedTriples();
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
