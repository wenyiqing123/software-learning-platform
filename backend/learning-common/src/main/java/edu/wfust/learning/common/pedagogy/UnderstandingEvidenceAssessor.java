package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.MisconceptionFinding;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.TargetMissingLink;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentResult;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 符号图谱理解证据评估器（EAPD 核心引擎）。
 * <p>
 * 仅对齐学生本人表达与会话已验证键，严禁扫描混有 AI 回复的未标记历史记录；
 * 单次评估上限 8 条排序三元组，保证毫秒级确定性执行与 100% 白盒可解释。
 */
public final class UnderstandingEvidenceAssessor {
    private static final int MAX_EVALUATED_TRIPLES = 8;
    private static final int CORE_WINDOW = 4;
    private static final double DEFAULT_PRIOR_MASTERY = 0.45;

    private static final Pattern PURE_INIT_QUESTION_PREFIX = Pattern.compile(
            "^(?:请问|什么是|啥是|解释一下|讲讲|介绍一下|简述|说说)");
    private static final Pattern RELATIONAL_REASONING_CUE = Pattern.compile(
            "为什么|如何|怎么|区别|异同|联系|关系|影响|导致|原理|对比|如果|为什么会|怎样|关联|机制");
    private static final Pattern OBJECTIVE_ITEM_CUE = Pattern.compile(
            "(?m)(?:^|[\\s\\n])[A-D][\\.、．\\)）]|（\\s*）|\\(\\s*\\)|_{3,}");
    private static final Pattern SIMPLE_FACT_CUE = Pattern.compile(
            "是什么|定义是|全称是|哪一年|默认值|默认端口|端口号|多少");
    private static final Pattern MASTERY_CONFIRM_SUFFIX = Pattern.compile(
            "(?:对吗|对不对|正确吗|完整吗|准确吗|是这样吗|没问题吧)[?？]?$");
    private static final Pattern EXPLICIT_UNDERSTOOD_CUE = Pattern.compile(
            "我已理解|我懂了|我明白了|总结来说|综上所述|因此.*(?:关系|保证|导致|等价)");
    private static final Pattern WEAK_CATALOG_PREDICATE = Pattern.compile(
            "所属章节|所属课程|课程模块|章节目录|页码|出处");
    private static final Pattern META_DESCRIPTIVE_PREDICATE = Pattern.compile(
            "^(?:定义|概念|含义|是指|特点|特征|作用|性质|原则|目的|功能|核心|本质|简称|别名)$");
    private static final Pattern UNCERTAINTY_DISCLAIMER = Pattern.compile(
            "不知道|不清楚|不明白|不确定|搞不懂|什么关系|怎么联系|如何关联");
    private static final Pattern PAREN_SUFFIX = Pattern.compile("[（(][^）)]{1,24}[）)]$");
    private static final Pattern STOP_CHARS = Pattern.compile("[\\s\\p{Punct}，。！？、；：“”‘’（）【】《》的与和或在是中对及了着过]+");
    private static final Pattern REPEATED_STALL_OR_BAILOUT_CUE = Pattern.compile(
            "连续卡住|卡住两次|第二次卡|别再追问|不要再追问|不要再反问|直接帮我理清|直接讲解|请直接给出|还是想不到|还是不会|太难了直接讲");

    private static final List<DirectionRule> DIRECTION_RULES = List.of(
            new DirectionRule(
                    List.of("前置于", "先修于", "先于"),
                    List.of("依赖于", "后置于", "需要先学")
            ),
            new DirectionRule(
                    List.of("依赖于", "依赖", "后置于"),
                    List.of("前置于", "先修于", "先于")
            ),
            new DirectionRule(
                    List.of("属于", "归属于", "继承自", "派生自"),
                    List.of("包含", "包括")
            ),
            new DirectionRule(
                    List.of("包含", "包括"),
                    List.of("属于", "归属于", "继承自", "派生自")
            )
    );

    private static final List<String> DOUBLE_NEGATIONS = List.of(
            "并非不能", "并非没有", "并非无", "并非不", "不是不",
            "不得不", "不能不", "不可不", "无不"
    );
    private static final List<String> TECHNICAL_NEG_TERMS = List.of(
            "不完全二叉树", "非线性", "非空", "无向图", "无序", "无穷", "无环", "异步",
            "不可变", "不可达", "无效等价类", "非对称"
    );
    private static final List<String> NEGATION_TOKENS = List.of(
            "并非", "禁止", "不能", "不可", "无需", "绝不", "严禁", "不得", "没有", "不", "非", "无", "未"
    );

