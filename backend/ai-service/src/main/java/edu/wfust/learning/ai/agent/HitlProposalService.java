package edu.wfust.learning.ai.agent;

import edu.wfust.learning.ai.AiFailure;
import edu.wfust.learning.ai.agent.HitlProposalModels.ApproveHitlRequest;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlActionType;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlDecisionResponse;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposal;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalStatus;
import edu.wfust.learning.ai.agent.HitlProposalModels.HitlProposalView;
import edu.wfust.learning.ai.agent.HitlProposalModels.RejectHitlRequest;
import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.agent.workspace.WorkspaceModels.WorkspaceWriteResult;
import edu.wfust.learning.common.TraceHeaders;
import io.agentscope.core.message.AssistantMessage;
import io.agentscope.core.message.Msg;
import io.agentscope.core.message.MsgRole;
import io.agentscope.core.message.UserMessage;
import io.agentscope.core.state.AgentState;
import io.agentscope.core.state.AgentStateStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * HITL 人工审批原子状态机服务：
 * - 强制 studentId == currentUserId 归属隔离（越权 403，过期 410，冲突 409，幂等重放终态）；
 * - 使用 Redis SET NX EX 锁防双击并发重复落库；
 * - 透传学生 JWT + X-Request-Id + X-Idempotency-Key 调用 learning-service 落库；
 * - 将批准执行结果与用户拒绝决定均回写 AgentStateStore 对应学生会话记忆。
 */
@Service
public class HitlProposalService {
    private static final Logger log = LoggerFactory.getLogger(HitlProposalService.class);
    static final String AGENT_STATE_KEY = "agent_state";

    private final HitlProposalStore proposalStore;
    private final LearningWriteClient writeClient;
    private final AgentStateStore agentStateStore;
    private final AgentScopeProperties properties;
    private final Clock clock;
    private final AgentObservabilityStore observabilityStore;
    private final SessionWorkspaceFileService workspaceFileService;

    public HitlProposalService(
            HitlProposalStore proposalStore,
            LearningWriteClient writeClient,
            AgentStateStore agentStateStore,
            AgentScopeProperties properties
    ) {
        this(proposalStore, writeClient, agentStateStore, properties, Clock.systemUTC(), null, null);
    }

    public HitlProposalService(
            HitlProposalStore proposalStore,
            LearningWriteClient writeClient,
            AgentStateStore agentStateStore,
            AgentScopeProperties properties,
            Clock clock
    ) {
        this(proposalStore, writeClient, agentStateStore, properties, clock, null, null);
    }

    @Autowired
    public HitlProposalService(
            HitlProposalStore proposalStore,
            LearningWriteClient writeClient,
            AgentStateStore agentStateStore,
            AgentScopeProperties properties,
            ObjectProvider<AgentObservabilityStore> observabilityProvider,
            ObjectProvider<SessionWorkspaceFileService> workspaceProvider
    ) {
        this(
                proposalStore,
                writeClient,
                agentStateStore,
                properties,
                Clock.systemUTC(),
                observabilityProvider == null ? null : observabilityProvider.getIfAvailable(),
                workspaceProvider == null ? null : workspaceProvider.getIfAvailable()
        );
    }

    HitlProposalService(
            HitlProposalStore proposalStore,
            LearningWriteClient writeClient,
            AgentStateStore agentStateStore,
            AgentScopeProperties properties,
            Clock clock,
            AgentObservabilityStore observabilityStore
    ) {
        this(proposalStore, writeClient, agentStateStore, properties, clock, observabilityStore, null);
    }

    HitlProposalService(
            HitlProposalStore proposalStore,
            LearningWriteClient writeClient,
            AgentStateStore agentStateStore,
            AgentScopeProperties properties,
            Clock clock,
            AgentObservabilityStore observabilityStore,
            SessionWorkspaceFileService workspaceFileService
    ) {
        this.proposalStore = proposalStore;
        this.writeClient = writeClient;
        this.agentStateStore = agentStateStore;
        this.properties = properties == null ? new AgentScopeProperties() : properties;
        this.clock = clock == null ? Clock.systemUTC() : clock;
        this.observabilityStore = observabilityStore;
        this.workspaceFileService = workspaceFileService;
    }

