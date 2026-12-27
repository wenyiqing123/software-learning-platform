package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 确定性知识图谱迷思注入与纠偏核验器（参考 TeachYou / AlgoBo, ACM CHI 2024）。
 * 从真实课程图谱三元组中受控构造“迷糊学伴”破绽（方向颠倒、邻接概念张冠李戴、前提条件/极性误判），
 * 严格校验构造出的错误命题绝不与真实子图事实重合，并按 V20 费曼同构公式评估学生挑错与修复质量。
 */
public final class KgMisconceptionInjector {

    private static final Pattern CLAUSE_SPLIT = Pattern.compile("[，,。！？!?;；\\r\\n]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    private static final Set<String> DIRECTIONAL_PREDICATES = Set.of(
            "前置于", "先于", "先修", "决定", "导出", "生成", "输出", "属于", "依赖于", "依赖",
            "包含", "组成", "驱动", "验证", "依据", "输入为", "产生"
    );

    private static final List<String> CRITIQUE_ERROR_CUES = List.of(
            "错", "不对", "不准确", "有问题", "反了", "颠倒", "倒了", "并不是", "不是", "并非",
            "不能", "不该", "混淆", "张冠李戴", "搞混", "弄混", "漏了", "忽略", "前提", "条件",
            "相反", "误区", "偏差", "不等于", "不成立", "不适用"
    );

    private static final List<String> PURE_AGREEMENT_CUES = List.of(
            "很对", "非常对", "完全正确", "没有问题", "没问题", "写得很好", "整理得很对", "没错"
    );

    private static final List<String> CONTRAST_CONJUNCTIONS = List.of(
            "但", "不过", "然而", "其实", "实际上", "而是", "只是", "需要注意"
    );

    private static final List<String> NEGATION_MARKERS = List.of(
            "并不是", "不是", "并非", "不能说", "而不是", "绝不是", "不等于", "不可能"
    );

    private KgMisconceptionInjector() {
    }

    public enum FlawType {
        DIRECTION_REVERSAL("先后或依赖方向颠倒"),
        SIBLING_CONCEPT_SWAP("邻接概念张冠李戴"),
        QUALIFIER_CONTORTION("适用前提或关系极性误判");

        private final String label;