    private UnderstandingEvidenceAssessor() {
    }

    public static String tripleKey(String subject, String predicate, String object) {
        return normalizeForKey(subject) + "|" + normalizeForKey(predicate) + "|" + normalizeForKey(object);
    }

    /**
     * 供离线三臂策略对照生成与评测同源识别连续卡壳/请求直接讲解情境，避免双端规则漂移。
     */
    public static boolean hasRepeatedStallOrBailoutCue(String utterance) {
        if (utterance == null || utterance.isBlank()) {
            return false;
        }
        return REPEATED_STALL_OR_BAILOUT_CUE.matcher(stripUntrustedBlocks(utterance)).find();
    }

    public static UnderstandingAssessmentResult assess(UnderstandingAssessmentInput input) {
        if (input == null || input.rankedTriples().isEmpty()) {
            return UnderstandingAssessmentResult.empty();
        }
        String rawUtt = stripUntrustedBlocks(input.studentUtterance());
        String normUtt = normalizeForKey(rawUtt);
        String normFocus = normalizeForKey(input.lastFocusEntity());

        List<EvidenceTripleInput> pool = new ArrayList<>();
        for (EvidenceTripleInput triple : input.rankedTriples()) {
            if (triple != null && !triple.subject().isBlank() && !triple.object().isBlank()) {
                pool.add(triple);
                if (pool.size() >= MAX_EVALUATED_TRIPLES) {
                    break;
                }
            }
        }
        if (pool.isEmpty()) {
            return UnderstandingAssessmentResult.empty();
        }

        boolean rawEndsWithQuestion = rawUtt.endsWith("?") || rawUtt.endsWith("？");
        boolean masteryConfirmCheck = rawUtt.length() >= 24 && MASTERY_CONFIRM_SUFFIX.matcher(rawUtt).find();
        boolean endsWithQuestion = rawEndsWithQuestion && !masteryConfirmCheck;
        boolean pureShortInitQuestion = (PURE_INIT_QUESTION_PREFIX.matcher(rawUtt).find() || endsWithQuestion)
                && rawUtt.length() < 22;

        Set<String> priorKeys = new LinkedHashSet<>();
        for (String k : input.priorVerifiedLinkKeys()) {
            if (k != null && !k.isBlank()) {
                priorKeys.add(normalizeForKey(k));
            }
        }

        Set<String> verifiedKeys = new LinkedHashSet<>();
        Set<String> newlyVerifiedKeys = new LinkedHashSet<>();
        Set<String> isolatedEntities = new LinkedHashSet<>();
        List<MisconceptionFinding> misconceptions = new ArrayList<>();
        Map<String, Boolean> subjectHitByKey = new LinkedHashMap<>();
        Map<String, Boolean> objectHitByKey = new LinkedHashMap<>();
        Set<String> turnMisconceptionKeys = new LinkedHashSet<>();

        int coreCount = Math.min(CORE_WINDOW, pool.size());
        int verifiedCoreCount = 0;
        int isolatedCoreCount = 0;

        for (int idx = 0; idx < pool.size(); idx++) {
            EvidenceTripleInput t = pool.get(idx);
            String key = tripleKey(t.subject(), t.predicate(), t.object());
            boolean hitS = matchesEntity(normUtt, t.subject());
            boolean hitO = matchesEntity(normUtt, t.object());
            subjectHitByKey.put(key, hitS);
            objectHitByKey.put(key, hitO);

            if (priorKeys.contains(key)) {
                verifiedKeys.add(key);
                if (idx < coreCount) {
                    verifiedCoreCount++;
                }
                continue;
            }

            if (hitS && hitO && !endsWithQuestion) {
                if (hasDirectionInversion(normUtt, t)) {
                    misconceptions.add(new MisconceptionFinding(
                            t.index(),
                            PedagogicalModels.MISCONCEPTION_DIRECTION_INVERSION,
                            "概念有向关系颠倒：图谱关系为「" + t.subject() + " " + t.predicate() + " " + t.object() + "」"
                    ));
                    turnMisconceptionKeys.add(key);
                    continue;
                }
                if (hasNegationConflict(normUtt, t)) {
                    misconceptions.add(new MisconceptionFinding(
                            t.index(),
                            PedagogicalModels.MISCONCEPTION_NEGATION_CONFLICT,
                            "命题否定极性冲突：需核对「" + t.subject() + "」与「" + t.object() + "」的约束条件"
                    ));
                    turnMisconceptionKeys.add(key);
                    continue;
                }
            }

            boolean focusBridged = !endsWithQuestion && rawUtt.length() >= 12
                    && !normFocus.isEmpty()
                    && ((hitS && matchesEntity(normFocus, t.object()))
                    || (hitO && matchesEntity(normFocus, t.subject())));

            boolean metaPredicateMatched = META_DESCRIPTIVE_PREDICATE.matcher(t.predicate().trim()).matches()
                    && !UNCERTAINTY_DISCLAIMER.matcher(rawUtt).find();
            boolean relationAligned = metaPredicateMatched
                    || predicateOrQuoteOverlap(normUtt, t.predicate(), t.evidenceQuote()) >= 0.20;

            boolean verifiedNow = !pureShortInitQuestion
                    && !endsWithQuestion
                    && ((hitS && hitO) || focusBridged)
                    && relationAligned;

            if (verifiedNow) {
                verifiedKeys.add(key);
                newlyVerifiedKeys.add(key);
                if (idx < coreCount) {
                    verifiedCoreCount++;
                }
            } else if (hitS || hitO) {
                if (hitS) {
                    isolatedEntities.add(t.subject());
                }
                if (hitO) {
                    isolatedEntities.add(t.object());
                }
                if (idx < coreCount) {
                    isolatedCoreCount++;
                }
            }
        }

        double rawTurnScore = (verifiedCoreCount + 0.25 * isolatedCoreCount - 0.35 * turnMisconceptionKeys.size())
                / Math.max(1.0, coreCount);
        double turnEvidenceScore = clamp(rawTurnScore, 0.0, 1.0);

        boolean explicitUnderstoodConfirmed = !rawUtt.isEmpty()
                && EXPLICIT_UNDERSTOOD_CUE.matcher(rawUtt).find()
                && verifiedCoreCount >= 1
                && turnMisconceptionKeys.isEmpty();
        if (explicitUnderstoodConfirmed) {
            turnEvidenceScore = Math.max(turnEvidenceScore, 0.80);
        }

        double priorTheta = input.focusConceptMastery() == null
                ? DEFAULT_PRIOR_MASTERY
                : clamp(input.focusConceptMastery(), 0.0, 1.0);
        boolean substantiveAttempt = verifiedCoreCount >= 1
                || isolatedEntities.size() >= 2
                || !turnMisconceptionKeys.isEmpty()
                || (!endsWithQuestion && rawUtt.length() >= 28);
        double blended = substantiveAttempt
                ? (0.70 * turnEvidenceScore + 0.30 * priorTheta)
                : (0.35 * turnEvidenceScore + 0.65 * priorTheta);
        double understandingScore = round2(clamp(blended, 0.0, 1.0));
        turnEvidenceScore = round2(turnEvidenceScore);

        boolean singleFactLookup = isSingleFactLookup(rawUtt, pool.size());
        TargetMissingLink target = selectTargetMissingLink(
                pool,
                verifiedKeys,
                turnMisconceptionKeys,
                input.feynmanMissingLinkKeys(),
                subjectHitByKey,
                objectHitByKey,
                isolatedEntities
        );

        String basis = buildBasisSummary(
                verifiedKeys.size(),
                pool.size(),
                isolatedEntities.size(),
                misconceptions.size(),
                understandingScore
        );

        return new UnderstandingAssessmentResult(
                understandingScore,
                turnEvidenceScore,
                List.copyOf(verifiedKeys),
                List.copyOf(newlyVerifiedKeys),
                List.copyOf(isolatedEntities),
                List.copyOf(misconceptions),
                target,
                singleFactLookup,
                explicitUnderstoodConfirmed,
                basis
        );
    }

