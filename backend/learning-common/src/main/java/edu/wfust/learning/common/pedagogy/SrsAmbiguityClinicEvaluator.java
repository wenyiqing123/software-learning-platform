package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 软件需求规格说明书（SRS / User Story）歧义诊所评测器（参考 IEEE 830 & INVEST 准则）：
 * 列表接口绝不提前泄露缺陷标签答案与参考改写稿。
 */
public final class SrsAmbiguityClinicEvaluator {

    private static final Pattern QUANTIFIED_METRIC_PATTERN = Pattern.compile(
            "\\d+(?:\\.\\d+)?\\s*(?:ms|毫秒|s|秒|分钟|min|小时|h|%|百分比|mb|gb|tb|kb|条|次|人|并发|qps|tps|px|个|天|周|月|rpo|rto)",
            Pattern.CASE_INSENSITIVE
    );
    private static final List<String> TESTABLE_CLAUSES = List.of(
            "当", "若", "如果", "given", "when", "then", "前置", "异常", "否则",
            "超时", "回滚", "重试", "返回", "提示", "拒绝", "拦截", "验收", "满足", "p95", "p99", "http"
    );
    private static final List<String> VAGUE_WORDS = List.of(
            "快速", "很快", "流畅", "友好", "美观", "绝对安全", "绝对", "大概", "大约",
            "尽量", "尽可能", "适当", "合适", "及时", "定期", "准确", "最好", "灵活"
    );

    public record DefectTagOption(String tagKey, String label) { }

    public record SrsCasePublicView(
            String caseId,
            String title,
            String difficulty,
            String rawRequirement,
            String contextNote,
            List<DefectTagOption> tagOptions
    ) { }

    public record SrsEvaluationResult(
            String caseId,
            int score,
            boolean passed,
            double tagF1,
            List<String> matchedTags,
            List<String> missedTags,
            List<String> wrongTags,
            int quantifiedMetricsFound,
            boolean hasTestableCondition,
            List<String> remainingVagueTerms,
            String feedbackSummary,
            String referenceRewrite,
            List<String> relatedConcepts
    ) { }

    private record InternalSrsCase(
            String caseId,
            String title,
            String difficulty,
            String rawRequirement,
            String contextNote,
            Set<String> expectedTags,
            String referenceRewrite,
            List<String> relatedConcepts
    ) { }

    private static final List<DefectTagOption> ALL_TAGS = List.of(
            new DefectTagOption("VAGUE_ADJECTIVE", "模糊形容词 / 主观表述"),
            new DefectTagOption("UNQUANTIFIED_NFR", "非功能指标未量化"),
            new DefectTagOption("PRONOUN_AMBIGUITY", "代词指代二义性"),
            new DefectTagOption("MISSING_EXCEPTION", "缺失前置或异常分支"),
            new DefectTagOption("UNVERIFIABLE_CLAIM", "绝对化不可验证承诺"),
            new DefectTagOption("MISSING_ACCEPTANCE", "缺乏可测试验收标准")
    );

    private static final Map<String, InternalSrsCase> CASES = initCases();

    private SrsAmbiguityClinicEvaluator() { }

    public static List<SrsCasePublicView> listPublicCases() {
        List<SrsCasePublicView> out = new ArrayList<>();
        for (InternalSrsCase c : CASES.values()) {
            out.add(new SrsCasePublicView(
                    c.caseId(), c.title(), c.difficulty(), c.rawRequirement(), c.contextNote(), ALL_TAGS
            ));
        }
        return out;
    }

    public static boolean exists(String caseId) {
        return caseId != null && CASES.containsKey(caseId.trim());
    }

    public static List<String> relatedConceptsFor(String caseId) {
        InternalSrsCase c = caseId == null ? null : CASES.get(caseId.trim());
        return c == null ? List.of() : c.relatedConcepts();
    }

