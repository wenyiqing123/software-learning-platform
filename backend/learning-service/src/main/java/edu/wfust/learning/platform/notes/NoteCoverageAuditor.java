package edu.wfust.learning.platform.notes;

import edu.wfust.learning.platform.knowledge.PythonGraphClient;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 基于 Graphusion / TutorQA（arXiv:2410.17600）知识图谱概念覆盖度校验思想的学习笔记体检器：
 * - 将笔记正文与目标概念图谱子图三元组逐条比对，计算覆盖率、已覆盖要点与漏记要点；
 * - 零 LLM Token 成本，离线/图谱暂不可用时返回诚实降级结果。
 */
public final class NoteCoverageAuditor {
    private static final int MAX_CHECK_TRIPLES = 10;

    private NoteCoverageAuditor() {
    }

    public static CoverageAuditResult audit(
            long noteId,
            Long knowledgePointId,
            String conceptName,
            String noteTitle,
            String noteContent,
            List<PythonGraphClient.Triple> graphTriples,
            boolean graphAvailable
    ) {
        if (!graphAvailable) {
            return new CoverageAuditResult(
                    noteId, knowledgePointId, conceptName, false, 0, 0, 0,
                    List.of(), List.of(), "知识图谱服务暂不可用，请稍后重试笔记覆盖度体检。"
            );
        }
        List<PythonGraphClient.Triple> triples = graphTriples == null
                ? List.of()
                : graphTriples.stream()
                .filter(t -> t != null && !isBlank(t.subject()) && !isBlank(t.object()))
                .limit(MAX_CHECK_TRIPLES)
                .toList();
        if (triples.isEmpty()) {
            return new CoverageAuditResult(
                    noteId, knowledgePointId, conceptName, true, 0, 0, 0,
                    List.of(), List.of(), "当前知识点在课程图谱中暂无足够三元组供比对。"
            );
        }

        String haystack = ((noteTitle == null ? "" : noteTitle) + "\n" + (noteContent == null ? "" : noteContent))
                .toLowerCase(Locale.ROOT);
        List<TriplePoint> covered = new ArrayList<>();
        List<TriplePoint> missing = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();

        for (PythonGraphClient.Triple t : triples) {
            String key = t.subject().trim() + "|" + t.predicate().trim() + "|" + t.object().trim();
            if (!seen.add(key)) continue;
            boolean subjHit = containsTerm(haystack, t.subject());
            boolean objHit = containsTerm(haystack, t.object());
            boolean predHit = isBlank(t.predicate()) || containsTerm(haystack, t.predicate());
            TriplePoint point = new TriplePoint(
                    t.subject().trim(),
                    t.predicate() == null ? "" : t.predicate().trim(),
                    t.object().trim(),
                    t.subject().trim() + " — " + (t.predicate() == null ? "关联" : t.predicate().trim()) + " — " + t.object().trim()
            );
            if (objHit && (subjHit || predHit)) {
                covered.add(point);
            } else {
                missing.add(point);
            }
        }

        int total = covered.size() + missing.size();
        int score = total == 0 ? 0 : (int) Math.round((covered.size() * 100.0) / total);
        String summary = missing.isEmpty()
                ? "笔记已完整覆盖该概念在课程图谱中的 " + total + " 条核心要点。"
                : "已覆盖 " + covered.size() + "/" + total + " 条图谱核心要点，建议补充 " + missing.size() + " 项漏记联系。";
        return new CoverageAuditResult(
                noteId, knowledgePointId, conceptName, true,
                score, covered.size(), total,
                List.copyOf(covered), List.copyOf(missing), summary
        );
    }

    private static boolean containsTerm(String haystack, String term) {
        if (isBlank(term)) return false;
        String norm = term.trim().toLowerCase(Locale.ROOT);
        if (haystack.contains(norm)) return true;
        if (norm.length() >= 4) {
            String prefix = norm.substring(0, norm.length() - 1);
            if (haystack.contains(prefix)) return true;
        }
        return false;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    public record TriplePoint(String subject, String predicate, String object, String label) { }

    public record CoverageAuditResult(
            long noteId,
            Long knowledgePointId,
            String conceptName,
            boolean graphAvailable,
            int coveragePercent,
            int coveredCount,
            int totalCount,
            List<TriplePoint> coveredPoints,
            List<TriplePoint> missingPoints,
            String summary
    ) { }
}
