package edu.wfust.learning.common.pedagogy;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 纯 JDK 21 软件测试黑盒等价类划分（EP）与边界值分析（BVA）实验评测器：
 * 全程确定性规则核验，不执行用户代码；列表接口绝不泄露隐藏测试点与目标边界数值。
 */
public final class BlackBoxTestLabEvaluator {

    private static final Pattern NUMBER_PATTERN = Pattern.compile("-?\\d+(?:\\.\\d+)?");

    public record BlackBoxCasePublicView(
            String caseId,
            String title,
            String difficulty,
            String specification,
            String inputFormatHint,
            String exampleInput,
            int validPartitionCount,
            int invalidPartitionCount,
            int boundaryTargetCount,
            List<String> relatedConcepts
    ) { }

    public record TestCaseSubmission(
            String inputText,
            String expectedBehavior
    ) { }

    public record CoverageItemResult(
            String id,
            String category,
            String label,
            boolean covered
    ) { }

    public record BlackBoxEvaluationResult(
            String caseId,
            int score,
            boolean passed,
            double validEpCoverage,
            double invalidEpCoverage,
            double onPointCoverage,
            double offPointCoverage,
            double inPointCoverage,
            double bvaCoverage,
            int submittedCount,
            int uniqueInputCount,
            int redundantCaseCount,
            List<CoverageItemResult> items,
            List<String> missedHints,
            String summaryFeedback,
            List<String> relatedConcepts
    ) { }

    private record RuleTarget(
            String id,
            String category,
            String label,
            String missedHint,
            Predicate<ParsedInput> matcher
    ) { }

    private record ParsedInput(String raw, List<Double> nums, boolean allIntegers, int textLen) {
        boolean hasCount(int n) {
            return nums.size() == n;
        }
        double at(int i) {
            return nums.get(i);
        }
        int intAt(int i) {
            return (int) Math.round(nums.get(i));
        }
        boolean isIntAt(int i) {
            double v = nums.get(i);
            return Double.isFinite(v) && Math.floor(v) == v;
        }
    }

    private record InternalCase(
            String caseId,
            String title,
            String difficulty,
            String specification,
            String inputFormatHint,
            String exampleInput,
            List<RuleTarget> validEps,
            List<RuleTarget> invalidEps,
            List<RuleTarget> boundaries,
            List<String> relatedConcepts
    ) { }

    private static final Map<String, InternalCase> CASES = initCases();

    private BlackBoxTestLabEvaluator() { }

    public static List<BlackBoxCasePublicView> listPublicCases() {
        List<BlackBoxCasePublicView> out = new ArrayList<>();
        for (InternalCase c : CASES.values()) {
            out.add(new BlackBoxCasePublicView(
                    c.caseId(),
                    c.title(),
                    c.difficulty(),
                    c.specification(),
                    c.inputFormatHint(),
                    c.exampleInput(),
                    c.validEps().size(),
                    c.invalidEps().size(),
                    c.boundaries().size(),
                    c.relatedConcepts()
            ));
        }
        return out;
    }

    public static boolean exists(String caseId) {
        return caseId != null && CASES.containsKey(caseId.trim());
    }

    public static List<String> relatedConceptsFor(String caseId) {
        InternalCase c = caseId == null ? null : CASES.get(caseId.trim());
        return c == null ? List.of() : c.relatedConcepts();
    }

