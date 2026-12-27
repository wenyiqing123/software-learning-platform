package edu.wfust.learning.common.faithfulness;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 确定性 Corrective-RAG（CRAG）图谱检索充分度门控器。
 * 零外部依赖；依据问题实体/关键词与三元组相关性计算充分度分 S_ev 并执行三档判定：
 * - CORRECT：证据充分，保留原序直通注入；
 * - AMBIGUOUS：存在噪声边，裁剪低相关三元组并按相关度重排（至少保留 1 条防误杀）；
 * - INCORRECT：证据不足，生成一次精简查询改写词供受控重检；重检仍无有效证据时保持诚实空结果以触发 V19 教师转交。
 */
public final class CragEvidenceGate {

    public static final String VERDICT_CORRECT = "CORRECT";
    public static final String VERDICT_AMBIGUOUS = "AMBIGUOUS";
    public static final String VERDICT_INCORRECT = "INCORRECT";

    public static final double DEFAULT_CORRECT_THRESHOLD = 0.62;
    public static final double DEFAULT_AMBIGUOUS_THRESHOLD = 0.35;
    public static final double DEFAULT_PRUNE_FLOOR = 0.25;

    private static final Pattern NON_TOKEN = Pattern.compile("[\\s\\p{Punct}，。！？；：、“”‘’（）()【】\\[\\]《》<>·—…]+");
    private static final Pattern FILLER_PREFIX = Pattern.compile(
            "^(?:请问|请帮我|帮我|麻烦|我想问|能不能|可不可以|可以|怎么|如何|为什么|什么是|什么叫|解释一下|解释|讲一下|讲解|介绍|说明|对比|比较|区别|联系|分析一下|分析|总结一下|总结|结合我的本地提纲|结合课程)+");
    private static final Set<String> STOP_BIGRAMS = Set.of(
            "什么", "请问", "解释", "一下", "如何", "怎么", "为什", "么叫", "可以", "帮我",
            "核心", "概念", "相关", "知识", "区别", "联系", "作用", "特点", "哪些", "以及",
            "包括", "主要", "进行", "使用", "定义", "说明", "介绍", "分析", "总结", "课程");

    private CragEvidenceGate() {
    }

    public record ScoredTriple(int originalIndex, double relevanceScore) {
    }

    public record CragGateResult(
            String verdict,
            double sufficiencyScore,
            double top1Score,
            double entityCoverage,
            double meanTop3Score,
            List<Integer> keptOriginalIndices,
            int prunedCount,
            String rewriteQuery,
            String reason
    ) {
        public CragGateResult {
            verdict = verdict == null ? VERDICT_INCORRECT : verdict;
            keptOriginalIndices = keptOriginalIndices == null ? List.of() : List.copyOf(keptOriginalIndices);
            rewriteQuery = rewriteQuery == null ? "" : rewriteQuery;
            reason = reason == null ? "" : reason;
        }

        public boolean isCorrect() {
            return VERDICT_CORRECT.equals(verdict);
        }

        public boolean isAmbiguous() {
            return VERDICT_AMBIGUOUS.equals(verdict);
        }

        public boolean isIncorrect() {
            return VERDICT_INCORRECT.equals(verdict);
        }
    }

    public static CragGateResult evaluate(
            String question,
            List<String> requestedEntities,
            List<FaithfulnessModels.EvidenceTripleInput> triples
    ) {
        return evaluate(question, requestedEntities, triples,
                DEFAULT_CORRECT_THRESHOLD, DEFAULT_AMBIGUOUS_THRESHOLD, DEFAULT_PRUNE_FLOOR);
    }

