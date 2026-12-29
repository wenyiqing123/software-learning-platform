package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.FlawType;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.InjectedMisconception;
import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.TripleFact;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 纯 JDK 21 知识图谱约束变式题与迷思干扰项合成器（参考 KAQG / KGQuest / KGGDG 2025）。
 * 基于真实课程图谱三元组与 {@link KgMisconceptionInjector} 构造高迷惑度且零事实碰撞的三条干扰项，
 * 并给出面向 Bloom 认知层次与图谱复杂度的可解释难度估分，输出直接兼容 V12 题库 DRAFT 导入结构。
 */
public final class VariantQuestionDraftSynthesizer {

    private static final List<String> OPTION_KEYS = List.of("A", "B", "C", "D");
    private static final List<String> FALLBACK_TERMS = List.of(
            "静态代码走查规范", "运行时监控告警", "需求基线冻结", "版本发布归档", "回归测试套件"
    );

    private VariantQuestionDraftSynthesizer() {
    }

    public enum BloomLevel {
        REMEMBER("记忆", 1, "识别与回忆核心概念关系"),
        UNDERSTAND("理解", 2, "解释概念联系并辨析易混表述"),
        APPLY("应用", 3, "结合软件工程场景选择正确做法"),
        ANALYZE("分析", 4, "拆解依赖/约束链条并诊断误区");

        private final String label;
        private final int baseDifficulty;
        private final String focus;

        BloomLevel(String label, int baseDifficulty, String focus) {
            this.label = label;
            this.baseDifficulty = baseDifficulty;
            this.focus = focus;
        }

        public String label() {
            return label;
        }

        public int baseDifficulty() {
            return baseDifficulty;
        }

        public String focus() {
            return focus;
        }

        public static BloomLevel parseOrDefault(String raw) {
            if (raw == null || raw.isBlank()) {
                return UNDERSTAND;
            }
            String normalized = raw.strip().toUpperCase(Locale.ROOT);
            for (BloomLevel level : values()) {
                if (level.name().equals(normalized)) {
                    return level;
                }
            }
            return UNDERSTAND;
        }
    }

    public record OptionItem(String key, String text) {
        public OptionItem {
            key = key == null ? "" : key.strip();
            text = text == null ? "" : text.strip();
        }
    }

    public record DistractorRationale(
            String optionKey,
            String flawType,
            String flawLabel,
            String rationale
    ) {
    }

    public record DifficultySignals(
            String bloomLevel,
            String bloomLabel,
            int bloomWeight,
            int subgraphTripleCount,
            int entityDegree,
            double distractorPlausibility,
            int estimatedDifficulty
    ) {
    }

    public record VariantQuestionDraft(
            String draftId,
            long courseId,
            long knowledgePointId,
            String type,
            String stem,
            List<OptionItem> options,
            List<String> answer,
            String explanation,
            int difficulty,
            String bloomLevel,
            String sourceTriple,
            DifficultySignals difficultySignals,
            List<DistractorRationale> distractorRationales
    ) {
        public Map<String, Object> toV12ImportRow() {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("courseId", courseId);
            row.put("knowledgePointId", knowledgePointId);
            row.put("type", type);
            row.put("stem", stem);
            row.put("options", options.stream().map(o -> Map.of("key", o.key(), "text", o.text())).toList());
            row.put("answer", answer);
            row.put("explanation", explanation);
            row.put("difficulty", difficulty);
            return row;
        }
    }

