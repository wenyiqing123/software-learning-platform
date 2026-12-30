package edu.wfust.learning.platform.search;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 纯函数高亮片段解析与课程 JSON 正文清洗工具（杜绝向前端输出原始 HTML）。
 */
public final class HighlightSegmentParser {
    public static final String HL_START = "[[SLP_HL]]";
    public static final String HL_END = "[[/SLP_HL]]";
    private static final int DEFAULT_SNIPPET_MAX = 140;

    private HighlightSegmentParser() { }

    /**
     * 解析 ES 哨兵标记高亮字符串为安全分段列表。
     */
    public static List<SearchModels.HighlightSegment> parseSentinel(String raw) {
        if (raw == null || raw.isEmpty()) return List.of();
        List<SearchModels.HighlightSegment> result = new ArrayList<>();
        int cursor = 0;
        while (cursor < raw.length()) {
            int start = raw.indexOf(HL_START, cursor);
            if (start < 0) {
                addIfNotEmpty(result, raw.substring(cursor), false);
                break;
            }
            addIfNotEmpty(result, raw.substring(cursor, start), false);
            int contentStart = start + HL_START.length();
            int end = raw.indexOf(HL_END, contentStart);
            if (end < 0) {
                addIfNotEmpty(result, raw.substring(contentStart), false);
                break;
            }
            addIfNotEmpty(result, raw.substring(contentStart, end), true);
            cursor = end + HL_END.length();
        }
        return List.copyOf(result);
    }

    /**
     * 将哨兵标记移除后返回纯文本摘要。
     */
    public static String stripSentinel(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.replace(HL_START, "").replace(HL_END, "").trim();
    }

    /**
     * 针对 MySQL 兜底检索生成带关键词窗口裁剪的高亮分段。
     */
    public static SnippetResult buildFallbackSnippet(String text, String query, int maxChars) {
        String clean = collapseWhitespace(text);
        if (clean.isEmpty()) return new SnippetResult("", List.of());
        int limit = Math.max(40, maxChars > 0 ? maxChars : DEFAULT_SNIPPET_MAX);
        String needle = query == null ? "" : query.trim();
        if (needle.isEmpty()) {
            String snippet = truncate(clean, limit);
            return new SnippetResult(snippet, List.of(new SearchModels.HighlightSegment(snippet, false)));
        }

        String lowerClean = clean.toLowerCase(Locale.ROOT);
        String lowerNeedle = needle.toLowerCase(Locale.ROOT);
        int matchIdx = lowerClean.indexOf(lowerNeedle);
        if (matchIdx < 0) {
            String[] parts = needle.split("\\s+");
            for (String part : parts) {
                if (part.isBlank()) continue;
                int pIdx = lowerClean.indexOf(part.toLowerCase(Locale.ROOT));
                if (pIdx >= 0) {
                    matchIdx = pIdx;
                    needle = part;
                    lowerNeedle = part.toLowerCase(Locale.ROOT);
                    break;
                }
            }
        }

        int winStart = 0;
        int winEnd = Math.min(clean.length(), limit);
        if (matchIdx >= 0) {
            winStart = Math.max(0, matchIdx - limit / 3);
            winEnd = Math.min(clean.length(), winStart + limit);
            if (winEnd - winStart < limit && winStart > 0) {
                winStart = Math.max(0, winEnd - limit);
            }
        }

        String prefix = winStart > 0 ? "…" : "";
        String suffix = winEnd < clean.length() ? "…" : "";
        String window = clean.substring(winStart, winEnd);
        List<SearchModels.HighlightSegment> segments = highlightAllTokens(prefix + window + suffix, query);
        return new SnippetResult(prefix + window + suffix, segments);
    }

    static List<SearchModels.HighlightSegment> highlightAllTokens(String text, String query) {
        if (text == null || text.isEmpty()) return List.of();
        if (query == null || query.isBlank()) {
            return List.of(new SearchModels.HighlightSegment(text, false));
        }
        String[] tokens = query.trim().toLowerCase(Locale.ROOT).split("\\s+");
        boolean[] mask = new boolean[text.length()];
        String lowerText = text.toLowerCase(Locale.ROOT);
        for (String token : tokens) {
            if (token.isEmpty()) continue;
            int from = 0;
            while (from < lowerText.length()) {
                int idx = lowerText.indexOf(token, from);
                if (idx < 0) break;
                for (int i = idx; i < Math.min(idx + token.length(), mask.length); i++) {
                    mask[i] = true;
                }
                from = idx + Math.max(1, token.length());
            }
        }
        List<SearchModels.HighlightSegment> segments = new ArrayList<>();
        int start = 0;
        while (start < text.length()) {
            boolean cur = mask[start];
            int end = start + 1;
            while (end < text.length() && mask[end] == cur) end++;
            segments.add(new SearchModels.HighlightSegment(text.substring(start, end), cur));
            start = end;
        }
        return List.copyOf(segments);
    }

    /**
     * 将课程小节 content_json / objectives_json 清洗为可索引的纯文本正文。
     */
    public static String extractCourseSectionPlainText(ObjectMapper mapper, String contentJson, String objectivesJson) {
        StringBuilder sb = new StringBuilder();
        appendJsonText(mapper, objectivesJson, sb);
        appendJsonText(mapper, contentJson, sb);
        return collapseWhitespace(sb.toString());
    }

    /**
     * 将笔记标签 JSON 数组拼接为可检索字符串。
     */
    public static String extractTagsText(ObjectMapper mapper, String tagsJson) {
        if (tagsJson == null || tagsJson.isBlank()) return "";
        StringBuilder sb = new StringBuilder();
        appendJsonText(mapper, tagsJson, sb);
        return collapseWhitespace(sb.toString());
    }

    private static void appendJsonText(ObjectMapper mapper, String jsonText, StringBuilder sb) {
        if (jsonText == null || jsonText.isBlank()) return;
        try {
            JsonNode root = mapper.readTree(jsonText);
            collectTextNodes(root, sb);
        } catch (Exception ignored) {
            sb.append(jsonText).append(' ');
        }
    }

    private static void collectTextNodes(JsonNode node, StringBuilder sb) {
        if (node == null || node.isNull()) return;
        if (node.isString()) {
            String v = node.asString().trim();
            if (!v.isEmpty()) sb.append(v).append(' ');
            return;
        }
        if (node.isArray()) {
            for (JsonNode item : node) collectTextNodes(item, sb);
            return;
        }
        if (node.isObject()) {
            if (node.has("heading")) collectTextNodes(node.get("heading"), sb);
            if (node.has("paragraphs")) collectTextNodes(node.get("paragraphs"), sb);
            for (var entry : node.properties()) {
                String k = entry.getKey();
                if (!"heading".equals(k) && !"paragraphs".equals(k) && !"url".equals(k)) {
                    collectTextNodes(entry.getValue(), sb);
                }
            }
        }
    }

    public static String collapseWhitespace(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        return raw.replaceAll("[\\r\\n\\t\\s]+", " ").trim();
    }

    public static String truncate(String raw, int maxChars) {
        if (raw == null) return "";
        if (raw.length() <= maxChars) return raw;
        return raw.substring(0, Math.max(0, maxChars - 1)) + "…";
    }

    private static void addIfNotEmpty(List<SearchModels.HighlightSegment> target, String text, boolean matched) {
        if (text != null && !text.isEmpty()) {
            target.add(new SearchModels.HighlightSegment(text, matched));
        }
    }

    public record SnippetResult(String snippet, List<SearchModels.HighlightSegment> segments) { }
}