    public static CragGateResult evaluate(
            String question,
            List<String> requestedEntities,
            List<FaithfulnessModels.EvidenceTripleInput> triples,
            double correctThreshold,
            double ambiguousThreshold,
            double pruneFloor
    ) {
        double safeCorrect = clamp01(correctThreshold);
        double safeAmbiguous = Math.min(safeCorrect, clamp01(ambiguousThreshold));
        double safeFloor = Math.min(safeAmbiguous, clamp01(pruneFloor));
        String rewrite = buildRewriteQuery(question, requestedEntities);

        if (triples == null || triples.isEmpty()) {
            return new CragGateResult(
                    VERDICT_INCORRECT, 0.0, 0.0, 0.0, 0.0,
                    List.of(), 0, rewrite, "未检索到候选图谱三元组");
        }

        String normQuestion = normalize(question);
        Set<String> queryTerms = extractQueryTerms(question, requestedEntities);
        List<String> cleanEntities = cleanEntityList(requestedEntities);

        List<ScoredTriple> scored = new ArrayList<>(triples.size());
        for (int i = 0; i < triples.size(); i++) {
            FaithfulnessModels.EvidenceTripleInput t = triples.get(i);
            if (t == null || (t.subject().isBlank() && t.object().isBlank())) {
                scored.add(new ScoredTriple(i, 0.0));
                continue;
            }
            scored.add(new ScoredTriple(i, scoreTriple(normQuestion, cleanEntities, queryTerms, t)));
        }

        List<ScoredTriple> descending = new ArrayList<>(scored);
        descending.sort(Comparator.comparingDouble(ScoredTriple::relevanceScore).reversed()
                .thenComparingInt(ScoredTriple::originalIndex));

        double top1 = descending.getFirst().relevanceScore();
        int topN = Math.min(3, descending.size());
        double top3Sum = 0.0;
        for (int i = 0; i < topN; i++) {
            top3Sum += descending.get(i).relevanceScore();
        }
        double meanTop3 = round4(top3Sum / topN);
        double entityCoverage = computeEntityCoverage(cleanEntities, queryTerms, triples);
        double sufficiency = round4(clamp01(0.40 * top1 + 0.35 * entityCoverage + 0.25 * meanTop3));

        if (sufficiency >= safeCorrect) {
            List<Integer> allIndices = new ArrayList<>(triples.size());
            for (int i = 0; i < triples.size(); i++) {
                allIndices.add(i);
            }
            return new CragGateResult(
                    VERDICT_CORRECT, sufficiency, round4(top1), round4(entityCoverage), meanTop3,
                    allIndices, 0, "", "图谱证据与问题高度匹配，保持原序直通");
        }

        if (sufficiency >= safeAmbiguous) {
            List<Integer> kept = new ArrayList<>();
            for (ScoredTriple st : descending) {
                if (st.relevanceScore() >= safeFloor) {
                    kept.add(st.originalIndex());
                }
            }
            if (kept.isEmpty()) {
                kept.add(descending.getFirst().originalIndex());
            }
            int pruned = Math.max(0, triples.size() - kept.size());
            return new CragGateResult(
                    VERDICT_AMBIGUOUS, sufficiency, round4(top1), round4(entityCoverage), meanTop3,
                    kept, pruned, rewrite,
                    pruned > 0 ? "检测到低相关噪声边，已按相关度裁剪并重排" : "证据相关性中等，已按相关度重排");
        }

        return new CragGateResult(
                VERDICT_INCORRECT, sufficiency, round4(top1), round4(entityCoverage), meanTop3,
                List.of(), triples.size(), rewrite, "图谱证据相关性偏低，触发一次查询改写重检");
    }

    public static String buildRewriteQuery(String question, List<String> requestedEntities) {
        List<String> cleanEntities = cleanEntityList(requestedEntities);
        if (!cleanEntities.isEmpty()) {
            return String.join(" ", cleanEntities.subList(0, Math.min(3, cleanEntities.size())));
        }
        String raw = question == null ? "" : question.strip();
        if (raw.isEmpty()) {
            return "";
        }
        String stripped = FILLER_PREFIX.matcher(raw).replaceFirst("").strip();
        String[] parts = NON_TOKEN.split(stripped.isEmpty() ? raw : stripped);
        List<String> meaningful = new ArrayList<>();
        for (String p : parts) {
            String t = p.strip();
            if (t.length() >= 2 && !STOP_BIGRAMS.contains(t)) {
                meaningful.add(t);
            }
        }
        if (meaningful.isEmpty()) {
            return stripped.isEmpty() ? raw : stripped.substring(0, Math.min(24, stripped.length()));
        }
        String joined = String.join(" ", meaningful);
        return joined.length() <= 48 ? joined : joined.substring(0, 48).strip();
    }

