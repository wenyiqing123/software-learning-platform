package edu.wfust.learning.ai.agent;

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
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;

/**
 * 第 4 阶段守卫中间件（order=300）：M1 只读权限白名单拦截。
 * 协同 AgentScope PermissionEngine 仅放行 2 个只读 SubAgent 与 9 个只读查证工具，拦截所有未授权或写操作调用。
 */
public final class ReadOnlyToolPermissionMiddleware implements MiddlewareBase {
    public static final Set<String> M1_ALLOWED_TOOLS = Set.of(
            "call_learner_context_analyst",
            "call_graph_evidence_coach",
            "get_student_mastery_map",
            "get_cognitive_learning_pathway",
            "get_wrong_book_summary",
            "get_due_spaced_reviews",
            "get_today_study_plan",
            "get_learning_recommendations",
            "retrieve_course_knowledge_graph",
            "get_prerequisite_path",
            "get_published_micro_lesson"
    );

    private final PermissionContextState permissionContext;
    private final PermissionEngine permissionEngine;

    public ReadOnlyToolPermissionMiddleware() {
        PermissionContextState.Builder builder = PermissionContextState.builder()
                .mode(PermissionMode.DONT_ASK);
        for (String allowed : M1_ALLOWED_TOOLS) {
            builder.addAllowRule(allowed, new PermissionRule(allowed, null, PermissionBehavior.ALLOW, "m1-readonly"));
        }
        this.permissionContext = builder.build();
        this.permissionEngine = new PermissionEngine(this.permissionContext);
    }

    public PermissionContextState permissionContextState() {
        return permissionContext;
    }

    public PermissionDecision evaluateToolName(String toolName) {
        if (toolName == null || toolName.isBlank()) {
            return PermissionDecision.deny("未知工具名已被 M1 只读权限策略拒绝。");
        }
        PermissionDecision decision = permissionEngine.checkPermission(new NamedToolDescriptor(toolName), Map.of()).block();
        return decision == null ? PermissionDecision.deny("未匹配白名单，已拒绝执行。") : decision;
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
        return Flux.fromIterable(calls)
                .concatMap(call -> permissionEngine
                        .checkPermission(new NamedToolDescriptor(call.getName()), Map.of())
                        .defaultIfEmpty(PermissionDecision.deny("未匹配白名单，已拒绝执行。"))
                        .map(decision -> Map.entry(call, decision)))
                .collectList()
                .flatMapMany(entries -> {
                    List<ToolUseBlock> allowed = new ArrayList<>();
                    List<AgentEvent> deniedEvents = new ArrayList<>();
                    String replyId = "perm-" + UUID.randomUUID().toString().replace("-", "");
                    for (Map.Entry<ToolUseBlock, PermissionDecision> entry : entries) {
                        ToolUseBlock call = entry.getKey();
                        if (entry.getValue().getBehavior() == PermissionBehavior.ALLOW) {
                            allowed.add(call);
                        } else {
                            String callId = call.getId() == null ? UUID.randomUUID().toString() : call.getId();
                            String reason = "工具「" + call.getName() + "」不在 M1 只读工具白名单中，已被安全策略拦截。";
                            deniedEvents.add(new ToolResultStartEvent(replyId, callId, call.getName()));
                            deniedEvents.add(new ToolResultTextDeltaEvent(replyId, callId, call.getName(), reason));
                            deniedEvents.add(new ToolResultEndEvent(replyId, callId, call.getName(), ToolResultState.DENIED));
                        }
                    }
                    if (deniedEvents.isEmpty()) {
                        return next.apply(input);
                    }
                    Flux<AgentEvent> deniedFlux = Flux.fromIterable(deniedEvents);
                    if (allowed.isEmpty()) {
                        return deniedFlux;
                    }
                    return deniedFlux.concatWith(next.apply(new ActingInput(allowed)));
                });
    }

    private static final class NamedToolDescriptor extends ToolBase {
        private NamedToolDescriptor(String name) {
            super(ToolBase.builder()
                    .name(name == null ? "" : name)
                    .description("")
                    .inputSchema(Map.of())
                    .readOnly(true)
                    .concurrencySafe(true));
        }
    }
}