    public List<HitlProposalView> listProposals(String studentId, String sessionIdFilter) {
        if (studentId == null || studentId.isBlank()) {
            return List.of();
        }
        long now = clock.instant().toEpochMilli();
        List<HitlProposal> raw = proposalStore.listByStudent(studentId, sessionIdFilter);
        List<HitlProposalView> views = new ArrayList<>(raw.size());
        for (HitlProposal p : raw) {
            if (p.status() == HitlProposalStatus.PENDING && now > p.expiresAt()) {
                HitlProposal expired = p.withExpired();
                proposalStore.save(expired);
                views.add(HitlProposalModels.toView(expired, now));
            } else {
                views.add(HitlProposalModels.toView(p, now));
            }
        }
        return List.copyOf(views);
    }

    public HitlDecisionResponse approve(
            String studentId,
            String proposalId,
            String authorizationHeader,
            ApproveHitlRequest request
    ) {
        HitlProposal proposal = loadOwnedProposal(studentId, proposalId);
        long now = clock.instant().toEpochMilli();

        if (proposal.status() == HitlProposalStatus.APPROVED) {
            return new HitlDecisionResponse(HitlProposalModels.toView(proposal, now), true, true);
        }
        if (proposal.status() == HitlProposalStatus.REJECTED) {
            throw new AiFailure(HttpStatus.CONFLICT, "HITL_ALREADY_REJECTED", "该建议已被拒绝，无法再次确认执行。", true);
        }
        if (proposal.status() == HitlProposalStatus.EXPIRED || now > proposal.expiresAt()) {
            if (proposal.status() != HitlProposalStatus.EXPIRED) {
                proposalStore.save(proposal.withExpired());
                recordHitlDecisionObs(null, studentId, proposal, proposal.status().name(), "EXPIRED", 0L);
            }
            throw new AiFailure(HttpStatus.GONE, "HITL_PROPOSAL_EXPIRED", "该学习行动建议已超过有效期，请向助教重新发起生成。", true);
        }

        Duration lockTtl = properties.getHitl().getLockTtl();
        String lockToken = UUID.randomUUID().toString();
        if (!proposalStore.tryAcquireExecutionLock(proposal.proposalId(), lockToken, lockTtl)) {
            throw new AiFailure(HttpStatus.CONFLICT, "HITL_LOCK_BUSY", "正在执行该操作，请勿重复点击。", true);
        }

        try {
            HitlProposal latest = loadOwnedProposal(studentId, proposalId);
            long checkTime = clock.instant().toEpochMilli();
            if (latest.status() == HitlProposalStatus.APPROVED) {
                return new HitlDecisionResponse(HitlProposalModels.toView(latest, checkTime), true, true);
            }
            if (latest.status() == HitlProposalStatus.REJECTED) {
                throw new AiFailure(HttpStatus.CONFLICT, "HITL_ALREADY_REJECTED", "该建议已被拒绝，无法再次确认执行。", true);
            }
            if (latest.status() == HitlProposalStatus.EXPIRED || checkTime > latest.expiresAt()) {
                proposalStore.save(latest.withExpired());
                recordHitlDecisionObs(null, studentId, latest, latest.status().name(), "EXPIRED", 0L);
                throw new AiFailure(HttpStatus.GONE, "HITL_PROPOSAL_EXPIRED", "该学习行动建议已超过有效期，请向助教重新发起生成。", true);
            }

            Map<String, Object> effectivePayload = applySafeOverrides(latest, request);
            String traceId = MDC.get(TraceHeaders.MDC_KEY);
            long startedNanos = System.nanoTime();
            try {
                LearningWriteClient.ExecutionOutcome outcome;
                if (latest.actionType() == HitlActionType.WORKSPACE_WRITE
                        || latest.actionType() == HitlActionType.WORKSPACE_PATCH) {
                    outcome = executeWorkspaceProposal(studentId, latest, effectivePayload);
                } else {
                    outcome = writeClient.executeApprovedProposal(
                            latest, effectivePayload, authorizationHeader, traceId);
                }
                long decidedAt = clock.instant().toEpochMilli();
                HitlProposal approved = latest.withApproved(
                        effectivePayload,
                        decidedAt,
                        outcome.resultSummary(),
                        outcome.resourceId(),
                        outcome.targetPath()
                );
                proposalStore.save(approved);
                boolean recorded = appendDecisionToSessionMemory(
                        studentId,
                        approved,
                        "学生已确认执行「" + approved.actionType().label() + "：" + approved.title() + "」，执行结果：" + outcome.resultSummary()
                );
                long durationMs = Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
                recordHitlDecisionObs(traceId, studentId, approved, latest.status().name(), "APPROVED", durationMs);
                return new HitlDecisionResponse(HitlProposalModels.toView(approved, decidedAt), false, recorded);
            } catch (RuntimeException ex) {
                long failedAt = clock.instant().toEpochMilli();
                String failureMsg = ex instanceof AiFailure known
                        ? known.getMessage()
                        : "执行该学习操作时下游服务暂未响应，请稍后重试。";
                HitlProposal failed = latest.withFailed(effectivePayload, failedAt, failureMsg);
                proposalStore.save(failed);
                appendDecisionToSessionMemory(
                        studentId,
                        failed,
                        "学生确认执行「" + failed.actionType().label() + "：" + failed.title() + "」时未能完成：" + failureMsg
                );
                long durationMs = Math.max(0L, (System.nanoTime() - startedNanos) / 1_000_000L);
                recordHitlDecisionObs(traceId, studentId, failed, latest.status().name(), "FAILED", durationMs);
                throw ex;
            }
        } finally {
            proposalStore.releaseExecutionLock(proposal.proposalId(), lockToken);
        }
    }

