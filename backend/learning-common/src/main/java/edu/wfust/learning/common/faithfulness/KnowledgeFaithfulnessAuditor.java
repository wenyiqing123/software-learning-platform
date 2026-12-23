package edu.wfust.learning.common.faithfulness;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.ClaimVerdict;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.FaithfulnessAuditReport;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 确定性中文原子声明级知识图谱忠实度与矛盾核验器（规则代理，非神经网络 NLI 模型）。
 * <p>
 * 零外部依赖，单轮最多审计前 24 条核心声明，保障毫秒级响应与 100% 可复现。
 */
public final class KnowledgeFaithfulnessAuditor {
    private static final int MAX_CLAIMS = 24;
    private static final int COVERAGE_TOP_K = 8;

    private static final Pattern FENCED_CODE_PATTERN = Pattern.compile("(?s)```.*?```");
    private static final Pattern INLINE_CODE_PATTERN = Pattern.compile("`([^`]+)`");
    private static final Pattern MARKDOWN_HEADING_PATTERN = Pattern.compile("(?m)^\\s{0,3}#{1,6}\\s+");
    private static final Pattern MARKDOWN_LIST_PREFIX_PATTERN = Pattern.compile("(?m)^\\s*(?:[-*•+]\\s+|\\d+[\\.、\\)]\\s+)");
    private static final Pattern BOLD_PATTERN = Pattern.compile("(\\*\\*|__)");
    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[(\\d+)]");
    private static final Pattern SPLIT_PATTERN = Pattern.compile("[。！？；\\n\\r]+");

    private static final Pattern GREETING_PREFIX_PATTERN = Pattern.compile(
            "^(你好|您好|希望以上|如有其他问题|综上所述|总结如下|以下是|下面为您)");
    private static final Pattern HONEST_REFUSAL_PATTERN = Pattern.compile(
            "图谱未收录|暂无证据|证据不足|未检索到|未找到相关|无法可靠回答|请转交教师|超出当前课程图谱");

