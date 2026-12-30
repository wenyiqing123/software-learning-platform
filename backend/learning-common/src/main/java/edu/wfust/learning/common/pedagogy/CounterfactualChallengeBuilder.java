package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * 纯 JDK 21 反事实边界追问构建与确定性核验器（支撑 F-New-5）：
 * 当 AI 助教给出含条件/依赖/对比关系的解释后，构造单轮“工程约束反转”微挑战，
 * 检验学生是否真正理解适用边界而非流畅性盲从。
 */
public final class CounterfactualChallengeBuilder {

    public record Edge(String subject, String predicate, String object) {
        public Edge {
            subject = subject == null ? "" : subject.trim();
            predicate = predicate == null ? "" : predicate.trim();
            object = object == null ? "" : object.trim();
        }
    }

    public record Challenge(
            String anchorSubject,
            String anchorPredicate,
            String anchorObject,
            String scenarioPrompt,
            String guidingHint,
            String expectedMechanism
    ) { }

    public record Verification(
            boolean passed,
            int score,
            String feedback,
            String expectedMechanism
    ) { }

    private static final Set<String> CONDITION_PREDICATES = Set.of(
            "依赖", "前提", "先修", "适用", "要求", "需要", "约束", "决定", "基于", "导致", "优于", "保障"
    );

    private CounterfactualChallengeBuilder() { }

    public static Challenge build(List<Edge> edges) {
        List<Edge> valid = edges == null ? List.of() : edges.stream()
                .filter(e -> e != null && !e.subject().isEmpty() && !e.predicate().isEmpty() && !e.object().isEmpty())
                .toList();
        if (valid.isEmpty()) {
            throw new IllegalArgumentException("至少需要 1 条图谱三元组才能生成反事实边界追问");
        }
        Edge anchor = valid.stream()
                .filter(e -> CONDITION_PREDICATES.stream().anyMatch(kw -> e.predicate().contains(kw)))
                .findFirst()
                .orElse(valid.getFirst());

        String scenario = "反事实假设：如果在真实工程项目中，取消或反转「" + anchor.subject()
                + "」对「" + anchor.object() + "」的「" + anchor.predicate() + "」约束，原结论会出现什么失效风险？应该如何补救？";
        String hint = "围绕「失效影响 + 边界条件 + 替代保障措施」三点用一句话作答。";
        String mechanism = "当「" + anchor.subject() + " — " + anchor.predicate() + " — " + anchor.object()
                + "」不再成立时，系统将出现依赖断裂/边界失守，需要通过降级、隔离或补充验证机制恢复可靠性。";

        return new Challenge(anchor.subject(), anchor.predicate(), anchor.object(), scenario, hint, mechanism);
    }

    public static Verification verify(Challenge challenge, String studentReasoning) {
        String text = studentReasoning == null ? "" : studentReasoning.trim();
        String norm = normalize(text);
        if (norm.length() < 6) {
            return new Verification(false, 20, "回答过短，请至少说明一个可能失效的环节与对应补救思路。", challenge.expectedMechanism());
        }

        int score = 0;
        List<String> hits = new ArrayList<>();
        if (norm.contains(normalize(challenge.anchorSubject())) || norm.contains(normalize(challenge.anchorObject()))) {
            score += 35;
            hits.add("概念锚点");
        }
        List<String> riskWords = List.of("失效", "风险", "错误", "冲突", "失败", "异常", "断裂", "耦合", "漏洞", "无法", "降低", "失守", "越界");
        if (hasUnnegatedMatch(norm, riskWords)) {
            score += 35;
            hits.add("失效风险推演");
        }
        List<String> remedyWords = List.of("降级", "校验", "隔离", "抽象", "接口", "回滚", "测试", "补充", "替换", "缓存", "监控", "保护", "解耦", "兜底");
        if (hasUnnegatedMatch(norm, remedyWords)) {
            score += 30;
            hits.add("缓解措施");
        }

        boolean passed = score >= 65;
        String feedback = passed
                ? "推理扎实！已命中维度：" + String.join("、", hits) + "，体现了对工程适用边界的主动审视。"
                : "已命中维度：" + (hits.isEmpty() ? "暂无" : String.join("、", hits)) + "；建议补齐「失效风险」与「缓解措施」再对照参考机制。";

        return new Verification(passed, Math.min(100, score), feedback, challenge.expectedMechanism());
    }

    private static final List<String> NEGATION_PREFIXES = List.of(
            "没有", "无须", "无需", "不需要", "不用", "不会", "不存在", "并非", "不是", "不", "无"
    );

    private static boolean hasUnnegatedMatch(String normText, List<String> keywords) {
        for (String kw : keywords) {
            String target = normalize(kw);
            int from = 0;
            while (from < normText.length()) {
                int idx = normText.indexOf(target, from);
                if (idx < 0) break;
                int winStart = Math.max(0, idx - 6);
                String prefix = normText.substring(winStart, idx);
                boolean negated = NEGATION_PREFIXES.stream().anyMatch(prefix::endsWith)
                        || NEGATION_PREFIXES.stream().anyMatch(neg -> neg.length() >= 2 && prefix.contains(neg));
                if (!negated) {
                    return true;
                }
                from = idx + target.length();
            }
        }
        return false;
    }

    private static String normalize(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Punct}，。；：、（）()]", "");
    }
}
