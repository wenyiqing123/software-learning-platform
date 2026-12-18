package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import edu.wfust.learning.ai.agent.AgentObservabilityStore;
import edu.wfust.learning.ai.agent.AgentScopeProperties;
import edu.wfust.learning.ai.agent.EvidenceAndAntiCheatMiddleware;
import edu.wfust.learning.ai.agent.HitlProposalService;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.AgentLoopStoppedException;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.CheckpointSummary;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.RunMetadataEnvelope;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerAction;
import edu.wfust.learning.ai.agent.runtime.AgentRunModels.SteerDirective;
import io.agentscope.core.agent.Agent;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.core.event.AgentEvent;
import io.agentscope.core.event.ModelCallEndEvent;
import io.agentscope.core.event.TextBlockDeltaEvent;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.middleware.ActingInput;
import io.agentscope.core.middleware.MiddlewareBase;
import io.agentscope.core.middleware.ModelCallInput;
import io.agentscope.core.middleware.ReasoningInput;
import io.agentscope.core.model.ChatUsage;
import io.agentscope.core.state.AgentState;
import reactor.core.publisher.Flux;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * 显式 Agent Loop 生命周期治理中间件（order=650，处于整条中间件链最外层）：
 * <ol>
 *     <li>仅驱动外层 {@code TutorCoordinator} 状态机跃迁与 {@code loop_state} SSE 发射，不影响只读子智能体内部轮次；</li>
 *     <li>每次推理前消费 {@link MidRunSteeringCoordinator} 中途指令（{@code APPEND}/{@code REDIRECT}/{@code ABORT}）并严格守卫步数/时间/Token/死循环/熔断预算；</li>
 *     <li>每次行动观测后保存脱敏 {@link CheckpointEnvelope}，支持任意断点恢复续跑；</li>
 *     <li>通过 {@link ModelCallEndEvent} 与文本块字符估算累计单轮 Token。</li>
 * </ol>
 */
public final class AgentLoopRuntimeMiddleware implements MiddlewareBase {
    private final AgentScopeProperties properties;
    private final AgentRunCheckpointStore checkpointStore;
    private final MidRunSteeringCoordinator steeringCoordinator;
    private final AgentObservabilityStore observabilityStore;

    public AgentLoopRuntimeMiddleware(
            AgentScopeProperties properties,
            AgentRunCheckpointStore checkpointStore,
            MidRunSteeringCoordinator steeringCoordinator,
            AgentObservabilityStore observabilityStore
    ) {
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.checkpointStore = checkpointStore;
        this.steeringCoordinator = steeringCoordinator;
        this.observabilityStore = observabilityStore;
    }

    @Override
    public int order() {
        return 650;
    }

    @Override
    public Flux<AgentEvent> onReasoning(
            Agent agent,
            RuntimeContext ctx,
            ReasoningInput input,
            Function<ReasoningInput, Flux<AgentEvent>> next
    ) {
        if (!properties.getRuntime().isEnabled() || !isCoordinatorAgent(agent)) {
            return next.apply(input);
        }
        StudentRequestContext reqCtx = StudentRequestContext.from(ctx);
        if (reqCtx == null) {
            return next.apply(input);
        }

        ReasoningInput effectiveInput = input;

        // 1. 若在进入本轮推理前已触发 ABORT 或线程中断，立即保存暂停快照并受控停止
        if (reqCtx.isSteerAbortRequested() || Thread.currentThread().isInterrupted()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.PAUSED_FOR_STEER,
                    AgentStopReason.USER_STEER_ABORT, "已按您的暂停指令保留当前步级快照，可随时点击续跑恢复。");
        }