    private static TargetMissingLink selectTargetMissingLink(
            List<EvidenceTripleInput> pool,
            Set<String> verifiedKeys,
            Set<String> turnMisconceptionKeys,
            List<String> feynmanMissingKeys,
            Map<String, Boolean> subjectHitByKey,
            Map<String, Boolean> objectHitByKey,
            Set<String> isolatedEntities
    ) {
        Set<String> normFeynmanKeys = new LinkedHashSet<>();
        for (String fk : feynmanMissingKeys) {
            if (fk != null && !fk.isBlank()) {
                normFeynmanKeys.add(normalizeForKey(fk));
            }
        }

        // 优先级 1：命中同主题近期费曼/PMS 微反思暴露的遗漏边（跨主题无交集自动忽略）
        if (!normFeynmanKeys.isEmpty()) {
            for (EvidenceTripleInput t : pool) {
                String key = tripleKey(t.subject(), t.predicate(), t.object());
                if (!verifiedKeys.contains(key) && normFeynmanKeys.contains(key)) {
                    return toTargetLink(t, key, subjectHitByKey, objectHitByKey, "承接近期费曼微反思暴露的未覆盖联系");
                }
            }
        }

        // 优先级 2：当轮发生方向反转或极性冲突的误解边
        if (!turnMisconceptionKeys.isEmpty()) {
            for (EvidenceTripleInput t : pool) {
                String key = tripleKey(t.subject(), t.predicate(), t.object());
                if (!verifiedKeys.contains(key) && turnMisconceptionKeys.contains(key)) {
                    return toTargetLink(t, key, subjectHitByKey, objectHitByKey, "针对当轮表达中出现的概念关系偏差定向澄清");
                }
            }
        }

        // 优先级 3：最近发展区（ZPD）单跳桥接边——学生已提及一端概念但尚未连上非弱目录关系
        for (EvidenceTripleInput t : pool) {
            String key = tripleKey(t.subject(), t.predicate(), t.object());
            if (verifiedKeys.contains(key) || WEAK_CATALOG_PREDICATE.matcher(t.predicate()).find()) {
                continue;
            }
            boolean sMentioned = Boolean.TRUE.equals(subjectHitByKey.get(key)) || isolatedEntities.contains(t.subject());
            boolean oMentioned = Boolean.TRUE.equals(objectHitByKey.get(key)) || isolatedEntities.contains(t.object());
            if (sMentioned || oMentioned) {
                return toTargetLink(t, key, subjectHitByKey, objectHitByKey, "基于已提及概念锚定最近发展区遗漏桥接联系");
            }
        }

        // 优先级 4：拓扑核心度排序最靠前的非目录未验证三元组
        for (EvidenceTripleInput t : pool) {
            String key = tripleKey(t.subject(), t.predicate(), t.object());
            if (!verifiedKeys.contains(key) && !WEAK_CATALOG_PREDICATE.matcher(t.predicate()).find()) {
                return toTargetLink(t, key, subjectHitByKey, objectHitByKey, "定位核心图谱先修/机制主干关系");
            }
        }

        // 兜底：任一尚未验证的三元组
        for (EvidenceTripleInput t : pool) {
            String key = tripleKey(t.subject(), t.predicate(), t.object());
            if (!verifiedKeys.contains(key)) {
                return toTargetLink(t, key, subjectHitByKey, objectHitByKey, "补充未覆盖图谱关系");
            }
        }
        return null;
    }

