package edu.wfust.learning.platform.experimenttask;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 零 DDL 扩展实验任务类型编解码器：
 * 在严守 Flyway V24（24 脚本零新增迁移）的前提下，兼容 V14 experiment_task 表的
 * ck_experiment_task_type CHECK (experiment_type IN ('METHODS', 'QWEN_MATRIX')) 约束。
 */
public final class ExperimentTaskTypeCodec {
    public static final String SENTINEL_PREFIX = "__EXP_TYPE__:";
    public static final Set<String> ALLOWED_TYPES = Set.of(
            "METHODS",
            "QWEN_MATRIX",
            "KG_LITERATURE",
            "PEDAGOGICAL_STRATEGY"
    );
    public static final Set<String> PEDAGOGICAL_STRATEGY_ARMS = Set.of(
            "STRATEGY_ALWAYS_DIRECT",
            "STRATEGY_FIXED_PROBING",
            "STRATEGY_EVIDENCE_ADAPTIVE"
    );

    private ExperimentTaskTypeCodec() {
    }

    public static boolean isValidPedagogicalArmCondition(String rawConditionKey) {
        if (rawConditionKey == null || rawConditionKey.isBlank()) {
            return false;
        }
        return PEDAGOGICAL_STRATEGY_ARMS.contains(rawConditionKey.trim().toUpperCase(Locale.ROOT));
    }

    public static String normalize(String rawType) {
        if (rawType == null || rawType.isBlank()) {
            return "METHODS";
        }
        return rawType.trim().toUpperCase(Locale.ROOT);
    }

    public static boolean isAllowed(String logicalType) {
        return ALLOWED_TYPES.contains(normalize(logicalType));
    }

    public static String physicalColumnType(String logicalType) {
        String norm = normalize(logicalType);
        return "QWEN_MATRIX".equals(norm) ? "QWEN_MATRIX" : "METHODS";
    }

    public static List<String> encodeEntitiesWithType(String logicalType, List<String> entities) {
        String norm = normalize(logicalType);
        List<String> clean = stripTypeSentinel(entities);
        if ("METHODS".equals(norm) || "QWEN_MATRIX".equals(norm)) {
            return clean;
        }
        List<String> encoded = new ArrayList<>(clean.size() + 1);
        encoded.add(SENTINEL_PREFIX + norm);
        encoded.addAll(clean);
        return List.copyOf(encoded);
    }

    public static String resolveLogicalType(String physicalDbType, List<String> rawEntities) {
        if (rawEntities != null) {
            for (String item : rawEntities) {
                if (item != null && item.startsWith(SENTINEL_PREFIX)) {
                    String candidate = normalize(item.substring(SENTINEL_PREFIX.length()));
                    if (ALLOWED_TYPES.contains(candidate)) {
                        return candidate;
                    }
                }
            }
        }
        String fallback = normalize(physicalDbType);
        return ALLOWED_TYPES.contains(fallback) ? fallback : "METHODS";
    }

    public static List<String> stripTypeSentinel(List<String> rawEntities) {
        if (rawEntities == null || rawEntities.isEmpty()) {
            return List.of();
        }
        return rawEntities.stream()
                .filter(item -> item != null && !item.isBlank() && !item.startsWith(SENTINEL_PREFIX))
                .toList();
    }
}
