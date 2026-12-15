package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import io.agentscope.core.state.State;

import java.util.List;

/**
 * 费曼多轮自检持久化状态（通过 AgentScope Jackson2 JsonCodec 存入 AgentStateStore）：
 * 按 (userId, "feynman:" + sessionId) 物理隔离，仅保存学习进度与非敏感摘要，严禁存储系统提示词。
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record FeynmanSessionState(
        @JsonProperty("sessionId") String sessionId,
        @JsonProperty("userId") String userId,
        @JsonProperty("knowledgePoint") String knowledgePoint,
        @JsonProperty("round") int round,
        @JsonProperty("cumulativeCoveredPoints") List<String> cumulativeCoveredPoints,
        @JsonProperty("lastFollowUpQuestion") String lastFollowUpQuestion,
        @JsonProperty("lastMissingTriples") List<TripleItem> lastMissingTriples,
        @JsonProperty("history") List<RoundSnapshot> history
) implements State {
    @JsonCreator
    public FeynmanSessionState(
            @JsonProperty("sessionId") String sessionId,
            @JsonProperty("userId") String userId,
            @JsonProperty("knowledgePoint") String knowledgePoint,
            @JsonProperty("round") int round,
            @JsonProperty("cumulativeCoveredPoints") List<String> cumulativeCoveredPoints,
            @JsonProperty("lastFollowUpQuestion") String lastFollowUpQuestion,
            @JsonProperty("lastMissingTriples") List<TripleItem> lastMissingTriples,
            @JsonProperty("history") List<RoundSnapshot> history
    ) {
        this.sessionId = sessionId == null ? "" : sessionId;
        this.userId = userId == null ? "__anon__" : userId;
        this.knowledgePoint = knowledgePoint == null ? "" : knowledgePoint;
        this.round = Math.max(0, round);
        this.cumulativeCoveredPoints = cumulativeCoveredPoints == null ? List.of() : List.copyOf(cumulativeCoveredPoints);
        this.lastFollowUpQuestion = lastFollowUpQuestion == null ? "" : lastFollowUpQuestion;
        this.lastMissingTriples = lastMissingTriples == null ? List.of() : List.copyOf(lastMissingTriples);
        this.history = history == null ? List.of() : List.copyOf(history);
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record TripleItem(
            @JsonProperty("subject") String subject,
            @JsonProperty("predicate") String predicate,
            @JsonProperty("object") String object
    ) {
        @JsonCreator
        public TripleItem(
                @JsonProperty("subject") String subject,
                @JsonProperty("predicate") String predicate,
                @JsonProperty("object") String object
        ) {
            this.subject = subject == null ? "" : subject;
            this.predicate = predicate == null ? "" : predicate;
            this.object = object == null ? "" : object;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record RoundSnapshot(
            @JsonProperty("round") int round,
            @JsonProperty("explanationSummary") String explanationSummary,
            @JsonProperty("coveredCount") int coveredCount,
            @JsonProperty("missingCount") int missingCount,
            @JsonProperty("misconceptionCount") int misconceptionCount,
            @JsonProperty("followUpQuestion") String followUpQuestion
    ) {
        @JsonCreator
        public RoundSnapshot(
                @JsonProperty("round") int round,
                @JsonProperty("explanationSummary") String explanationSummary,
                @JsonProperty("coveredCount") int coveredCount,
                @JsonProperty("missingCount") int missingCount,
                @JsonProperty("misconceptionCount") int misconceptionCount,
                @JsonProperty("followUpQuestion") String followUpQuestion
        ) {
            this.round = Math.max(1, round);
            this.explanationSummary = explanationSummary == null ? "" : explanationSummary;
            this.coveredCount = Math.max(0, coveredCount);
            this.missingCount = Math.max(0, missingCount);
            this.misconceptionCount = Math.max(0, misconceptionCount);
            this.followUpQuestion = followUpQuestion == null ? "" : followUpQuestion;
        }
    }
}
