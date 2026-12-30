package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 JDK 21 渐隐式样例学习（Faded Worked Examples）合成器（支撑 F-New-3）：
 * 基于课程图谱 2-3 跳真实三元组链，按 Stage 1（完整示范）→ Stage 2（渐隐挖空）→ Stage 3（独立变式迁移）
 * 生成分步支架练习；公开 DTO 严禁提前泄露 Stage 2/3 标准答案。
 */
public final class FadedWorkedExampleSynthesizer {

    public record Triple(String subject, String predicate, String object) {
        public Triple {
            subject = subject == null ? "" : subject.trim();
            predicate = predicate == null ? "" : predicate.trim();
            object = object == null ? "" : object.trim();
        }
    }

    public record Stage1Step(int stepOrder, String subject, String predicate, String object, String explanation) { }

    public record ChoiceOption(String key, String text) { }

    public record SynthesizedFadedExample(
            String topic,
            List<Stage1Step> stage1Chain,
            String stage2Prompt,
            List<ChoiceOption> stage2Options,
            String stage2AnswerKey,
            String stage2Hint,
            String stage3Prompt,
            List<ChoiceOption> stage3Options,
            String stage3AnswerKey,
            String stage3Hint,
            String academicNote
    ) { }

    private static final List<String> KEYS = List.of("A", "B", "C", "D");

    private static final String ACADEMIC_NOTE =
            "本练习基于 Sweller 样例与渐隐效应设计分步支架，辅助理清概念推导链，不构成认知负荷变化的普遍因果结论。";

    private FadedWorkedExampleSynthesizer() { }

    public static SynthesizedFadedExample synthesize(String topic, List<Triple> sourceTriples) {
        return synthesize(topic, sourceTriples, (long) (topic == null ? "" : topic.trim()).hashCode());
    }

    public static SynthesizedFadedExample synthesize(String topic, List<Triple> sourceTriples, long salt) {
        String cleanTopic = topic == null || topic.isBlank() ? "软件工程核心概念" : topic.trim();
        List<Triple> valid = sourceTriples == null ? List.of() : sourceTriples.stream()
                .filter(t -> t != null && !t.subject().isEmpty() && !t.predicate().isEmpty() && !t.object().isEmpty())
                .toList();

        List<Triple> chain = buildChain(cleanTopic, valid);
        if (chain.isEmpty()) {
            chain = fallbackChain(cleanTopic);
        }

        // 当候选三元组 >= 3 时，Stage 1 仅示范锚点前驱步，避免提前把 Stage 2 挖空与 Stage 3 迁移目标原句明文剧透
        List<Triple> stage1Triples = chain.size() >= 3 ? chain.subList(0, chain.size() - 2) : chain.subList(0, 1);
        final Triple s2Target = chain.size() >= 3 ? chain.get(1) : (chain.size() >= 2 ? chain.get(1) : chain.getFirst());
        final Triple firstStep = chain.getFirst();
        final Triple s3Target;
        if (chain.size() >= 3) {
            s3Target = chain.get(2);
        } else if (valid.size() >= 3) {
            s3Target = valid.stream()
                    .filter(t -> !t.equals(firstStep) && !t.equals(s2Target))
                    .findFirst()
                    .orElse(chain.getLast());
        } else {
            s3Target = chain.getLast();
        }

        List<Stage1Step> stage1 = new ArrayList<>();
        for (int i = 0; i < stage1Triples.size(); i++) {
            Triple t = stage1Triples.get(i);
            stage1.add(new Stage1Step(
                    i + 1,
                    t.subject(),
                    t.predicate(),
                    t.object(),
                    "示范步骤 " + (i + 1) + "：先掌握「" + t.subject() + "」通过「" + t.predicate() + "」关联到「" + t.object() + "」的推导方向与语义边界。"
            ));
        }

        // 收集所有候选干扰实体
        Set<String> pool = new LinkedHashSet<>();
        for (Triple t : valid) {
            pool.add(t.object());
            pool.add(t.subject());
        }
        pool.addAll(List.of("黑盒测试", "需求规格说明书", "模块低耦合", "边界值分析", "状态转换图", "回归测试"));

        // Stage 2: 遮盖承接步客体（不在 Stage 1 明文展示答案）
        String s2Correct = s2Target.object();
        List<String> s2Distractors = pickDistractors(s2Correct, s2Target.subject(), pool, 3);
        int s2Seed = Long.hashCode(salt * 31L + 17L);
        List<ChoiceOption> s2Options = buildShuffledOptions(s2Correct, s2Distractors, s2Seed);
        String s2Key = findKey(s2Options, s2Correct);
        String s2Prompt = "【渐隐挖空】延续上方示范的推导方向，在下一步「" + s2Target.subject() + " — " + s2Target.predicate() + " → [ ？ ]」中，最符合课程图谱证据的概念是？";
        String s2Hint = "回顾示范步骤的语义方向，思考哪一项直接承接「" + s2Target.subject() + "」的「" + s2Target.predicate() + "」结果。";

        // Stage 3: 独立迁移判断（采用主宾倒置/谓词错配/邻接混搭的强干扰项，剔除一眼假表述）
        String altEntity = s2Distractors.isEmpty() ? "回归测试" : s2Distractors.getFirst();
        String altPred = resolveConfusablePredicate(s3Target.predicate());
        String s3Correct = s3Target.subject() + " — " + s3Target.predicate() + " → " + s3Target.object();
        List<String> s3Distractors = List.of(
                s3Target.object() + " — " + s3Target.predicate() + " → " + s3Target.subject(),
                s3Target.subject() + " — " + altPred + " → " + s3Target.object(),
                s3Target.object() + " — " + s3Target.predicate() + " → " + altEntity
        );
        int s3Seed = Long.hashCode(salt * 31L + 53L);
        List<ChoiceOption> s3Options = buildShuffledOptions(s3Correct, s3Distractors, s3Seed);
        String s3Key = findKey(s3Options, s3Correct);
        String s3Prompt = "【独立迁移】在新项目评审中，若需向队友准确复述「" + s3Target.subject() + "」与「" + s3Target.object() + "」的关系，下列哪项表述与课程图谱一致？";
        String s3Hint = "核对关系主体、谓词语义与箭头方向是否与课程定义一致，警惕主宾倒置或邻接概念错配。";

        return new SynthesizedFadedExample(
                cleanTopic,
                stage1,
                s2Prompt,
                s2Options,
                s2Key,
                s2Hint,
                s3Prompt,
                s3Options,
                s3Key,
                s3Hint,
                ACADEMIC_NOTE
        );
    }

