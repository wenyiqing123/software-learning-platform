package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 面向软件工程开放案例的 KG-Rubric 透明采分与逻辑断裂诊断引擎
 * （参考 Concept-based Rubrics Improve LLM Formative Assessment, arXiv:2504.03877）。
 * 符号层确定性打分不可被后续 LLM 评语推翻，保障评分可解释、稳定、零黑盒波动。
 */
public final class KgRubricEvaluator {

    private static final Pattern CLAUSE_SPLIT = Pattern.compile("[，,。！？!?;；\\r\\n]+");
    private static final List<String> NEGATION_CUES = List.of(
            "不能", "不是", "并非", "并不是", "绝不", "禁止", "不需要", "无需", "不先", "不该", "不应该"
    );
    private static final List<String> PREREQ_CUES = List.of("先", "前置", "前提", "之前", "依赖", "基础", "随后", "再");
    private static final List<String> STRONG_DIRECTION_PREDICATES = List.of(
            "前置", "先修", "依赖", "输入", "产出", "包含", "属于", "推导", "触发", "基于"
    );

    private KgRubricEvaluator() {
    }

    public record RubricTriple(String subject, String predicate, String object) {
        public RubricTriple {
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
        }
    }

    public record RubricCriterion(
            String criterionId,
            String dimension,
            String dimensionLabel,
            String title,
            int maxPoints,
            RubricTriple evidenceTriple
    ) {
    }

    public record CriterionResult(
            String criterionId,
            String dimension,
            String dimensionLabel,
            String title,
            int maxPoints,
            int earnedPoints,
            String status,
            String matchedEvidence,
            String gapHint
    ) {
    }

    public record RubricEvaluationReport(
            int totalScore,
            int maxTotalScore,
            int fullCount,
            int partialCount,
            int missingCount,
            int contradictedCount,
            List<CriterionResult> criterionResults,
            List<String> brokenLinks,
            String summaryFeedback
    ) {
    }

    public static List<RubricCriterion> buildCriteria(String topic, List<RubricTriple> rawTriples) {
        if (rawTriples == null || rawTriples.isEmpty()) {
            return List.of();
        }
        List<RubricCriterion> criteria = new ArrayList<>();
        int idx = 0;
        for (RubricTriple t : rawTriples) {
            if (t == null || t.subject().isEmpty() || t.predicate().isEmpty() || t.object().isEmpty()) {
                continue;
            }
            if (norm(t.subject()).equals(norm(t.object()))) {
                continue;
            }
            idx++;
            String dim;
            String label;
            int maxPts;
            if (idx == 1) {
                dim = "CONCEPT_CORE";
                label = "核心概念界定";
                maxPts = 30;
            } else if (t.predicate().contains("前") || t.predicate().contains("依") || t.predicate().contains("先")) {
                dim = "CAUSAL_OR_PREREQ";
                label = "先修与依赖逻辑";
                maxPts = 25;
            } else {
                dim = "CONSTRAINT_BOUNDARY";
                label = "边界与实践联系";
                maxPts = 25;
            }
            String title = "准确说明「" + t.subject() + "」与「" + t.object() + "」之间的" + label;
            criteria.add(new RubricCriterion("r-" + idx, dim, label, title, maxPts, t));
            if (criteria.size() >= 4) {
                break;
            }
        }
        return criteria;
    }