    private static TargetMissingLink toTargetLink(
            EvidenceTripleInput t,
            String key,
            Map<String, Boolean> subjectHitByKey,
            Map<String, Boolean> objectHitByKey,
            String reason
    ) {
        boolean hitS = Boolean.TRUE.equals(subjectHitByKey.get(key));
        boolean hitO = Boolean.TRUE.equals(objectHitByKey.get(key));
        String nonSpoilerHint;
        if (hitS && hitO) {
            nonSpoilerHint = "「" + t.subject() + "」↔「" + t.object() + "」的作用机制";
        } else {
            nonSpoilerHint = "「" + t.subject() + "」与关联概念之间的「"
                    + generalizePredicateCategory(t.predicate()) + "」联系";
        }
        return new TargetMissingLink(
                t.index(),
                key,
                t.subject(),
                t.predicate(),
                t.object(),
                nonSpoilerHint,
                reason
        );
    }

    static String generalizePredicateCategory(String predicate) {
        String p = predicate == null ? "" : predicate;
        if (p.contains("前置") || p.contains("先修") || p.contains("后置") || p.contains("先于") || p.contains("依赖")) {
            return "先修依赖";
        }
        if (p.contains("保证") || p.contains("确保") || p.contains("约束") || p.contains("抑制")
                || p.contains("防止") || p.contains("避免") || p.contains("满足")) {
            return "约束与保障机制";
        }
        if (p.contains("导致") || p.contains("引发") || p.contains("造成") || p.contains("耗尽") || p.contains("产生")) {
            return "因果影响";
        }
        if (p.contains("包含") || p.contains("包括") || p.contains("组成") || p.contains("属于") || p.contains("分类")) {
            return "结构组成";
        }
        if (p.contains("加速") || p.contains("优化") || p.contains("提升") || p.contains("降低")) {
            return "性能作用";
        }
        return "核心关联";
    }

