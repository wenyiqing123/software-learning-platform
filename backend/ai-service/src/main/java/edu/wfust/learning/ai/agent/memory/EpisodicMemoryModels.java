package edu.wfust.learning.ai.agent.memory;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;

import java.util.List;
import java.util.Locale;

/**
 * 跨会话学习者结构化迷思情景记忆（Episodic Misconception Memory）数据模型。
 * 严格仅保存清洗后的课程知识图谱三元组结构化关系，绝不存储原始对话语句或题库标准答案。
 */
public final class EpisodicMemoryModels {
    private EpisodicMemoryModels() {
    }

    public enum MisconceptionSource {
        JOL_ILLUSION("JOL 流畅性错觉"),
        JOL_GAP("脱辅微测缺口"),
        TUTEE_BLIND_SPOT("学伴挑错盲区"),
        WRONG_QUESTION_MICRO_CHECK("错题关系辨析"),
        EAPD_MISCONCEPTION("对话关系偏差"),
        CONCEPT_MAP_ALIGNMENT("概念图对齐"),
        CASE_RUBRIC_GAP("案例采分缺口"),
        ARCHITECTURE_DEBATE("架构微研讨"),
        MERMAID_MODELING("建模语义诊断"),
        CODE_REVIEW_CLINIC("代码走查诊所"),
        FADED_EXAMPLE("渐隐式样例"),
        COUNTERFACTUAL_CHALLENGE("反事实边界追问"),
        BLACKBOX_TEST_LAB("黑盒测试工作台"),
        SRS_AMBIGUITY_CLINIC("需求歧义诊所"),
        KG_PARSONS_PUZZLE("图谱拼装演练"),
        INTERACTIVE_DEBUG_LAB("交互断点调试");

        private final String label;

        MisconceptionSource(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }

        public static MisconceptionSource fromCode(String raw) {
            if (raw == null || raw.isBlank()) {
                return WRONG_QUESTION_MICRO_CHECK;
            }
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (MisconceptionSource candidate : values()) {
                if (candidate.name().equals(normalized)) {
                    return candidate;
                }
            }
            return WRONG_QUESTION_MICRO_CHECK;
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EpisodicMisconceptionEntry(
            String entryId,
            String subject,
            String predicate,
            String object,
            String tripleKey,
            String knowledgePoint,
            String source,
            String sourceLabel,
            int occurrenceCount,
            int verifiedCount,
            int targetVerifyCount,
            String updatedAt,
            String firstObservedAt,
            String invalidatedAt,
            int relapseCount,
            List<String> linkedEntryIds,
            String evolutionStatus
    ) {
        public EpisodicMisconceptionEntry {
            linkedEntryIds = linkedEntryIds == null ? List.of() : List.copyOf(linkedEntryIds);
            relapseCount = Math.max(0, relapseCount);
            if (firstObservedAt == null || firstObservedAt.isBlank()) {
                firstObservedAt = updatedAt == null ? "" : updatedAt;
            }
            if (evolutionStatus == null || evolutionStatus.isBlank()) {
                evolutionStatus = (invalidatedAt != null && !invalidatedAt.isBlank()) ? "RESOLVED" : (relapseCount > 0 ? "RELAPSED" : "ACTIVE");
            }
        }

        public EpisodicMisconceptionEntry(
                String entryId, String subject, String predicate, String object,
                String tripleKey, String knowledgePoint, String source, String sourceLabel,
                int occurrenceCount, int verifiedCount, int targetVerifyCount, String updatedAt
        ) {
            this(entryId, subject, predicate, object, tripleKey, knowledgePoint, source, sourceLabel,
                    occurrenceCount, verifiedCount, targetVerifyCount, updatedAt,
                    updatedAt, null, 0, List.of(), "ACTIVE");
        }
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record EpisodicMemorySnapshot(
            List<EpisodicMisconceptionEntry> activeEntries,
            int totalGraduatedCount,
            String updatedAt,
            List<EpisodicMisconceptionEntry> resolvedHistory
    ) {
        public EpisodicMemorySnapshot {
            activeEntries = activeEntries == null ? List.of() : List.copyOf(activeEntries);
            resolvedHistory = resolvedHistory == null ? List.of() : List.copyOf(resolvedHistory);
            totalGraduatedCount = Math.max(0, totalGraduatedCount);
        }

        public EpisodicMemorySnapshot(
                List<EpisodicMisconceptionEntry> activeEntries,
                int totalGraduatedCount,
                String updatedAt
        ) {
            this(activeEntries, totalGraduatedCount, updatedAt, List.of());
        }

        public static EpisodicMemorySnapshot empty() {
            return new EpisodicMemorySnapshot(List.of(), 0, "", List.of());
        }
    }

    public record VerificationOutcome(
            boolean graduatedThisTurn,
            String graduatedRelation,
            EpisodicMemorySnapshot snapshot
    ) {
    }
}