    private static String resolveConfusablePredicate(String predicate) {
        if (predicate == null || predicate.isBlank()) return "依赖于";
        if (predicate.contains("前置") || predicate.contains("先修")) return "后置于";
        if (predicate.contains("依赖") || predicate.contains("基于")) return "替代";
        if (predicate.contains("包含") || predicate.contains("组成")) return "属于";
        if (predicate.contains("验证") || predicate.contains("测试")) return "取代";
        return "先修于";
    }

    private static List<Triple> buildChain(String topic, List<Triple> valid) {
        if (valid.isEmpty()) return List.of();
        Map<String, List<Triple>> bySubject = new LinkedHashMap<>();
        for (Triple t : valid) {
            bySubject.computeIfAbsent(normalize(t.subject()), k -> new ArrayList<>()).add(t);
        }
        List<Triple> best = new ArrayList<>();
        String topicNorm = normalize(topic);
        List<Triple> orderedStarts = new ArrayList<>(valid);
        orderedStarts.sort((a, b) -> Boolean.compare(
                normalize(b.subject()).contains(topicNorm),
                normalize(a.subject()).contains(topicNorm)
        ));
        for (Triple start : orderedStarts) {
            List<Triple> path = new ArrayList<>();
            Set<String> seen = new LinkedHashSet<>();
            Triple curr = start;
            while (curr != null && path.size() < 3) {
                path.add(curr);
                seen.add(normalize(curr.subject()));
                String nextKey = normalize(curr.object());
                List<Triple> nexts = bySubject.getOrDefault(nextKey, List.of());
                curr = nexts.stream().filter(n -> !seen.contains(normalize(n.object()))).findFirst().orElse(null);
            }
            if (path.size() > best.size()) best = path;
            if (best.size() >= 3) break;
        }
        if (best.size() < 2 && valid.size() >= 2) {
            return valid.subList(0, Math.min(3, valid.size()));
        }
        return best;
    }

    private static List<Triple> fallbackChain(String topic) {
        return List.of(
                new Triple(topic, "基于", "核心概念定义"),
                new Triple("核心概念定义", "指导", "工程建模与设计"),
                new Triple("工程建模与设计", "通过", "测试与评审验证")
        );
    }

    private static List<String> pickDistractors(String correct, String subject, Set<String> pool, int count) {
        String cNorm = normalize(correct);
        String sNorm = normalize(subject);
        List<String> out = new ArrayList<>();
        for (String item : pool) {
            String n = normalize(item);
            if (!n.isEmpty() && !n.equals(cNorm) && !n.equals(sNorm) && !out.contains(item)) {
                out.add(item);
                if (out.size() == count) break;
            }
        }
        while (out.size() < count) {
            out.add("无关候选概念" + (out.size() + 1));
        }
        return out;
    }

    private static List<ChoiceOption> buildShuffledOptions(String correct, List<String> distractors, int seed) {
        List<String> texts = new ArrayList<>(4);
        texts.add(correct);
        for (String d : distractors) {
            if (texts.size() < 4 && !texts.contains(d)) texts.add(d);
        }
        int shift = Math.floorMod(seed, texts.size());
        Collections.rotate(texts, shift);
        List<ChoiceOption> options = new ArrayList<>();
        for (int i = 0; i < texts.size(); i++) {
            options.add(new ChoiceOption(KEYS.get(i), texts.get(i)));
        }
        return options;
    }

    private static String findKey(List<ChoiceOption> options, String correctText) {
        return options.stream()
                .filter(o -> o.text().equals(correctText))
                .map(ChoiceOption::key)
                .findFirst()
                .orElse("A");
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。；：、（）()]", "");
    }
}