    public static BlackBoxEvaluationResult evaluate(String caseId, List<TestCaseSubmission> submissions) {
        InternalCase spec = caseId == null ? null : CASES.get(caseId.trim());
        if (spec == null) {
            throw new IllegalArgumentException("未知的黑盒测试规格用例：" + caseId);
        }
        List<TestCaseSubmission> safeSubs = submissions == null ? List.of() : submissions;
        List<ParsedInput> parsedList = new ArrayList<>();
        Set<String> seenInputs = new LinkedHashSet<>();
        int duplicateInputCount = 0;

        for (TestCaseSubmission s : safeSubs) {
            if (s == null) continue;
            String raw = s.inputText() == null ? "" : s.inputText().trim();
            if (raw.isEmpty()) continue;
            String normalized = normalizeInputKey(raw);
            if (!seenInputs.add(normalized)) {
                duplicateInputCount++;
            }
            parsedList.add(parseInput(raw));
        }

        Set<String> hitIds = new LinkedHashSet<>();
        List<CoverageItemResult> itemResults = new ArrayList<>();
        List<String> missedHints = new ArrayList<>();

        int validHit = evaluateTargets(spec.validEps(), parsedList, hitIds, itemResults, missedHints);
        int invalidHit = evaluateTargets(spec.invalidEps(), parsedList, hitIds, itemResults, missedHints);
        int bvaHit = evaluateTargets(spec.boundaries(), parsedList, hitIds, itemResults, missedHints);

        int onTotal = 0, onHit = 0, offTotal = 0, offHit = 0, inTotal = 0, inHit = 0;
        for (RuleTarget b : spec.boundaries()) {
            boolean hit = hitIds.contains(b.id());
            switch (b.category()) {
                case "BVA_ON" -> { onTotal++; if (hit) onHit++; }
                case "BVA_OFF" -> { offTotal++; if (hit) offHit++; }
                case "BVA_IN" -> { inTotal++; if (hit) inHit++; }
                default -> { }
            }
        }

        // 计算无新增覆盖贡献的冗余用例（排除精确重复之外的额外内部重复）
        int extraRedundant = countNonContributingCases(spec, parsedList);
        int totalRedundant = Math.max(duplicateInputCount, extraRedundant);

        double validEpCov = ratio(validHit, spec.validEps().size());
        double invalidEpCov = ratio(invalidHit, spec.invalidEps().size());
        double onCov = ratio(onHit, onTotal);
        double offCov = ratio(offHit, offTotal);
        double inCov = ratio(inHit, inTotal);
        double bvaCov = ratio(bvaHit, spec.boundaries().size());
        double nonRedundancy = parsedList.isEmpty()
                ? 0.0
                : Math.max(0.0, 1.0 - (double) totalRedundant / parsedList.size());

        int score = (int) Math.round(
                validEpCov * 30.0
                        + invalidEpCov * 20.0
                        + bvaCov * 40.0
                        + nonRedundancy * 10.0
        );
        score = Math.max(0, Math.min(100, score));
        boolean passed = score >= 70 && bvaCov >= 0.5 && validEpCov >= 0.5;

        String feedback;
        if (parsedList.isEmpty()) {
            feedback = "尚未提交有效测试输入，请对照规格说明书至少补充有效等价类、无效等价类与边界用例。";
        } else if (passed) {
            feedback = String.format(Locale.ROOT,
                    "覆盖表现良好：有效等价类 %.0f%%、无效等价类 %.0f%%、边界值 %.0f%%（重复/冗余 %d 条）。",
                    validEpCov * 100, invalidEpCov * 100, bvaCov * 100, totalRedundant);
        } else {
            feedback = String.format(Locale.ROOT,
                    "当前用例存在覆盖缺口：有效等价类 %.0f%%、无效等价类 %.0f%%、边界值 %.0f%%（上点 %.0f%% / 离点 %.0f%% / 内点 %.0f%%）。请依据未命中提示补充。",
                    validEpCov * 100, invalidEpCov * 100, bvaCov * 100, onCov * 100, offCov * 100, inCov * 100);
        }

        return new BlackBoxEvaluationResult(
                spec.caseId(),
                score,
                passed,
                round4(validEpCov),
                round4(invalidEpCov),
                round4(onCov),
                round4(offCov),
                round4(inCov),
                round4(bvaCov),
                parsedList.size(),
                seenInputs.size(),
                totalRedundant,
                itemResults,
                missedHints.stream().limit(6).toList(),
                feedback,
                spec.relatedConcepts()
        );
    }

