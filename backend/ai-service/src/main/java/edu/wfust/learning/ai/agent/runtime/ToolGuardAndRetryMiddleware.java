package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.ThreeStateToolPermissionMiddleware;
import edu.wfust.learning.ai.agent.runtime.ToolParameterValidator.ValidationResult;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ToolResultEndEvent;
import io.agentscope.core.event.ToolResultStartEvent;
import io.agentscope.core.event.ToolResultTextDeltaEvent;
import io.agentscope.core.message.ToolCallState;
import io.agentscope.core.message.ToolResultBlock;
import io.agentscope.core.message.ToolResultMessage;
import io.agentscope.core.message.ToolResultState;
import io.agentscope.core.message.ToolUseBlock;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.util.MessageUtils;
import reactor.core.publisher.Flux;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/**
 * 上层工具工程防护中间件（order=350，位于上下文压缩之后、三态权限之前）：
 * <ol>
 *     <li>调用 {@link ToolParameterValidator} 执行工具入参结构与数值范围预校验；</li>
 *     <li>基于规范化参数哈希执行同工具重复无进展检测（Loop Detection）；</li>
 *     <li>在 {@link AgentState} 中为所有被拦截调用补写 {@code ToolCallState.FINISHED} 与配对 {@code ToolResultMessage(ERROR)}，
 *     防止 DeepSeek 等严格工具协议格式器在后续推理时报 {@code tool_call_id} 缺失；</li>
 *     <li>透传执行 {@code next.apply(allowed)} 时协同熔断计数器收敛异常工具。</li>
 * </ol>
 */
public final class ToolGuardAndRetryMiddleware implements MiddlewareBase {
    private final AgentScopeProperties properties;
    private final AgentObservabilityStore observabilityStore;

