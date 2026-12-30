package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AnswerRequest;
import edu.wfust.learning.ai.agent.AgentExecutionModels.AgentTraceStep;
import edu.wfust.learning.ai.agent.AgentExecutionModels.StudentRequestContext;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * 协作者：承载会话冷启动水合（hydrateSessionStateIfMissing）、远程早期对话混合召回（recallRemoteHistoryIfNeeded）
 * 与跨轮未决 ASKING 挂起状态预清理（settleStalePendingConfirmationsIfPresent），从超长类 TutorAgentOrchestrator 中剥离。
 */
final class TutorSessionHydrationCoordinator {
    private static final Logger log = LoggerFactory.getLogger(TutorSessionHydrationCoordinator.class);

    private TutorSessionHydrationCoordinator() {
    }

    static boolean hydrateSessionStateIfMissing(
            String userId,
            String scopedSessionId,
            AnswerRequest request,
            StudentRequestContext reqCtx,
            AgentStateStore agentStateStore,
            LearningContextClient learningContextClient,
            AgentScopeProperties properties,
            ContextSummaryRefiner contextSummaryRefiner,
            AgentObservabilityStore observabilityStore
    ) {
        if (agentStateStore == null || scopedSessionId == null || userId == null || userId.isBlank()
                || "anonymous".equalsIgnoreCase(userId.trim()) || request == null) {
            return false;
        }
        List<Msg> hydratedMessages = new ArrayList<>();
        List<LearningContextClient.HydratedHistoryEntry> remote = List.of();
        String rawSession = request.sessionId();
        if (learningContextClient != null && rawSession != null && !rawSession.isBlank()) {
            remote = learningContextClient.fetchSessionHistoryForHydration(reqCtx, rawSession, 40);
            for (LearningContextClient.HydratedHistoryEntry entry : remote) {
                String clean = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(entry.content());
                if (clean.isBlank()) {
                    continue;
                }
                if ("ASSISTANT".equals(entry.role())) {
                    hydratedMessages.add(new AssistantMessage(clean));
                } else {
                    hydratedMessages.add(new UserMessage(clean));
                }
            }
        }
        if (!remote.isEmpty() && remote.size() > 4) {
            applyHistoryTurnRecall(request, reqCtx, remote);
        }
        if (hydratedMessages.isEmpty() && !request.historyMessages().isEmpty()) {
            for (String raw : request.historyMessages()) {
                String clean = InputGuardAndBudgetMiddleware.neutralizeClosingDelimiters(raw);
                if (!clean.isBlank()) {
                    hydratedMessages.add(new UserMessage(truncate(clean, 400)));
                }
            }
        }
        if (hydratedMessages.isEmpty()) {
            return false;
        }
        int keepRecent = Math.min(4, hydratedMessages.size());
        int splitIdx = hydratedMessages.size() - keepRecent;
        List<Msg> older = splitIdx > 0 ? hydratedMessages.subList(0, splitIdx) : List.of();
        List<Msg> tail = new ArrayList<>(hydratedMessages.subList(splitIdx, hydratedMessages.size()));
        int maxSummaryChars = properties == null ? 1800 : properties.getCompaction().getMaxSummaryChars();
        String hydratedSummary = older.isEmpty()
                ? ""
                : ContextCompactionMiddleware.buildHydratedSummary(older, reqCtx, maxSummaryChars);
        AgentState state = AgentState.builder()
                .userId(userId)
                .sessionId(scopedSessionId)
                .summary(hydratedSummary)
                .context(tail)
                .build();
        try {
            agentStateStore.save(userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, state);
            if (!older.isEmpty() && properties != null && properties.getCompaction().isAsyncLlmSummaryEnabled()
                    && contextSummaryRefiner != null) {
                StringBuilder transcript = new StringBuilder();
                for (Msg m : older) {
                    String prefix = m.getRole() == MsgRole.ASSISTANT ? "助教：" : "学生：";
                    transcript.append(prefix).append(truncate(m.getTextContent(), 200)).append('\n');
                }
                contextSummaryRefiner.refineAsync(
                        userId,
                        scopedSessionId,
                        hydratedSummary,
                        transcript.toString().trim(),
                        properties.getCompaction().getLlmSummaryMaxTokens(),
                        properties.getCompaction().getLlmSummaryTimeoutMs(),
                        maxSummaryChars,
                        agentStateStore,
                        observabilityStore
                );
            }
            return true;
        } catch (RuntimeException ex) {
            log.debug("Session hydration persistence skipped (session={}): {}", scopedSessionId, ex.getMessage());
            return false;
        }
    }

