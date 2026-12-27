package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import edu.wfust.learning.ai.FeynmanEvaluateResponse.TripleEvidence;
import io.agentscope.core.state.State;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * 逆向费曼“给迷糊学伴挑错”可教智能体（Teachable Agent）请求、白名单响应与单键隔离会话状态模型。
 * 安全红线：TuteeChallengeResponse 严禁包含 groundTruthTriple、flawType 或 corruptedTriple 等答案字段。
 */
public final class FeynmanTuteeModels {

    private FeynmanTuteeModels() {
    }

    public record TuteeChallengeRequest(
            @NotBlank(message = "knowledgePoint 不能为空")
            @Size(max = 100, message = "knowledgePoint 长度不能超过 100 个字符")
            String knowledgePoint,
            @Size(max = 64, message = "sessionId 长度不能超过 64 个字符")
            @Pattern(regexp = "^$|^[A-Za-z0-9._-]+$", message = "sessionId 格式不合法")
            String sessionId,
            Boolean nextRound
    ) {
    }

    public record TuteeChallengeResponse(
            boolean available,
            String sessionId,
            int round,
            String knowledgePoint,
            String tuteeNote,
            String tuteeQuestion,
            String hintPrompt
    ) {
    }

    public record TuteeVerifyRequest(
            @NotBlank(message = "sessionId 不能为空")
            @Size(max = 64, message = "sessionId 长度不能超过 64 个字符")
            @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "sessionId 格式不合法")
            String sessionId,
            @NotBlank(message = "knowledgePoint 不能为空")
            @Size(max = 100, message = "knowledgePoint 长度不能超过 100 个字符")
            String knowledgePoint,
            @NotBlank(message = "studentCritique 不能为空")
            @Size(min = 4, max = 2000, message = "纠偏说明长度需在 4 到 2000 个字符之间")
            String studentCritique
    ) {
    }

    public record TuteeVerifyResponse(
            String sessionId,
            int round,
            String knowledgePoint,
            boolean errorDetected,
            boolean conceptRepaired,
            int coveredCount,
            int missingCount,
            int misconceptionCount,
            double comprehensionScore,
            String flawTypeLabel,
            TripleEvidence groundTruthTriple,
            String tuteeReply,
            String diagnosticFeedback,
            boolean canTryAnotherFlaw
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FeynmanTuteeSessionState(
            @JsonProperty("sessionId") String sessionId,
            @JsonProperty("userId") String userId,
            @JsonProperty("knowledgePoint") String knowledgePoint,
            @JsonProperty("round") int round,
            @JsonProperty("flawType") String flawType,
            @JsonProperty("flawTypeLabel") String flawTypeLabel,
            @JsonProperty("groundTruth") FeynmanSessionState.TripleItem groundTruth,
            @JsonProperty("corruptedTriple") FeynmanSessionState.TripleItem corruptedTriple,
            @JsonProperty("corruptedStatement") String corruptedStatement,
            @JsonProperty("nonSpoilerHint") String nonSpoilerHint,
            @JsonProperty("tuteeNote") String tuteeNote
    ) implements State {
        @JsonCreator
        public FeynmanTuteeSessionState(
                @JsonProperty("sessionId") String sessionId,
                @JsonProperty("userId") String userId,
                @JsonProperty("knowledgePoint") String knowledgePoint,
                @JsonProperty("round") int round,
                @JsonProperty("flawType") String flawType,
                @JsonProperty("flawTypeLabel") String flawTypeLabel,
                @JsonProperty("groundTruth") FeynmanSessionState.TripleItem groundTruth,
                @JsonProperty("corruptedTriple") FeynmanSessionState.TripleItem corruptedTriple,
                @JsonProperty("corruptedStatement") String corruptedStatement,
                @JsonProperty("nonSpoilerHint") String nonSpoilerHint,
                @JsonProperty("tuteeNote") String tuteeNote
        ) {
            this.sessionId = sessionId == null ? "" : sessionId;
            this.userId = userId == null ? "__anon__" : userId;
            this.knowledgePoint = knowledgePoint == null ? "" : knowledgePoint;
            this.round = Math.max(1, round);
            this.flawType = flawType == null ? "" : flawType;
            this.flawTypeLabel = flawTypeLabel == null ? "" : flawTypeLabel;
            this.groundTruth = groundTruth;
            this.corruptedTriple = corruptedTriple;
            this.corruptedStatement = corruptedStatement == null ? "" : corruptedStatement;
            this.nonSpoilerHint = nonSpoilerHint == null ? "" : nonSpoilerHint;
            this.tuteeNote = tuteeNote == null ? "" : tuteeNote;
        }
    }
}