    private static double scoreTriple(
            String normQuestion,
            List<String> cleanEntities,
            Set<String> queryTerms,
            FaithfulnessModels.EvidenceTripleInput triple
    ) {
        String sNorm = normalize(triple.subject());
        String pNorm = normalize(triple.predicate());
        String oNorm = normalize(triple.object());
        String qNorm = normalize(triple.evidenceQuote());
        String combined = sNorm + " " + pNorm + " " + oNorm;

        double score = 0.0;
        boolean entityExactHit = false;
        for (String entity : cleanEntities) {
            String eNorm = normalize(entity);
            if (eNorm.isEmpty()) continue;
            if (sNorm.contains(eNorm) || oNorm.contains(eNorm)) {
                score = Math.max(score, 0.85);
                entityExactHit = true;
            } else if (eNorm.length() >= 2 && (eNorm.contains(sNorm) && sNorm.length() >= 2
                    || eNorm.contains(oNorm) && oNorm.length() >= 2)) {
                score = Math.max(score, 0.72);
                entityExactHit = true;
            }
        }

        if (sNorm.length() >= 2 && normQuestion.contains(sNorm)) {
            score = Math.max(score, 0.78);
        }
        if (oNorm.length() >= 2 && normQuestion.contains(oNorm)) {
            score = Math.max(score, 0.68);
        }
        if (sNorm.length() >= 2 && oNorm.length() >= 2
                && normQuestion.contains(sNorm) && normQuestion.contains(oNorm)) {
            score = Math.max(score, 0.96);
        }
        if (pNorm.length() >= 2 && normQuestion.contains(pNorm) && score > 0.0) {
            score = Math.min(1.0, score + 0.08);
        }

        if (!queryTerms.isEmpty()) {
            int matchedTerms = 0;
            for (String term : queryTerms) {
                if (combined.contains(term) || (!qNorm.isEmpty() && qNorm.contains(term))) {
                    matchedTerms++;
                }
            }
            double termRatio = (double) matchedTerms / queryTerms.size();
            if (!entityExactHit) {
                score = Math.max(score, Math.min(0.75, termRatio * 0.92));
            } else {
                score = Math.min(1.0, Math.max(score, termRatio) + termRatio * 0.12);
            }
        }
        return round4(clamp01(score));
    }

    private static double computeEntityCoverage(
            List<String> cleanEntities,
            Set<String> queryTerms,
            List<FaithfulnessModels.EvidenceTripleInput> triples
    ) {
        StringBuilder corpus = new StringBuilder();
        for (FaithfulnessModels.EvidenceTripleInput t : triples) {
            if (t == null) continue;
            corpus.append(' ').append(normalize(t.subject()))
                    .append(' ').append(normalize(t.predicate()))
                    .append(' ').append(normalize(t.object()))
                    .append(' ').append(normalize(t.evidenceQuote()));
        }
        String all = corpus.toString();
        if (!cleanEntities.isEmpty()) {
            int hit = 0;
            for (String e : cleanEntities) {
                String eNorm = normalize(e);
                if (!eNorm.isEmpty() && all.contains(eNorm)) {
                    hit++;
                }
            }
            return (double) hit / cleanEntities.size();
        }
        if (queryTerms.isEmpty()) {
            return 0.0;
        }
        int hit = 0;
        for (String term : queryTerms) {
            if (all.contains(term)) {
                hit++;
            }
        }
        return Math.min(1.0, (double) hit / Math.max(1, Math.min(queryTerms.size(), 4)));
    }

    private static List<String> cleanEntityList(List<String> raw) {
        if (raw == null || raw.isEmpty()) {
            return List.of();
        }
        Set<String> unique = new LinkedHashSet<>();
        for (String item : raw) {
            if (item != null) {
                String trimmed = item.strip();
                if (trimmed.length() >= 2) {
                    unique.add(trimmed);
                }
            }
        }
        return List.copyOf(unique);
    }

    private static Set<String> extractQueryTerms(String question, List<String> requestedEntities) {
        Set<String> terms = new LinkedHashSet<>();
        for (String e : cleanEntityList(requestedEntities)) {
            String n = normalize(e);
            if (n.length() >= 2) {
                terms.add(n);
            }
        }
        String norm = normalize(FILLER_PREFIX.matcher(question == null ? "" : question.strip()).replaceFirst(""));
        for (String token : NON_TOKEN.split(norm)) {
            String clean = token.strip();
            if (clean.length() < 2) continue;
            if (clean.length() <= 6) {
                if (!STOP_BIGRAMS.contains(clean)) {
                    terms.add(clean);
                }
            } else {
                for (int i = 0; i <= clean.length() - 2 && terms.size() < 12; i++) {
                    String bi = clean.substring(i, i + 2);
                    if (!STOP_BIGRAMS.contains(bi)) {
                        terms.add(bi);
                    }
                }
            }
        }
        return terms;
    }

    private static String normalize(String raw) {
        if (raw == null || raw.isBlank()) {
            return "";
        }
        return raw.strip().toLowerCase(Locale.ROOT).replaceAll("[\\s，。！？；：、“”‘’（）()【】\\[\\]《》<>]+", "");
    }

    private static double clamp01(double value) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.max(0.0, Math.min(1.0, value));
    }

    private static double round4(double value) {
        if (!Double.isFinite(value)) return 0.0;
        return Math.round(value * 10000.0) / 10000.0;
    }
}