    static void recallRemoteHistoryIfNeeded(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            LearningContextClient learningContextClient
    ) {
        if (learningContextClient == null || request == null || reqCtx == null) {
            return;
        }
        if ("anonymous".equalsIgnoreCase(String.valueOf(reqCtx.userId()).trim())) {
            return;
        }
        String rawSession = request.sessionId();
        if (rawSession == null || rawSession.isBlank() || !SessionHistoryRecallScorer.shouldRecallRemote(request.effectiveQuestion())) {
            return;
        }
        List<LearningContextClient.HydratedHistoryEntry> remote =
                learningContextClient.fetchSessionHistoryForHydration(reqCtx, rawSession, 40);
        if (remote.size() > 4) {
            applyHistoryTurnRecall(request, reqCtx, remote);
        }
    }

    static void applyHistoryTurnRecall(
            AnswerRequest request,
            StudentRequestContext reqCtx,
            List<LearningContextClient.HydratedHistoryEntry> remote
    ) {
        List<SessionHistoryRecallScorer.HistoryTurn> olderTurns = SessionHistoryRecallScorer.groupOlderTurns(remote, 4);
        if (olderTurns.isEmpty()) {
            return;
        }
        List<String> focusEntities = new ArrayList<>();
        if (request.entities() != null) {
            focusEntities.addAll(request.entities());
        }
        if (reqCtx.entities() != null) {
            for (var entity : reqCtx.entities()) {
                if (entity != null && entity.canonicalName() != null && !entity.canonicalName().isBlank()) {
                    focusEntities.add(entity.canonicalName());
                }
            }
        }
        List<SessionHistoryRecallScorer.HistoryTurn> recalled = SessionHistoryRecallScorer.recallTopTurns(
                request.effectiveQuestion(), focusEntities, olderTurns, 2, 0.25);
        String block = SessionHistoryRecallScorer.formatRecallBlock(recalled);
        if (!block.isBlank()) {
            reqCtx.setRecalledHistoryBlock(block);
            AgentTraceStep step = new AgentTraceStep(
                    "history-recall", "agent", "TutorCoordinator", null,
                    "recalled", "success", "已从早期对话召回 " + recalled.size() + " 轮相关上下文", null);
            reqCtx.addOrUpdateStep(step);
            reqCtx.emitTrace("agent_step", TraceAndMetricsMiddleware.stepPayload(step, reqCtx.traceId()));
        }
    }

    static void settleStalePendingConfirmationsIfPresent(
            String userId,
            String scopedSessionId,
            AgentStateStore agentStateStore
    ) {
        if (agentStateStore == null || scopedSessionId == null || userId == null || userId.isBlank()) {
            return;
        }
        try {
            var existingOpt = agentStateStore.get(
                    userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, AgentState.class);
            if (existingOpt.isEmpty()) {
                return;
            }
            AgentState state = existingOpt.get();
            if (InputGuardAndBudgetMiddleware.resolveStalePendingConfirmations(state) > 0) {
                agentStateStore.save(userId, scopedSessionId, HitlProposalService.AGENT_STATE_KEY, state);
            }
        } catch (RuntimeException ignored) {
            // 持久化存储异常不阻断主问答链路，Middleware 内仍保留二次兜底
        }
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }
}