    public static RubricEvaluationReport evaluate(String studentAnswer, List<RubricCriterion> criteria) {
        String raw = studentAnswer == null ? "" : studentAnswer.strip();
        String[] clauses = CLAUSE_SPLIT.split(raw);
        List<CriterionResult> results = new ArrayList<>();
        List<String> brokenLinks = new ArrayList<>();

        int totalEarned = 0;
        int totalMax = 0;
        int full = 0;
        int partial = 0;
        int missing = 0;
        int contradicted = 0;

        for (RubricCriterion c : criteria) {
            totalMax += c.maxPoints();
            RubricTriple t = c.evidenceTriple();
            String sNorm = norm(t.subject());
            String oNorm = norm(t.object());
            String pNorm = norm(t.predicate());

            boolean hasS = norm(raw).contains(sNorm);
            boolean hasO = norm(raw).contains(oNorm);
            boolean negatedInSameClause = false;
            boolean directionReversed = false;
            boolean predicateAligned = false;
            String evidenceClause = "";

            for (int ci = 0; ci < clauses.length; ci++) {
                String clause = clauses[ci];
                String cNorm = norm(clause);
                boolean inSameClause = cNorm.contains(sNorm) && cNorm.contains(oNorm);
                boolean inAdjacentClause = false;
                if (!inSameClause && cNorm.contains(oNorm) && ci > 0) {
                    String prevNorm = norm(clauses[ci - 1]);
                    inAdjacentClause = prevNorm.contains(sNorm);
                }
                if (inSameClause || inAdjacentClause) {
                    evidenceClause = inSameClause ? clause.strip() : (clauses[ci - 1].strip() + "，" + clause.strip());
                    boolean hasNeg = NEGATION_CUES.stream().anyMatch(clause::contains);
                    boolean refNeg = t.predicate().startsWith("不") || t.predicate().startsWith("非");
                    if (hasNeg && !refNeg) {
                        negatedInSameClause = true;
                    }
                    if (inSameClause && !hasNeg && isDirectionReversed(cNorm, sNorm, oNorm, t.predicate())) {
                        directionReversed = true;
                        break;
                    }
                    if (cNorm.contains(pNorm)
                            || (t.predicate().contains("前") && PREREQ_CUES.stream().anyMatch(clause::contains))
                            || (!hasNeg && (inSameClause ? clause.length() >= 8 : clause.length() >= 4))) {
                        predicateAligned = true;
                    }
                    if (inSameClause) {
                        break;
                    }
                }
            }

            String status;
            int earned;
            String gapHint;
            if (directionReversed) {
                status = "CONTRADICTED";
                earned = 0;
                contradicted++;
                brokenLinks.add(t.subject() + " — " + t.predicate() + " → " + t.object());
                gapHint = "表述中的主宾先后/依赖方向可能颠倒了（应为「" + t.subject() + " " + t.predicate() + " " + t.object() + "」），请核对关系方向。";
            } else if (negatedInSameClause) {
                status = "CONTRADICTED";
                earned = 0;
                contradicted++;
                brokenLinks.add(t.subject() + " — " + t.predicate() + " → " + t.object());
                gapHint = "你的表述可能否定了「" + t.subject() + " " + t.predicate() + " " + t.object() + "」，建议核对课程原定义。";
            } else if (hasS && hasO && predicateAligned) {
                status = "FULL";
                earned = c.maxPoints();
                full++;
                gapHint = "已完整命中核心概念及联系。";
            } else if (hasS || hasO) {
                status = "PARTIAL";
                earned = (int) Math.round(c.maxPoints() * 0.5);
                partial++;
                brokenLinks.add(t.subject() + " — " + t.predicate() + " → " + t.object());
                gapHint = hasS
                        ? "已提及「" + t.subject() + "」，建议继续说明其与「" + t.object() + "」的「" + t.predicate() + "」关系。"
                        : "已提及「" + t.object() + "」，建议补充「" + t.subject() + "」在其中的作用。";
            } else {
                status = "MISSING";
                earned = 0;
                missing++;
                brokenLinks.add(t.subject() + " — " + t.predicate() + " → " + t.object());
                gapHint = "尚未覆盖「" + t.subject() + " — " + t.predicate() + " → " + t.object() + "」这一采分点。";
            }

            totalEarned += earned;
            results.add(new CriterionResult(
                    c.criterionId(),
                    c.dimension(),
                    c.dimensionLabel(),
                    c.title(),
                    c.maxPoints(),
                    earned,
                    status,
                    evidenceClause,
                    gapHint
            ));
        }

        String summary = "共 " + criteria.size() + " 项 Rubric 采分点，当前得分 " + totalEarned + " / " + totalMax
                + "（完整命中 " + full + "、部分命中 " + partial + "、遗漏 " + missing
                + (contradicted > 0 ? "、逻辑矛盾 " + contradicted : "") + "）。";
        return new RubricEvaluationReport(
                totalEarned, totalMax, full, partial, missing, contradicted,
                List.copyOf(results), List.copyOf(brokenLinks), summary
        );
    }

    private static boolean isDirectionReversed(String clauseNorm, String sNorm, String oNorm, String predicate) {
        String pNorm = norm(predicate);
        boolean strongDir = STRONG_DIRECTION_PREDICATES.stream().anyMatch(kw -> pNorm.contains(norm(kw)));
        if (!strongDir) {
            return false;
        }
        int sIdx = clauseNorm.indexOf(sNorm);
        int oIdx = clauseNorm.indexOf(oNorm);
        if (sIdx < 0 || oIdx < 0 || oIdx > sIdx) {
            return false;
        }
        String between = clauseNorm.substring(oIdx + oNorm.length(), sIdx);
        if (between.contains("被")) {
            return false;
        }
        if (!pNorm.isEmpty() && between.contains(pNorm)) {
            return true;
        }
        for (String kw : STRONG_DIRECTION_PREDICATES) {
            String kn = norm(kw);
            if (!kn.isEmpty() && pNorm.contains(kn) && between.contains(kn)) {
                return true;
            }
        }
        return (pNorm.contains("前置") || pNorm.contains("先修"))
                && (between.contains("先于") || between.contains("后再") || between.contains("之前"));
    }

    private static String norm(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.strip().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
}
