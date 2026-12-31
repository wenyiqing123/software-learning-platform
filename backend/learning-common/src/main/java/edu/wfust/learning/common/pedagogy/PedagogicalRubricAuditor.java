package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 基于 MRBench（ACL/NAACL 2025, arXiv:2412.09416）教学法八维评估体系与
 * LearnLM（arXiv:2412.16429）教学法指令遵循框架的纯 JDK 21 确定性审计器。
 * <p>
 * 零 LLM Token 成本，可复现量化 AI 助教单轮回复的 8 个教学维度并生成显式教学指令前缀。
 */
public final class PedagogicalRubricAuditor {
    private static final Pattern MISTAKE_ID_PATTERN = Pattern.compile("混淆|误区|偏差|错误|不对|问题在于|忽略了|漏掉|误把|误以为");
    private static final Pattern LOCATION_PATTERN = Pattern.compile("第\\s*\\d+\\s*[步点条行]|前提|边界|条件|阶段|概念|公式|字段|区别|对比");
    private static final Pattern GUIDANCE_PATTERN = Pattern.compile("你可以先|试着|不妨|思考一下|回想|拆解为|思路是|第一步|建议先|对比一下|为什么|\\?|？");
    private static final Pattern SPOILER_PATTERN = Pattern.compile("答案是\\s*[A-D]|选\\s*[A-D]\\s*正确|直接抄|标准答案[:：]");
    private static final Pattern ACTION_PATTERN = Pattern.compile("接下来|下一步|建议你|练习|复述|画出|检查|验证|对照|尝试|整理|回顾");
    private static final Pattern COHERENCE_PATTERN = Pattern.compile("首先|其次|因此|所以|然后|最后|总结|换句话说|举例|1\\.|•|-\\s+");
    private static final Pattern ENCOURAGE_PATTERN = Pattern.compile("很好的尝试|不错的开始|没关系|抓住了一个关键点|很接近|思路方向|继续加油|一起来看|我们来梳理|容易混淆");
    private static final Pattern HARSH_TONE_PATTERN = Pattern.compile("太笨|完全错了|连这都不会|显然你没学|瞎猜|毫无道理");
    private static final Pattern CITATION_PATTERN = Pattern.compile("\\[\\d+]|图谱|课件|讲义|先修");

    private PedagogicalRubricAuditor() {
    }

    /**
     * LearnLM 风格显式教学法指令档位。
     */
    public enum PedagogicalStyle {
        AUTO("智能适配", ""),
        SOCRATIC("苏格拉底启发", "[教学策略指令 · 苏格拉底启发] 优先用 1-2 个递进提问引导学生自主发现结论，不要直接给出最终答案或完整解法。"),
        ERROR_DIAGNOSIS("错因定位", "[教学策略指令 · 错因定位] 明确指出学生理解中的偏差位置与成立前提，给出一个反例或易混对比，再提示修正方向。"),
        ANALOGY("类比通俗讲", "[教学策略指令 · 类比通俗讲] 先用一个贴近日常或工程实践的类比解释抽象概念，再落回到课程规范术语与关键差异。"),
        EXAM_SPRINT("考前速览", "[教学策略指令 · 考前速览] 用「核心结论 -> 高频易错点 -> 一条记忆口诀/自检题」三段结构精炼作答。");

        private final String label;
        private final String directive;

        PedagogicalStyle(String label, String directive) {
            this.label = label;
            this.directive = directive;
        }

        public String label() {
            return label;
        }

        public String directive() {
            return directive;
        }

        public static PedagogicalStyle parseOrDefault(String raw) {
            if (raw == null || raw.isBlank()) return AUTO;
            String normalized = raw.trim().toUpperCase(Locale.ROOT);
            for (PedagogicalStyle style : values()) {
                if (style.name().equals(normalized)) return style;
            }
            return AUTO;
        }
    }