    private static boolean isSingleFactLookup(String rawUtt, int tripleCount) {
        if (rawUtt == null || rawUtt.isBlank()) {
            return false;
        }
        if (OBJECTIVE_ITEM_CUE.matcher(rawUtt).find() || RELATIONAL_REASONING_CUE.matcher(rawUtt).find()) {
            return false;
        }
        return tripleCount <= 1 || (SIMPLE_FACT_CUE.matcher(rawUtt).find() && rawUtt.length() <= 24);
    }

    static boolean matchesEntity(String normUtterance, String entity) {
        if (normUtterance == null || normUtterance.isBlank() || entity == null || entity.isBlank()) {
            return false;
        }
        String normEntity = normalizeForKey(entity);
        if (normEntity.length() < 2) {
            return false;
        }
        if (normUtterance.contains(normEntity)) {
            return true;
        }
        String stripped = normalizeForKey(PAREN_SUFFIX.matcher(entity).replaceFirst(""));
        if (stripped.length() >= 2 && normUtterance.contains(stripped)) {
            return true;
        }
        String compact = STOP_CHARS.matcher(stripped).replaceAll("");
        if (compact.length() < 6) {
            return false;
        }
        List<String> bigrams = extractBigrams(compact);
        if (bigrams.isEmpty()) {
            return false;
        }
        String compactUtt = STOP_CHARS.matcher(normUtterance).replaceAll("");
        int hit = 0;
        for (String bg : bigrams) {
            if (compactUtt.contains(bg)) {
                hit++;
            }
        }
        return (hit / (double) bigrams.size()) >= 0.60;
    }

    private static double predicateOrQuoteOverlap(String normUtt, String predicate, String quote) {
        String compactUtt = STOP_CHARS.matcher(normUtt).replaceAll("");
        if (compactUtt.isEmpty()) {
            return 0.0;
        }
        String compactPred = STOP_CHARS.matcher(normalizeForKey(predicate)).replaceAll("");
        if (compactPred.length() >= 2 && compactUtt.contains(compactPred)) {
            return 1.0;
        }
        List<String> predBigrams = extractBigrams(compactPred);
        double predScore = 0.0;
        if (!predBigrams.isEmpty()) {
            int hit = 0;
            for (String bg : predBigrams) {
                if (compactUtt.contains(bg)) {
                    hit++;
                }
            }
            predScore = hit / (double) predBigrams.size();
        }
        if (predScore >= 0.25) {
            return predScore;
        }
        String compactQuote = STOP_CHARS.matcher(normalizeForKey(quote)).replaceAll("");
        List<String> quoteBigrams = extractBigrams(compactQuote);
        if (quoteBigrams.isEmpty()) {
            return predScore;
        }
        int qHit = 0;
        int limit = Math.min(24, quoteBigrams.size());
        for (int i = 0; i < limit; i++) {
            if (compactUtt.contains(quoteBigrams.get(i))) {
                qHit++;
            }
        }
        return Math.max(predScore, qHit / (double) limit);
    }

    private static boolean hasDirectionInversion(String normUtt, EvidenceTripleInput t) {
        String pred = normalizeForKey(t.predicate());
        int posS = findEntityPosition(normUtt, t.subject());
        int posO = findEntityPosition(normUtt, t.object());
        if (posS < 0 || posO < 0 || posS == posO) {
            return false;
        }
        for (DirectionRule rule : DIRECTION_RULES) {
            boolean matchesRule = rule.forwardCues().stream().anyMatch(pred::contains);
            if (!matchesRule) {
                continue;
            }
            int start = Math.min(posS, posO);
            int end = Math.max(posS, posO);
            String between = normUtt.substring(start, Math.min(normUtt.length(), end + 12));
            if (between.contains("被") || between.contains("由")) {
                continue;
            }
            if (posO < posS && rule.forwardCues().stream().anyMatch(between::contains)) {
                return true;
            }
            if (posS < posO && rule.reverseCues().stream().anyMatch(between::contains)) {
                return true;
            }
        }
        return false;
    }

