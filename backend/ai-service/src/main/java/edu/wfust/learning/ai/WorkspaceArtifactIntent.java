package edu.wfust.learning.ai;

import edu.wfust.learning.ai.agent.workspace.SessionWorkspaceFileService;
import edu.wfust.learning.ai.client.PythonEntity;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性工作区学习产物意图解析、检索降噪与正文规范化器（供无工具模型降级与交互检索共享）。
 */
public record WorkspaceArtifactIntent(String extension, String filename, String summary) {

    private static final Pattern EXPLICIT_FILENAME_PATTERN = Pattern.compile(
            "(?:^|[\\s，,。：:（(《「“'\"])([\\u4e00-\\u9fa5A-Za-z0-9][\\u4e00-\\u9fa5A-Za-z0-9._-]{0,60}\\.(?:md|mmd|csv|txt))(?=$|[\\s，,。；;）)》」”'\"])",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern WORKSPACE_PHRASE_PATTERN = Pattern.compile(
            "(写入工作区|保存到工作区|存到工作区|放入工作区|存进工作区|写入学习产物|生成学习产物|存为学习产物|学习产物工作区|写入沙箱|保存到沙箱)"
    );
    private static final Pattern WORKSPACE_EDIT_PATTERN = Pattern.compile(
            "(?:工作区(?:中|内|里|的)?[^，。！？\\n]{0,12}(?:文件|文档|文本|产物|内容)|"
                    + "(?:将|把)[^，。！？\\n]{0,16}(?:工作区|文本文件|文件内容|文档内容))[^，。！？\\n]{0,12}"
                    + "(?:修改|改为|改成|替换|重写|更新|覆盖|编辑|写入)"
    );
    private static final Pattern WORKSPACE_EDIT_PREFIX_PATTERN = Pattern.compile(
            "^(?:请帮我|请替我|帮我|麻烦|请)?(?:将|把)?[^，。！？\\n]{0,28}?(?:工作区|文本文件|文件内容|文档内容|文件|文档)[^，。！？\\n]{0,16}?(?:修改[成为]?|改[为成]|替换[成为]?|重写[成为]?|更新[成为]?|覆盖[成为]?|写入)\\s*"
    );
    private static final Pattern EXPORT_FORMAT_PATTERN = Pattern.compile(
            "(导出|生成|保存|写入|整理|制作|创建|输出).{0,24}(?:\\.(?:md|mmd|csv|txt)\\b|(?:md|markdown|mmd|mermaid|csv|txt)\\s*文件|为\\s*(?:md|markdown|mmd|mermaid|csv|txt)(?=[\\s，,。；;!！?？]|$))",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern EXPLICIT_FORMAT_HINT_PATTERN = Pattern.compile(
            "\\.(?:md|mmd|csv|txt)\\b|(?:^|[^a-z])(?:md|markdown|mmd|mermaid|csv|txt)(?:$|[^a-z])|文本文件|纯文本",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern SYNTHESIS_PHRASE_PATTERN = Pattern.compile(
            "(面试题|复习讲义|复习清单|知识点总结|知识点梳理|知识点清单|知识梳理|知识提纲|学习清单|错题清单|对比表|思维导图|架构图|整理成|整理为|整理一下)"
    );
    private static final Pattern LEADING_FILLER_PATTERN = Pattern.compile(
            "^(?:请帮我把|请帮我将|帮我把|帮我将|麻烦把|请把|请将|请给我把|请替我把|请帮我|帮我|请)+"
    );
    private static final Pattern TOPIC_STOP_PATTERN = Pattern.compile(
            "(?:相关的?|有关的?)?(?:核心)?(?:知识点|考点|内容|概念|知识)|(?:整理成|整理为|梳理成|改写成|改写为|导出为|保存为|转换为|转成|写成|写入工作区|写入|存到|保存到|制作成)"
    );
    private static final Pattern SANITIZE_NAME_CHARS = Pattern.compile("[^\\u4e00-\\u9fa5A-Za-z0-9._-]");
    private static final Pattern LEADING_OR_TRAILING_PUNCT = Pattern.compile("^[._-]+|[._-]+$");
    private static final Pattern EXPORT_TAIL_CLAUSE_PATTERN = Pattern.compile(
            "(?:[，,;；\\s]+)?(?:导出|保存|写入|存到|存进|放入|制作|生成|创建|输出)?(?:为|成|到|至)?\\s*(?:\\.?(?:md|markdown|mmd|mermaid|csv|txt)\\s*文件|(?:学习产物)?工作区|沙箱).*$",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LEADING_VERB_PATTERN = Pattern.compile(
            "^(?:请帮我|请替我|帮我|麻烦|请)?(?:把|将)?(?:整理(?:一[份次下]|成)?|梳理(?:一[份次下]|成)?|导出(?:一[份次下]|成)?|制作(?:一[份次下]|成)?|生成(?:一[份次下]|成)?|总结(?:一[份次下]|成)?)?(?:关于|有关)?\\s*"
    );
    private static final Pattern TRAILING_BOILERPLATE_PATTERN = Pattern.compile(
            "(?:相关的?|有关的?)?(?:核心)?(?:知识点|考点|内容|概念|知识|的)+\\s*$"
    );
    private static final Pattern CONJUNCTION_SUFFIX_PATTERN = Pattern.compile("[的之与和]+$");

    private static final List<String> KIND_LABELS = List.of(
            "高频面试题清单",
            "面试题清单",
            "高频面试题",
            "面试题",
            "考前复习讲义",
            "复习讲义",
            "复习清单",
            "知识点梳理",
            "知识点总结",
            "知识点清单",
            "错题复习清单",
            "错题清单",
            "架构图",
            "流程图",
            "思维导图",
            "对比表",
            "学习清单",
            "复习笔记",
            "讲义",
            "提纲",
            "清单"
    );

    private static final Pattern CODE_BLOCK_PATTERN = Pattern.compile(
            "```([A-Za-z0-9_-]*)\\s*\\R([\\s\\S]*?)\\R```",
            Pattern.MULTILINE
    );

    public static Optional<WorkspaceArtifactIntent> detect(String question, List<PythonEntity> entities) {
        if (question == null || question.isBlank()) {
            return Optional.empty();
        }
        String trimmed = question.strip();
        boolean hasWorkspacePhrase = WORKSPACE_PHRASE_PATTERN.matcher(trimmed).find();
        boolean hasWorkspaceEdit = WORKSPACE_EDIT_PATTERN.matcher(trimmed).find();
        boolean hasExportFormat = EXPORT_FORMAT_PATTERN.matcher(trimmed).find();
        Matcher explicitMatcher = EXPLICIT_FILENAME_PATTERN.matcher(trimmed);
        boolean hasExplicitFilename = explicitMatcher.find();

        if (!hasWorkspacePhrase && !hasWorkspaceEdit && !hasExportFormat
                && !(hasExplicitFilename && trimmed.matches(".*(生成|保存|写入|导出|创建|整理|修改|改写|替换|重写|更新|覆盖).*"))) {
            return Optional.empty();
        }

        String extension = detectExtension(trimmed, hasExplicitFilename ? explicitMatcher.group(1) : null);
        String filename = resolveFilename(trimmed, hasExplicitFilename ? explicitMatcher.group(1) : null, extension, entities);
        String stem = filename.substring(0, filename.length() - extension.length());
        String summary = "自动整理并生成学习产物「" + stem + "」";
        return Optional.of(new WorkspaceArtifactIntent(extension, filename, summary));
    }

    public static String toRetrievalQuery(String question) {
        if (question == null || question.isBlank() || detect(question, List.of()).isEmpty()) {
            return question;
        }
        String trimmed = question.strip();
        if (WORKSPACE_EDIT_PATTERN.matcher(trimmed).find()) {
            Matcher editPrefix = WORKSPACE_EDIT_PREFIX_PATTERN.matcher(trimmed);
            if (editPrefix.find()) {
                String editedTopic = trimmed.substring(editPrefix.end()).strip();
                editedTopic = EXPORT_TAIL_CLAUSE_PATTERN.matcher(editedTopic).replaceFirst("").strip();
                editedTopic = editedTopic.replaceAll("^[\\s，,。：:]+|[\\s，,。：:]+$", "").strip();
                if (editedTopic.replaceAll("\\s+", "").length() >= 2) {
                    return editedTopic;
                }
            }
        }
        String cleaned = trimmed;
        cleaned = LEADING_VERB_PATTERN.matcher(cleaned).replaceFirst("").strip();
        cleaned = EXPLICIT_FILENAME_PATTERN.matcher(cleaned).replaceAll(" ").strip();
        cleaned = EXPORT_TAIL_CLAUSE_PATTERN.matcher(cleaned).replaceFirst("").strip();
        cleaned = cleaned.replaceAll("(?:整理|梳理|改写|总结|汇[总编]|转换)(?:成|为).*$", "").strip();
        for (String label : KIND_LABELS) {
            if (cleaned.endsWith(label)) {
                cleaned = cleaned.substring(0, cleaned.length() - label.length()).strip();
            }
        }
        cleaned = TRAILING_BOILERPLATE_PATTERN.matcher(cleaned).replaceFirst("").strip();
        cleaned = CONJUNCTION_SUFFIX_PATTERN.matcher(cleaned).replaceAll("").strip();
        cleaned = cleaned.replaceAll("^[\\s，,。：:]+|[\\s，,。：:]+$", "").strip();
        int nonSpaceChars = cleaned.replaceAll("\\s+", "").length();
        return nonSpaceChars >= 2 ? cleaned : question;
    }

    public static String collapseRepetitiveLines(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String normalizedNewlines = text.replace("\r\n", "\n").replace('\r', '\n');
        String[] lines = normalizedNewlines.split("\n", -1);
        java.util.List<String> out = new java.util.ArrayList<>(lines.length);
        java.util.List<String> recentNonEmpty = new java.util.ArrayList<>();
        boolean inCodeFence = false;

        int i = 0;
        while (i < lines.length) {
            String rawLine = lines[i];
            String trimmed = rawLine.strip();
            if (rawLine.stripLeading().startsWith("```")) {
                inCodeFence = !inCodeFence;
                out.add(rawLine);
                recentNonEmpty.clear();
                i++;
                continue;
            }
            if (inCodeFence) {
                out.add(rawLine);
                i++;
                continue;
            }
            if (trimmed.isEmpty()) {
                if (!out.isEmpty() && !out.get(out.size() - 1).isEmpty()) {
                    out.add("");
                }
                i++;
                continue;
            }
            if (!recentNonEmpty.isEmpty() && trimmed.equals(recentNonEmpty.get(recentNonEmpty.size() - 1))) {
                i++;
                continue;
            }
            if (trimmed.startsWith("#")) {
                out.add(rawLine);
                recentNonEmpty.clear();
                i++;
                continue;
            }

            int skippedCycleEnd = findRepeatingCycleEnd(lines, i, recentNonEmpty);
            if (skippedCycleEnd > i) {
                i = skippedCycleEnd;
                continue;
            }
            out.add(rawLine);
            recentNonEmpty.add(trimmed);
            if (recentNonEmpty.size() > 8) {
                recentNonEmpty.remove(0);
            }
            i++;
        }
        while (!out.isEmpty() && out.get(out.size() - 1).isEmpty() && !normalizedNewlines.endsWith("\n")) {
            out.remove(out.size() - 1);
        }
        return String.join("\n", out);
    }

    private static int findRepeatingCycleEnd(String[] lines, int startIdx, java.util.List<String> recentNonEmpty) {
        for (int period = 2; period <= 4; period++) {
            if (recentNonEmpty.size() < period) {
                continue;
            }
            int cursor = startIdx;
            int collected = 0;
            boolean aborted = false;
            java.util.List<String> lookahead = new java.util.ArrayList<>(period);
            while (cursor < lines.length && collected < period) {
                String s = lines[cursor].strip();
                if (lines[cursor].stripLeading().startsWith("```") || s.startsWith("#")) {
                    aborted = true;
                    break;
                }
                if (!s.isEmpty()) {
                    lookahead.add(s);
                    collected++;
                }
                cursor++;
            }
            if (aborted || lookahead.size() != period) {
                continue;
            }
            int from = recentNonEmpty.size() - period;
            if (recentNonEmpty.subList(from, recentNonEmpty.size()).equals(lookahead)) {
                return cursor;
            }
        }
        return startIdx;
    }

    static boolean isStudySynthesisRequest(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        return detect(question, List.of()).isPresent() || SYNTHESIS_PHRASE_PATTERN.matcher(question).find();
    }

    public static boolean isWorkspaceEditRequest(String question) {
        return question != null && !question.isBlank()
                && WORKSPACE_EDIT_PATTERN.matcher(question.strip()).find();
    }

    public static boolean hasExplicitFormatHint(String question) {
        if (question == null || question.isBlank()) {
            return false;
        }
        String trimmed = question.strip();
        return EXPLICIT_FILENAME_PATTERN.matcher(trimmed).find()
                || EXPLICIT_FORMAT_HINT_PATTERN.matcher(trimmed).find();
    }

    public static String normalizeArtifactContent(String rawAnswer, String extension) {
        if (rawAnswer == null) {
            return "";
        }
        String trimmed = rawAnswer.strip();
        if (trimmed.isEmpty()) {
            return "";
        }
        String ext = extension == null ? ".md" : extension.toLowerCase(Locale.ROOT);
        if (".mmd".equals(ext) || ".csv".equals(ext)) {
            Matcher block = CODE_BLOCK_PATTERN.matcher(trimmed);
            while (block.find()) {
                String lang = block.group(1) == null ? "" : block.group(1).trim().toLowerCase(Locale.ROOT);
                String body = block.group(2) == null ? "" : block.group(2).strip();
                boolean langMatched = (".mmd".equals(ext) && (lang.isEmpty() || "mermaid".equals(lang) || "mmd".equals(lang)))
                        || (".csv".equals(ext) && (lang.isEmpty() || "csv".equals(lang)));
                if (langMatched && !body.isEmpty()) {
                    return body;
                }
            }
        }
        Matcher wholeFence = Pattern.compile("^```([A-Za-z0-9_-]*)\\s*\\R([\\s\\S]*?)\\R```$").matcher(trimmed);
        if (wholeFence.matches()) {
            String lang = wholeFence.group(1) == null ? "" : wholeFence.group(1).trim().toLowerCase(Locale.ROOT);
            if (lang.isEmpty() || "md".equals(lang) || "markdown".equals(lang)
                    || "txt".equals(lang) || "text".equals(lang)
                    || "mermaid".equals(lang) || "mmd".equals(lang) || "csv".equals(lang)) {
                return wholeFence.group(2).strip();
            }
        }
        return trimmed;
    }

    private static String detectExtension(String question, String explicitFilename) {
        if (explicitFilename != null) {
            int dot = explicitFilename.lastIndexOf('.');
            if (dot > 0) {
                return explicitFilename.substring(dot).toLowerCase(Locale.ROOT);
            }
        }
        String lower = question.toLowerCase(Locale.ROOT);
        if (lower.contains(".mmd") || lower.contains("mmd") || lower.contains("mermaid")) {
            return ".mmd";
        }
        if (lower.contains(".csv") || lower.contains("csv")) {
            return ".csv";
        }
        if (lower.contains(".txt") || lower.contains("txt") || lower.contains("文本文件") || lower.contains("纯文本")) {
            return ".txt";
        }
        return ".md";
    }

    private static String resolveFilename(
            String question,
            String explicitFilename,
            String extension,
            List<PythonEntity> entities
    ) {
        if (explicitFilename != null) {
            String cleaned = sanitizeStem(explicitFilename.substring(0, explicitFilename.lastIndexOf('.')));
            if (!cleaned.isEmpty()) {
                return ensureSafeFilename(cleaned + extension, extension);
            }
        }

        String kind = KIND_LABELS.stream()
                .filter(question::contains)
                .findFirst()
                .orElse(switch (extension) {
                    case ".mmd" -> "知识架构图";
                    case ".csv" -> "学习复习清单";
                    case ".txt" -> "学习笔记";
                    default -> "复习讲义";
                });

        String topic = extractTopicPrefix(question, entities);
        String combinedStem;
        if (topic.isEmpty()) {
            combinedStem = kind;
        } else if (topic.endsWith(kind)) {
            combinedStem = topic;
        } else {
            combinedStem = topic + kind;
        }
        return ensureSafeFilename(combinedStem + extension, extension);
    }

    private static String extractTopicPrefix(String question, List<PythonEntity> entities) {
        String trimmed = question.strip();
        if (WORKSPACE_EDIT_PATTERN.matcher(trimmed).find()) {
            Matcher editPrefix = WORKSPACE_EDIT_PREFIX_PATTERN.matcher(trimmed);
            if (editPrefix.find()) {
                String editedTopic = sanitizeStem(trimmed.substring(editPrefix.end()));
                if (!editedTopic.isEmpty() && !KIND_LABELS.contains(editedTopic)) {
                    return limitChars(editedTopic, 20);
                }
            }
        }
        String candidate = LEADING_FILLER_PATTERN.matcher(trimmed).replaceFirst("").strip();
        Matcher stop = TOPIC_STOP_PATTERN.matcher(candidate);
        if (stop.find()) {
            candidate = candidate.substring(0, stop.start()).strip();
        }
        String cleaned = sanitizeStem(candidate);
        if (!cleaned.isEmpty() && !KIND_LABELS.contains(cleaned)) {
            return limitChars(cleaned, 20);
        }
        if (entities != null) {
            for (PythonEntity entity : entities) {
                if (entity == null) {
                    continue;
                }
                String rawEntity = entity.canonicalName() != null && !entity.canonicalName().isBlank()
                        ? entity.canonicalName()
                        : entity.rawText();
                if (rawEntity != null && !rawEntity.isBlank()) {
                    String entityStem = sanitizeStem(rawEntity);
                    if (!entityStem.isEmpty()) {
                        return limitChars(entityStem, 20);
                    }
                }
            }
        }
        return "";
    }

    private static String sanitizeStem(String raw) {
        if (raw == null) {
            return "";
        }
        String cleaned = SANITIZE_NAME_CHARS.matcher(raw.strip()).replaceAll("");
        cleaned = LEADING_OR_TRAILING_PUNCT.matcher(cleaned).replaceAll("");
        return limitChars(cleaned, 48);
    }

    private static String limitChars(String value, int maxChars) {
        if (value == null || value.length() <= maxChars) {
            return value == null ? "" : value;
        }
        return LEADING_OR_TRAILING_PUNCT.matcher(value.substring(0, maxChars)).replaceAll("");
    }

    private static String ensureSafeFilename(String candidate, String extension) {
        try {
            return SessionWorkspaceFileService.validateFilename(candidate);
        } catch (RuntimeException ignored) {
            return "学习产物" + extension;
        }
    }
}