    public HitlDecisionResponse reject(String studentId, String proposalId, RejectHitlRequest request) {
        HitlProposal proposal = loadOwnedProposal(studentId, proposalId);
        long now = clock.instant().toEpochMilli();

        if (proposal.status() == HitlProposalStatus.REJECTED) {
            return new HitlDecisionResponse(HitlProposalModels.toView(proposal, now), true, true);
        }
        if (proposal.status() == HitlProposalStatus.APPROVED) {
            throw new AiFailure(HttpStatus.CONFLICT, "HITL_ALREADY_APPROVED", "该建议已确认执行完成，无法再拒绝。", true);
        }
        if (proposal.status() == HitlProposalStatus.EXPIRED || now > proposal.expiresAt()) {
            if (proposal.status() != HitlProposalStatus.EXPIRED) {
                proposalStore.save(proposal.withExpired());
                recordHitlDecisionObs(null, studentId, proposal, proposal.status().name(), "EXPIRED", 0L);
            }
            throw new AiFailure(HttpStatus.GONE, "HITL_PROPOSAL_EXPIRED", "该学习行动建议已超过有效期。", true);
        }

        Duration lockTtl = properties.getHitl().getLockTtl();
        String lockToken = UUID.randomUUID().toString();
        if (!proposalStore.tryAcquireExecutionLock(proposal.proposalId(), lockToken, lockTtl)) {
            throw new AiFailure(HttpStatus.CONFLICT, "HITL_LOCK_BUSY", "正在处理该提案状态，请稍后再试。", true);
        }
        try {
            HitlProposal latest = loadOwnedProposal(studentId, proposalId);
            long checkTime = clock.instant().toEpochMilli();
            if (latest.status() == HitlProposalStatus.REJECTED) {
                return new HitlDecisionResponse(HitlProposalModels.toView(latest, checkTime), true, true);
            }
            if (latest.status() == HitlProposalStatus.APPROVED) {
                throw new AiFailure(HttpStatus.CONFLICT, "HITL_ALREADY_APPROVED", "该建议已确认执行完成，无法再拒绝。", true);
            }
            if (latest.status() == HitlProposalStatus.EXPIRED || checkTime > latest.expiresAt()) {
                proposalStore.save(latest.withExpired());
                recordHitlDecisionObs(null, studentId, latest, latest.status().name(), "EXPIRED", 0L);
                throw new AiFailure(HttpStatus.GONE, "HITL_PROPOSAL_EXPIRED", "该学习行动建议已超过有效期。", true);
            }

            String cleanReason = request == null || request.reason() == null
                    ? "暂不需要执行该操作"
                    : limitAndClean(request.reason(), 180, "暂不需要执行该操作");
            long decidedAt = clock.instant().toEpochMilli();
            HitlProposal rejected = latest.withRejected(decidedAt, cleanReason);
            proposalStore.save(rejected);
            boolean recorded = appendDecisionToSessionMemory(
                    studentId,
                    rejected,
                    "学生已拒绝行动建议「" + rejected.actionType().label() + "：" + rejected.title() + "」（原因：" + cleanReason + "）。"
            );
            recordHitlDecisionObs(MDC.get(TraceHeaders.MDC_KEY), studentId, rejected, latest.status().name(), "REJECTED", 0L);
            return new HitlDecisionResponse(HitlProposalModels.toView(rejected, decidedAt), false, recorded);
        } finally {
            proposalStore.releaseExecutionLock(proposal.proposalId(), lockToken);
        }
    }

