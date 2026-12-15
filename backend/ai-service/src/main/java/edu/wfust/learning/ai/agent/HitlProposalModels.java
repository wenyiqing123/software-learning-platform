package edu.wfust.learning.ai.agent;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.Size;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * HITL 三态人工审批行动提案模型、DTO 与脱敏视图转换。
 */
public final class HitlProposalModels {
    private HitlProposalModels() {
    }

    public enum HitlActionType {
        CREATE_LEARNING_NOTE("propose_create_learning_note", "保存学习笔记", "/notes"),
        CREATE_FLASHCARD("propose_create_flashcard", "加入概念闪卡", "/flashcards"),
        ADD_STUDY_PLAN_ITEM("propose_add_study_plan_item", "追加今日学习计划", "/study-plan"),
        SCHEDULE_WRONG_REVIEW("propose_schedule_wrong_review", "优先安排错题复习", "/review"),
        WORKSPACE_WRITE("workspace_write_file", "写入沙箱学习产物", "/tutor"),
        WORKSPACE_PATCH("workspace_patch_file", "修订沙箱学习产物", "/tutor");

        private final String toolName;
        private final String label;
        private final String defaultTargetPath;

        HitlActionType(String toolName, String label, String defaultTargetPath) {
            this.toolName = toolName;
            this.label = label;
            this.defaultTargetPath = defaultTargetPath;
        }

        public String toolName() {
            return toolName;
        }

        public String label() {
            return label;
        }

        public String defaultTargetPath() {
            return defaultTargetPath;
        }

        public static HitlActionType fromToolName(String toolName) {
            if (toolName == null) {
                return null;
            }
            for (HitlActionType type : values()) {
                if (type.toolName.equals(toolName)) {
                    return type;
                }
            }
            return null;
        }
    }

    public enum HitlProposalStatus {
        PENDING,
        APPROVED,
        REJECTED,
        EXPIRED,
        FAILED
    }

    /**
     * 内部持久化提案对象（采用 Jackson 2 注解以便与 AgentScope JsonCodec 兼容）。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    public record HitlProposal(
            @JsonProperty("proposalId") String proposalId,
            @JsonProperty("studentId") String studentId,
            @JsonProperty("sessionId") String sessionId,
            @JsonProperty("actionType") HitlActionType actionType,
            @JsonProperty("toolName") String toolName,
            @JsonProperty("title") String title,
            @JsonProperty("summary") String summary,
            @JsonProperty("payload") Map<String, Object> payload,
            @JsonProperty("editableFields") List<String> editableFields,
            @JsonProperty("status") HitlProposalStatus status,
            @JsonProperty("createdAt") long createdAt,
            @JsonProperty("expiresAt") long expiresAt,
            @JsonProperty("decidedAt") Long decidedAt,
            @JsonProperty("resultSummary") String resultSummary,
            @JsonProperty("resultResourceId") Long resultResourceId,
            @JsonProperty("targetPath") String targetPath,
            @JsonProperty("errorMessage") String errorMessage,
            @JsonProperty("rejectionReason") String rejectionReason
    ) {
        @JsonCreator
        public HitlProposal {
            payload = payload == null ? Map.of() : Map.copyOf(new LinkedHashMap<>(payload));
            editableFields = editableFields == null ? List.of() : List.copyOf(editableFields);
            status = status == null ? HitlProposalStatus.PENDING : status;
        }

        public HitlProposal withApproved(
                Map<String, Object> finalPayload,
                long decidedAtMs,
                String resultSummaryText,
                Long resourceId,
                String routePath
        ) {
            return new HitlProposal(
                    proposalId, studentId, sessionId, actionType, toolName, title, summary,
                    finalPayload == null ? payload : finalPayload,
                    editableFields, HitlProposalStatus.APPROVED,
                    createdAt, expiresAt, decidedAtMs,
                    resultSummaryText, resourceId, routePath, null, null
            );
        }

        public HitlProposal withFailed(Map<String, Object> updatedPayload, long decidedAtMs, String error) {
            return new HitlProposal(
                    proposalId, studentId, sessionId, actionType, toolName, title, summary,
                    updatedPayload == null ? payload : updatedPayload,
                    editableFields, HitlProposalStatus.FAILED,
                    createdAt, expiresAt, decidedAtMs,
                    null, null, targetPath, error, null
            );
        }

        public HitlProposal withRejected(long decidedAtMs, String reason) {
            return new HitlProposal(
                    proposalId, studentId, sessionId, actionType, toolName, title, summary,
                    payload, editableFields, HitlProposalStatus.REJECTED,
                    createdAt, expiresAt, decidedAtMs,
                    null, null, targetPath, null, reason
            );
        }

        public HitlProposal withExpired() {
            return new HitlProposal(
                    proposalId, studentId, sessionId, actionType, toolName, title, summary,
                    payload, editableFields, HitlProposalStatus.EXPIRED,
                    createdAt, expiresAt, decidedAt,
                    resultSummary, resultResourceId, targetPath, errorMessage, rejectionReason
            );
        }
    }

    /** 对前端展示与 SSE 推送的脱敏提案视图。 */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record HitlProposalView(
            String proposalId,
            String sessionId,
            String actionType,
            String actionLabel,
            String toolName,
            String title,
            String summary,
            Map<String, Object> payload,
            List<String> editableFields,
            String status,
            String createdAt,
            String expiresAt,
            long remainingSeconds,
            String targetPath,
            String resultSummary,
            Long resultResourceId,
            String errorMessage,
            String rejectionReason
    ) {
        public Map<String, Object> toSseMap() {
            Map<String, Object> map = new LinkedHashMap<>();
            map.put("proposalId", proposalId);
            if (sessionId != null) {
                map.put("sessionId", sessionId);
            }
            map.put("actionType", actionType);
            map.put("actionLabel", actionLabel);
            map.put("toolName", toolName);
            map.put("title", title);
            map.put("summary", summary);
            map.put("payload", payload == null ? Map.of() : payload);
            map.put("editableFields", editableFields == null ? List.of() : editableFields);
            map.put("status", status);
            map.put("createdAt", createdAt);
            map.put("expiresAt", expiresAt);
            map.put("remainingSeconds", remainingSeconds);
            if (targetPath != null) {
                map.put("targetPath", targetPath);
            }
            if (resultSummary != null) {
                map.put("resultSummary", resultSummary);
            }
            if (resultResourceId != null) {
                map.put("resultResourceId", resultResourceId);
            }
            if (errorMessage != null) {
                map.put("errorMessage", errorMessage);
            }
            if (rejectionReason != null) {
                map.put("rejectionReason", rejectionReason);
            }
            return map;
        }
    }

