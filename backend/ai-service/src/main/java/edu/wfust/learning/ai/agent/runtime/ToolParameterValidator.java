package edu.wfust.learning.ai.agent.runtime;

import edu.wfust.learning.ai.agent.AgentScopeProperties;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * 工具调用前置参数预校验器与规范化参数哈希计算器：
 * 在进入真实工具与 HITL 审批引擎前拦截无效/负 ID、空字符串与非法工作区文件名。
 */
public final class ToolParameterValidator {
    private static final Pattern SAFE_WORKSPACE_FILENAME = Pattern.compile(
            "^[\\p{L}\\p{N}_\\- .()\\[\\]]+\\.(md|mmd|csv|txt)$", Pattern.CASE_INSENSITIVE);
    private static final Set<String> VALID_PLAN_TASK_TYPES = Set.of("REVIEW", "READING", "PRACTICE");

    private ToolParameterValidator() {
    }

    public record ValidationResult(boolean valid, String errorCode, String guidanceMessage) {
        public static ValidationResult ok() {
            return new ValidationResult(true, null, null);
        }

        public static ValidationResult invalid(String code, String guidance) {
            return new ValidationResult(false, code, guidance);
        }
    }

    public static ValidationResult validate(
            String toolName,
            Map<String, Object> input,
            AgentScopeProperties properties
    ) {
        if (toolName == null || toolName.isBlank()) {
            return ValidationResult.invalid("EMPTY_TOOL_NAME", "工具名不能为空。");
        }
        Map<String, Object> args = input == null ? Map.of() : input;
        AgentScopeProperties props = properties == null ? new AgentScopeProperties() : properties;

        // 统一检查所有可选或必选整数 ID 字段若存在且非 null，必须为正整数（严禁 <= 0 或非数字）
        for (String idField : List.of("course_id", "knowledge_point_id", "section_id", "wrong_question_id", "target_id")) {
            if (args.containsKey(idField) && args.get(idField) != null) {
                Long parsed = parseLongStrict(args.get(idField));
                if (parsed == null || parsed <= 0L) {
                    return ValidationResult.invalid(
                            "INVALID_POSITIVE_ID",
                            "参数校验失败：`" + idField + "` 必须为正整数（> 0），严禁传入 0、负数或无效字符串。若未知真实 ID，请先省略该参数或先查询列表获取真实 ID。");
                }
            }
        }

        return switch (toolName) {
            case "retrieve_course_knowledge_graph" -> validateGraphQuery(args);
            case "get_prerequisite_path" -> requirePositiveId(args, "knowledge_point_id", "先修路径查询必须提供已知的真实正整数 knowledge_point_id。");
            case "get_published_micro_lesson" -> validateMicroLesson(args);
            case "workspace_write_file" -> validateWorkspaceWrite(args, props);
            case "workspace_patch_file" -> validateWorkspacePatch(args);
            case "workspace_read_file" -> validateWorkspaceFilenameOnly(args);
            case ContextOffloadTools.TOOL_READ_OFFLOADED -> validateOffloadRead(args);
            case "propose_create_learning_note" -> validateProposeNote(args);
            case "propose_create_flashcard" -> requirePositiveId(args, "knowledge_point_id", "创建闪卡提案必须提供真实正整数 knowledge_point_id。");
            case "propose_add_study_plan_item" -> validateProposePlanItem(args);
            case "propose_schedule_wrong_review" -> requirePositiveId(args, "wrong_question_id", "安排错题复习提案必须提供真实正整数 wrong_question_id。");
            default -> ValidationResult.ok();
        };
    }