    private void recordHitlDecisionObs(
            String traceId,
            String studentId,
            HitlProposal proposal,
            String previousStatus,
            String finalStatus,
            long durationMs
    ) {
        if (observabilityStore == null || proposal == null) {
            return;
        }
        String actionName = proposal.actionType() == null ? "" : proposal.actionType().name();
        String effectiveTrace = traceId != null ? traceId : MDC.get(TraceHeaders.MDC_KEY);
        observabilityStore.recordHitlDecision(
                effectiveTrace,
                studentId,
                proposal.sessionId(),
                actionName,
                previousStatus,
                finalStatus,
                durationMs
        );
    }

    private LearningWriteClient.ExecutionOutcome executeWorkspaceProposal(
            String studentId,
            HitlProposal proposal,
            Map<String, Object> effectivePayload
    ) {
        if (workspaceFileService == null) {
            throw new AiFailure(HttpStatus.SERVICE_UNAVAILABLE, "WORKSPACE_UNAVAILABLE", "沙箱工作区服务暂不可用。", true);
        }
        String sessionId = proposal.sessionId();
        String filename = String.valueOf(effectivePayload.getOrDefault("filename", ""));
        WorkspaceWriteResult result;
        if (proposal.actionType() == HitlActionType.WORKSPACE_WRITE) {
            String content = String.valueOf(effectivePayload.getOrDefault("content", ""));
            String summary = String.valueOf(effectivePayload.getOrDefault("summary", ""));
            result = workspaceFileService.writeFile(studentId, sessionId, filename, content, summary);
        } else {
            String target = String.valueOf(effectivePayload.getOrDefault("targetSnippet", ""));
            String replacement = String.valueOf(effectivePayload.getOrDefault("replacementSnippet", ""));
            String reason = String.valueOf(effectivePayload.getOrDefault("reason", ""));
            result = workspaceFileService.patchFile(studentId, sessionId, filename, target, replacement, reason);
        }
        return new LearningWriteClient.ExecutionOutcome(
                null,
                "已写入会话工作区「" + result.file().filename() + "」（v" + result.file().revision() + "）",
                "/tutor"
        );
    }

    private HitlProposal loadOwnedProposal(String studentId, String proposalId) {
        if (studentId == null || studentId.isBlank()) {
            throw new AiFailure(HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "未登录用户无法访问审批提案。", true);
        }
        HitlProposal proposal = proposalStore.findById(proposalId)
                .orElseThrow(() -> new AiFailure(HttpStatus.NOT_FOUND, "HITL_PROPOSAL_NOT_FOUND", "未找到对应的学习行动提案或已失效。", true));
        if (!studentId.trim().equals(proposal.studentId())) {
            throw new AiFailure(HttpStatus.FORBIDDEN, "FORBIDDEN", "无权操作其他学生的学习行动提案。", true);
        }
        return proposal;
    }