    public static SrsEvaluationResult evaluate(String caseId, List<String> selectedTags, String rewriteText) {
        InternalSrsCase spec = caseId == null ? null : CASES.get(caseId.trim());
        if (spec == null) {
            throw new IllegalArgumentException("未知的 SRS 需求病例：" + caseId);
        }

        Set<String> picked = new LinkedHashSet<>();
        if (selectedTags != null) {
            for (String t : selectedTags) {
                if (t != null && !t.isBlank()) {
                    picked.add(t.trim().toUpperCase(Locale.ROOT));
                }
            }
        }

        List<String> matched = new ArrayList<>();
        List<String> missed = new ArrayList<>();
        List<String> wrong = new ArrayList<>();
        for (String expected : spec.expectedTags()) {
            if (picked.contains(expected)) matched.add(expected);
            else missed.add(expected);
        }
        for (String p : picked) {
            if (!spec.expectedTags().contains(p)) wrong.add(p);
        }

        int tp = matched.size(), fp = wrong.size(), fn = missed.size();
        double precision = (tp + fp) == 0 ? 0.0 : (double) tp / (tp + fp);
        double recall = (tp + fn) == 0 ? 0.0 : (double) tp / (tp + fn);
        double tagF1 = (precision + recall) == 0.0 ? 0.0 : (2.0 * precision * recall) / (precision + recall);

        String cleanRewrite = rewriteText == null ? "" : rewriteText.trim();
        String lowerRewrite = cleanRewrite.toLowerCase(Locale.ROOT);
        int metricsCount = 0;
        Matcher m = QUANTIFIED_METRIC_PATTERN.matcher(cleanRewrite);
        while (m.find()) {
            metricsCount++;
        }

        boolean hasTestableClause = false;
        for (String clause : TESTABLE_CLAUSES) {
            if (lowerRewrite.contains(clause)) {
                hasTestableClause = true;
                break;
            }
        }

        List<String> remainingVague = new ArrayList<>();
        for (String vw : VAGUE_WORDS) {
            if (cleanRewrite.contains(vw)) {
                remainingVague.add(vw);
            }
        }

        double rewriteScore = 0.0;
        if (cleanRewrite.length() >= 18) rewriteScore += 15.0;
        if (metricsCount >= 1) rewriteScore += 20.0;
        if (metricsCount >= 2) rewriteScore += 5.0;
        if (hasTestableClause) rewriteScore += 10.0;
        rewriteScore -= Math.min(20.0, remainingVague.size() * 7.0);
        rewriteScore = Math.max(0.0, Math.min(50.0, rewriteScore));

        int totalScore = (int) Math.round(tagF1 * 50.0 + rewriteScore);
        totalScore = Math.max(0, Math.min(100, totalScore));
        boolean passed = totalScore >= 70 && tagF1 >= 0.5 && metricsCount >= 1;

        String summary;
        if (passed) {
            summary = String.format(Locale.ROOT,
                    "诊断与改写达标：缺陷标签 F1=%.2f，检出 %d 项可测量指标且具备可测试条件句。",
                    tagF1, metricsCount);
        } else {
            StringBuilder sb = new StringBuilder();
            sb.append(String.format(Locale.ROOT, "待完善：缺陷标签 F1=%.2f。", tagF1));
            if (metricsCount == 0) sb.append(" 改写稿缺少具体量化数值与单位（如 2s、99%、500并发）。");
            if (!hasTestableClause) sb.append(" 建议补充 Given/When/Then 或“当…时，系统应…”验收条件。");
            if (!remainingVague.isEmpty()) sb.append(" 仍残留模糊词：").append(String.join("、", remainingVague)).append("。");
            summary = sb.toString();
        }

        return new SrsEvaluationResult(
                spec.caseId(),
                totalScore,
                passed,
                round4(tagF1),
                matched,
                missed,
                wrong,
                metricsCount,
                hasTestableClause,
                remainingVague,
                summary,
                spec.referenceRewrite(),
                spec.relatedConcepts()
        );
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static Map<String, InternalSrsCase> initCases() {
        Map<String, InternalSrsCase> map = new LinkedHashMap<>();

        map.put("login-fast-response", new InternalSrsCase(
                "login-fast-response",
                "登录响应时间未量化",
                "基础",
                "系统应在用户输入账号密码后快速完成登录验证，高峰期也要流畅响应。",
                "高校教务系统认证模块 SRS 草案",
                Set.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR", "MISSING_EXCEPTION"),
                "当 500 并发用户提交有效账号密码时，认证接口 P95 响应时间应 ≤ 1.5s；若密码错误连续 5 次，应锁定账号 15 分钟并返回 HTTP 429。",
                List.of("需求分析", "非功能需求", "可验证性")
        ));

        map.put("payment-always-safe", new InternalSrsCase(
                "payment-always-safe",
                "支付模块绝对化承诺",
                "进阶",
                "在线支付模块必须保证交易过程绝对安全，不能出现任何资金问题。",
                "校园商城结算子系统需求条目",
                Set.of("UNVERIFIABLE_CLAIM", "MISSING_EXCEPTION", "MISSING_ACCEPTANCE"),
                "所有支付请求须经 TLS 1.3 加密与 HMAC-SHA256 签名校验；若第三方回调超时超过 30s，应触发幂等查单并自动回滚预扣库存。",
                List.of("需求规格说明书", "非功能需求", "可验证性")
        ));

        map.put("report-pronoun-ambiguity", new InternalSrsCase(
                "report-pronoun-ambiguity",
                "导出报表代词指代二义性",
                "基础",
                "教师生成成绩单并提交给教务处后，若它发现格式不对，系统应自动撤回并重新通知它。",
                "课程评价与导出用户故事",
                Set.of("PRONOUN_AMBIGUITY", "MISSING_ACCEPTANCE"),
                "当教师将 CSV/PDF 成绩单（≤ 5000 条）提交给教务审核队列后，若教务管理员驳回格式，系统应在 10s 内撤回状态并向提交教师发送站内信。",
                List.of("需求分析", "IEEE 830", "无二义性")
        ));

        map.put("search-user-friendly", new InternalSrsCase(
                "search-user-friendly",
                "主观体验词与验收缺失",
                "基础",
                "知识检索页面应界面友好、操作灵活，能够返回大概准确的相关结果。",
                "智能学习平台检索功能 User Story",
                Set.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR", "MISSING_ACCEPTANCE"),
                "Given 课程库含 1000 条知识点，When 学生输入关键词检索，Then 系统应在 500ms 内按每页 20 条分页返回 Top-10 命中率 ≥ 85% 的结果，并支持键盘回车触发。",
                List.of("用户故事", "INVEST", "验收标准")
        ));

        map.put("cart-missing-exception", new InternalSrsCase(
                "cart-missing-exception",
                "下单扣库存缺少异常分支",
                "进阶",
                "学生提交图书借阅申请后，系统扣减馆藏数量并生成借阅单。",
                "图书馆借阅预约功能说明",
                Set.of("MISSING_EXCEPTION", "MISSING_ACCEPTANCE"),
                "当学生提交借阅申请时，若当前可借库存 ≥ 1，应在单个事务（≤ 1s）内扣减 1 册并生成借阅单；若并发导致库存为 0，应拒绝下单并提示“库存不足”，支持排队预约。",
                List.of("异常场景", "需求建模", "验收标准")
        ));

        map.put("backup-periodic-unbounded", new InternalSrsCase(
                "backup-periodic-unbounded",
                "备份与恢复缺少周期及指标",
                "进阶",
                "运维系统应定期自动备份数据库，在服务器发生故障时及时恢复数据。",
                "平台高可用运维需求条款",
                Set.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR"),
                "系统应每日 02:00 执行全量备份（保留 30 天），每 15 分钟归档增量日志；发生主库故障时，目标 RPO ≤ 15 分钟、RTO ≤ 30 分钟，并自动校验备份集 SHA-256。",
                List.of("非功能需求", "可维护性", "需求规格说明书")
        ));

        return map;
    }
}