        FlawType(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record TripleFact(
            String subject,
            String predicate,
            String object,
            String qualifier
    ) {
        public TripleFact {
            subject = subject == null ? "" : subject.strip();
            predicate = predicate == null ? "" : predicate.strip();
            object = object == null ? "" : object.strip();
            qualifier = qualifier == null ? "" : qualifier.strip();
        }

        public TripleFact(String subject, String predicate, String object) {
            this(subject, predicate, object, "");
        }
    }

    public record InjectedMisconception(
            FlawType flawType,
            String flawTypeLabel,
            TripleFact groundTruth,
            TripleFact corruptedTriple,
            String corruptedStatement,
            String nonSpoilerHint,
            List<TripleFact> contextTriples
    ) {
        public InjectedMisconception {
            flawTypeLabel = flawTypeLabel == null ? (flawType == null ? "" : flawType.label()) : flawTypeLabel.strip();
            corruptedStatement = corruptedStatement == null ? "" : corruptedStatement.strip();
            nonSpoilerHint = nonSpoilerHint == null ? "" : nonSpoilerHint.strip();
            contextTriples = contextTriples == null ? List.of() : List.copyOf(contextTriples);
        }
    }

    public record CritiqueCheck(
            boolean errorDetected,
            boolean conceptRepaired,
            int coveredCount,
            int missingCount,
            int misconceptionCount,
            double comprehensionScore
    ) {
    }

    public static Optional<InjectedMisconception> inject(String topic, List<TripleFact> rawTriples, int round) {
        if (rawTriples == null || rawTriples.isEmpty()) {
            return Optional.empty();
        }
        List<TripleFact> triples = new ArrayList<>();
        Set<String> trueSignatures = new LinkedHashSet<>();
        for (TripleFact item : rawTriples) {
            if (item == null || item.subject().isEmpty() || item.predicate().isEmpty() || item.object().isEmpty()) {
                continue;
            }
            if (norm(item.subject()).equals(norm(item.object()))) {
                continue;
            }
            String sig = signature(item.subject(), item.predicate(), item.object());
            if (trueSignatures.add(sig)) {
                triples.add(item);
            }
        }
        if (triples.isEmpty()) {
            return Optional.empty();
        }

        List<InjectedMisconception> reversals = new ArrayList<>();
        List<InjectedMisconception> swaps = new ArrayList<>();
        List<InjectedMisconception> contortions = new ArrayList<>();

        // 1. 方向颠倒候选
        for (TripleFact t : triples) {
            if (isDirectional(t.predicate())) {
                String revSig = signature(t.object(), t.predicate(), t.subject());
                if (!trueSignatures.contains(revSig)) {
                    TripleFact corrupted = new TripleFact(t.object(), t.predicate(), t.subject());
                    String stmt = "「" + t.object() + "」" + t.predicate() + "「" + t.subject() + "」";
                    String hint = "提示：仔细核对「" + t.subject() + "」与相关概念在「" + t.predicate() + "」关系上的先后或主次方向。";
                    reversals.add(new InjectedMisconception(
                            FlawType.DIRECTION_REVERSAL,
                            FlawType.DIRECTION_REVERSAL.label(),
                            t,
                            corrupted,
                            stmt,
                            sanitizeNonSpoilerHint(hint, t.object()),
                            pickContextTriples(triples, t)
                    ));
                }
            }
        }

        // 2. 同域邻接张冠李戴候选
        for (int i = 0; i < triples.size(); i++) {
            TripleFact a = triples.get(i);
            for (int j = 0; j < triples.size(); j++) {
                if (i == j) {
                    continue;
                }
                TripleFact b = triples.get(j);
                if (norm(a.object()).equals(norm(b.object())) || norm(a.subject()).equals(norm(b.object()))) {
                    continue;
                }
                // 优先选择同谓词或对比邻接概念做宾语替换
                if (norm(a.predicate()).equals(norm(b.predicate())) || triples.size() <= 3) {
                    String swapSig = signature(a.subject(), a.predicate(), b.object());
                    if (!trueSignatures.contains(swapSig)) {
                        TripleFact corrupted = new TripleFact(a.subject(), a.predicate(), b.object());
                        String stmt = "「" + a.subject() + "」" + a.predicate() + "「" + b.object() + "」";
                        String hint = "提示：想想「" + a.subject() + "」在「" + a.predicate() + "」维度上真正对应的核心特征，是否和相邻概念混在了一起？";
                        swaps.add(new InjectedMisconception(
                                FlawType.SIBLING_CONCEPT_SWAP,
                                FlawType.SIBLING_CONCEPT_SWAP.label(),
                                a,
                                corrupted,
                                stmt,
                                sanitizeNonSpoilerHint(hint, a.object()),
                                pickContextTriples(triples, a)
                        ));
                        break;
                    }
                }
            }
        }

        // 3. 条件抹除或极性误判候选
        for (TripleFact t : triples) {
            if (!t.qualifier().isEmpty()) {
                TripleFact corrupted = new TripleFact(t.subject(), t.predicate() + "（无任何前提限制）", t.object());
                String stmt = "在任何场景下无需任何前提条件，「" + t.subject() + "」都直接" + t.predicate() + "「" + t.object() + "」";
                String hint = "提示：留意「" + t.subject() + "」这一关系在课程中的适用前提、阶段范围或边界限制。";
                contortions.add(new InjectedMisconception(
                        FlawType.QUALIFIER_CONTORTION,
                        FlawType.QUALIFIER_CONTORTION.label(),
                        t,
                        corrupted,
                        stmt,
                        sanitizeNonSpoilerHint(hint, t.object()),
                        pickContextTriples(triples, t)
                ));
            } else {
                String negPred = invertPredicatePolarity(t.predicate());
                String negSig = signature(t.subject(), negPred, t.object());
                if (!trueSignatures.contains(negSig)) {
                    TripleFact corrupted = new TripleFact(t.subject(), negPred, t.object());
                    String stmt = "「" + t.subject() + "」其实" + negPred + "它原本对应的核心要素";
                    if (!norm(t.subject()).equals(norm(t.object()))) {
                        stmt = "「" + t.subject() + "」" + negPred + "「" + t.object() + "」";
                    }
                    String hint = "提示：检查学伴笔记中关于「" + t.subject() + "」的肯定/否定判断与课程真实定义是否相反。";
                    contortions.add(new InjectedMisconception(
                            FlawType.QUALIFIER_CONTORTION,
                            FlawType.QUALIFIER_CONTORTION.label(),
                            t,
                            corrupted,
                            stmt,
                            sanitizeNonSpoilerHint(hint, t.object()),
                            pickContextTriples(triples, t)
                    ));
                }
            }
        }

        // 按桶交错合并，确保第 1/2/3 轮优先体验不同迷思类型
        List<InjectedMisconception> interleaved = interleaveBuckets(List.of(reversals, swaps, contortions));
        if (interleaved.isEmpty()) {
            return Optional.empty();
        }
        int safeRound = Math.max(1, round);
        int idx = Math.floorMod(safeRound - 1, interleaved.size());
        return Optional.of(interleaved.get(idx));
    }

    public static CritiqueCheck verifyCritiqueDeterministically(
            InjectedMisconception injected,
            String studentCritique
    ) {
        if (injected == null || injected.groundTruth() == null) {
            return new CritiqueCheck(false, false, 0, 2, 1, 0.0);
        }
        String raw = studentCritique == null ? "" : studentCritique.strip();
        if (raw.isEmpty()) {
            return new CritiqueCheck(false, false, 0, 2, 1, 0.0);
        }
        String normCritique = norm(raw);
        TripleFact gt = injected.groundTruth();

        boolean hasPureAgreement = containsAny(raw, PURE_AGREEMENT_CUES) && !containsAny(raw, CONTRAST_CONJUNCTIONS);
        boolean hasErrorCue = !hasPureAgreement && containsAny(raw, CRITIQUE_ERROR_CUES);

        boolean conceptRepaired = checkConceptRepaired(injected, raw, normCritique, gt);
        boolean errorDetected = hasErrorCue || (!hasPureAgreement && conceptRepaired);

        int covered = (errorDetected ? 1 : 0) + (conceptRepaired ? 1 : 0);
        int missing = 2 - covered;
        int misconception = errorDetected ? 0 : 1;
        // 与 learning-service CognitiveDiagnosisService.recordFeynman 权威公式 100% 同构
        double rawScore = (covered * 100.0 / 2.0) - Math.min(30.0, misconception * 10.0);
        double score = Math.max(0.0, Math.min(100.0, Math.round(rawScore * 10.0) / 10.0));

        return new CritiqueCheck(errorDetected, conceptRepaired, covered, missing, misconception, score);
    }

    private static boolean checkConceptRepaired(
            InjectedMisconception injected,
            String raw,
            String normCritique,
            TripleFact gt
    ) {
        String normS = norm(gt.subject());
        String normO = norm(gt.object());
        if (normS.isEmpty() || normO.isEmpty()) {
            return false;
        }
        if (!normCritique.contains(normS) || !normCritique.contains(normO)) {
            return false;
        }

        String[] clauses = CLAUSE_SPLIT.split(raw);
        for (String clause : clauses) {
            String nc = norm(clause);
            if (nc.isEmpty()) {
                continue;
            }
            boolean clauseNegated = containsAny(clause, NEGATION_MARKERS);
            int idxS = nc.indexOf(normS);
            int idxO = nc.indexOf(normO);
            if (idxS >= 0 && idxO >= 0 && !clauseNegated) {
                if (injected.flawType() == FlawType.DIRECTION_REVERSAL) {
                    if (idxS < idxO) {
                        return true;
                    }
                } else if (injected.flawType() == FlawType.QUALIFIER_CONTORTION && !gt.qualifier().isEmpty()) {
                    if (matchesQualifierKeyTerms(nc, norm(gt.qualifier()))) {
                        return true;
                    }
                } else {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean matchesQualifierKeyTerms(String normClause, String normQualifier) {
        if (normQualifier.length() <= 2) {
            return normClause.contains(normQualifier);
        }
        int hits = 0;
        for (int i = 0; i < normQualifier.length() - 1; i++) {
            String bg = normQualifier.substring(i, i + 2);
            if (normClause.contains(bg)) {
                hits++;
            }
        }
        return hits >= 1;
    }

    private static String sanitizeNonSpoilerHint(String hint, String groundTruthObject) {
        if (groundTruthObject == null || groundTruthObject.isBlank()) {
            return hint;
        }
        return hint.replace(groundTruthObject.strip(), "对应核心要素");
    }

    private static List<TripleFact> pickContextTriples(List<TripleFact> all, TripleFact target) {
        List<TripleFact> out = new ArrayList<>();
        for (TripleFact item : all) {
            if (item != target && out.size() < 2) {
                out.add(item);
            }
        }
        return out;
    }

    private static List<InjectedMisconception> interleaveBuckets(List<List<InjectedMisconception>> buckets) {
        Map<String, InjectedMisconception> unique = new LinkedHashMap<>();
        int maxLen = 0;
        for (List<InjectedMisconception> b : buckets) {
            maxLen = Math.max(maxLen, b.size());
        }
        for (int i = 0; i < maxLen; i++) {
            for (List<InjectedMisconception> b : buckets) {
                if (i < b.size()) {
                    InjectedMisconception item = b.get(i);
                    unique.putIfAbsent(item.flawType().name() + "|" + item.corruptedStatement(), item);
                }
            }
        }
        return List.copyOf(unique.values());
    }

    private static boolean isDirectional(String predicate) {
        String p = predicate == null ? "" : predicate.strip();
        if (DIRECTIONAL_PREDICATES.contains(p)) {
            return true;
        }
        return p.contains("前置") || p.contains("先修") || p.contains("导出") || p.contains("生成") || p.contains("依赖");
    }

    private static String invertPredicatePolarity(String predicate) {
        String p = predicate == null ? "" : predicate.strip();
        if (p.startsWith("不")) {
            return p.substring(1);
        }
        return "并不" + p;
    }

    private static boolean containsAny(String text, List<String> terms) {
        for (String t : terms) {
            if (text.contains(t)) {
                return true;
            }
        }
        return false;
    }

    private static String signature(String s, String p, String o) {
        return norm(s) + "|" + norm(p) + "|" + norm(o);
    }

    private static String norm(String value) {
        if (value == null) {
            return "";
        }
        return WHITESPACE.matcher(value.strip().toLowerCase(Locale.ROOT)).replaceAll("");
    }
}