    public static String canonicalSignature(String toolName, Map<String, Object> input) {
        String safeTool = toolName == null ? "" : toolName.trim();
        Object normalized = normalizeObject(input == null ? Map.of() : input);
        String canonical = safeTool + "|" + normalized;
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(canonical.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(safeTool.length() + 26);
            hex.append(safeTool).append(':');
            for (int i = 0; i < 12 && i < digest.length; i++) {
                hex.append(String.format("%02x", digest[i]));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException ex) {
            return canonical;
        }
    }

    private static ValidationResult validateGraphQuery(Map<String, Object> args) {
        String query = stringVal(args.get("query"));
        if (query == null || query.isBlank()) {
            return ValidationResult.invalid("MISSING_QUERY", "参数校验失败：retrieve_course_knowledge_graph 必须传入非空 query 检索词。");
        }
        if (query.trim().length() > 500) {
            return ValidationResult.invalid("QUERY_TOO_LONG", "参数校验失败：query 长度超过 500 字符上限，请提炼核心关键词再检索。");
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateMicroLesson(Map<String, Object> args) {
        ValidationResult r1 = requirePositiveId(args, "course_id", "获取微课必须提供真实正整数 course_id。");
        if (!r1.valid()) {
            return r1;
        }
        return requirePositiveId(args, "section_id", "获取微课必须提供真实正整数 section_id。");
    }

    private static ValidationResult validateWorkspaceWrite(Map<String, Object> args, AgentScopeProperties props) {
        ValidationResult nameCheck = validateWorkspaceFilenameOnly(args);
        if (!nameCheck.valid()) {
            return nameCheck;
        }
        Object rawContent = args.get("content");
        if (rawContent == null) {
            return ValidationResult.invalid("MISSING_CONTENT", "参数校验失败：workspace_write_file 必须传入 content 字符串（清空文档请传空字符串 \"\"）。");
        }
        String text = String.valueOf(rawContent);
        int maxBytes = props.getWorkspace().getMaxFileBytes();
        if (text.getBytes(StandardCharsets.UTF_8).length > maxBytes) {
            return ValidationResult.invalid("FILE_TOO_LARGE",
                    "参数校验失败：单文件正文超过工作区 " + maxBytes + " 字节上限，请精简后再写入。");
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateWorkspacePatch(Map<String, Object> args) {
        ValidationResult nameCheck = validateWorkspaceFilenameOnly(args);
        if (!nameCheck.valid()) {
            return nameCheck;
        }
        String target = stringVal(args.get("target_snippet"));
        if (target == null || target.isEmpty()) {
            return ValidationResult.invalid("MISSING_TARGET_SNIPPET",
                    "参数校验失败：workspace_patch_file 必须传入非空的 target_snippet 原文片段。");
        }
        if (args.get("replacement_snippet") == null) {
            return ValidationResult.invalid("MISSING_REPLACEMENT",
                    "参数校验失败：workspace_patch_file 必须传入 replacement_snippet 字符串。");
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateWorkspaceFilenameOnly(Map<String, Object> args) {
        String filename = stringVal(args.get("filename"));
        if (!isSafeWorkspaceFilename(filename)) {
            return ValidationResult.invalid("INVALID_FILENAME",
                    "参数校验失败：工作区 filename 不合法，仅允许不含路径穿越（.. / \\）且扩展名为 .md/.mmd/.csv/.txt 的安全文件名。");
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateOffloadRead(Map<String, Object> args) {
        String artifactId = stringVal(args.get("artifact_id"));
        if (!AclSafeRedisContextOffloadStore.isSafeArtifactId(artifactId)) {
            return ValidationResult.invalid("INVALID_ARTIFACT_ID",
                    "参数校验失败：read_offloaded_context 需要合法的 artifact_id（格式如 off-1-xxxxxxxx）。");
        }
        if (args.get("offset") != null) {
            Long offset = parseLongStrict(args.get("offset"));
            if (offset == null || offset < 0L) {
                return ValidationResult.invalid("INVALID_OFFSET", "参数校验失败：offset 必须为 >= 0 的整数。");
            }
        }
        if (args.get("limit") != null) {
            Long limit = parseLongStrict(args.get("limit"));
            if (limit == null || limit < 1L || limit > 10000L) {
                return ValidationResult.invalid("INVALID_LIMIT", "参数校验失败：limit 必须位于 1~10000 之间。");
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateProposeNote(Map<String, Object> args) {
        String title = stringVal(args.get("title"));
        String content = stringVal(args.get("content"));
        if (title == null || title.isBlank()) {
            return ValidationResult.invalid("MISSING_NOTE_TITLE", "参数校验失败：笔记提案 title 不能为空。");
        }
        if (content == null || content.isBlank()) {
            return ValidationResult.invalid("MISSING_NOTE_CONTENT", "参数校验失败：笔记提案 content 正文不能为空。");
        }
        return ValidationResult.ok();
    }

    private static ValidationResult validateProposePlanItem(Map<String, Object> args) {
        String taskType = stringVal(args.get("task_type"));
        if (taskType == null || !VALID_PLAN_TASK_TYPES.contains(taskType.trim().toUpperCase(Locale.ROOT))) {
            return ValidationResult.invalid("INVALID_TASK_TYPE",
                    "参数校验失败：task_type 必须为 REVIEW、READING 或 PRACTICE 之一。");
        }
        if (args.get("minutes") != null) {
            Long minutes = parseLongStrict(args.get("minutes"));
            if (minutes == null || minutes < 1L || minutes > 180L) {
                return ValidationResult.invalid("INVALID_MINUTES", "参数校验失败：minutes 建议时长必须位于 1~180 分钟之间。");
            }
        }
        return ValidationResult.ok();
    }

    private static ValidationResult requirePositiveId(Map<String, Object> args, String key, String guidance) {
        Long val = parseLongStrict(args.get(key));
        if (val == null || val <= 0L) {
            return ValidationResult.invalid("MISSING_OR_INVALID_" + key.toUpperCase(Locale.ROOT), "参数校验失败：" + guidance);
        }
        return ValidationResult.ok();
    }

    public static boolean isSafeWorkspaceFilename(String raw) {
        if (raw == null) {
            return false;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty() || trimmed.length() > 120) {
            return false;
        }
        if (trimmed.contains("..") || trimmed.contains("/") || trimmed.contains("\\") || trimmed.startsWith(".")) {
            return false;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            if (Character.isISOControl(trimmed.charAt(i))) {
                return false;
            }
        }
        return SAFE_WORKSPACE_FILENAME.matcher(trimmed).matches();
    }

    private static Long parseLongStrict(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof Number num) {
            double d = num.doubleValue();
            if (Double.isNaN(d) || Double.isInfinite(d) || Math.floor(d) != d) {
                return null;
            }
            return num.longValue();
        }
        if (value instanceof String str) {
            String trimmed = str.trim();
            if (trimmed.isEmpty()) {
                return null;
            }
            try {
                return Long.parseLong(trimmed);
            } catch (NumberFormatException ex) {
                return null;
            }
        }
        return null;
    }

    private static String stringVal(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Object normalizeObject(Object obj) {
        if (obj instanceof Map<?, ?> map) {
            TreeMap<String, Object> sorted = new TreeMap<>();
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (entry.getKey() == null) {
                    continue;
                }
                Object v = entry.getValue();
                if (v == null) {
                    continue;
                }
                if (v instanceof String s && s.isBlank()) {
                    continue;
                }
                sorted.put(String.valueOf(entry.getKey()), normalizeObject(v));
            }
            return sorted;
        }
        if (obj instanceof List<?> list) {
            return list.stream().map(ToolParameterValidator::normalizeObject).toList();
        }
        if (obj instanceof String s) {
            return s.trim();
        }
        return obj;
    }
}