        // 2. 消费运行中用户中途干预指令（APPEND / REDIRECT / ABORT）
        if (steeringCoordinator != null) {
            List<SteerDirective> directives = steeringCoordinator.consumePendingDirectives(reqCtx.runId(), reqCtx.userId());
            if (!directives.isEmpty()) {
                List<String> appendedInstructions = new ArrayList<>();
                boolean hasRedirect = false;
                for (SteerDirective directive : directives) {
                    if (directive == null) {
                        continue;
                    }
                    if (directive.action() == SteerAction.ABORT) {
                        reqCtx.requestSteerAbort();
                        haltWithCheckpoint(ctx, reqCtx, AgentLoopState.PAUSED_FOR_STEER,
                                AgentStopReason.USER_STEER_ABORT, "已响应用户中途暂停指令并保存当前进度快照，随时可继续执行。");
                    }
                    if (directive.instruction() != null && !directive.instruction().isBlank()) {
                        String clean = sanitizeDirective(directive.instruction());
                        if (!clean.isBlank()) {
                            reqCtx.recordSteeringInstruction(clean);
                            if (directive.action() == SteerAction.REDIRECT) {
                                reqCtx.requestSteerRedirect();
                                hasRedirect = true;
                                appendedInstructions.add("[转向新目标] " + clean);
                            } else {
                                appendedInstructions.add("[补充约束] " + clean);
                            }
                        }
                    }
                }
                if (!appendedInstructions.isEmpty() && effectiveInput != null) {
                    String prefix = hasRedirect
                            ? "【学生中途转向新要求，请调整后续方向并立即响应以下更新】\n"
                            : "【学生中途补充要求，请结合以下补充说明继续完成】\n";
                    String combined = prefix + String.join("\n", appendedInstructions);
                    Msg steerMsg = Msg.builder()
                            .role(MsgRole.USER)
                            .name("user")
                            .textContent("<user_steering_update>\n" + combined + "\n</user_steering_update>")
                            .build();
                    List<Msg> nextMessages = new ArrayList<>(
                            effectiveInput.messages() == null ? List.of() : effectiveInput.messages());
                    nextMessages.add(steerMsg);
                    if (ctx != null && ctx.getAgentState() != null && ctx.getAgentState().contextMutable() != null) {
                        ctx.getAgentState().contextMutable().add(steerMsg);
                    }
                    effectiveInput = new ReasoningInput(nextMessages, effectiveInput.tools(), effectiveInput.options());
                }
            }
        }

