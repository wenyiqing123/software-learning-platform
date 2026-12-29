package edu.wfust.learning.ai;

import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer.VariantQuestionDraft;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;

/**
 * 教师端图谱约束变式题与迷思干扰项草稿工厂请求/响应契约。
 */
public final class AdminVariantQuestionModels {

    public static final String SOURCE_LLM_REFINED = "LLM_REFINED";
    public static final String SOURCE_RULE_FALLBACK = "RULE_FALLBACK";

    private AdminVariantQuestionModels() {
    }

    public record GenerateVariantDraftsRequest(
            @Positive(message = "courseId 必须为正整数")
            long courseId,
            @Positive(message = "knowledgePointId 必须为正整数")
            long knowledgePointId,
            @NotBlank(message = "knowledgePointName 不能为空")
            @Size(max = 120, message = "knowledgePointName 长度不能超过 120 个字符")
            String knowledgePointName,
            @Size(max = 24, message = "bloomLevel 长度不能超过 24 个字符")
            String bloomLevel,
            @Min(value = 1, message = "生成数量至少为 1")
            @Max(value = 5, message = "单次生成数量不能超过 5")
            Integer count
    ) {
    }

    public record GenerateVariantDraftsResponse(
            long courseId,
            long knowledgePointId,
            String knowledgePointName,
            String bloomLevel,
            String source,
            int graphTripleCount,
            List<VariantQuestionDraft> drafts,
            List<Map<String, Object>> importJsonPreview,
            String notice
    ) {
        public GenerateVariantDraftsResponse {
            drafts = drafts == null ? List.of() : List.copyOf(drafts);
            importJsonPreview = importJsonPreview == null ? List.of() : List.copyOf(importJsonPreview);
            notice = notice == null ? "" : notice.strip();
        }
    }
}