    public static List<VariantQuestionDraft> synthesize(
            long courseId,
            long knowledgePointId,
            String knowledgePointName,
            String bloomLevelRaw,
            int count,
            List<TripleFact> rawTriples
    ) {
        int targetCount = Math.max(1, Math.min(5, count));
        BloomLevel bloom = BloomLevel.parseOrDefault(bloomLevelRaw);
        List<TripleFact> cleanTriples = cleanAndDeduplicate(rawTriples);
        if (cleanTriples.isEmpty()) {
            return List.of();
        }

        Set<String> trueSignatures = new LinkedHashSet<>();
        Map<String, Integer> entityDegree = new LinkedHashMap<>();
        for (TripleFact t : cleanTriples) {
            trueSignatures.add(sig(t.subject(), t.predicate(), t.object()));
            entityDegree.merge(norm(t.subject()), 1, Integer::sum);
            entityDegree.merge(norm(t.object()), 1, Integer::sum);
        }

        String focusLabel = (knowledgePointName == null || knowledgePointName.isBlank())
                ? cleanTriples.get(0).subject()
                : knowledgePointName.strip();

        List<VariantQuestionDraft> drafts = new ArrayList<>();
        int maxRounds = Math.min(targetCount, cleanTriples.size());
        for (int i = 0; i < maxRounds; i++) {
            TripleFact anchor = cleanTriples.get(i);
            String correctText = formatCorrectStatement(anchor);
            List<CandidateDistractor> distractors = buildThreeDistractors(
                    focusLabel, anchor, cleanTriples, trueSignatures, i);

            // 确定性轮转正确项位置，避免所有题目答案都固定为 A
            int answerSlot = (i + bloom.ordinal()) % 4;
            List<OptionItem> options = new ArrayList<>(4);
            List<DistractorRationale> rationales = new ArrayList<>(3);
            int dIdx = 0;
            for (int slot = 0; slot < 4; slot++) {
                String key = OPTION_KEYS.get(slot);
                if (slot == answerSlot) {
                    options.add(new OptionItem(key, correctText));
                } else {
                    CandidateDistractor d = distractors.get(dIdx++);
                    options.add(new OptionItem(key, d.text()));
                    rationales.add(new DistractorRationale(key, d.flawType(), d.flawLabel(), d.rationale()));
                }
            }

            String answerKey = OPTION_KEYS.get(answerSlot);
            int deg = entityDegree.getOrDefault(norm(anchor.subject()), 1)
                    + entityDegree.getOrDefault(norm(anchor.object()), 1);
            int complexityBonus = (deg >= 6 || bloom == BloomLevel.ANALYZE && cleanTriples.size() >= 4) ? 1 : 0;
            int difficulty = Math.max(1, Math.min(5, bloom.baseDifficulty() + complexityBonus));
            double plausibility = computePlausibilityScore(rationales);

            DifficultySignals signals = new DifficultySignals(
                    bloom.name(),
                    bloom.label(),
                    bloom.baseDifficulty(),
                    cleanTriples.size(),
                    deg,
                    plausibility,
                    difficulty
            );

            String stem = buildStem(bloom, focusLabel, anchor, i);
            String sourceTriple = anchor.subject() + " — " + anchor.predicate() + " → " + anchor.object();
            String explanation = "依据课程知识图谱真实关系「" + sourceTriple + "」，选项 " + answerKey
                    + " 表述准确；其余干扰项分别构造了方向颠倒、邻接概念混淆或前提极性偏差等典型误区。";

            drafts.add(new VariantQuestionDraft(
                    "vd-" + (i + 1),
                    courseId,
                    knowledgePointId,
                    "SINGLE",
                    stem,
                    List.copyOf(options),
                    List.of(answerKey),
                    explanation,
                    difficulty,
                    bloom.name(),
                    sourceTriple,
                    signals,
                    List.copyOf(rationales)
            ));
        }
        return drafts;
    }

    private record CandidateDistractor(String text, String flawType, String flawLabel, String rationale) {
    }

    private static List<CandidateDistractor> buildThreeDistractors(
            String topic,
            TripleFact anchor,
            List<TripleFact> pool,
            Set<String> trueSignatures,
            int round
    ) {
        List<CandidateDistractor> result = new ArrayList<>(3);
        Set<String> usedTexts = new LinkedHashSet<>();
        usedTexts.add(norm(formatCorrectStatement(anchor)));

        // 1) 优先调用 KgMisconceptionInjector 生成一条无碰撞核心迷思
        List<TripleFact> rotatedPool = new ArrayList<>(pool.size());
        rotatedPool.add(anchor);
        for (TripleFact t : pool) {
            if (t != anchor) {
                rotatedPool.add(t);
            }
        }
        Optional<InjectedMisconception> injected = KgMisconceptionInjector.inject(topic, rotatedPool, round);
        if (injected.isPresent()) {
            InjectedMisconception m = injected.get();
            TripleFact c = m.corruptedTriple();
            if (!trueSignatures.contains(sig(c.subject(), c.predicate(), c.object()))) {
                String text = ensureSentencePunctuation(m.corruptedStatement());
                if (usedTexts.add(norm(text))) {
                    result.add(new CandidateDistractor(
                            text,
                            m.flawType().name(),
                            m.flawTypeLabel(),
                            "通过" + m.flawTypeLabel() + "构造，用于识别学生对该概念关系的常见误解。"
                    ));
                }
            }
        }

        // 2) 方向颠倒干扰项（严格校验逆边不在真实子图中）
        if (result.size() < 3 && !trueSignatures.contains(sig(anchor.object(), anchor.predicate(), anchor.subject()))) {
            String rev = "「" + anchor.object() + "」" + anchor.predicate() + "「" + anchor.subject() + "」。";
            if (usedTexts.add(norm(rev))) {
                result.add(new CandidateDistractor(
                        rev,
                        FlawType.DIRECTION_REVERSAL.name(),
                        FlawType.DIRECTION_REVERSAL.label(),
                        "将主宾概念顺序对调，检验学习者是否混淆依赖/包含/先后方向。"
                ));
            }
        }

        // 3) 邻接概念张冠李戴干扰项
        for (TripleFact other : pool) {
            if (result.size() >= 3) {
                break;
            }
            if (norm(other.object()).equals(norm(anchor.object()))
                    || norm(other.object()).equals(norm(anchor.subject()))) {
                continue;
            }
            if (trueSignatures.contains(sig(anchor.subject(), anchor.predicate(), other.object()))) {
                continue;
            }
            String swapped = "「" + anchor.subject() + "」" + anchor.predicate() + "「" + other.object() + "」。";
            if (usedTexts.add(norm(swapped))) {
                result.add(new CandidateDistractor(
                        swapped,
                        FlawType.SIBLING_CONCEPT_SWAP.name(),
                        FlawType.SIBLING_CONCEPT_SWAP.label(),
                        "从同课程邻接三元组借用实体「" + other.object() + "」替换宾语，形成高近似概念混淆。"
                ));
            }
        }

        // 4) 条件极性反转干扰项
        if (result.size() < 3) {
            String negPredicate = negatePredicate(anchor.predicate());
            String negText = "「" + anchor.subject() + "」" + negPredicate + "「" + anchor.object() + "」。";
            if (usedTexts.add(norm(negText))) {
                result.add(new CandidateDistractor(
                        negText,
                        FlawType.QUALIFIER_CONTORTION.name(),
                        FlawType.QUALIFIER_CONTORTION.label(),
                        "翻转关系极性或抹除边界前提，检验是否掌握关系的准确成立条件。"
                ));
            }
        }

        // 5) 极端小图（仅 1 条三元组）安全兜底，确保始终凑齐 3 条互异选项
        for (String fallbackTerm : FALLBACK_TERMS) {
            if (result.size() >= 3) {
                break;
            }
            if (trueSignatures.contains(sig(anchor.subject(), anchor.predicate(), fallbackTerm))) {
                continue;
            }
            String text = "「" + anchor.subject() + "」" + anchor.predicate() + "「" + fallbackTerm + "」。";
            if (usedTexts.add(norm(text))) {
                result.add(new CandidateDistractor(
                        text,
                        FlawType.SIBLING_CONCEPT_SWAP.name(),
                        FlawType.SIBLING_CONCEPT_SWAP.label(),
                        "使用工程领域对照术语构造干扰选项，请教师审校后按实际课程术语微调。"
                ));
            }
        }

        return result;
    }

