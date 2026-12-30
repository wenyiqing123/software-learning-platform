package edu.wfust.learning.platform.search;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 长文本全文检索领域模型与接口响应契约。
 */
public final class SearchModels {
    private SearchModels() { }

    public static final String ENGINE_ELASTICSEARCH = "ELASTICSEARCH";
    public static final String ENGINE_MYSQL_FALLBACK = "MYSQL_FALLBACK";
    public static final String VISIBILITY_PUBLIC = "PUBLIC";
    public static final String VISIBILITY_PRIVATE = "PRIVATE";

    public enum DocType {
        COURSE_SECTION("课程小节讲义"),
        MICRO_LESSON("证据微课"),
        NOTE("学习笔记"),
        TUTOR_MESSAGE("助教历史对话"),
        TEACHER_QA("师生答疑");

        private final String label;

        DocType(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static DocType parseOptional(String raw) {
            if (raw == null || raw.isBlank()) return null;
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (DocType type : values()) {
                if (type.name().equals(normalized)) return type;
            }
            return null;
        }

        public static String docId(DocType type, long sourceId) {
            return type.name() + ":" + sourceId;
        }
    }

    public record LongTextDocument(
            String docId,
            DocType docType,
            long sourceId,
            String visibility,
            Long ownerUserId,
            String title,
            String body,
            String tags,
            Long courseId,
            Long sectionId,
            Long knowledgePointId,
            Long sessionId,
            String updatedAt
    ) { }

    public record HighlightSegment(String text, boolean matched) { }

    public record FullTextHit(
            String docId,
            String docType,
            String docTypeLabel,
            long sourceId,
            String title,
            String snippet,
            List<HighlightSegment> segments,
            double score,
            Long courseId,
            Long sectionId,
            Long knowledgePointId,
            Long sessionId,
            String updatedAt
    ) { }

    public record FullTextSearchResponse(
            String query,
            String engine,
            long total,
            long tookMs,
            List<FullTextHit> hits
    ) { }

    public record ClusterInfo(String clusterName, String version) { }

    public record SearchIndexStatus(
            boolean enabled,
            boolean healthy,
            String engine,
            String indexName,
            String analyzer,
            String clusterName,
            String esVersion,
            long documentCount,
            String message,
            Instant checkedAt
    ) { }

    public record ReindexResult(
            boolean success,
            String engine,
            String indexName,
            long totalIndexed,
            long tookMs,
            Map<String, Long> countsByType,
            String message
    ) { }
}