    private static int evaluateTargets(
            List<RuleTarget> targets,
            List<ParsedInput> parsedList,
            Set<String> hitIds,
            List<CoverageItemResult> outResults,
            List<String> missedHints
    ) {
        int hits = 0;
        for (RuleTarget t : targets) {
            boolean covered = false;
            for (ParsedInput p : parsedList) {
                if (t.matcher().test(p)) {
                    covered = true;
                    break;
                }
            }
            if (covered) {
                hits++;
                hitIds.add(t.id());
            } else {
                missedHints.add(t.missedHint());
            }
            outResults.add(new CoverageItemResult(t.id(), t.category(), t.label(), covered));
        }
        return hits;
    }

    private static int countNonContributingCases(InternalCase spec, List<ParsedInput> parsedList) {
        List<RuleTarget> all = new ArrayList<>();
        all.addAll(spec.validEps());
        all.addAll(spec.invalidEps());
        all.addAll(spec.boundaries());
        Set<String> coveredSoFar = new LinkedHashSet<>();
        int redundant = 0;
        for (ParsedInput p : parsedList) {
            boolean contributed = false;
            for (RuleTarget t : all) {
                if (!coveredSoFar.contains(t.id()) && t.matcher().test(p)) {
                    coveredSoFar.add(t.id());
                    contributed = true;
                }
            }
            if (!contributed) {
                redundant++;
            }
        }
        return redundant;
    }

    private static ParsedInput parseInput(String raw) {
        List<Double> nums = new ArrayList<>();
        boolean allInt = true;
        Matcher m = NUMBER_PATTERN.matcher(raw);
        while (m.find() && nums.size() < 6) {
            String tok = m.group();
            try {
                double v = Double.parseDouble(tok);
                if (Double.isFinite(v)) {
                    nums.add(v);
                    if (tok.contains(".")) allInt = false;
                }
            } catch (NumberFormatException ignored) { }
        }
        return new ParsedInput(raw, nums, allInt, raw.length());
    }

    private static String normalizeInputKey(String raw) {
        return raw.trim().replaceAll("\\s+", " ").replace('，', ',').toLowerCase(Locale.ROOT);
    }