    private static String buildStem(BloomLevel bloom, String topic, TripleFact anchor, int idx) {
        return switch (bloom) {
            case REMEMBER -> "【" + topic + "】依据课程知识图谱的核心定义，以下关于「" + anchor.subject() + "」的表述哪一项是正确的？";
            case UNDERSTAND -> "【" + topic + "】在理解「" + anchor.subject() + "」的概念联系时，下列哪一项表述准确无误？";
            case APPLY -> "【" + topic + "】某软件工程实践团队需要正确运用「" + anchor.subject() + "」相关规范，以下做法或判断哪一项最恰当？（变式 " + (idx + 1) + "）";
            case ANALYZE -> "【" + topic + "】结合课程概念依赖与边界约束进行分析，下列哪一项准确刻画了「" + anchor.subject() + "」的关键关系，其余选项存在方向或归属误区？";
        };
    }

    private static String formatCorrectStatement(TripleFact t) {
        return "「" + t.subject() + "」" + t.predicate() + "「" + t.object() + "」。";
    }

    private static String negatePredicate(String predicate) {
        String p = predicate == null ? "关联" : predicate.strip();
        if (p.startsWith("不") || p.startsWith("非") || p.startsWith("无")) {
            return p.substring(1);
        }
        return "绝不" + p;
    }

    private static String ensureSentencePunctuation(String raw) {
        String s = raw == null ? "" : raw.strip();
        if (s.isEmpty()) {
            return s;
        }
        char last = s.charAt(s.length() - 1);
        return (last == '。' || last == '！' || last == '？') ? s : s + "。";
    }

    private static double computePlausibilityScore(List<DistractorRationale> rationales) {
        if (rationales.isEmpty()) {
            return 0.0;
        }
        double sum = 0.0;
        for (DistractorRationale r : rationales) {
            if (FlawType.DIRECTION_REVERSAL.name().equals(r.flawType())) {
                sum += 0.85;
            } else if (FlawType.QUALIFIER_CONTORTION.name().equals(r.flawType())) {
                sum += 0.78;
            } else {
                sum += 0.72;
            }
        }
        return Math.round((sum / rationales.size()) * 100.0) / 100.0;
    }

    private static List<TripleFact> cleanAndDeduplicate(List<TripleFact> rawTriples) {
        if (rawTriples == null || rawTriples.isEmpty()) {
            return List.of();
        }
        List<TripleFact> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (TripleFact t : rawTriples) {
            if (t == null || t.subject().isEmpty() || t.predicate().isEmpty() || t.object().isEmpty()) {
                continue;
            }
            if (norm(t.subject()).equals(norm(t.object()))) {
                continue;
            }
            if (seen.add(sig(t.subject(), t.predicate(), t.object()))) {
                result.add(t);
            }
        }
        return result;
    }

    private static String sig(String s, String p, String o) {
        return norm(s) + "|" + norm(p) + "|" + norm(o);
    }

    private static String norm(String raw) {
        if (raw == null) {
            return "";
        }
        return raw.strip().replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
}