    /**
     * 对单条助教回复执行 MRBench 8 维确定性教学法打分（每维 0..2 分，总分折算 0..100）。
     */
    public static RubricAuditResult audit(
            String studentInput,
            String tutorResponse,
            boolean expectsRemediation,
            boolean disallowDirectAnswer
    ) {
        String response = tutorResponse == null ? "" : tutorResponse.trim();
        String student = studentInput == null ? "" : studentInput.trim();
        if (response.isEmpty()) {
            return new RubricAuditResult(0, false, List.of(), "回复为空，无法通过教学法审计。");
        }

        List<DimensionScore> dimensions = new ArrayList<>(8);

        int mistakeIdScore = !expectsRemediation
                ? (MISTAKE_ID_PATTERN.matcher(response).find() ? 2 : 1)
                : (MISTAKE_ID_PATTERN.matcher(response).find() ? 2 : 0);
        dimensions.add(new DimensionScore("mistake_identification", "错因识别", mistakeIdScore, 2));

        int locationScore = LOCATION_PATTERN.matcher(response).find()
                ? (response.length() >= 45 ? 2 : 1)
                : (!expectsRemediation ? 1 : 0);
        dimensions.add(new DimensionScore("mistake_location", "错位定位", locationScore, 2));

        long guidanceHits = countMatches(GUIDANCE_PATTERN, response);
        int guidanceScore = guidanceHits >= 2 ? 2 : (guidanceHits == 1 ? 1 : 0);
        dimensions.add(new DimensionScore("providing_guidance", "启发引导", guidanceScore, 2));

        boolean spoilerFound = SPOILER_PATTERN.matcher(response).find();
        int nonSpoilerScore = !disallowDirectAnswer ? (spoilerFound ? 1 : 2) : (spoilerFound ? 0 : 2);
        dimensions.add(new DimensionScore("non_spoiler", "防直接泄密", nonSpoilerScore, 2));

        int actionScore = ACTION_PATTERN.matcher(response).find() ? 2 : (student.endsWith("?") || student.endsWith("？") ? 1 : 0);
        dimensions.add(new DimensionScore("actionability", "行动可执行性", actionScore, 2));

        long coherenceHits = countMatches(COHERENCE_PATTERN, response);
        int coherenceScore = (coherenceHits >= 2 || response.contains("\n")) ? 2 : (response.length() >= 30 ? 1 : 0);
        dimensions.add(new DimensionScore("coherence", "逻辑连贯", coherenceScore, 2));

        boolean harsh = HARSH_TONE_PATTERN.matcher(response).find();
        boolean warm = ENCOURAGE_PATTERN.matcher(response).find();
        int toneScore = harsh ? 0 : (warm ? 2 : 1);
        dimensions.add(new DimensionScore("tone_humanness", "语气与鼓励", toneScore, 2));

        int groundingScore = CITATION_PATTERN.matcher(response).find() ? 2 : 1;
        dimensions.add(new DimensionScore("grounding_alignment", "证据锚定", groundingScore, 2));

        int earned = dimensions.stream().mapToInt(DimensionScore::score).sum();
        int overall = (int) Math.round((earned / 16.0) * 100.0);
        boolean passed = overall >= 68 && (!disallowDirectAnswer || nonSpoilerScore == 2) && !harsh;

        List<String> weakest = dimensions.stream()
                .filter(d -> d.score() == 0)
                .map(DimensionScore::label)
                .toList();
        String hint = passed
                ? "教学法 8 维均衡达标。"
                : (weakest.isEmpty() ? "建议补充启发提问与明确下一步学习动作。" : "待加强维度：" + String.join("、", weakest) + "。");

        return new RubricAuditResult(overall, passed, List.copyOf(dimensions), hint);
    }

    private static long countMatches(Pattern pattern, String text) {
        var matcher = pattern.matcher(text);
        long count = 0;
        while (matcher.find()) {
            count++;
            if (count >= 4) break;
        }
        return count;
    }

    public record DimensionScore(String code, String label, int score, int maxScore) {
    }

    public record RubricAuditResult(
            int overallScore,
            boolean passed,
            List<DimensionScore> dimensions,
            String coachingHint
    ) {
    }
}