    public record ApproveHitlRequest(Map<String, Object> overrides) {
    }

    public record RejectHitlRequest(@Size(max = 200) String reason) {
    }

    public record HitlDecisionResponse(
            HitlProposalView proposal,
            boolean idempotentReplay,
            boolean memoryRecorded
    ) {
    }

    public static HitlProposalView toView(HitlProposal proposal, long nowEpochMillis) {
        HitlProposalStatus effectiveStatus = proposal.status();
        if (effectiveStatus == HitlProposalStatus.PENDING && nowEpochMillis > proposal.expiresAt()) {
            effectiveStatus = HitlProposalStatus.EXPIRED;
        }
        long remainingSec = Math.max(0L, (proposal.expiresAt() - nowEpochMillis) / 1000L);
        String routePath = proposal.targetPath() != null && !proposal.targetPath().isBlank()
                ? proposal.targetPath()
                : (proposal.actionType() == null ? "/" : proposal.actionType().defaultTargetPath());
        return new HitlProposalView(
                proposal.proposalId(),
                proposal.sessionId(),
                proposal.actionType() == null ? "" : proposal.actionType().name(),
                proposal.actionType() == null ? "学习行动提案" : proposal.actionType().label(),
                proposal.toolName(),
                scrubSensitiveText(proposal.title()),
                scrubSensitiveText(proposal.summary()),
                sanitizePayloadForDisplay(proposal.payload()),
                proposal.editableFields(),
                effectiveStatus.name(),
                Instant.ofEpochMilli(proposal.createdAt()).toString(),
                Instant.ofEpochMilli(proposal.expiresAt()).toString(),
                effectiveStatus == HitlProposalStatus.PENDING ? remainingSec : 0L,
                routePath,
                scrubSensitiveText(proposal.resultSummary()),
                proposal.resultResourceId(),
                scrubSensitiveText(proposal.errorMessage()),
                scrubSensitiveText(proposal.rejectionReason())
        );
    }

    public static String scrubSensitiveText(String raw) {
        if (raw == null) {
            return null;
        }
        String clean = EvidenceAndAntiCheatMiddleware.scrubModelOutput(raw);
        clean = EvidenceAndAntiCheatMiddleware.scrubToolAnswers(clean);
        return clean.strip();
    }

    private static Map<String, Object> sanitizePayloadForDisplay(Map<String, Object> rawPayload) {
        if (rawPayload == null || rawPayload.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> clean = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : rawPayload.entrySet()) {
            String key = entry.getKey();
            if (key == null) {
                continue;
            }
            String lower = key.trim().toLowerCase(java.util.Locale.ROOT);
            if (LearningContextClient.FORBIDDEN_ANSWER_KEYS.contains(lower)) {
                continue;
            }
            Object val = entry.getValue();
            if (val instanceof String s) {
                clean.put(key, scrubSensitiveText(s));
            } else {
                clean.put(key, val);
            }
        }
        return Map.copyOf(clean);
    }
}
