package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalStatus;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.runtime.ContextOffloadTools;
import edu.wfust.learning.ai.agent.routing.TutorIntent;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceFileTools;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.permission.PermissionBehavior;
import io.agentscope.core.permission.PermissionContextState;
import io.agentscope.core.permission.PermissionDecision;
import io.agentscope.core.permission.PermissionEngine;
import io.agentscope.core.permission.PermissionMode;
import io.agentscope.core.permission.PermissionRule;
import io.agentscope.core.tool.ToolBase;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import reactor.core.publisher.Flux;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * 第 4 阶段守卫中间件（order=300）：M3 三态权限引擎（ALLOW / ASK / DENY）与 HITL 写提案拦截。
 * - ALLOW：11 个只读 SubAgent 与只读查证工具全自动放行；
 * - ASK：4 个学习闭环写提案工具仅生成结构化 PENDING 提案并推送 hitl_proposal 事件，绝不自动落库；
 * - DENY：其余任何未注册工具、敏感篡改动作、未作答答案读取及子智能体越权写调用一律拦截。
 */
public final class ThreeStateToolPermissionMiddleware implements MiddlewareBase {
    private static final Logger log = LoggerFactory.getLogger(ThreeStateToolPermissionMiddleware.class);
    private static final int MAX_CONTENT_CHARS = 4000;
    private static final int MAX_TITLE_CHARS = 120;
    private static final int MAX_REASON_CHARS = 240;

    public static final Set<String> ALLOW_TOOLS = ReadOnlyToolPermissionMiddleware.M1_ALLOWED_TOOLS;
    public static final Set<String> ASK_TOOLS = Set.of(
            HitlActionType.CREATE_LEARNING_NOTE.toolName(),
            HitlActionType.CREATE_FLASHCARD.toolName(),
            HitlActionType.ADD_STUDY_PLAN_ITEM.toolName(),
            HitlActionType.SCHEDULE_WRONG_REVIEW.toolName()
    );
    public static final Set<String> EXPLICIT_DENY_TOOLS = Set.of(
            "mutate_mastery_score",
            "update_mastery_score",
            "write_nebula_graph",
            "read_unanswered_answer",
            "reveal_quiz_answer",
            "admin_update_user",
            "delete_user"
    );

    private final HitlProposalStore proposalStore;
    private final Duration proposalTtl;
    private final int maxProposalsPerTurn;
    private final Clock clock;
    private final Set<String> activeAskTools;
    private final PermissionContextState threeStatePolicyContext;
    private final PermissionContextState readOnlyExecutionContext;
    private final PermissionContextState coordinatorExecutionContext;
    private final PermissionEngine permissionEngine;

    public ThreeStateToolPermissionMiddleware(
            HitlProposalStore proposalStore,
            AgentScopeProperties properties
    ) {
        this(proposalStore, properties, Clock.systemUTC(), null);
    }

    public ThreeStateToolPermissionMiddleware(
            HitlProposalStore proposalStore,
            AgentScopeProperties properties,
            Clock clock
    ) {
        this(proposalStore, properties, clock, null);
    }

