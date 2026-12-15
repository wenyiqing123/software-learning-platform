package edu.wfust.learning.ai;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.util.List;

/**
 * 费曼“以教促学”自检白名单响应 DTO：绝不包含任何后台系统提示词或模型内部链路字段。
 */
public record FeynmanEvaluateResponse(
        String knowledgePoint,
        List<String> coveredPoints,
        List<TripleEvidence> missingTriples,
        List<String> misconceptions,
        String followUpQuestion,
        List<TripleEvidence> evidenceTriples,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        String sessionId,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer round,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<String> newlyCoveredPoints,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        List<String> cumulativeCoveredPoints,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Integer remainingMissingCount,
        @JsonInclude(JsonInclude.Include.NON_NULL)
        Boolean sessionCompleted
) {
    public FeynmanEvaluateResponse(
            String knowledgePoint,
            List<String> coveredPoints,
            List<TripleEvidence> missingTriples,
            List<String> misconceptions,
            String followUpQuestion,
            List<TripleEvidence> evidenceTriples
    ) {
        this(
                knowledgePoint,
                coveredPoints,
                missingTriples,
                misconceptions,
                followUpQuestion,
                evidenceTriples,
                null,
                null,
                null,
                null,
                null,
                null
        );
    }

    public record TripleEvidence(String subject, String predicate, String object, double score) {
    }
}
