package edu.wfust.learning.ai;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * 教师未决答疑 BEKO + EDC 三元组抽取与跨图拓扑审计请求/响应契约模型（方案 A1）。
 */
public final class TeacherQaGraphModels {

    public static final int TARGET_SPACE_ID = 3;
    public static final String SOURCE_MODE_LLM_ASSISTED = "LLM_ASSISTED";
    public static final String SOURCE_MODE_RULE_FALLBACK = "RULE_FALLBACK";

    private TeacherQaGraphModels() {
    }

    public record TeacherQaExtractRequest(
            @Positive(message = "questionId 必须为正整数")
            Long questionId,
            @NotBlank(message = "questionText 不能为空")
            @Size(max = 2000, message = "questionText 长度不能超过 2000 个字符")
            String questionText,
            @NotBlank(message = "teacherReply 不能为空")
            @Size(min = 2, max = 4000, message = "teacherReply 长度需在 2 到 4000 个字符之间")
            String teacherReply,
            @Size(max = 120, message = "knowledgePointHint 长度不能超过 120 个字符")
            String knowledgePointHint,
            @Size(max = 120, message = "subjectName 长度不能超过 120 个字符")
            String subjectName
    ) {
    }

    public record CandidateTripleItem(
            String key,
            String subject,
            String predicate,
            String object,
            double confidence,
            String evidenceQuote,
            boolean alreadyInGraph,
            boolean hasBlockingConflict,
            List<String> flags,
            String conflictDetail,
            String canonicalSubjectSuggestion,
            String canonicalObjectSuggestion,
            boolean recommended
    ) {
        public CandidateTripleItem {
            key = key == null ? "" : key.strip();
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
            evidenceQuote = evidenceQuote == null ? "" : evidenceQuote.strip();
            flags = flags == null ? List.of() : List.copyOf(flags);
        }
    }

    public record TeacherQaExtractResponse(
            Long questionId,
            int targetSpaceId,
            String sourceMode,
            boolean graphSnapshotAvailable,
            List<CandidateTripleItem> candidates
    ) {
        public TeacherQaExtractResponse {
            sourceMode = sourceMode == null ? SOURCE_MODE_RULE_FALLBACK : sourceMode;
            candidates = candidates == null ? List.of() : List.copyOf(candidates);
        }
    }
}