    // 显式量化与复杂度断言提取
    private static final Pattern COMPLEXITY_PATTERN = Pattern.compile("[OΘΩ]\\s*\\([^()]{1,24}\\)");
    private static final Pattern PERCENT_PATTERN = Pattern.compile("\\d+(?:\\.\\d+)?%");
    private static final Pattern PORT_PATTERN = Pattern.compile("端口\\s*\\d{1,5}");
    private static final Pattern UNIT_NUMBER_PATTERN = Pattern.compile(
            "\\d+(?:\\.\\d+)?\\s*(?:ms|秒|分钟|小时|天|字节|KB|MB|GB|位|bit|层|级|步|倍)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern YEAR_PATTERN = Pattern.compile("^(?:19|20)\\d{2}$");

    // 非对称有向关系簇
    private static final List<RelationDirectionRule> DIRECTION_RULES = List.of(
            new RelationDirectionRule(
                    List.of("前置于", "先修于", "先于"),
                    List.of("依赖于", "依赖", "后置于", "需要先学"),
                    true
            ),
            new RelationDirectionRule(
                    List.of("属于", "归属于", "继承自", "继承", "派生自", "派生"),
                    List.of("包含", "包括"),
                    false
            ),
            new RelationDirectionRule(
                    List.of("依赖", "依赖于", "后置于"),
                    List.of("前置于", "先修于", "先于"),
                    true
            ),
            new RelationDirectionRule(
                    List.of("包含", "包括"),
                    List.of("属于", "归属于", "继承自", "派生自"),
                    false
            )
    );

    private static final Pattern PASSIVE_PREFIX_PATTERN = Pattern.compile("(?:被|由)");
    private static final Pattern PREREQ_WRAP_PATTERN = Pattern.compile("以([^，。；]{1,24})为前置");
    private static final Pattern COMPOSED_WRAP_PATTERN = Pattern.compile("由([^，。；]{1,24})组成");

    // 双重否定与技术专有含否定字词汇（极性检测前剔除防误报）
    private static final List<String> DOUBLE_NEGATIONS = List.of(
            "并非不能", "并非没有", "并非无", "并非不", "不是不",
            "不得不", "不能不", "不可不", "无不"
    );
    private static final List<String> TECHNICAL_NEG_TERMS = List.of(
            "非线性", "非空", "无向图", "无序", "无穷", "无环", "异步",
            "不可变", "不可达", "无效等价类", "不完全", "不确定", "非对称"
    );
    private static final List<String> NEGATION_TOKENS = List.of(
            "并非", "禁止", "不能", "不可", "无需", "绝不", "严禁", "不得", "没有", "不", "非", "无", "未"
    );

    private static final Set<String> STOP_CHARS = Set.of(
            "的", "了", "和", "与", "或", "是", "在", "为", "以", "及", "对", "中", "等", "把", "被", "由", "将", "可", "能"
    );

    private KnowledgeFaithfulnessAuditor() {
    }

    public static Optional<FaithfulnessAuditReport> audit(
            String question,
            String answer,
            List<EvidenceTripleInput> triples
    ) {
        if (answer == null || answer.isBlank() || triples == null || triples.isEmpty()) {
            return Optional.empty();
        }
        List<EvidenceTripleInput> cleanTriples = triples.stream()
                .filter(t -> t != null && (!t.subject().isEmpty() || !t.object().isEmpty()))
                .toList();
        if (cleanTriples.isEmpty()) {
            return Optional.empty();
        }

        List<RawClaim> rawClaims = extractClaims(answer, cleanTriples.size());
        if (rawClaims.isEmpty()) {
            return Optional.empty();
        }

        // 构建用于数值越界核查的知识库文本快照（仅包含学生可见三元组、原文引文、限定词与原问题）
        StringBuilder numericCorpusBuilder = new StringBuilder();
        if (question != null) {
            numericCorpusBuilder.append(normalizeNumericText(question)).append(' ');
        }
        for (EvidenceTripleInput t : cleanTriples) {
            numericCorpusBuilder.append(normalizeNumericText(t.subject())).append(' ')
                    .append(normalizeNumericText(t.predicate())).append(' ')
                    .append(normalizeNumericText(t.object())).append(' ')
                    .append(normalizeNumericText(t.evidenceQuote())).append(' ');
            for (QualifierInput q : t.qualifiers()) {
                numericCorpusBuilder.append(normalizeNumericText(q.text())).append(' ');
            }
        }
        String numericCorpus = numericCorpusBuilder.toString();

        // 统计覆盖的核心 Top-K 三元组与限定词保留情况
        int topKLimit = Math.min(COVERAGE_TOP_K, cleanTriples.size());
        Set<Integer> topKIndices = new LinkedHashSet<>();
        for (int i = 0; i < topKLimit; i++) {
            topKIndices.add(effectiveIndex(cleanTriples.get(i), i + 1));
        }
        Set<Integer> coveredTopK = new LinkedHashSet<>();
        Map<Integer, Boolean> qualifierTriplePreserved = new LinkedHashMap<>();

        List<ClaimVerdict> verdicts = new ArrayList<>(rawClaims.size());
        int supportedCount = 0;
        int partialCount = 0;
        int unsupportedCount = 0;
        int contradictedCount = 0;
        List<String> warnings = new ArrayList<>();

        for (int i = 0; i < rawClaims.size(); i++) {
            RawClaim claim = rawClaims.get(i);
            String claimText = claim.text();
            String contextWindow = buildContextWindow(rawClaims, i);

            MatchScore bestOverall = null;
            int bestOverallPos = -1;
            for (int ti = 0; ti < cleanTriples.size(); ti++) {
                EvidenceTripleInput t = cleanTriples.get(ti);
                MatchScore score = scoreMatch(claimText, t);
                if (bestOverall == null || score.total() > bestOverall.total()) {
                    bestOverall = score;
                    bestOverallPos = ti;
                }
            }

            // 若有行内引用 [k]，优先核验所引三元组是否匹配
            MatchScore bestCited = null;
            int bestCitedPos = -1;
            for (int citedIdx : claim.citedIndices()) {
                int pos = findTriplePositionByIndex(cleanTriples, citedIdx);
                if (pos >= 0) {
                    MatchScore citedScore = scoreMatch(claimText, cleanTriples.get(pos));
                    if (bestCited == null || citedScore.total() > bestCited.total()) {
                        bestCited = citedScore;
                        bestCitedPos = pos;
                    }
                }
            }

            List<String> flags = new ArrayList<>();
            List<String> reasons = new ArrayList<>();

            // 引用错位检查：所引 [k] 与声明重叠极低（或仅共享泛化后缀而主干完全错配），但全局存在高度匹配项
            if (bestCited != null && bestOverall != null
                    && ((bestCited.total() < 0.20 && bestOverall.total() >= 0.55)
                    || (bestCited.total() < 0.30 && bestCited.subjectMatch() < 0.50 && bestOverall.total() >= 0.80))) {
                flags.add(FaithfulnessModels.FLAG_CITATION_MISMATCH);
                reasons.add("引用序号与最匹配证据不符");
            }

            int chosenPos = bestOverallPos;
            MatchScore chosenScore = bestOverall;
            if (bestCited != null && bestCited.total() >= 0.35
                    && (bestOverall == null || bestCited.total() + 0.10 >= bestOverall.total())) {
                chosenPos = bestCitedPos;
                chosenScore = bestCited;
            }

            EvidenceTripleInput matchedTriple = chosenPos >= 0 ? cleanTriples.get(chosenPos) : null;
            Integer matchedIndex = (matchedTriple != null && chosenScore != null && chosenScore.total() >= 0.20)
                    ? effectiveIndex(matchedTriple, chosenPos + 1)
                    : null;

            double rawScore = chosenScore == null ? 0.0 : chosenScore.total();
            String status;
            if (rawScore >= 0.65) {
                status = FaithfulnessModels.STATUS_SUPPORTED;
                reasons.add("主体与客体均与图谱证据吻合");
            } else if (rawScore >= 0.35) {
                status = FaithfulnessModels.STATUS_PARTIAL;
                reasons.add("仅部分概念与图谱证据吻合");
            } else {
                status = FaithfulnessModels.STATUS_UNSUPPORTED;
                reasons.add("未在当前图谱证据中找到直接支撑");
            }

            // 检测有向关系反转（遍历最相关三元组与所有同时命中主客体的三元组）
            EvidenceTripleInput dirTriple = findDirectionInversionTriple(claimText, cleanTriples);
            if (dirTriple != null) {
                flags.add(FaithfulnessModels.FLAG_DIRECTION_INVERSION);
                status = FaithfulnessModels.STATUS_CONTRADICTED;
                matchedIndex = effectiveIndex(dirTriple, findTriplePos(cleanTriples, dirTriple) + 1);
                reasons.add("与证据「" + dirTriple.subject() + " " + dirTriple.predicate() + " " + dirTriple.object() + "」方向相反");
            }

            // 检测否定极性冲突
            if (matchedTriple != null && chosenScore != null
                    && chosenScore.subjectMatch() >= 0.80 && chosenScore.objectOverlap() >= 0.50
                    && hasNegationConflict(claimText, matchedTriple)) {
                flags.add(FaithfulnessModels.FLAG_NEGATION_CONFLICT);
                status = FaithfulnessModels.STATUS_CONTRADICTED;
                reasons.add("陈述否定极性与图谱证据相反");
            }

            // 检测 BEKO 限定词保留与遗漏
            if (matchedTriple != null && !matchedTriple.qualifiers().isEmpty() && rawScore >= 0.35) {
                int tripleIdx = effectiveIndex(matchedTriple, chosenPos + 1);
                boolean allPreserved = true;
                boolean missingNegationQualifier = false;
                for (QualifierInput qualifier : matchedTriple.qualifiers()) {
                    if (!containsQualifierCue(contextWindow, qualifier.text())) {
                        allPreserved = false;
                        if ("negation".equalsIgnoreCase(qualifier.kind())) {
                            missingNegationQualifier = true;
                        }
                    }
                }
                if (!allPreserved) {
                    flags.add(FaithfulnessModels.FLAG_QUALIFIER_OMITTED);
                    qualifierTriplePreserved.merge(tripleIdx, Boolean.FALSE, (a, b) -> Boolean.FALSE);
                    if (missingNegationQualifier) {
                        status = FaithfulnessModels.STATUS_CONTRADICTED;
                        reasons.add("遗漏了关键否定限定条件");
                    } else {
                        if (FaithfulnessModels.STATUS_SUPPORTED.equals(status)) {
                            status = FaithfulnessModels.STATUS_PARTIAL;
                        }
                        reasons.add("遗漏了图谱原文限定条件");
                    }
                } else {
                    qualifierTriplePreserved.putIfAbsent(tripleIdx, Boolean.TRUE);
                }
            }

            // 检测未支撑量化断言/复杂度/端口
            List<String> unsupportedNumbers = findUnsupportedNumbers(claimText, numericCorpus);
            if (!unsupportedNumbers.isEmpty()) {
                flags.add(FaithfulnessModels.FLAG_UNSUPPORTED_NUMBER);
                if (FaithfulnessModels.STATUS_SUPPORTED.equals(status)) {
                    status = FaithfulnessModels.STATUS_PARTIAL;
                }
                reasons.add("包含未在证据中出现的数值/复杂度：" + String.join("、", unsupportedNumbers));
            }

            // 更新 Top-K 三元组覆盖（非 CONTRADICTED 且得分 >= 0.35）
            if (!FaithfulnessModels.STATUS_CONTRADICTED.equals(status) && matchedIndex != null && rawScore >= 0.35) {
                if (topKIndices.contains(matchedIndex)) {
                    coveredTopK.add(matchedIndex);
                }
            }

            switch (status) {
                case FaithfulnessModels.STATUS_SUPPORTED -> supportedCount++;
                case FaithfulnessModels.STATUS_PARTIAL -> partialCount++;
                case FaithfulnessModels.STATUS_CONTRADICTED -> contradictedCount++;
                default -> unsupportedCount++;
            }

            if (!flags.isEmpty() && warnings.size() < 4) {
                String warnText = "声明#" + (i + 1) + "：" + String.join("；", reasons);
                if (!warnings.contains(warnText)) {
                    warnings.add(truncate(warnText, 120));
                }
            }

            verdicts.add(new ClaimVerdict(
                    i + 1,
                    truncate(claimText, 180),
                    status,
                    claim.citedIndices(),
                    matchedIndex,
                    flags,
                    truncate(String.join("；", reasons), 140)
            ));
        }

        int total = verdicts.size();
        double eSym = round4((supportedCount + 0.5 * partialCount) / total);
        double cContra = round4((double) contradictedCount / total);
        double netFidelity = round4(clamp(eSym - cContra, -1.0, 1.0));
        double coverage = round4(topKIndices.isEmpty() ? 0.0 : (double) coveredTopK.size() / topKIndices.size());

        Double qualifierPreservation = null;
        if (!qualifierTriplePreserved.isEmpty()) {
            long preserved = qualifierTriplePreserved.values().stream().filter(Boolean.TRUE::equals).count();
            qualifierPreservation = round4((double) preserved / qualifierTriplePreserved.size());
        }

        String riskLevel;
        if (contradictedCount > 0) {
            riskLevel = FaithfulnessModels.RISK_CONTRADICTION_ALERT;
        } else if (eSym >= 0.65 && (qualifierPreservation == null || qualifierPreservation >= 0.75)) {
            riskLevel = FaithfulnessModels.RISK_VERIFIED;
        } else {
            riskLevel = FaithfulnessModels.RISK_CAUTION;
        }

        return Optional.of(new FaithfulnessAuditReport(
                riskLevel,
                eSym,
                cContra,
                netFidelity,
                coverage,
                qualifierPreservation,
                total,
                supportedCount,
                partialCount,
                unsupportedCount,
                contradictedCount,
                warnings,
                verdicts
        ));
    }

    private static List<RawClaim> extractClaims(String answer, int tripleCount) {
        String cleaned = FENCED_CODE_PATTERN.matcher(answer).replaceAll("\n");
        cleaned = INLINE_CODE_PATTERN.matcher(cleaned).replaceAll("$1");
        cleaned = MARKDOWN_HEADING_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = MARKDOWN_LIST_PREFIX_PATTERN.matcher(cleaned).replaceAll("");
        cleaned = BOLD_PATTERN.matcher(cleaned).replaceAll("");

        String[] parts = SPLIT_PATTERN.split(cleaned);
        List<RawClaim> claims = new ArrayList<>();
        for (String part : parts) {
            if (part == null) {
                continue;
            }
            String trimmed = part.strip();
            if (trimmed.isEmpty()) {
                continue;
            }
            boolean isQuestion = trimmed.endsWith("?") || trimmed.endsWith("？");
            // 保留引用编号后再从净文本移除
            List<Integer> cited = new ArrayList<>();
            Matcher cm = CITATION_PATTERN.matcher(trimmed);
            while (cm.find()) {
                try {
                    int idx = Integer.parseInt(cm.group(1));
                    if (idx >= 1 && idx <= tripleCount && !cited.contains(idx)) {
                        cited.add(idx);
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            String plain = CITATION_PATTERN.matcher(trimmed).replaceAll("").replaceAll("\\s+", " ").strip();
            if (plain.length() < 8 || isQuestion) {
                continue;
            }
            if (GREETING_PREFIX_PATTERN.matcher(plain).find() && cited.isEmpty() && plain.length() < 28) {
                continue;
            }
            if (HONEST_REFUSAL_PATTERN.matcher(plain).find()) {
                continue;
            }
            claims.add(new RawClaim(plain, List.copyOf(cited)));
            if (claims.size() >= MAX_CLAIMS) {
                break;
            }
        }
        return claims;
    }

    private static MatchScore scoreMatch(String claimText, EvidenceTripleInput triple) {
        String normClaim = normalizeLower(claimText);
        double subjMatch = termMatchScore(normClaim, triple.subject());
        double objOverlap = termOverlapScore(normClaim, triple.object());
        double predOverlap = termOverlapScore(normClaim, triple.predicate());
        double quoteOverlap = triple.evidenceQuote().isEmpty() ? 0.0 : bigramOverlap(normClaim, normalizeLower(triple.evidenceQuote()));

        if (subjMatch >= 0.80 && quoteOverlap >= 0.45) {
            objOverlap = Math.max(objOverlap, quoteOverlap);
        }
        double predOrQuote = Math.max(predOverlap, quoteOverlap);
        double total = clamp(0.40 * subjMatch + 0.40 * objOverlap + 0.20 * predOrQuote, 0.0, 1.0);
        return new MatchScore(subjMatch, objOverlap, predOrQuote, total);
    }

    private static double termMatchScore(String normClaim, String rawTerm) {
        if (rawTerm == null || rawTerm.isBlank()) {
            return 0.0;
        }
        String term = normalizeLower(rawTerm);
        if (term.isEmpty()) {
            return 0.0;
        }
        if (normClaim.contains(term)) {
            return 1.0;
        }
        return termOverlapScore(normClaim, rawTerm);
    }

    private static double termOverlapScore(String normClaim, String rawTerm) {
        if (rawTerm == null || rawTerm.isBlank()) {
            return 0.0;
        }
        String term = normalizeLower(rawTerm);
        if (term.isEmpty()) {
            return 0.0;
        }
        if (normClaim.contains(term)) {
            return 1.0;
        }
        Set<String> grams = extractBigrams(term);
        if (grams.isEmpty()) {
            return normClaim.contains(term) ? 1.0 : 0.0;
        }
        int hits = 0;
        for (String g : grams) {
            if (normClaim.contains(g)) {
                hits++;
            }
        }
        return (double) hits / grams.size();
    }

    private static double bigramOverlap(String normClaim, String normTarget) {
        Set<String> grams = extractBigrams(normTarget);
        if (grams.isEmpty()) {
            return 0.0;
        }
        int hits = 0;
        for (String g : grams) {
            if (normClaim.contains(g)) {
                hits++;
            }
        }
        return (double) hits / grams.size();
    }

    private static EvidenceTripleInput findDirectionInversionTriple(String claimText, List<EvidenceTripleInput> triples) {
        String normClaim = normalizeLower(claimText);
        for (EvidenceTripleInput t : triples) {
            String subj = normalizeLower(t.subject());
            String obj = normalizeLower(t.object());
            String pred = normalizeLower(t.predicate());
            if (subj.length() < 2 || obj.length() < 2 || subj.equals(obj)) {
                continue;
            }
            int sPos = normClaim.indexOf(subj);
            int oPos = normClaim.indexOf(obj);
            if (sPos < 0 || oPos < 0) {
                continue;
            }
            // 特例句式："A 以 B 为前置" 等价于 "B 前置于 A"；"A 由 B 组成" 等价于 "A 包含 B"
            String effectiveClaim = normClaim;
            for (RelationDirectionRule rule : DIRECTION_RULES) {
                if (!matchesAny(pred, rule.forwardPredicates())) {
                    continue;
                }
                if (rule.checkPrereqWrap()) {
                    Matcher pm = PREREQ_WRAP_PATTERN.matcher(effectiveClaim);
                    if (pm.find()) {
                        String wrapped = pm.group(1);
                        if (matchesAny(pred, List.of("前置于", "先修于", "先于"))
                                && sPos < oPos && wrapped.contains(obj)) {
                            return t;
                        }
                    }
                } else {
                    Matcher cm = COMPOSED_WRAP_PATTERN.matcher(effectiveClaim);
                    if (cm.find()) {
                        String wrapped = cm.group(1);
                        if (matchesAny(pred, List.of("属于", "归属于"))
                                && sPos < oPos && wrapped.contains(obj)) {
                            return t;
                        }
                    }
                }

                // 情况 1：主体在前、客体在后，却出现反向动词（如 "数据结构 依赖于 算法分析"）
                if (sPos < oPos) {
                    String between = safeSubstring(effectiveClaim, sPos + subj.length(), oPos);
                    if (containsAnyVerb(between, rule.reversePredicates()) && !containsPassive(between)) {
                        return t;
                    }
                }
                // 情况 2：客体在前、主体在后，却出现正向主动动词（如 "算法分析 前置于 数据结构"）
                if (oPos < sPos) {
                    String between = safeSubstring(effectiveClaim, oPos + obj.length(), sPos);
                    if (containsAnyVerb(between, rule.forwardPredicates()) && !containsPassive(between)) {
                        return t;
                    }
                }
            }
        }
        return null;
    }

    private static boolean hasNegationConflict(String claimText, EvidenceTripleInput triple) {
        String claimWindow = stripTechnicalAndDoubleNeg(claimText);
        String evidenceCombined = stripTechnicalAndDoubleNeg(
                triple.subject() + " " + triple.predicate() + " " + triple.object() + " " + triple.evidenceQuote());
        boolean claimNeg = containsNegationToken(claimWindow);
        boolean evidenceNeg = containsNegationToken(evidenceCombined);
        return claimNeg != evidenceNeg;
    }

    private static String stripTechnicalAndDoubleNeg(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String result = text;
        for (String term : TECHNICAL_NEG_TERMS) {
            result = result.replace(term, " ");
        }
        for (String dn : DOUBLE_NEGATIONS) {
            result = result.replace(dn, " ");
        }
        return result;
    }

    private static boolean containsNegationToken(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (String token : NEGATION_TOKENS) {
            if (text.contains(token)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsQualifierCue(String contextWindow, String qualifierText) {
        if (qualifierText == null || qualifierText.isBlank()) {
            return true;
        }
        String normCtx = normalizeLower(contextWindow);
        String normQual = normalizeLower(qualifierText);
        if (normCtx.contains(normQual)) {
            return true;
        }
        Set<String> grams = extractBigrams(normQual);
        if (grams.isEmpty()) {
            return normQual.length() == 1 && normCtx.contains(normQual);
        }
        for (String g : grams) {
            if (normCtx.contains(g)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> findUnsupportedNumbers(String claimText, String numericCorpus) {
        Set<String> unsupported = new LinkedHashSet<>();
        checkPattern(COMPLEXITY_PATTERN, claimText, numericCorpus, unsupported, true);
        checkPattern(PERCENT_PATTERN, claimText, numericCorpus, unsupported, false);
        checkPattern(PORT_PATTERN, claimText, numericCorpus, unsupported, false);
        checkPattern(UNIT_NUMBER_PATTERN, claimText, numericCorpus, unsupported, false);
        return List.copyOf(unsupported);
    }

    private static void checkPattern(
            Pattern pattern,
            String claimText,
            String numericCorpus,
            Set<String> unsupported,
            boolean isComplexity
    ) {
        Matcher m = pattern.matcher(claimText);
        while (m.find()) {
            String raw = m.group().strip();
            String normalized = normalizeNumericText(raw);
            if (!isComplexity && YEAR_PATTERN.matcher(normalized).matches()) {
                continue;
            }
            if (!numericCorpus.contains(normalized)) {
                // 复杂度容忍去空格后的精确匹配，以及端口容忍数字出现
                if (PORT_PATTERN.equals(pattern)) {
                    String digits = raw.replaceAll("\\D+", "");
                    if (!digits.isEmpty() && numericCorpus.contains(digits)) {
                        continue;
                    }
                }
                unsupported.add(raw);
            }
        }
    }

    private static String normalizeNumericText(String value) {
        if (value == null) {
            return "";
        }
        return value.toLowerCase(Locale.ROOT).replaceAll("\\s+", "");
    }

    private static String buildContextWindow(List<RawClaim> claims, int index) {
        StringBuilder sb = new StringBuilder();
        if (index > 0) {
            sb.append(claims.get(index - 1).text()).append(' ');
        }
        sb.append(claims.get(index).text());
        if (index + 1 < claims.size()) {
            sb.append(' ').append(claims.get(index + 1).text());
        }
        return sb.toString();
    }

    private static Set<String> extractBigrams(String normalized) {
        String compact = normalized.replaceAll("[\\s\\p{Punct}，。！？、；：“”‘’（）()《》【】—\\-]+", "");
        Set<String> grams = new LinkedHashSet<>();
        if (compact.length() < 2) {
            if (!compact.isEmpty() && !STOP_CHARS.contains(compact)) {
                grams.add(compact);
            }
            return grams;
        }
        for (int i = 0; i < compact.length() - 1; i++) {
            String g = compact.substring(i, i + 2);
            if (STOP_CHARS.contains(g.substring(0, 1)) && STOP_CHARS.contains(g.substring(1, 2))) {
                continue;
            }
            grams.add(g);
        }
        return grams;
    }

    private static boolean matchesAny(String text, List<String> candidates) {
        for (String c : candidates) {
            if (text.contains(c)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsAnyVerb(String between, List<String> verbs) {
        if (between == null || between.isEmpty() || between.length() > 28) {
            return false;
        }
        for (String v : verbs) {
            if (between.contains(v)) {
                return true;
            }
        }
        return false;
    }

    private static boolean containsPassive(String between) {
        return between != null && PASSIVE_PREFIX_PATTERN.matcher(between).find();
    }

    private static String safeSubstring(String text, int start, int end) {
        if (start < 0 || end > text.length() || start >= end) {
            return "";
        }
        return text.substring(start, end);
    }

    private static int findTriplePositionByIndex(List<EvidenceTripleInput> triples, int targetIndex) {
        for (int i = 0; i < triples.size(); i++) {
            if (effectiveIndex(triples.get(i), i + 1) == targetIndex) {
                return i;
            }
        }
        return -1;
    }

    private static int findTriplePos(List<EvidenceTripleInput> triples, EvidenceTripleInput target) {
        for (int i = 0; i < triples.size(); i++) {
            if (triples.get(i) == target) {
                return i;
            }
        }
        return 0;
    }

    private static int effectiveIndex(EvidenceTripleInput triple, int fallback) {
        return triple.index() > 0 ? triple.index() : fallback;
    }

    private static String normalizeLower(String value) {
        return value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
    }

    private static double clamp(double value, double min, double max) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0.0;
        }
        return Math.max(min, Math.min(max, value));
    }

    private static double round4(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            return 0.0;
        }
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    private static String truncate(String text, int maxLen) {
        if (text == null || text.length() <= maxLen) {
            return text == null ? "" : text;
        }
        return text.substring(0, maxLen) + "...";
    }

    private record RawClaim(String text, List<Integer> citedIndices) {
    }

    private record MatchScore(double subjectMatch, double objectOverlap, double predOrQuote, double total) {
    }

    private record RelationDirectionRule(
            List<String> forwardPredicates,
            List<String> reversePredicates,
            boolean checkPrereqWrap
    ) {
    }
}
