package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonTriple;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 面向多事实与长尾事实问答的双源分组线性化器：
 * - 借鉴 KGCDP-T（2024）输出主题组头，严格保持既有 1-based [index] 引文编号零错位；
 * - 借鉴 Huang et al.（KBS 2025）为 Top-6 核心三元组附带去重截断的课件原文（evidenceQuote），
 *   严格受单条 <= 110 字符、全局 <= 660 字符预算约束，兼容本地 Qwen/Qwen3.5-2B。
 */
public final class KnowledgePromptLinearizer {
    public static final int MAX_QUOTED_TRIPLES = 6;
    public static final int MAX_SINGLE_QUOTE_CHARS = 110;
    public static final int MAX_TOTAL_QUOTE_CHARS = 660;
    private static final int MIN_QUOTE_BUDGET_REMAINING = 16;
    private static final Pattern WHITESPACE_RUN = Pattern.compile("[\\r\\n\\t]+|\\s{2,}");

    private KnowledgePromptLinearizer() {
    }

    public record IndexedTriple(int index, PythonTriple triple) {
    }

    public static String formatGroupedDualSource(
            String question,
            List<PythonTriple> triples,
            int startIndex,
            boolean includeVerbatimQuotes
    ) {
        if (triples == null || triples.isEmpty()) {
            return "";
        }
        int base = Math.max(1, startIndex);
        List<IndexedTriple> indexed = new ArrayList<>(triples.size());
        for (int i = 0; i < triples.size(); i++) {
            PythonTriple triple = triples.get(i);
            if (triple != null) {
                indexed.add(new IndexedTriple(base + i, triple));
            }
        }
        return formatIndexedGroupedDualSource(question, indexed, includeVerbatimQuotes);
    }

    public static String formatIndexedGroupedDualSource(
            String question,
            List<IndexedTriple> indexedTriples,
            boolean includeVerbatimQuotes
    ) {
        if (indexedTriples == null || indexedTriples.isEmpty()) {
            return "";
        }
        boolean comparison = TripleContentOrderingPlanner.isComparisonQuery(question);
        StringBuilder sb = new StringBuilder();
        Set<String> seenQuotes = new HashSet<>();
        int quotedCount = 0;
        int totalQuoteChars = 0;
        int groupNumber = 0;
        int cursor = 0;

        while (cursor < indexedTriples.size()) {
            IndexedTriple first = indexedTriples.get(cursor);
            String subject = sanitizeText(first.triple().subject());
            if (subject.isEmpty()) {
                subject = "课程概念";
            }
            String groupKey = KnowledgeRetrievalEnhancer.normalize(subject);
            List<IndexedTriple> groupItems = new ArrayList<>();
            groupItems.add(first);
            cursor++;
            while (cursor < indexedTriples.size()) {
                IndexedTriple next = indexedTriples.get(cursor);
                String nextKey = KnowledgeRetrievalEnhancer.normalize(sanitizeText(next.triple().subject()));
                if (nextKey.equals(groupKey)) {
                    groupItems.add(next);
                    cursor++;
                } else {
                    break;
                }
            }
            groupNumber++;
            String roleLabel = groupNumber == 1
                    ? "核心概念"
                    : (comparison && groupNumber == 2) ? "对比概念"
                    : groupNumber == 2 ? "细化展开" : "关联证据";
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append("【主题组 ").append(groupNumber).append('：').append(subject)
                    .append('（').append(roleLabel).append("）】\n");

            for (IndexedTriple item : groupItems) {
                PythonTriple t = item.triple();
                String s = sanitizeText(t.subject());
                String p = sanitizeText(t.predicate());
                String o = sanitizeText(t.object());
                sb.append('[').append(item.index()).append("] ")
                        .append(s).append(" — ").append(p).append(" — ").append(o);

                String qualifierNote = formatQualifiers(t);
                if (!qualifierNote.isEmpty()) {
                    sb.append(qualifierNote);
                }

                if (includeVerbatimQuotes && quotedCount < MAX_QUOTED_TRIPLES && totalQuoteChars < MAX_TOTAL_QUOTE_CHARS) {
                    String quote = extractUsefulQuote(t, o, seenQuotes);
                    if (!quote.isEmpty()) {
                        int remaining = MAX_TOTAL_QUOTE_CHARS - totalQuoteChars;
                        if (remaining >= MIN_QUOTE_BUDGET_REMAINING) {
                            int cap = Math.min(MAX_SINGLE_QUOTE_CHARS, remaining);
                            String clipped = truncateQuote(quote, cap);
                            sb.append(" ｜ 课件原文：“").append(clipped).append('”');
                            quotedCount++;
                            totalQuoteChars += clipped.length();
                        }
                    }
                }
                sb.append('\n');
            }
        }
        return sb.toString().stripTrailing();
    }

    public static String formatFlatTriples(List<PythonTriple> triples, int startIndex) {
        if (triples == null || triples.isEmpty()) {
            return "";
        }
        int base = Math.max(1, startIndex);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < triples.size(); i++) {
            PythonTriple t = triples.get(i);
            if (t == null) {
                continue;
            }
            if (!sb.isEmpty()) {
                sb.append('\n');
            }
            sb.append('[').append(base + i).append("] ")
                    .append(sanitizeText(t.subject())).append(" — ")
                    .append(sanitizeText(t.predicate())).append(" — ")
                    .append(sanitizeText(t.object()));
        }
        return sb.toString();
    }

    private static String extractUsefulQuote(PythonTriple triple, String cleanObject, Set<String> seenQuotes) {
        if (triple == null || triple.provenance() == null || triple.provenance().evidenceQuote() == null) {
            return "";
        }
        String cleaned = sanitizeText(triple.provenance().evidenceQuote());
        if (cleaned.isEmpty() || cleaned.length() <= cleanObject.length() + 6) {
            return "";
        }
        String normQuote = KnowledgeRetrievalEnhancer.normalize(cleaned);
        if (normQuote.isEmpty() || !seenQuotes.add(normQuote)) {
            return "";
        }
        return cleaned;
    }

    private static String formatQualifiers(PythonTriple triple) {
        if (triple == null || triple.provenance() == null
                || triple.provenance().qualifiers() == null
                || triple.provenance().qualifiers().isEmpty()) {
            return "";
        }
        List<String> texts = new ArrayList<>(2);
        for (PythonTriple.TripleQualifier q : triple.provenance().qualifiers()) {
            if (q == null || q.text() == null || q.text().isBlank()) {
                continue;
            }
            texts.add(truncateQuote(sanitizeText(q.text()), 40));
            if (texts.size() >= 2) {
                break;
            }
        }
        return texts.isEmpty() ? "" : "（限定：" + String.join("；", texts) + "）";
    }

    private static String truncateQuote(String text, int maxChars) {
        if (text.length() <= maxChars) {
            return text;
        }
        int keep = Math.max(1, maxChars - 1);
        return text.substring(0, keep).stripTrailing() + "…";
    }

    private static String sanitizeText(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return WHITESPACE_RUN.matcher(raw.trim()).replaceAll(" ");
    }
}