    /**
     * 仅允许在白名单内微调展示/编辑字段（防篡改目标 ID、知识点归属或题号）。
     */
    static Map<String, Object> applySafeOverrides(HitlProposal proposal, ApproveHitlRequest request) {
        Map<String, Object> merged = new LinkedHashMap<>(proposal.payload() == null ? Map.of() : proposal.payload());
        if (request == null || request.overrides() == null || request.overrides().isEmpty()) {
            return Map.copyOf(merged);
        }
        Map<String, Object> overrides = request.overrides();
        if (proposal.actionType() == HitlActionType.CREATE_LEARNING_NOTE) {
            if (overrides.containsKey("title")) {
                String cleanTitle = limitAndClean(overrides.get("title"), 120, String.valueOf(merged.getOrDefault("title", "学习笔记")));
                merged.put("title", cleanTitle);
            }
            if (overrides.containsKey("content")) {
                String cleanContent = limitAndClean(overrides.get("content"), 4000, "");
                if (cleanContent.isBlank()) {
                    throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_HITL_OVERRIDE", "笔记正文不能为空。", true);
                }
                merged.put("content", cleanContent);
            }
        } else if (proposal.actionType() == HitlActionType.ADD_STUDY_PLAN_ITEM) {
            if (overrides.containsKey("minutes")) {
                Integer mins = LearningWriteClient.positiveInt(overrides.get("minutes"));
                if (mins == null || mins < 5 || mins > 60) {
                    throw new AiFailure(HttpStatus.BAD_REQUEST, "INVALID_HITL_OVERRIDE", "学习计划任务时长须在 5–60 分钟之间。", true);
                }
                merged.put("minutes", mins);
            }
            if (overrides.containsKey("reason")) {
                String cleanReason = limitAndClean(overrides.get("reason"), 240, String.valueOf(merged.getOrDefault("reason", "")));
                merged.put("reason", cleanReason);
            }
        } else if (proposal.actionType() == HitlActionType.WORKSPACE_WRITE) {
            if (overrides.containsKey("content")) {
                String cleanContent = SessionWorkspaceFileService.sanitizeAndVerifyContent(
                        String.valueOf(overrides.get("content")));
                merged.put("content", cleanContent);
            }
        }
        return Map.copyOf(merged);
    }

    /**
     * 将审批通过/拒绝回执写入 AgentStateStore，保持严格的 USER -> ASSISTANT 角色交替，确保下轮对话感知最新状态。
     */
    boolean appendDecisionToSessionMemory(String studentId, HitlProposal proposal, String decisionLine) {
        if (agentStateStore == null || proposal == null || proposal.sessionId() == null || proposal.sessionId().isBlank()) {
            return false;
        }
        String scopedSessionId = "tutor:" + proposal.sessionId().trim();
        try {
            AgentState existing = agentStateStore
                    .get(studentId, scopedSessionId, AGENT_STATE_KEY, AgentState.class)
                    .orElseGet(() -> AgentState.builder()
                            .userId(studentId)
                            .sessionId(scopedSessionId)
                            .summary("")
                            .context(List.of())
                            .build());
            List<Msg> mutable = new ArrayList<>(existing.getContext());
            // 确保若上一条意外是 USER，先补一条 ASSISTANT 保持严格角色交替
            if (!mutable.isEmpty() && mutable.getLast().getRole() == MsgRole.USER) {
                mutable.add(AssistantMessage.builder().textContent("收到前序提问。").build());
            }
            String safeLine = HitlProposalModels.scrubSensitiveText(decisionLine);
            mutable.add(new UserMessage("[学习行动审批回执] " + safeLine));
            mutable.add(AssistantMessage.builder()
                    .textContent("已记录本次行动审批状态，后续答疑与学习规划将据此衔接。")
                    .build());

            AgentState updated = AgentState.builder()
                    .sessionId(existing.getSessionId() != null ? existing.getSessionId() : scopedSessionId)
                    .userId(existing.getUserId() != null ? existing.getUserId() : studentId)
                    .summary(existing.getSummary())
                    .context(mutable)
                    .replyId(existing.getReplyId())
                    .curIter(existing.getCurIter())
                    .shutdownInterrupted(existing.isShutdownInterrupted())
                    .permissionContext(existing.getPermissionContext())
                    .toolContext(existing.getToolContext())
                    .tasksContext(existing.getTasksContext())
                    .planModeContext(existing.getPlanModeContext())
                    .build();
            agentStateStore.save(studentId, scopedSessionId, AGENT_STATE_KEY, updated);
            return true;
        } catch (RuntimeException ex) {
            log.warn("Failed to record HITL decision into AgentStateStore (student={}, session={}): {}",
                    studentId, scopedSessionId, ex.getMessage());
            return false;
        }
    }

    private static String limitAndClean(Object raw, int maxChars, String fallback) {
        if (raw == null) {
            return fallback;
        }
        String clean = HitlProposalModels.scrubSensitiveText(String.valueOf(raw));
        if (clean == null || clean.isBlank()) {
            return fallback;
        }
        return clean.length() <= maxChars ? clean : clean.substring(0, maxChars);
    }
}
