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
        String cleanTopic = topic == null || topic.isBlank() ? "软件工程核心概念" : topic.trim();
        List<Triple> valid = sourceTriples == null ? List.of() : sourceTriples.stream()
                .filter(t -> t != null && !t.subject().isEmpty() && !t.predicate().isEmpty() && !t.object().isEmpty())
                .toList();

        List<Triple> chain = buildChain(cleanTopic, valid);
        if (chain.isEmpty()) {
            chain = fallbackChain(cleanTopic);
        }

        List<Stage1Step> stage1 = new ArrayList<>();
        for (int i = 0; i < chain.size(); i++) {
            Triple t = chain.get(i);
            stage1.add(new Stage1Step(
                    i + 1,
                    t.subject(),
                    t.predicate(),
                    t.object(),
                    "步骤 " + (i + 1) + "：先理解「" + t.subject() + "」通过「" + t.predicate() + "」关联到「" + t.object() + "」，建立前置到后继的推理桥接。"
            ));
        }

        // 收集所有候选干扰实体
        Set<String> pool = new LinkedHashSet<>();
        for (Triple t : valid) {
            pool.add(t.object());
            pool.add(t.subject());
        }
        pool.addAll(List.of("黑盒测试", "需求规格说明书", "模块低耦合", "边界值分析", "状态转换图", "回归测试"));

        // Stage 2: 遮盖中间/末步客体
        Triple s2Target = chain.size() >= 2 ? chain.get(1) : chain.getFirst();
        String s2Correct = s2Target.object();
        List<String> s2Distractors = pickDistractors(s2Correct, s2Target.subject(), pool, 3);
        List<ChoiceOption> s2Options = buildShuffledOptions(s2Correct, s2Distractors, cleanTopic.hashCode() + 17);
        String s2Key = findKey(s2Options, s2Correct);
        String s2Prompt = "【渐隐挖空】依据上方样例推理链，在步骤「" + s2Target.subject() + " — " + s2Target.predicate() + " → [ ？ ]」中，最符合图谱证据的概念是？";
        String s2Hint = "回顾第 1 步建立的语义方向，思考哪一项直接承接「" + s2Target.predicate() + "」的结果。";

        // Stage 3: 独立迁移判断（考察反向/关系匹配）
        Triple s3Target = chain.getLast();
        String s3Correct = s3Target.subject() + " — " + s3Target.predicate() + " → " + s3Target.object();
        List<String> s3Distractors = List.of(
                s3Target.object() + " — 取代 → " + s3Target.subject(),
                s3Target.subject() + " — 与之无关 → " + s3Target.object(),
                s3Target.object() + " — " + s3Target.predicate() + " → " + (s2Distractors.isEmpty() ? "无关模块" : s2Distractors.getFirst())
        );
        List<ChoiceOption> s3Options = buildShuffledOptions(s3Correct, s3Distractors, cleanTopic.hashCode() + 53);
        String s3Key = findKey(s3Options, s3Correct);
        String s3Prompt = "【独立迁移】在新项目评审中，若需向队友准确复述「" + s3Target.subject() + "」与「" + s3Target.object() + "」的关系，下列哪项表述与课程图谱一致？";
        String s3Hint = "核对关系主体、谓词语义与箭头方向是否保持与完整样例一致，避免主宾倒置。";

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