    public ToolGuardAndRetryMiddleware(AgentScopeProperties properties, AgentObservabilityStore observabilityStore) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.observabilityStore = observabilityStore;
    }

    @Override
    public int order() {
        return 350;
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next
    ) {
        List<ToolUseBlock> calls = input == null ? null : input.toolCalls();
        if (calls == null || calls.isEmpty()) {
            return next.apply(input);
        }
        StudentRequestContext reqCtx = StudentRequestContext.from(ctx);
        if (!properties.getRuntime().isEnabled()) {
            return next.apply(input);
        }

        List<ToolUseBlock> allowed = new ArrayList<>();
        List<AgentEvent> interceptedEvents = new ArrayList<>();
        Map<String, ToolUseBlock> finishedReplacements = new LinkedHashMap<>();
        List<ToolResultBlock> syntheticErrorBlocks = new ArrayList<>();
        String replyId = "guard-" + UUID.randomUUID().toString().replace("-", "");
        int maxIdentical = properties.getRuntime().getMaxIdenticalToolCalls();
        int circuitThreshold = properties.getRuntime().getCircuitBreakerThreshold();

        for (ToolUseBlock call : calls) {
            if (call == null) {
                continue;
            }
            String toolName = call.getName();
            String callId = (call.getId() == null || call.getId().isBlank())
                    ? UUID.randomUUID().toString()
                    : call.getId();

            // 1. 若熔断器已开启，立即短路面向上下游的所有后续工具调用
            if (reqCtx != null && reqCtx.isToolCircuitOpen()) {
                String msg = "工具连续异常已触发熔断保护，本轮不再继续调用「" + toolName + "」，请直接基于已有可靠信息收敛回答。";
                recordBlockedCall(call, callId, msg, replyId, interceptedEvents, finishedReplacements, syntheticErrorBlocks);
                continue;
            }

            // 显式禁止工具交由紧随其后的 ThreeStateToolPermissionMiddleware (order=300) 走 DENY 审计路径，
            // 除非已经陷入相同参数的死循环。
            boolean explicitDeny = toolName != null
                    && ThreeStateToolPermissionMiddleware.EXPLICIT_DENY_TOOLS.contains(toolName);

            // 2. 规范化参数哈希防死循环检测
            if (reqCtx != null) {
                String signature = ToolParameterValidator.canonicalSignature(toolName, call.getInput());
                int repeatCount = reqCtx.incrementIdenticalToolCallCount(signature);
                if (repeatCount > maxIdentical) {
                    reqCtx.markLoopDetected(toolName);
                    if (observabilityStore != null) {
                        observabilityStore.recordLoopDetection();
                    }
                    String msg = "防死循环拦截：工具「" + toolName + "」已使用完全相同参数连续调用超过 "
                            + maxIdentical + " 次，请停止重复调用并基于已获取信息回答或换用其他参数。";
                    recordBlockedCall(call, callId, msg, replyId, interceptedEvents, finishedReplacements, syntheticErrorBlocks);
                    continue;
                }
            }

            // 3. 参数结构与范围前置预校验
            if (!explicitDeny) {
                ValidationResult vr = ToolParameterValidator.validate(toolName, call.getInput(), properties);
                if (!vr.valid()) {
                    if (observabilityStore != null) {
                        observabilityStore.recordPreValidationReject();
                        observabilityStore.recordToolErrorCategory(ToolErrorCategory.VALIDATION);
                    }
                    recordBlockedCall(call, callId, vr.guidanceMessage(), replyId,
                            interceptedEvents, finishedReplacements, syntheticErrorBlocks);
                    continue;
                }
            }

            allowed.add(call);
        }

        // 将被预拦截的工具调用在 AgentState 中就地完成 tool_call_id 配对闭合，防止后续模型报配对错误
        if (!syntheticErrorBlocks.isEmpty() && ctx != null && ctx.getAgentState() != null) {
            AgentState state = ctx.getAgentState();
            List<io.agentscope.core.message.Msg> contextMsgs = state.contextMutable();
            if (contextMsgs != null) {
                MessageUtils.replaceToolUseBlocks(contextMsgs, finishedReplacements);
                contextMsgs.add(new ToolResultMessage(syntheticErrorBlocks));
            }
        }

        Flux<AgentEvent> prefix = interceptedEvents.isEmpty()
                ? Flux.empty()
                : Flux.fromIterable(interceptedEvents);
        if (allowed.isEmpty()) {
            return prefix;
        }

        Flux<AgentEvent> downstream = next.apply(new ActingInput(allowed))
                .doOnNext(event -> {
                    if (reqCtx != null && event instanceof ToolResultEndEvent endEvent) {
                        if (endEvent.getState() == ToolResultState.SUCCESS) {
                            reqCtx.resetConsecutiveToolFailures();
                        } else if (endEvent.getState() == ToolResultState.ERROR
                                && !ToolRetryExecutor.isIdempotentReadOnlyTool(endEvent.getToolCallName())) {
                            // 非 RetryExecutor 托管的工具发生未知 ERROR 时不触发于验证类的温和错误，
                            // 保留正常工具调用错误反馈，仅由 ToolRetryExecutor 记录致命/瞬时衰竭计数。
                            if (circuitThreshold <= 0) {
                                reqCtx.resetConsecutiveToolFailures();
                            }
                        }
                    }
                });
        return prefix.concatWith(downstream);
    }

    private static void recordBlockedCall(
            ToolUseBlock call,
            String callId,
            String guidance,
            String replyId,
            List<AgentEvent> events,
            Map<String, ToolUseBlock> replacements,
            List<ToolResultBlock> errorBlocks
    ) {
        String name = call.getName() == null ? "unknown_tool" : call.getName();
        events.add(new ToolResultStartEvent(replyId, callId, name));
        events.add(new ToolResultTextDeltaEvent(replyId, callId, name, guidance));
        events.add(new ToolResultEndEvent(replyId, callId, name, ToolResultState.ERROR));

        replacements.put(callId, call.withState(ToolCallState.FINISHED));
        errorBlocks.add(ToolResultBlock.text(guidance).withIdAndName(callId, name).withState(ToolResultState.ERROR));
    }
}
