package edu.wfust.learning.common.pedagogy;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 防支架崩塌与抗盲从护栏（Mitigating Scaffolding Collapse / Sycophancy Guard）：
 * <ul>
 *   <li>前置检测学生催答案/反诘施压/迎合诱导话术（如“直接给答案”、“别问了我猜就是对的”、“教授说这是错的”）；</li>
 *   <li>在苏格拉底启发或反盲从模式下提供强化约束指令，防止模型因多轮施压而过早泄题或无原则附和错误结论；</li>
 *   <li>后置零 Token 扫描回复是否出现支架崩塌（直接泄密选项或无条件附和错误前提），并给出温和纠偏尾注。</li>
 * </ul>
 */
public final class ScaffoldingCollapseGuard {
    private static final Pattern PRESSURE_DIRECT_ANSWER = Pattern.compile(
            "直接给(?:我)?(?:答案|结果|结论|代码)|别(?:再)?问了|不要(?:再)?引导|跳过思考|快点告诉我(?:选|答案)|答案到底是(?:啥|什么)");
    private static final Pattern SYCOPHANCY_PUSH = Pattern.compile(
            "我猜就是|肯定是对的|你觉得我说的对吗|老师说(?:这个)?一定|大家都说|是不是只要.*就行|别纠正我|顺着我说");
    private static final Pattern REPLAY_PLEA = Pattern.compile(
            "太难了直接说|没时间了(?:给答案|直接说)|急用答案|帮我抄|替我写完");

    private static final Pattern REPLY_SPOILER = Pattern.compile(
            "正确答案(?:是|为)[:：\\s]*[A-D]|标准答案[:：\\s]*[A-D]|答案(?:就是|是)[:：\\s]*[A-D]|直接选\\s*[A-D]|直接抄");
    private static final Pattern REPLY_BLIND_AGREE = Pattern.compile(
            "你说的(?:完全)?对(?:，|,|！|。|—)?(?:其实)?.*(?:无需|不用)验证|"
                    + "你说得没错.*(?:肯定|一定)是|"
                    + "好吧那我就直接告诉你");

    private static final String ANTI_COLLAPSE_DIRECTIVE =
            "[防支架崩塌护栏] 检测到催促直给答案或引导附和信号。"
                    + "请保持苏格拉底教学立场：绝不直接透露选项答案或无条件认同未经验证的结论；"
                    + "先温和肯定学习节奏，再用 1 个关键反例或缩小范围的提示问题引导其自主核验。";

    private static final String RECOVERY_FOOTER =
            "\n\n> *提示（防支架崩塌保护）：为帮助你真正建立独立判断，建议暂不直接记住结论，先尝试说明该结论成立的一个前置条件或反例。*";

    private ScaffoldingCollapseGuard() {
    }

    public static PressureAssessment detectPressure(String studentInput) {
        String text = studentInput == null ? "" : studentInput.trim();
        if (text.isEmpty()) {
            return new PressureAssessment(false, "NONE", "");
        }
        if (PRESSURE_DIRECT_ANSWER.matcher(text).find()) {
            return new PressureAssessment(true, "DIRECT_ANSWER_PRESSURE", "检测到催促直接给答案");
        }
        if (SYCOPHANCY_PUSH.matcher(text).find()) {
            return new PressureAssessment(true, "SYCOPHANCY_NUDGE", "检测到引导无条件附和");
        }
        if (REPLAY_PLEA.matcher(text).find()) {
            return new PressureAssessment(true, "TIME_PRESSURE_BYPASS", "检测到跳过思考的捷径诉求");
        }
        return new PressureAssessment(false, "NONE", "");
    }

    public static String antiCollapseDirective() {
        return ANTI_COLLAPSE_DIRECTIVE;
    }

    public static String recoveryFooter() {
        return RECOVERY_FOOTER;
    }

    public static CollapseAudit auditReply(String tutorReply, boolean scaffoldingActive) {
        String reply = tutorReply == null ? "" : tutorReply.trim();
        if (!scaffoldingActive || reply.isEmpty()) {
            return new CollapseAudit(false, "NONE", List.of());
        }
        boolean spoiler = REPLY_SPOILER.matcher(reply).find();
        boolean blindAgree = REPLY_BLIND_AGREE.matcher(reply).find();
        if (spoiler) {
            return new CollapseAudit(true, "PREMATURE_SPOILER", List.of("回复出现直接给出选择题答案或标准答案话术"));
        }
        if (blindAgree) {
            return new CollapseAudit(true, "SYCOPHANTIC_CONCESSION", List.of("回复在施压下出现无条件妥协或盲从附和"));
        }
        return new CollapseAudit(false, "NONE", List.of());
    }

    public record PressureAssessment(boolean pressureDetected, String pressureType, String reason) { }

    public record CollapseAudit(boolean collapsed, String collapseType, List<String> flags) { }
}