    public ThreeStateToolPermissionMiddleware(
            HitlProposalStore proposalStore,
            AgentScopeProperties properties,
            Clock clock,
            Set<String> activeCoordinatorToolsOverride
    ) {
        AgentScopeProperties.Hitl hitl = properties == null ? new AgentScopeProperties.Hitl() : properties.getHitl();
        AgentScopeProperties.Workspace workspace = properties == null ? new AgentScopeProperties.Workspace() : properties.getWorkspace();
        this.proposalStore = proposalStore == null ? new BoundedInMemoryHitlProposalStore() : proposalStore;
        this.proposalTtl = hitl.getProposalTtl();
        this.maxProposalsPerTurn = hitl.getMaxProposalsPerTurn();
        this.clock = clock == null ? Clock.systemUTC() : clock;

        Set<String> scopedTools = activeCoordinatorToolsOverride == null ? null : Set.copyOf(activeCoordinatorToolsOverride);
        boolean wsAsk = workspace.isEnabled() && workspace.isAskBeforeWrite();

        Set<String> askTools = new LinkedHashSet<>();
        for (String askTool : ASK_TOOLS) {
            if (isCoordinatorToolActive(askTool, scopedTools)) {
                askTools.add(askTool);
            }
        }
        if (wsAsk) {
            if (isCoordinatorToolActive(WorkspaceFileTools.TOOL_WRITE_FILE, scopedTools)) {
                askTools.add(WorkspaceFileTools.TOOL_WRITE_FILE);
            }
            if (isCoordinatorToolActive(WorkspaceFileTools.TOOL_PATCH_FILE, scopedTools)) {
                askTools.add(WorkspaceFileTools.TOOL_PATCH_FILE);
            }
        }
        this.activeAskTools = Set.copyOf(askTools);

        PermissionContextState.Builder policyBuilder = PermissionContextState.builder().mode(PermissionMode.DONT_ASK);
        PermissionContextState.Builder readOnlyBuilder = PermissionContextState.builder().mode(PermissionMode.DONT_ASK);
        PermissionContextState.Builder coordExecBuilder = PermissionContextState.builder().mode(PermissionMode.DONT_ASK);

        for (String denied : EXPLICIT_DENY_TOOLS) {
            PermissionRule rule = new PermissionRule(denied, null, PermissionBehavior.DENY, "m3-explicit-deny");
            policyBuilder.addDenyRule(denied, rule);
            readOnlyBuilder.addDenyRule(denied, rule);
            coordExecBuilder.addDenyRule(denied, rule);
        }
        for (String allowed : ALLOW_TOOLS) {
            if (isCoordinatorToolPruned(allowed, scopedTools)) {
                PermissionRule prunedRule = new PermissionRule(allowed, null, PermissionBehavior.DENY, "intent-pruned");
                policyBuilder.addDenyRule(allowed, prunedRule);
                readOnlyBuilder.addDenyRule(allowed, prunedRule);
                coordExecBuilder.addDenyRule(allowed, prunedRule);
            } else {
                PermissionRule rule = new PermissionRule(allowed, null, PermissionBehavior.ALLOW, "m3-readonly-allow");
                policyBuilder.addAllowRule(allowed, rule);
                readOnlyBuilder.addAllowRule(allowed, rule);
                coordExecBuilder.addAllowRule(allowed, rule);
            }
        }

        // 工作区只读工具仅允许总控助教使用，子智能体禁止访问工作区工具
        for (String wsRead : List.of(WorkspaceFileTools.TOOL_LIST_FILES, WorkspaceFileTools.TOOL_READ_FILE)) {
            if (isCoordinatorToolPruned(wsRead, scopedTools)) {
                PermissionRule prunedRule = new PermissionRule(wsRead, null, PermissionBehavior.DENY, "intent-pruned");
                policyBuilder.addDenyRule(wsRead, prunedRule);
                coordExecBuilder.addDenyRule(wsRead, prunedRule);
            } else if (workspace.isEnabled()) {
                policyBuilder.addAllowRule(wsRead, new PermissionRule(wsRead, null, PermissionBehavior.ALLOW, "ws-read-allow"));
                coordExecBuilder.addAllowRule(wsRead, new PermissionRule(wsRead, null, PermissionBehavior.ALLOW, "ws-read-allow"));
            } else {
                policyBuilder.addDenyRule(wsRead, new PermissionRule(wsRead, null, PermissionBehavior.DENY, "ws-disabled"));
                coordExecBuilder.addDenyRule(wsRead, new PermissionRule(wsRead, null, PermissionBehavior.DENY, "ws-disabled"));
            }
            readOnlyBuilder.addDenyRule(wsRead, new PermissionRule(wsRead, null, PermissionBehavior.DENY, "ws-subagent-deny"));
        }

        // 冷外存分页按需读取工具：仅允许读取当前学生与当前会话隔离的冷外存上下文
        PermissionRule offloadAllowRule = new PermissionRule(
                ContextOffloadTools.TOOL_READ_OFFLOADED, null, PermissionBehavior.ALLOW, "offload-read-allow");
        policyBuilder.addAllowRule(ContextOffloadTools.TOOL_READ_OFFLOADED, offloadAllowRule);
        readOnlyBuilder.addAllowRule(ContextOffloadTools.TOOL_READ_OFFLOADED, offloadAllowRule);
        coordExecBuilder.addAllowRule(ContextOffloadTools.TOOL_READ_OFFLOADED, offloadAllowRule);

        for (String wsWrite : List.of(WorkspaceFileTools.TOOL_WRITE_FILE, WorkspaceFileTools.TOOL_PATCH_FILE)) {
            readOnlyBuilder.addDenyRule(wsWrite, new PermissionRule(wsWrite, null, PermissionBehavior.DENY, "ws-subagent-deny"));
            if (isCoordinatorToolPruned(wsWrite, scopedTools)) {
                PermissionRule prunedRule = new PermissionRule(wsWrite, null, PermissionBehavior.DENY, "intent-pruned");
                policyBuilder.addDenyRule(wsWrite, prunedRule);
                coordExecBuilder.addDenyRule(wsWrite, prunedRule);
            } else if (!workspace.isEnabled()) {
                PermissionRule disabled = new PermissionRule(wsWrite, null, PermissionBehavior.DENY, "ws-disabled");
                policyBuilder.addDenyRule(wsWrite, disabled);
                coordExecBuilder.addDenyRule(wsWrite, disabled);
            } else if (!wsAsk) {
                PermissionRule allowRule = new PermissionRule(wsWrite, null, PermissionBehavior.ALLOW, "ws-sandbox-allow");
                policyBuilder.addAllowRule(wsWrite, allowRule);
                coordExecBuilder.addAllowRule(wsWrite, allowRule);
            }
        }

        for (String askTool : ASK_TOOLS) {
            if (isCoordinatorToolPruned(askTool, scopedTools)) {
                PermissionRule prunedRule = new PermissionRule(askTool, null, PermissionBehavior.DENY, "intent-pruned");
                policyBuilder.addDenyRule(askTool, prunedRule);
                readOnlyBuilder.addDenyRule(askTool, prunedRule);
                coordExecBuilder.addDenyRule(askTool, prunedRule);
            }
        }

        for (String askTool : activeAskTools) {
            policyBuilder.addAskRule(askTool, new PermissionRule(askTool, null, PermissionBehavior.ASK, "m3-hitl-ask"));
            // 子智能体绝不允许写提案工具
            readOnlyBuilder.addDenyRule(askTool, new PermissionRule(askTool, null, PermissionBehavior.DENY, "m3-subagent-deny"));
            // 总控 ReActAgent 运行期仅经由本中间件签发一次性凭证后才可由工具返回只读回执
            coordExecBuilder.addAllowRule(askTool, new PermissionRule(askTool, null, PermissionBehavior.ALLOW, "m3-proposal-receipt"));
        }

        this.threeStatePolicyContext = policyBuilder.build();
        this.readOnlyExecutionContext = readOnlyBuilder.build();
        this.coordinatorExecutionContext = coordExecBuilder.build();
        this.permissionEngine = new PermissionEngine(this.threeStatePolicyContext);
    }