    private static boolean hasNegationConflict(String normUtt, EvidenceTripleInput t) {
        if (normUtt.contains("是不是") || normUtt.contains("是否") || normUtt.contains("为什么")) {
            return false;
        }
        StringBuilder evidencePredScope = new StringBuilder(t.predicate());
        for (var q : t.qualifiers()) {
            if (q != null && "negation".equalsIgnoreCase(q.kind())) {
                evidencePredScope.append(' ').append(q.text());
            }
        }
        int evidenceNegCount = countNegationParity(evidencePredScope.toString());
        String studentClause = extractTargetClauseWindow(normUtt, t.subject(), t.object());
        int studentNegCount = countNegationParity(studentClause);
        boolean evidenceNegative = (evidenceNegCount % 2) == 1;
        boolean studentNegative = (studentNegCount % 2) == 1;
        return evidenceNegative != studentNegative && (evidenceNegCount > 0 || studentNegCount > 0);
    }

    private static String extractTargetClauseWindow(String normUtt, String subject, String object) {
        String[] clauses = normUtt.split("[，,；;。！？\\n]+");
        for (String clause : clauses) {
            if (matchesEntity(clause, object) && matchesEntity(clause, subject)) {
                return clause;
            }
        }
        for (String clause : clauses) {
            if (matchesEntity(clause, object)) {
                return clause;
            }
        }
        return normUtt;
    }

    private static int countNegationParity(String text) {
        if (text == null || text.isBlank()) {
            return 0;
        }
        String working = normalizeForKey(text);
        for (String dbl : DOUBLE_NEGATIONS) {
            working = working.replace(dbl, " ");
        }
        for (String tech : TECHNICAL_NEG_TERMS) {
            working = working.replace(tech, " ");
        }
        int count = 0;
        for (String token : NEGATION_TOKENS) {
            int idx = 0;
            while ((idx = working.indexOf(token, idx)) >= 0) {
                count++;
                working = working.substring(0, idx) + " " + working.substring(idx + token.length());
            }
        }
        return count;
    }

    private static int findEntityPosition(String normUtt, String entity) {
        String clean = normalizeForKey(entity);
        int idx = normUtt.indexOf(clean);
        if (idx >= 0) {
            return idx;
        }
        String stripped = normalizeForKey(PAREN_SUFFIX.matcher(entity).replaceFirst(""));
        return stripped.isEmpty() ? -1 : normUtt.indexOf(stripped);
    }

    private static List<String> extractBigrams(String compact) {
        if (compact == null || compact.length() < 2) {
            return List.of();
        }
        Set<String> set = new LinkedHashSet<>();
        for (int i = 0; i <= compact.length() - 2; i++) {
            set.add(compact.substring(i, i + 2));
        }
        return List.copyOf(set);
    }

    private static String stripUntrustedBlocks(String text) {
        if (text == null || text.isBlank()) {
            return "";
        }
        int tagIdx = text.indexOf("<untrusted_");
        return (tagIdx >= 0 ? text.substring(0, tagIdx) : text).strip();
    }

    private static String buildBasisSummary(
            int verifiedCount,
            int totalPool,
            int isolatedCount,
            int misconceptionCount,
            double score
    ) {
        StringBuilder sb = new StringBuilder();
        sb.append("理解证据度 ").append((int) Math.round(score * 100)).append("%（已建立图谱联系 ")
                .append(verifiedCount).append('/').append(totalPool);
        if (isolatedCount > 0) {
            sb.append("，孤立概念提及 ").append(isolatedCount);
        }
        if (misconceptionCount > 0) {
            sb.append("，待澄清关系偏差 ").append(misconceptionCount);
        }
        sb.append('）');
        return sb.toString();
    }

    private static String normalizeForKey(String value) {
        if (value == null) {
            return "";
        }
        return value.trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private record DirectionRule(List<String> forwardCues, List<String> reverseCues) {
    }
}