    private static double ratio(int hit, int total) {
        return total <= 0 ? 1.0 : (double) hit / total;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static boolean validTriangle(ParsedInput p) {
        if (!p.hasCount(3) || !p.allIntegers()) return false;
        int a = p.intAt(0), b = p.intAt(1), c = p.intAt(2);
        return a >= 1 && a <= 200 && b >= 1 && b <= 200 && c >= 1 && c <= 200
                && a + b > c && a + c > b && b + c > a;
    }

    private static Map<String, InternalCase> initCases() {
        Map<String, InternalCase> map = new LinkedHashMap<>();

        // 1. 三角形分类
        map.put("triangle-classification", new InternalCase(
                "triangle-classification",
                "三角形分类输入规格",
                "进阶",
                "输入三个整数边长 a, b, c（范围 1 ≤ 边长 ≤ 200），判定为等边三角形、等腰三角形、一般三角形或非三角形/非法输入。",
                "逗号分隔 3 个整数，如：3,4,5",
                "3,4,5",
                List.of(
                        new RuleTarget("ep-tri-equi", "EP_VALID", "等边三角形有效类", "缺少三边相等的有效等边三角形用例。",
                                p -> validTriangle(p) && p.intAt(0) == p.intAt(1) && p.intAt(1) == p.intAt(2)),
                        new RuleTarget("ep-tri-iso", "EP_VALID", "等腰三角形有效类", "缺少恰有两边相等的有效等腰三角形用例。",
                                p -> validTriangle(p) && (p.intAt(0) == p.intAt(1) || p.intAt(1) == p.intAt(2) || p.intAt(0) == p.intAt(2))
                                        && !(p.intAt(0) == p.intAt(1) && p.intAt(1) == p.intAt(2))),
                        new RuleTarget("ep-tri-scal", "EP_VALID", "一般三角形有效类", "缺少三边互不相等的有效一般三角形用例。",
                                p -> validTriangle(p) && p.intAt(0) != p.intAt(1) && p.intAt(1) != p.intAt(2) && p.intAt(0) != p.intAt(2))
                ),
                List.of(
                        new RuleTarget("ep-tri-ineq", "EP_INVALID", "不满足两边之和大于第三边", "缺少违背三角形不等式（a+b≤c）的无效用例。",
                                p -> p.hasCount(3) && p.allIntegers()
                                        && p.intAt(0) >= 1 && p.intAt(1) >= 1 && p.intAt(2) >= 1
                                        && (p.intAt(0) + p.intAt(1) <= p.intAt(2) || p.intAt(0) + p.intAt(2) <= p.intAt(1) || p.intAt(1) + p.intAt(2) <= p.intAt(0))),
                        new RuleTarget("ep-tri-range", "EP_INVALID", "边长越界或参数缺失", "缺少边长 ≤0、>200 或非 3 个整数的无效等价类。",
                                p -> !p.hasCount(3) || !p.allIntegers()
                                        || p.nums().stream().anyMatch(v -> v < 1 || v > 200))
                ),
                List.of(
                        new RuleTarget("bva-tri-on-min", "BVA_ON", "下边界上点（含边长 1）", "缺少触发下界上点（最小合法边长）的边界用例。",
                                p -> p.hasCount(3) && p.allIntegers() && p.nums().stream().anyMatch(v -> v == 1.0)),
                        new RuleTarget("bva-tri-off-min", "BVA_OFF", "下边界离点（含边长 0）", "缺少触发下界离点（紧邻下界外的非法值）的用例。",
                                p -> p.hasCount(3) && p.nums().stream().anyMatch(v -> v == 0.0)),
                        new RuleTarget("bva-tri-on-max", "BVA_ON", "上边界上点（含边长 200）", "缺少触发上界上点（最大合法边长）的边界用例。",
                                p -> p.hasCount(3) && p.allIntegers() && p.nums().stream().anyMatch(v -> v == 200.0)),
                        new RuleTarget("bva-tri-off-max", "BVA_OFF", "上边界离点（含边长 201）", "缺少触发上界离点（紧邻上界外的非法值）的用例。",
                                p -> p.hasCount(3) && p.nums().stream().anyMatch(v -> v == 201.0)),
                        new RuleTarget("bva-tri-in-deg", "BVA_IN", "不等式临界内点（如 a+b=c+1）", "缺少恰好满足三角不等式最小余量的临界内点用例。",
                                p -> {
                                    if (!validTriangle(p)) return false;
                                    int[] s = new int[]{p.intAt(0), p.intAt(1), p.intAt(2)};
                                    java.util.Arrays.sort(s);
                                    return s[0] + s[1] == s[2] + 1;
                                })
                ),
                List.of("等价类划分", "边界值分析", "黑盒测试")
        ));

        // 2. 考试成绩分档
        map.put("exam-grade-tier", new InternalCase(
                "exam-grade-tier",
                "考试成绩百分制分档",
                "基础",
                "输入整数成绩 score（0 ≤ score ≤ 100），分档规则：90–100 优秀，80–89 良好，60–79 及格，0–59 不及格；其余为非法输入。",
                "单个整数成绩，如：85",
                "85",
                List.of(
                        new RuleTarget("ep-g-a", "EP_VALID", "优秀档 [90,100]", "缺少优秀档位有效等价类用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 90 && p.intAt(0) <= 100),
                        new RuleTarget("ep-g-b", "EP_VALID", "良好档 [80,89]", "缺少良好档位有效等价类用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 80 && p.intAt(0) <= 89),
                        new RuleTarget("ep-g-c", "EP_VALID", "及格档 [60,79]", "缺少及格档位有效等价类用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 60 && p.intAt(0) <= 79),
                        new RuleTarget("ep-g-f", "EP_VALID", "不及格档 [0,59]", "缺少不及格档位有效等价类用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 0 && p.intAt(0) <= 59)
                ),
                List.of(
                        new RuleTarget("ep-g-low", "EP_INVALID", "负分无效类 (<0)", "缺少小于下限的负分无效用例。",
                                p -> p.hasCount(1) && p.at(0) < 0),
                        new RuleTarget("ep-g-high", "EP_INVALID", "超分无效类 (>100)", "缺少超过上限的无效用例。",
                                p -> p.hasCount(1) && p.at(0) > 100),
                        new RuleTarget("ep-g-type", "EP_INVALID", "非整数/非数字无效类", "缺少小数或非数值等格式非法用例。",
                                p -> !p.hasCount(1) || !p.allIntegers())
                ),
                List.of(
                        new RuleTarget("bva-g-on-0", "BVA_ON", "下界上点 (0)", "缺少总域下界上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 0),
                        new RuleTarget("bva-g-off-neg1", "BVA_OFF", "下界离点 (-1)", "缺少紧邻总域下界外的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == -1),
                        new RuleTarget("bva-g-on-60", "BVA_ON", "及格线上点 (60)", "缺少及格分档阈值上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 60),
                        new RuleTarget("bva-g-off-59", "BVA_OFF", "及格线离点 (59)", "缺少紧邻及格阈值下方的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 59),
                        new RuleTarget("bva-g-in-90", "BVA_IN", "优秀档临界点 (89/90)", "缺少优秀档边界切换用例。", p -> p.hasCount(1) && p.isIntAt(0) && (p.intAt(0) == 89 || p.intAt(0) == 90)),
                        new RuleTarget("bva-g-on-100", "BVA_ON", "上界上点 (100)", "缺少总域上界上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 100),
                        new RuleTarget("bva-g-off-101", "BVA_OFF", "上界离点 (101)", "缺少紧邻总域上界外的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 101)
                ),
                List.of("等价类划分", "边界值分析", "软件测试")
        ));

        // 3. 闰年判断
        map.put("leap-year-check", new InternalCase(
                "leap-year-check",
                "公历闰年判定规格",
                "基础",
                "输入年份整数 year（1900 ≤ year ≤ 2100），满足「能被4整除但不能被100整除，或能被400整除」为闰年，其余为平年。",
                "单个年份整数，如：2024",
                "2024",
                List.of(
                        new RuleTarget("ep-ly-4", "EP_VALID", "普通闰年（被4整除不被100整除）", "缺少普通闰年等价类用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1900 && p.intAt(0) <= 2100 && p.intAt(0) % 4 == 0 && p.intAt(0) % 100 != 0),
                        new RuleTarget("ep-ly-400", "EP_VALID", "世纪闰年（被400整除）", "缺少能被 400 整除的世纪闰年用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1900 && p.intAt(0) <= 2100 && p.intAt(0) % 400 == 0),
                        new RuleTarget("ep-ly-100", "EP_VALID", "世纪平年（被100整除不被400整除）", "缺少能被 100 整除但非 400 倍数的世纪平年用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1900 && p.intAt(0) <= 2100 && p.intAt(0) % 100 == 0 && p.intAt(0) % 400 != 0),
                        new RuleTarget("ep-ly-common", "EP_VALID", "普通平年", "缺少普通平年有效用例。",
                                p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1900 && p.intAt(0) <= 2100 && p.intAt(0) % 4 != 0)
                ),
                List.of(
                        new RuleTarget("ep-ly-low", "EP_INVALID", "早于最小年份 (<1900)", "缺少早于合法范围下限的无效年份。",
                                p -> p.hasCount(1) && p.at(0) < 1900),
                        new RuleTarget("ep-ly-high", "EP_INVALID", "晚于最大年份 (>2100)", "缺少晚于合法范围上限的无效年份。",
                                p -> p.hasCount(1) && p.at(0) > 2100)
                ),
                List.of(
                        new RuleTarget("bva-ly-on-1900", "BVA_ON", "下界上点 (1900)", "缺少下界上点年份用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 1900),
                        new RuleTarget("bva-ly-off-1899", "BVA_OFF", "下界离点 (1899)", "缺少下界离点年份用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 1899),
                        new RuleTarget("bva-ly-in-1901", "BVA_IN", "下界内点 (1901)", "缺少下界内点年份用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 1901),
                        new RuleTarget("bva-ly-on-2100", "BVA_ON", "上界上点 (2100)", "缺少上界上点年份用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 2100),
                        new RuleTarget("bva-ly-off-2101", "BVA_OFF", "上界离点 (2101)", "缺少上界离点年份用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 2101)
                ),
                List.of("等价类划分", "边界值分析", "分支覆盖")
        ));

        // 4. 订单满减折扣
        map.put("discount-tier-calc", new InternalCase(
                "discount-tier-calc",
                "订单金额阶梯折扣",
                "进阶",
                "输入整数订单金额 amount（1 ≤ amount ≤ 10000 元）：[1,99] 无折扣，[100,499] 95折，[500,999] 9折，[1000,10000] 85折。",
                "单个整数金额，如：500",
                "500",
                List.of(
                        new RuleTarget("ep-d-0", "EP_VALID", "无折扣 [1,99]", "缺少无折扣区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1 && p.intAt(0) <= 99),
                        new RuleTarget("ep-d-1", "EP_VALID", "95折 [100,499]", "缺少 95 折区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 100 && p.intAt(0) <= 499),
                        new RuleTarget("ep-d-2", "EP_VALID", "9折 [500,999]", "缺少 9 折区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 500 && p.intAt(0) <= 999),
                        new RuleTarget("ep-d-3", "EP_VALID", "85折 [1000,10000]", "缺少 85 折区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1000 && p.intAt(0) <= 10000)
                ),
                List.of(
                        new RuleTarget("ep-d-low", "EP_INVALID", "金额 ≤0 无效类", "缺少金额 ≤0 的无效用例。", p -> p.hasCount(1) && p.at(0) <= 0),
                        new RuleTarget("ep-d-high", "EP_INVALID", "金额 >10000 无效类", "缺少超过上限金额的无效用例。", p -> p.hasCount(1) && p.at(0) > 10000)
                ),
                List.of(
                        new RuleTarget("bva-d-off-0", "BVA_OFF", "下界离点 (0)", "缺少紧邻下界外的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 0),
                        new RuleTarget("bva-d-on-100", "BVA_ON", "95折门槛上点 (100)", "缺少第一档折扣门槛上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 100),
                        new RuleTarget("bva-d-in-99", "BVA_IN", "门槛下方紧邻点 (99)", "缺少紧邻折扣门槛下方的内点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 99),
                        new RuleTarget("bva-d-on-500", "BVA_ON", "9折门槛上点 (500)", "缺少第二档折扣门槛上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 500),
                        new RuleTarget("bva-d-on-1000", "BVA_ON", "85折门槛上点 (1000)", "缺少最高档折扣门槛上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 1000),
                        new RuleTarget("bva-d-off-10001", "BVA_OFF", "上界离点 (10001)", "缺少超过金额上限的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 10001)
                ),
                List.of("等价类划分", "边界值分析", "黑盒测试")
        ));

        // 5. 密码长度合规
        map.put("password-length-policy", new InternalCase(
                "password-length-policy",
                "口令长度合规检查",
                "基础",
                "用户输入口令字符串，有效长度必须为 8 ≤ length ≤ 20；可输入示例口令字符串或其整数长度（如 len=8 或直接输字符串）。",
                "口令字符串或单个整数长度，如：Abcd1234",
                "Abcd1234",
                List.of(
                        new RuleTarget("ep-pw-ok", "EP_VALID", "合法长度 [8,20]", "缺少处于合法长度区间内的用例。",
                                p -> effectiveLength(p) >= 8 && effectiveLength(p) <= 20)
                ),
                List.of(
                        new RuleTarget("ep-pw-short", "EP_INVALID", "过短无效类 (<8)", "缺少长度小于下限的无效用例。",
                                p -> effectiveLength(p) >= 0 && effectiveLength(p) < 8),
                        new RuleTarget("ep-pw-long", "EP_INVALID", "过长无效类 (>20)", "缺少长度超过上限的无效用例。",
                                p -> effectiveLength(p) > 20)
                ),
                List.of(
                        new RuleTarget("bva-pw-off-7", "BVA_OFF", "下界离点 (长度 7)", "缺少下界外离点（长度 7）用例。", p -> effectiveLength(p) == 7),
                        new RuleTarget("bva-pw-on-8", "BVA_ON", "下界上点 (长度 8)", "缺少下界上点（长度 8）用例。", p -> effectiveLength(p) == 8),
                        new RuleTarget("bva-pw-in-9", "BVA_IN", "下界内点 (长度 9)", "缺少下界内点（长度 9）用例。", p -> effectiveLength(p) == 9),
                        new RuleTarget("bva-pw-on-20", "BVA_ON", "上界上点 (长度 20)", "缺少上界上点（长度 20）用例。", p -> effectiveLength(p) == 20),
                        new RuleTarget("bva-pw-off-21", "BVA_OFF", "上界离点 (长度 21)", "缺少上界外离点（长度 21）用例。", p -> effectiveLength(p) == 21)
                ),
                List.of("边界值分析", "等价类划分", "输入验证")
        ));

        // 6. 物流阶梯运费
        map.put("shipping-weight-fee", new InternalCase(
                "shipping-weight-fee",
                "物流包裹阶梯计费",
                "进阶",
                "输入整数重量 weight（1 ≤ weight ≤ 50 kg）：[1,5] 首重 10 元，[6,20] 续重 2 元/kg，[21,50] 大件 4 元/kg。",
                "单个整数重量(kg)，如：12",
                "12",
                List.of(
                        new RuleTarget("ep-sw-1", "EP_VALID", "首重档 [1,5]", "缺少首重区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 1 && p.intAt(0) <= 5),
                        new RuleTarget("ep-sw-2", "EP_VALID", "续重档 [6,20]", "缺少续重区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 6 && p.intAt(0) <= 20),
                        new RuleTarget("ep-sw-3", "EP_VALID", "大件档 [21,50]", "缺少大件区间用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) >= 21 && p.intAt(0) <= 50)
                ),
                List.of(
                        new RuleTarget("ep-sw-low", "EP_INVALID", "非正重量 (≤0)", "缺少重量 ≤0 的无效用例。", p -> p.hasCount(1) && p.at(0) <= 0),
                        new RuleTarget("ep-sw-high", "EP_INVALID", "超重 (>50)", "缺少超过承运上限的无效用例。", p -> p.hasCount(1) && p.at(0) > 50)
                ),
                List.of(
                        new RuleTarget("bva-sw-off-0", "BVA_OFF", "下界离点 (0)", "缺少重量下界外离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 0),
                        new RuleTarget("bva-sw-on-1", "BVA_ON", "下界上点 (1)", "缺少重量下界上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 1),
                        new RuleTarget("bva-sw-in-5", "BVA_IN", "首重/续重边界 (5/6)", "缺少首重切换临界用例。", p -> p.hasCount(1) && p.isIntAt(0) && (p.intAt(0) == 5 || p.intAt(0) == 6)),
                        new RuleTarget("bva-sw-on-20", "BVA_ON", "续重上界上点 (20)", "缺少续重上限上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 20),
                        new RuleTarget("bva-sw-on-50", "BVA_ON", "大件上限上点 (50)", "缺少承运上限上点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 50),
                        new RuleTarget("bva-sw-off-51", "BVA_OFF", "大件上限离点 (51)", "缺少超过承运上限的离点用例。", p -> p.hasCount(1) && p.isIntAt(0) && p.intAt(0) == 51)
                ),
                List.of("等价类划分", "边界值分析", "测试用例设计")
        ));

        return map;
    }

    private static int effectiveLength(ParsedInput p) {
        if (p.hasCount(1) && p.isIntAt(0) && p.raw().matches("\\s*(?:len\\s*=\\s*)?-?\\d+\\s*")) {
            return p.intAt(0);
        }
        return p.textLen();
    }
}
