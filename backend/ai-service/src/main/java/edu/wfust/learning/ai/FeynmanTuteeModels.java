package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import edu.wfust.learning.ai.FeynmanEvaluateResponse.TripleEvidence;
import io.agentscope.core.state.State;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 逆向费曼“给迷糊学伴挑错”二阶可教智能体（AlgoBo / TeachYou, CHI 2024）请求、白名单响应与单键隔离会话状态模型。
 * 安全红线：TuteeChallengeResponse 严禁包含 groundTruthTriple、flawType 或 corruptedTriple 等答案字段；
 * 未测边（UNTESTED）严禁暴露真实宾语。
 */
public final class FeynmanTuteeModels {

    public static final String BELIEF_LEARNED = "LEARNED";
    public static final String BELIEF_MISCONCEIVED = "MISCONCEIVED";
    public static final String BELIEF_UNTESTED = "UNTESTED";

    public static final String PATTERN_COMMANDING = "COMMANDING";
    public static final String PATTERN_UNDER_TEACHING = "UNDER_TEACHING";
    public static final String PATTERN_CONSTRUCTIVE = "CONSTRUCTIVE";

    private FeynmanTuteeModels() {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TuteeBeliefEdge(
            @JsonProperty("key") String key,
            @JsonProperty("subject") String subject,
            @JsonProperty("predicate") String predicate,
            @JsonProperty("object") String object,
            @JsonProperty("status") String status,
            @JsonProperty("currentClaim") String currentClaim
    ) {
        @JsonCreator
        public TuteeBeliefEdge(
                @JsonProperty("key") String key,
                @JsonProperty("subject") String subject,
                @JsonProperty("predicate") String predicate,
                @JsonProperty("object") String object,
                @JsonProperty("status") String status,
                @JsonProperty("currentClaim") String currentClaim
        ) {
            this.key = key == null ? "" : key.strip();
            this.subject = subject == null ? "" : subject.strip();
            this.predicate = predicate == null ? "" : predicate.strip();
            this.object = object == null ? "" : object.strip();
            this.status = status == null ? BELIEF_UNTESTED : status.strip();
            this.currentClaim = currentClaim == null ? "" : currentClaim.strip();
        }
    }

    public record TeachingHelperFeedback(
            String patternCode,
            String patternLabel,
            String tone,
            String guidance,
            List<String> suggestedPrompts
    ) {
        public TeachingHelperFeedback {
            patternCode = patternCode == null ? "" : patternCode.strip();
            patternLabel = patternLabel == null ? "" : patternLabel.strip();
            tone = tone == null ? "warning" : tone.strip();
            guidance = guidance == null ? "" : guidance.strip();
            suggestedPrompts = suggestedPrompts == null ? List.of() : List.copyOf(suggestedPrompts);
        }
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
            String hintPrompt,
            List<TuteeBeliefEdge> beliefGraph,
            int masteredEdgeCount,
            int totalEdgeCount
    ) {
        public TuteeChallengeResponse {
            beliefGraph = beliefGraph == null ? List.of() : List.copyOf(beliefGraph);
            masteredEdgeCount = Math.max(0, masteredEdgeCount);
            totalEdgeCount = Math.max(0, totalEdgeCount);
        }

        public TuteeChallengeResponse(
                boolean available,
                String sessionId,
                int round,
                String knowledgePoint,
                String tuteeNote,
                String tuteeQuestion,
                String hintPrompt
        ) {
            this(available, sessionId, round, knowledgePoint, tuteeNote, tuteeQuestion, hintPrompt, List.of(), 0, 0);
        }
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
            boolean canTryAnotherFlaw,
            List<TuteeBeliefEdge> beliefGraph,
            int masteredEdgeCount,
            int totalEdgeCount,
            TeachingHelperFeedback teachingHelper,
            String followUpThoughtQuestion
    ) {
        public TuteeVerifyResponse {
            beliefGraph = beliefGraph == null ? List.of() : List.copyOf(beliefGraph);
            masteredEdgeCount = Math.max(0, masteredEdgeCount);
            totalEdgeCount = Math.max(0, totalEdgeCount);
        }

        public TuteeVerifyResponse(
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
            this(sessionId, round, knowledgePoint, errorDetected, conceptRepaired,
                    coveredCount, missingCount, misconceptionCount, comprehensionScore,
                    flawTypeLabel, groundTruthTriple, tuteeReply, diagnosticFeedback, canTryAnotherFlaw,
                    List.of(), 0, 0, null, null);
        }
    }

    public record TuteeQuizRequest(
            @NotBlank(message = "sessionId 不能为空")
            @Size(max = 64, message = "sessionId 长度不能超过 64 个字符")
            @Pattern(regexp = "^[A-Za-z0-9._-]+$", message = "sessionId 格式不合法")
            String sessionId,
            @NotBlank(message = "knowledgePoint 不能为空")
            @Size(max = 100, message = "knowledgePoint 长度不能超过 100 个字符")
            String knowledgePoint
    ) {
    }

    public record QuizOptionView(
            String key,
            String text
    ) {
        public QuizOptionView {
            key = key == null ? "" : key.strip();
            text = text == null ? "" : text.strip();
        }
    }

    public record TuteeQuizItemResult(
            int index,
            String targetRelationLabel,
            String stem,
            List<QuizOptionView> options,
            String tuteeSelectedKey,
            boolean tuteeCorrect,
            String beliefStatusUsed,
            String tuteeReasoning,
            String remediationTip
    ) {
        public TuteeQuizItemResult {
            targetRelationLabel = targetRelationLabel == null ? "" : targetRelationLabel.strip();
            stem = stem == null ? "" : stem.strip();
            options = options == null ? List.of() : List.copyOf(options);
            tuteeSelectedKey = tuteeSelectedKey == null ? "" : tuteeSelectedKey.strip();
            beliefStatusUsed = beliefStatusUsed == null ? BELIEF_UNTESTED : beliefStatusUsed.strip();
            tuteeReasoning = tuteeReasoning == null ? "" : tuteeReasoning.strip();
            remediationTip = remediationTip == null ? "" : remediationTip.strip();
        }
    }

    public record TuteeQuizResponse(
            String sessionId,
            String knowledgePoint,
            int totalQuestions,
            int correctCount,
            int masteryScorePercent,
            boolean allPassed,
            String summaryText,
            List<TuteeQuizItemResult> items
    ) {
        public TuteeQuizResponse {
            sessionId = sessionId == null ? "" : sessionId.strip();
            knowledgePoint = knowledgePoint == null ? "" : knowledgePoint.strip();
            summaryText = summaryText == null ? "" : summaryText.strip();
            items = items == null ? List.of() : List.copyOf(items);
        }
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
            @JsonProperty("tuteeNote") String tuteeNote,
            @JsonProperty("beliefEdges") List<TuteeBeliefEdge> beliefEdges,
            @JsonProperty("groundTruthTriples") List<FeynmanSessionState.TripleItem> groundTruthTriples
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
                @JsonProperty("tuteeNote") String tuteeNote,
                @JsonProperty("beliefEdges") List<TuteeBeliefEdge> beliefEdges,
                @JsonProperty("groundTruthTriples") List<FeynmanSessionState.TripleItem> groundTruthTriples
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
            this.beliefEdges = beliefEdges == null ? List.of() : List.copyOf(beliefEdges);
            this.groundTruthTriples = groundTruthTriples == null ? List.of() : List.copyOf(groundTruthTriples);
        }

        public FeynmanTuteeSessionState(
                String sessionId,
                String userId,
                String knowledgePoint,
                int round,
                String flawType,
                String flawTypeLabel,
                FeynmanSessionState.TripleItem groundTruth,
                FeynmanSessionState.TripleItem corruptedTriple,
                String corruptedStatement,
                String nonSpoilerHint,
                String tuteeNote
        ) {
            this(sessionId, userId, knowledgePoint, round, flawType, flawTypeLabel,
                    groundTruth, corruptedTriple, corruptedStatement, nonSpoilerHint, tuteeNote,
                    List.of(), List.of());
        }
    }
}