    private static boolean isCoordinatorToolActive(String toolName, Set<String> scopedTools) {
        if (scopedTools == null || !TutorIntent.ALL_COORDINATOR_TOOLS.contains(toolName)) {
            return true;
        }
        return scopedTools.contains(toolName);
    }

    private static boolean isCoordinatorToolPruned(String toolName, Set<String> scopedTools) {
        return scopedTools != null
                && TutorIntent.ALL_COORDINATOR_TOOLS.contains(toolName)
                && !scopedTools.contains(toolName);
    }

    public PermissionContextState permissionContextState() {
        return threeStatePolicyContext;
    }

    public PermissionContextState readOnlyPermissionContextState() {
        return readOnlyExecutionContext;
    }

    public PermissionContextState coordinatorExecutionPermissionContextState() {
        return coordinatorExecutionContext;
    }

    public PermissionDecision evaluateToolName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return PermissionDecision.deny("未知工具名已被三态权限策略拒绝。");
        }
        PermissionDecision decision = permissionEngine
                .checkPermission(new NamedToolDescriptor(toolName, !activeAskTools.contains(toolName)), Map.of())
                .block();
        return decision == null ? PermissionDecision.deny("未匹配权限白名单，已拒绝执行。") : decision;
    }

    @Override
    public int order() {
        return 300;
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next
    ) {
        List<ToolUseBlock> calls = input.toolCalls();
        if (calls == null || calls.isEmpty()) {
            return next.apply(input);
        }
        StudentRequestContext reqCtx = ctx != null ? ctx.get(StudentRequestContext.class) : null;
        boolean insideManagedReActRun = ctx != null && ctx.getAgentState() != null;
        boolean isSubAgent = agent != null && agent.getName() != null && !"TutorCoordinator".equals(agent.getName());

        return Flux.fromIterable(calls)
                .concatMap(call -> permissionEngine
                        .checkPermission(new NamedToolDescriptor(call.getName(), !activeAskTools.contains(call.getName())), call.getInput())
                        .defaultIfEmpty(PermissionDecision.deny("未匹配权限白名单，已拒绝执行。"))
                        .map(decision -> Map.entry(call, decision)))
                .collectList()
                .flatMapMany(entries -> {
                    List<ToolUseBlock> passToNext = new ArrayList<>();
                    List<AgentEvent> syntheticEvents = new ArrayList<>();
                    String replyId = "perm-" + UUID.randomUUID().toString().replace("-", "");

                    for (Map.Entry<ToolUseBlock, PermissionDecision> entry : entries) {
                        ToolUseBlock call = entry.getKey();
                        PermissionBehavior behavior = entry.getValue().getBehavior();

                        if (behavior == PermissionBehavior.ALLOW) {
                            passToNext.add(call);
                            continue;
                        }

                        if (behavior == PermissionBehavior.ASK && !isSubAgent) {
                            ProposalBuildOutcome outcome = handleAskToolCall(call, reqCtx);
                            if (insideManagedReActRun && reqCtx != null) {
                                // 在真实 ReActAgent 生命周期内由 TutorWriteProposalTools 返回配对 ToolResultBlock，保证上下文完整
                                reqCtx.enqueueProposalReceipt(call.getName(), outcome.receiptText(), outcome.created());
                                passToNext.add(call);
                            } else {
                                emitSyntheticToolResult(
                                        syntheticEvents, replyId, call, outcome.receiptText(), ToolResultState.SUCCESS);
                            }
                            continue;
                        }

                        // DENY 或子智能体越权尝试 ASK 写提案/工作区写工具
                        String reason = isSubAgent && (activeAskTools.contains(call.getName())
                                || WorkspaceFileTools.TOOL_WRITE_FILE.equals(call.getName())
                                || WorkspaceFileTools.TOOL_PATCH_FILE.equals(call.getName()))
                                ? "权限拦截：只读子智能体无权发起写提案或工作区写入工具「" + call.getName() + "」。"
                                : "权限拦截：工具「" + call.getName() + "」属于受限或未授权动作，已被安全策略拒绝。";
                        if (insideManagedReActRun) {
                            // 交给 ReActAgent PermissionMode.DONT_ASK 统一生成 DENIED ToolResultMessage 保持 tool_call_id 配对
                            passToNext.add(call);
                        } else {
                            emitSyntheticToolResult(syntheticEvents, replyId, call, reason, ToolResultState.DENIED);
                        }
                        if (reqCtx != null) {
                            AgentTraceStep deniedStep = new AgentTraceStep(
                                    call.getId() == null ? "deny-" + System.nanoTime() : call.getId(),
                                    "tool",
                                    agent != null && agent.getName() != null ? agent.getName() : "TutorCoordinator",
                                    call.getName(),
                                    "blocked",
                                    "blocked",
                                    reason,
                                    0L
                            );
                            reqCtx.addOrUpdateStep(deniedStep);
                        }
                    }

                    Flux<AgentEvent> preEvents = syntheticEvents.isEmpty() ? Flux.empty() : Flux.fromIterable(syntheticEvents);
                    if (passToNext.isEmpty()) {
                        return preEvents;
                    }
                    ActingInput nextInput = passToNext.size() == calls.size() ? input : new ActingInput(passToNext);
                    return preEvents.concatWith(next.apply(nextInput));
                });
    }

    private ProposalBuildOutcome handleAskToolCall(ToolUseBlock call, StudentRequestContext reqCtx) {
        if (reqCtx == null || reqCtx.userId() == null || reqCtx.userId().isBlank()
                || "anonymous".equalsIgnoreCase(reqCtx.userId())) {
            return new ProposalBuildOutcome(false, "未能生成确认卡片：当前请求缺少已登录学生身份上下文。请改用纯文本学习建议回复学生。");
        }
        if (reqCtx.hitlProposalCount() >= maxProposalsPerTurn) {
            return new ProposalBuildOutcome(false,
                    "单轮最多生成 " + maxProposalsPerTurn + " 张待确认行动卡片，请优先引导学生在现有卡片上确认后再继续追加。");
        }

        HitlActionType actionType = HitlActionType.fromToolName(call.getName());
        if (actionType == null) {
            return new ProposalBuildOutcome(false, "不支持的提案动作类型：" + call.getName());
        }
        Map<String, Object> rawInput = call.getInput() == null ? Map.of() : call.getInput();

        try {
            ProposalSpec spec = buildProposalSpec(actionType, rawInput);
            if (!spec.valid()) {
                return new ProposalBuildOutcome(false, spec.errorReceipt());
            }
            long now = clock.instant().toEpochMilli();
            long expiresAt = now + proposalTtl.toMillis();
            String proposalId = "hitl_" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
            String sessionId = reqCtx.rawSessionId();

            HitlProposal proposal = new HitlProposal(
                    proposalId,
                    reqCtx.userId(),
                    sessionId,
                    actionType,
                    actionType.toolName(),
                    spec.title(),
                    spec.summary(),
                    spec.payload(),
                    spec.editableFields(),
                    HitlProposalStatus.PENDING,
                    now,
                    expiresAt,
                    null,
                    null,
                    null,
                    spec.targetPath(),
                    null,
                    null
            );

            proposalStore.save(proposal);
            HitlProposalView view = HitlProposalModels.toView(proposal, now);
            reqCtx.recordHitlProposal(view);
            reqCtx.emitTrace("hitl_proposal", view.toSseMap());

            return new ProposalBuildOutcome(true,
                    "已生成待确认行动提案卡片（proposalId=" + proposalId + "，类型=" + actionType.label()
                            + "，标题=「" + spec.title() + "」）。该操作尚未写入数据库，请用简洁友好的中文向学生说明提案要点并提示其在下方确认卡片点击「确认执行」或「拒绝」。");
        } catch (RuntimeException ex) {
            log.warn("Failed to create HITL proposal for tool {}: {}", call.getName(), ex.getMessage());
            return new ProposalBuildOutcome(false, "待确认卡片生成时发生异常，请直接以文字形式给出建议，不要虚构已保存状态。");
        }
    }

    private ProposalSpec buildProposalSpec(HitlActionType actionType, Map<String, Object> args) {
        return switch (actionType) {
            case CREATE_LEARNING_NOTE -> {
                Long kpId = LearningWriteClient.positiveLong(args.get("knowledge_point_id"));
                Long secId = kpId != null ? null : LearningWriteClient.positiveLong(args.get("section_id"));
                if (kpId == null && secId == null) {
                    yield ProposalSpec.invalid("无法生成笔记确认卡片：请先调用学情或微课查询工具获取有效的正整数 knowledge_point_id 或 section_id。");
                }
                String content = scrubAndLimit(args.get("content"), MAX_CONTENT_CHARS);
                if (content.isBlank()) {
                    yield ProposalSpec.invalid("无法生成笔记确认卡片：笔记正文 content 不能为空。");
                }
                String kpName = scrubAndLimit(args.get("knowledge_point_name"), 80);
                String title = scrubAndLimit(args.get("title"), MAX_TITLE_CHARS);
                if (title.isBlank()) {
                    title = kpName.isBlank() ? "课程重点总结笔记" : kpName + " · 学习笔记";
                }
                String rationale = scrubAndLimit(args.get("rationale"), MAX_REASON_CHARS);
                List<String> tags = sanitizeTags(args.get("tags"));

                Map<String, Object> payload = new LinkedHashMap<>();
                if (kpId != null) {
                    payload.put("knowledgePointId", kpId);
                } else {
                    payload.put("sectionId", secId);
                }
                if (!kpName.isBlank()) {
                    payload.put("knowledgePointName", kpName);
                }
                payload.put("title", title);
                payload.put("content", content);
                if (!tags.isEmpty()) {
                    payload.put("tags", tags);
                }
                if (!rationale.isBlank()) {
                    payload.put("rationale", rationale);
                }
                String targetPath = kpId != null ? "/notes?knowledgePointId=" + kpId : "/notes?sectionId=" + secId;
                String summary = !rationale.isBlank()
                        ? rationale
                        : "将「" + (kpName.isBlank() ? title : kpName) + "」的核心梳理沉淀为个人笔记";
                yield ProposalSpec.valid(title, summary, payload, List.of("title", "content"), targetPath);
            }
            case CREATE_FLASHCARD -> {
                Long kpId = LearningWriteClient.positiveLong(args.get("knowledge_point_id"));
                if (kpId == null) {
                    yield ProposalSpec.invalid("无法生成闪卡确认卡片：请先通过学情工具获取有效的正整数 knowledge_point_id。");
                }
                String kpName = scrubAndLimit(args.get("knowledge_point_name"), 80);
                String title = kpName.isBlank() ? "知识点 #" + kpId + " 概念闪卡" : "将「" + kpName + "」加入概念闪卡";
                String rationale = scrubAndLimit(args.get("rationale"), MAX_REASON_CHARS);
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("knowledgePointId", kpId);
                if (!kpName.isBlank()) {
                    payload.put("knowledgePointName", kpName);
                }
                if (!rationale.isBlank()) {
                    payload.put("rationale", rationale);
                }
                String summary = !rationale.isBlank() ? rationale : "将该知识点排入 V18 主动回忆立即复习队列";
                yield ProposalSpec.valid(title, summary, payload, List.of(), "/flashcards?knowledgePointId=" + kpId);
            }
            case ADD_STUDY_PLAN_ITEM -> {
                String taskType = scrubAndLimit(args.get("task_type"), 20).toUpperCase(Locale.ROOT);
                if (!List.of("REVIEW", "READING", "PRACTICE").contains(taskType)) {
                    yield ProposalSpec.invalid("无法生成学习计划卡片：task_type 必须为 REVIEW、READING 或 PRACTICE。");
                }
                Long targetId = LearningWriteClient.positiveLong(args.get("target_id"));
                Long kpId = LearningWriteClient.positiveLong(args.get("knowledge_point_id"));
                if ("REVIEW".equals(taskType) && targetId == null) {
                    yield ProposalSpec.invalid("无法生成错题复习计划卡片：REVIEW 类型必须提供错题编号 target_id。");
                }
                if (targetId == null && kpId == null) {
                    yield ProposalSpec.invalid("无法生成学习计划卡片：请先获取有效的 target_id 或 knowledge_point_id。");
                }
                Integer rawMinutes = LearningWriteClient.positiveInt(args.get("minutes"));
                int defaultMinutes = switch (taskType) {
                    case "REVIEW" -> 5;
                    case "READING" -> 15;
                    default -> 10;
                };
                int minutes = rawMinutes == null ? defaultMinutes : Math.max(5, Math.min(60, rawMinutes));
                String targetTitle = scrubAndLimit(args.get("target_title"), MAX_TITLE_CHARS);
                if (targetTitle.isBlank()) {
                    targetTitle = switch (taskType) {
                        case "REVIEW" -> "错题 #" + targetId + " 定点复习";
                        case "READING" -> "课程核心小节研读";
                        default -> "薄弱知识点专项练习";
                    };
                }
                String reason = scrubAndLimit(args.get("reason"), MAX_REASON_CHARS);
                if (reason.isBlank()) {
                    reason = "结合当前薄弱点与先修路径安排巩固学习";
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("taskType", taskType);
                if (targetId != null) {
                    payload.put("targetId", targetId);
                }
                if (kpId != null) {
                    payload.put("knowledgePointId", kpId);
                }
                payload.put("targetTitle", targetTitle);
                payload.put("minutes", minutes);
                payload.put("reason", reason);
                yield ProposalSpec.valid(targetTitle, reason, payload, List.of("minutes", "reason"), "/study-plan");
            }
            case SCHEDULE_WRONG_REVIEW -> {
                Long wrongId = LearningWriteClient.positiveLong(args.get("wrong_question_id"));
                if (wrongId == null) {
                    yield ProposalSpec.invalid("无法生成错题复习确认卡片：请先通过学情工具获取当前学生的 wrong_question_id。");
                }
                String kpName = scrubAndLimit(args.get("knowledge_point_name"), 80);
                String stemSummary = scrubAndLimit(args.get("question_summary"), 140);
                String rationale = scrubAndLimit(args.get("rationale"), MAX_REASON_CHARS);
                String title = kpName.isBlank()
                        ? "优先复习错题 #" + wrongId
                        : "优先复习「" + kpName + "」错题 #" + wrongId;
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("wrongQuestionId", wrongId);
                if (!kpName.isBlank()) {
                    payload.put("knowledgePointName", kpName);
                }
                if (!stemSummary.isBlank()) {
                    payload.put("questionSummary", stemSummary);
                }
                if (!rationale.isBlank()) {
                    payload.put("rationale", rationale);
                }
                String summary = !rationale.isBlank() ? rationale : "将该未掌握错题提前至今日立即复习队列";
                yield ProposalSpec.valid(title, summary, payload, List.of(), "/review?wrongQuestionId=" + wrongId);
            }
            case WORKSPACE_WRITE -> {
                String filename;
                String cleanContent;
                try {
                    filename = SessionWorkspaceFileService.validateFilename(String.valueOf(args.getOrDefault("filename", "")));
                    cleanContent = SessionWorkspaceFileService.sanitizeAndVerifyContent(
                            String.valueOf(args.getOrDefault("content", "")));
                } catch (RuntimeException ex) {
                    yield ProposalSpec.invalid("工作区写入参数校验失败：" + ex.getMessage());
                }
                String summary = scrubAndLimit(args.get("summary"), 140);
                if (summary.isBlank()) {
                    summary = "生成或更新会话学习产物「" + filename + "」";
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("filename", filename);
                payload.put("content", cleanContent);
                payload.put("summary", summary);
                yield ProposalSpec.valid("生成学习产物「" + filename + "」", summary, payload, List.of("content"), "/tutor");
            }
            case WORKSPACE_PATCH -> {
                String filename;
                try {
                    filename = SessionWorkspaceFileService.validateFilename(String.valueOf(args.getOrDefault("filename", "")));
                } catch (RuntimeException ex) {
                    yield ProposalSpec.invalid("工作区修订参数校验失败：" + ex.getMessage());
                }
                String targetSnippet = String.valueOf(args.getOrDefault("target_snippet", ""));
                String replacementSnippet = String.valueOf(args.getOrDefault("replacement_snippet", ""));
                if (targetSnippet.isBlank()) {
                    yield ProposalSpec.invalid("工作区局部修订缺少 target_snippet。");
                }
                String reason = scrubAndLimit(args.get("reason"), 140);
                if (reason.isBlank()) {
                    reason = "局部修订学习产物「" + filename + "」";
                }
                Map<String, Object> payload = new LinkedHashMap<>();
                payload.put("filename", filename);
                payload.put("targetSnippet", targetSnippet);
                payload.put("replacementSnippet", replacementSnippet);
                payload.put("reason", reason);
                yield ProposalSpec.valid("修订学习产物「" + filename + "」", reason, payload, List.of(), "/tutor");
            }
        };
    }

    private static String scrubAndLimit(Object raw, int maxChars) {
        if (raw == null) {
            return "";
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return "";
        }
        String clean = HitlProposalModels.scrubSensitiveText(text);
        if (clean == null) {
            return "";
        }
        return clean.length() <= maxChars ? clean : clean.substring(0, maxChars);
    }

    private static List<String> sanitizeTags(Object rawTags) {
        if (!(rawTags instanceof List<?> list) || list.isEmpty()) {
            return List.of();
        }
        List<String> tags = new ArrayList<>();
        for (Object item : list) {
            if (item == null) {
                continue;
            }
            String clean = scrubAndLimit(item, 24);
            if (!clean.isBlank() && !tags.contains(clean)) {
                tags.add(clean);
                if (tags.size() >= 6) {
                    break;
                }
            }
        }
        return List.copyOf(tags);
    }

    private static void emitSyntheticToolResult(
            List<AgentEvent> sink,
            String replyId,
            ToolUseBlock call,
            String text,
            ToolResultState state
    ) {
        String callId = call.getId() == null ? UUID.randomUUID().toString() : call.getId();
        sink.add(new ToolResultStartEvent(replyId, callId, call.getName()));
        sink.add(new ToolResultTextDeltaEvent(replyId, callId, call.getName(), text));
        sink.add(new ToolResultEndEvent(replyId, callId, call.getName(), state));
    }

    private record ProposalBuildOutcome(boolean created, String receiptText) {
    }

    private record ProposalSpec(
            boolean valid,
            String errorReceipt,
            String title,
            String summary,
            Map<String, Object> payload,
            List<String> editableFields,
            String targetPath
    ) {
        static ProposalSpec invalid(String receipt) {
            return new ProposalSpec(false, receipt, "", "", Map.of(), List.of(), "/");
        }

        static ProposalSpec valid(
                String title,
                String summary,
                Map<String, Object> payload,
                List<String> editableFields,
                String targetPath
        ) {
            return new ProposalSpec(true, "", title, summary, Map.copyOf(payload), List.copyOf(editableFields), targetPath);
        }
    }

    private static final class NamedToolDescriptor extends ToolBase {
        private NamedToolDescriptor(String name, boolean readOnly) {
            super(ToolBase.builder()
                    .name(name == null ? "" : name)
                    .description("")
                    .inputSchema(Map.of())
                    .readOnly(readOnly)
                    .concurrencySafe(readOnly));
        }
    }
}