        // 3. 安全条件与三类停止条件预算硬检查（先查循环/熔断，再查步数/时间/Token 上限）
        if (reqCtx.isLoopDetected()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.STOPPED_BY_BUDGET,
                    AgentStopReason.LOOP_DETECTED, reqCtx.loopInterruptionMessage());
        }
        if (reqCtx.isToolCircuitOpen()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.STOPPED_BY_BUDGET,
                    AgentStopReason.TOOL_CIRCUIT_OPEN, reqCtx.loopInterruptionMessage());
        }
        int currentSteps = reqCtx.stateMachine().currentStepIndex();
        int stepsSinceStart = Math.max(0, currentSteps - reqCtx.initialStepIndex());
        if (stepsSinceStart >= properties.getRuntime().getMaxLoopSteps()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.STOPPED_BY_BUDGET,
                    AgentStopReason.MAX_STEPS_EXCEEDED,
                    "当前已达到最大推理步数上限（" + properties.getRuntime().getMaxLoopSteps()
                            + " 步），已为您保存步级快照；您可补充指引后点击续跑继续。");
        }
        if (stepsSinceStart >= 1 && reqCtx.remainingTimeout().toMillis() < properties.getRuntime().getMinRemainingBudgetMs()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.STOPPED_BY_BUDGET,
                    AgentStopReason.TIME_BUDGET_EXCEEDED,
                    "当前剩余响应时间已接近预算下限，已安全保存阶段快照与中间结果，随时可续跑完成后续整理。");
        }
        if (reqCtx.estimatedTokens() > properties.getRuntime().getMaxTokensPerRun()) {
            haltWithCheckpoint(ctx, reqCtx, AgentLoopState.STOPPED_BY_BUDGET,
                    AgentStopReason.TOKEN_BUDGET_EXCEEDED,
                    "当前已达到单轮推理 Token 预算上限，已安全保存步级快照，可精简问题或点击续跑继续。");
        }

        // 4. 正常跃迁进入 REASONING
        reqCtx.tryTransitionLoopState(
                AgentLoopState.REASONING,
                null,
                null,
                0L,
                "开始第 " + (currentSteps + 1) + " 步推理决策",
                false
        );

        final int roughPromptTokens = estimatePromptTokens(effectiveInput);
        final boolean[] sawUsage = {false};

        return next.apply(effectiveInput)
                .doOnNext(event -> {
                    if (event instanceof TextBlockDeltaEvent delta && delta.getDelta() != null) {
                        reqCtx.appendPartialAnswer(delta.getDelta());
                        if (!sawUsage[0]) {
                            reqCtx.addEstimatedTokens(Math.max(1, delta.getDelta().length() / 2));
                        }
                    } else if (event instanceof ModelCallEndEvent callEnd && callEnd.getUsage() != null) {
                        ChatUsage usage = callEnd.getUsage();
                        int total = usage.getTotalTokens();
                        if (total <= 0) {
                            total = usage.getInputTokens() + usage.getOutputTokens() + usage.getReasoningTokens();
                        }
                        if (total > 0) {
                            sawUsage[0] = true;
                            reqCtx.addEstimatedTokens(total);
                        }
                    }
                })
                .doOnComplete(() -> {
                    if (!sawUsage[0] && roughPromptTokens > 0) {
                        reqCtx.addEstimatedTokens(roughPromptTokens);
                    }
                });
    }

    @Override
    public Flux<AgentEvent> onModelCall(
            Agent agent,
            RuntimeContext ctx,
            ModelCallInput input,
            Function<ModelCallInput, Flux<AgentEvent>> next
    ) {
        return next.apply(input);
    }

    @Override
    public Flux<AgentEvent> onActing(
            Agent agent,
            RuntimeContext ctx,
            ActingInput input,
            Function<ActingInput, Flux<AgentEvent>> next
    ) {
        if (!properties.getRuntime().isEnabled() || !isCoordinatorAgent(agent)) {
            return next.apply(input);
        }
        StudentRequestContext reqCtx = StudentRequestContext.from(ctx);
        if (reqCtx == null) {
            return next.apply(input);
        }

        String toolSummary = (input != null && input.toolCalls() != null && !input.toolCalls().isEmpty())
                ? input.toolCalls().get(0).getName()
                : null;
        reqCtx.tryTransitionLoopState(
                AgentLoopState.ACTING,
                null,
                toolSummary,
                0L,
                "执行受控工具调用" + (toolSummary == null ? "" : "（" + toolSummary + "）"),
                false
        );

        long actStartNanos = System.nanoTime();
        return next.apply(input)
                .doOnComplete(() -> {
                    long actDurationMs = Math.max(0L, (System.nanoTime() - actStartNanos) / 1_000_000L);
                    String summaryText = "第 " + reqCtx.stateMachine().currentStepIndex() + " 步工具观测已完成";
                    saveStepCheckpoint(ctx, reqCtx, AgentLoopState.OBSERVING, null, actDurationMs, summaryText);
                    reqCtx.tryTransitionLoopState(
                            AgentLoopState.OBSERVING,
                            null,
                            toolSummary,
                            actDurationMs,
                            summaryText,
                            true
                    );
                });
    }

    private void haltWithCheckpoint(
            RuntimeContext ctx,
            StudentRequestContext reqCtx,
            AgentLoopState targetState,
            AgentStopReason stopReason,
            String message
    ) {
        String safeMsg = (message == null || message.isBlank()) ? stopReason.label() : message;
        saveStepCheckpoint(ctx, reqCtx, targetState, stopReason, 0L, safeMsg);
        reqCtx.tryTransitionLoopState(targetState, stopReason, null, 0L, safeMsg, true);
        throw new AgentLoopStoppedException(targetState, stopReason, safeMsg);
    }

    public void saveStepCheckpoint(
            RuntimeContext ctx,
            StudentRequestContext reqCtx,
            AgentLoopState loopState,
            AgentStopReason stopReason,
            long durationMs,
            String summaryText
    ) {
        if (checkpointStore == null || reqCtx == null) {
            return;
        }
        AgentState state = ctx == null ? null : ctx.getAgentState();
        CheckpointEnvelope envelope = buildCheckpointEnvelope(
                reqCtx, state, loopState, stopReason, properties.getRuntime().getCheckpointTtl().toMillis());
        CheckpointSummary summary = envelope.toSummary(reqCtx.estimatedTokens(), durationMs, summaryText);
        checkpointStore.saveCheckpoint(
                envelope,
                summary,
                properties.getRuntime().getCheckpointTtl(),
                properties.getRuntime().getMaxCheckpointsPerRun()
        );
        int totalCkpts = reqCtx.incrementCheckpointCount();
        boolean terminal = loopState != null && loopState.isTerminal();
        boolean resumable = loopState != null && loopState.isResumableState();
        checkpointStore.saveRunMetadata(
                new RunMetadataEnvelope(
                        reqCtx.runId(),
                        reqCtx.userId(),
                        reqCtx.rawSessionId(),
                        reqCtx.originalQuestion(),
                        reqCtx.socraticMode(),
                        reqCtx.intentRoute() == null ? null : reqCtx.intentRoute().intent().name(),
                        loopState,
                        stopReason,
                        envelope.stepIndex(),
                        totalCkpts,
                        resumable,
                        terminal && !resumable,
                        envelope.timestamp(),
                        envelope.expiresAtEpochMs()
                ),
                properties.getRuntime().getCheckpointTtl()
        );
        if (observabilityStore != null) {
            observabilityStore.recordCheckpointSave();
        }
    }

    public static CheckpointEnvelope buildCheckpointEnvelope(
            StudentRequestContext reqCtx,
            AgentState state,
            AgentLoopState loopState,
            AgentStopReason stopReason,
            long ttlMillis
    ) {
        String stateJson = state == null ? null : state.toJson();
        String warmSummary = state == null ? "" : state.getSummary();
        String intentName = reqCtx.intentRoute() == null ? null : reqCtx.intentRoute().intent().name();
        long now = System.currentTimeMillis();
        return new CheckpointEnvelope(
                reqCtx.runId(),
                reqCtx.userId(),
                reqCtx.rawSessionId(),
                reqCtx.originalQuestion(),
                reqCtx.socraticMode(),
                intentName,
                reqCtx.stateMachine().currentStepIndex(),
                loopState == null ? reqCtx.stateMachine().currentState() : loopState,
                stopReason != null ? stopReason : reqCtx.stateMachine().stopReason(),
                stateJson,
                warmSummary,
                reqCtx.offloadedArtifactIds(),
                reqCtx.steeringInstructions(),
                reqCtx.partialAnswerSnapshot(),
                reqCtx.snapshotExecutionPlan(),
                Instant.ofEpochMilli(now).toString(),
                now + Math.max(60_000L, ttlMillis)
        );
    }

    private static boolean isCoordinatorAgent(Agent agent) {
        return agent == null || agent.getName() == null || "TutorCoordinator".equals(agent.getName());
    }

    private static int estimatePromptTokens(ReasoningInput input) {
        if (input == null || input.messages() == null) {
            return 0;
        }
        int chars = 0;
        for (Msg m : input.messages()) {
            if (m != null && m.getTextContent() != null) {
                chars += m.getTextContent().length();
            }
        }
        return Math.max(1, chars / 3);
    }

    private static String sanitizeDirective(String raw) {
        String clean = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(
                EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw));
        return clean == null ? "" : clean.replaceAll("[<>]", "").trim();
    }
}
