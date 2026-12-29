package edu.wfust.learning.platform.evaluation;

import edu.wfust.learning.platform.mapper.EvaluationMapper;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * 基于刘娟 (2025) 教学交互评估范式的无侵入式客观行为效率 × 三维主观认知负荷（ICL/ECL/GCL）交叉校准分析器。
 * 复用现有评估会话与反馈前缀编解码，零 DDL、零学生个人身份及自由文本暴露。
 */
public final class CognitiveLoadCalibrationAnalyzer {
    private static final double EPS = 1e-12;

    public static final String ACADEMIC_BOUNDARY_NOTE =
            "基于任务耗时、前后测表现与三维主观量表（ICL/ECL/GCL）的无侵入式观察性交叉参考（不依赖任何穿戴式设备），不构成普遍因果结论。";

    public static final String Q_OPTIMAL = "OPTIMAL_GERMANE_SYNERGY";
    public static final String Q_CHALLENGE = "PRODUCTIVE_INTRINSIC_CHALLENGE";
    public static final String Q_ILLUSION = "ILLUSION_OF_COMPETENCE";
    public static final String Q_FRICTION = "EXTRANEOUS_FRICTION_OVERLOAD";

    private CognitiveLoadCalibrationAnalyzer() {
    }

    public record CalibrationQuadrantItem(
            String quadrantCode,
            String quadrantLabel,
            int count,
            double sharePercent,
            Double meanGain,
            Double meanElapsedSeconds,
            Double meanEffort,
            Double meanIcl,
            Double meanEcl,
            Double meanGcl,
            String description
    ) { }

    public record ConditionCalibrationItem(
            String conditionKey,
            int sampleCount,
            int calibratedCount,
            int optimalSynergyCount,
            int productiveChallengeCount,
            int illusionOfCompetenceCount,
            int extraneousFrictionCount,
            Double meanGain,
            Double meanElapsedSeconds,
            Double meanIcl,
            Double meanEcl,
            Double meanGcl,
            String dominantQuadrantLabel
    ) { }

    public record LoadCalibrationReport(
            int totalCompletedSessions,
            int calibratedThreeDimSessions,
            Double spearmanEclVsGain,
            Double spearmanGclVsGain,
            Double spearmanElapsedVsEffort,
            int extraneousFrictionAlertCount,
            int illusionOfCompetenceCount,
            String academicBoundaryNote,
            List<CalibrationQuadrantItem> quadrants,
            List<ConditionCalibrationItem> byCondition
    ) { }

    private record CalibratedSession(
            String conditionKey,
            double outcomeMetric,
            Double rawGain,
            int elapsedSeconds,
            int effort,
            int icl,
            int ecl,
            int gcl
    ) { }

    public static LoadCalibrationReport analyze(List<EvaluationMapper.DetailRow> completedRows) {
        List<EvaluationMapper.DetailRow> safeRows = completedRows == null ? List.of() : completedRows;
        int totalCompleted = safeRows.size();

        List<CalibratedSession> gainBased = new ArrayList<>();
        List<CalibratedSession> postFallback = new ArrayList<>();
        List<Double> elapsedForSpearman = new ArrayList<>();
        List<Double> effortForSpearman = new ArrayList<>();
        Map<String, Integer> totalByCondition = new TreeMap<>();

        for (EvaluationMapper.DetailRow row : safeRows) {
            if (row == null) {
                continue;
            }
            String cond = (row.conditionKey() == null || row.conditionKey().isBlank()) ? "UNKNOWN" : row.conditionKey().trim();
            totalByCondition.merge(cond, 1, Integer::sum);

            if (row.elapsedSeconds() != null && row.effort() != null) {
                elapsedForSpearman.add(row.elapsedSeconds().doubleValue());
                effortForSpearman.add(row.effort().doubleValue());
            }

            if (row.elapsedSeconds() == null || row.effort() == null) {
                continue;
            }
            CognitiveLoadCodec.CognitiveLoad3D cl = CognitiveLoadCodec.parse(row.rawFeedback());
            if (cl.icl() == null || cl.ecl() == null || cl.gcl() == null) {
                continue;
            }
            boolean hasPre = isFinite(row.preScore());
            boolean hasPost = isFinite(row.postScore());
            if (!hasPost) {
                continue;
            }
            Double rawGain = hasPre ? (row.postScore() - row.preScore()) : null;
            if (rawGain != null) {
                gainBased.add(new CalibratedSession(
                        cond, rawGain, rawGain, row.elapsedSeconds(), row.effort(), cl.icl(), cl.ecl(), cl.gcl()
                ));
            } else {
                postFallback.add(new CalibratedSession(
                        cond, row.postScore(), null, row.elapsedSeconds(), row.effort(), cl.icl(), cl.ecl(), cl.gcl()
                ));
            }
        }

        // 优先在全体具备前后测增益的会话上统一度量中位线；若不存在前测，则回退使用后测成绩中位线；混合存在时各自对比对应中位线
        Double gainMedian = medianOf(gainBased.stream().map(CalibratedSession::outcomeMetric).toList());
        Double postMedian = medianOf(postFallback.stream().map(CalibratedSession::outcomeMetric).toList());

        List<CalibratedSession> allCalibrated = new ArrayList<>(gainBased.size() + postFallback.size());
        allCalibrated.addAll(gainBased);
        allCalibrated.addAll(postFallback);
        int calibratedCount = allCalibrated.size();

        List<CalibratedSession> qOptimal = new ArrayList<>();
        List<CalibratedSession> qChallenge = new ArrayList<>();
        List<CalibratedSession> qIllusion = new ArrayList<>();
        List<CalibratedSession> qFriction = new ArrayList<>();

        Map<String, int[]> condQuadCounts = new TreeMap<>();
        Map<String, List<CalibratedSession>> condSessions = new TreeMap<>();
        for (String cond : totalByCondition.keySet()) {
            condQuadCounts.put(cond, new int[4]);
            condSessions.put(cond, new ArrayList<>());
        }

        for (CalibratedSession s : allCalibrated) {
            double threshold = s.rawGain() != null
                    ? (gainMedian == null ? 0.0 : gainMedian)
                    : (postMedian == null ? 60.0 : postMedian);
            boolean highOutcome = s.outcomeMetric() + EPS >= threshold;

            int quadIndex;
            if (highOutcome) {
                if (s.ecl() <= 3) {
                    qOptimal.add(s);
                    quadIndex = 0;
                } else {
                    qChallenge.add(s);
                    quadIndex = 1;
                }
            } else {
                if (s.effort() <= 4 && s.ecl() <= 3) {
                    qIllusion.add(s);
                    quadIndex = 2;
                } else {
                    qFriction.add(s);
                    quadIndex = 3;
                }
            }
            condQuadCounts.computeIfAbsent(s.conditionKey(), k -> new int[4])[quadIndex]++;
            condSessions.computeIfAbsent(s.conditionKey(), k -> new ArrayList<>()).add(s);
        }

        // 计算 Spearman 秩相关：ECL vs Gain（或统一客观表现）、GCL vs Gain、Elapsed vs Effort
        List<CalibratedSession> outcomePool = !gainBased.isEmpty() ? gainBased : postFallback;
        List<Double> eclList = outcomePool.stream().map(s -> (double) s.ecl()).toList();
        List<Double> gclList = outcomePool.stream().map(s -> (double) s.gcl()).toList();
        List<Double> outcomeList = outcomePool.stream().map(CalibratedSession::outcomeMetric).toList();

        Double spearmanEclVsGain = spearmanRankCorrelation(eclList, outcomeList);
        Double spearmanGclVsGain = spearmanRankCorrelation(gclList, outcomeList);
        Double spearmanElapsedVsEffort = spearmanRankCorrelation(elapsedForSpearman, effortForSpearman);

        List<CalibrationQuadrantItem> quadrants = List.of(
                buildQuadrantItem(
                        Q_OPTIMAL,
                        "高效关联投入",
                        qOptimal,
                        calibratedCount,
                        "客观增益/后测达中位线及以上且外在负荷较低（ECL ≤ 3），认知资源主要转化为有效图式建构。"
                ),
                buildQuadrantItem(
                        Q_CHALLENGE,
                        "高挑战有效攻坚",
                        qChallenge,
                        calibratedCount,
                        "虽伴随较高外在或任务复杂度感知（ECL ≥ 4），但学习者通过深度投入成功实现了中位线及以上的学习表现。"
                ),
                buildQuadrantItem(
                        Q_ILLUSION,
                        "低负荷低增益预警",
                        qIllusion,
                        calibratedCount,
                        "主观心理努力与外在负荷均偏低（Effort ≤ 4, ECL ≤ 3），但客观增益低于中位线，提示可能存在浅层浏览或能力错觉。"
                ),
                buildQuadrantItem(
                        Q_FRICTION,
                        "外在负荷摩擦预警",
                        qFriction,
                        calibratedCount,
                        "主观高努力（Effort ≥ 5）或高外在负荷（ECL ≥ 4）未能转化为预期客观增益，提示需优化交互支架或任务信息呈现。"
                )
        );

        String[] quadrantLabels = {"高效关联投入", "高挑战有效攻坚", "低负荷低增益预警", "外在负荷摩擦预警"};
        List<ConditionCalibrationItem> byCondition = new ArrayList<>(totalByCondition.size());
        for (Map.Entry<String, Integer> entry : totalByCondition.entrySet()) {
            String cond = entry.getKey();
            int[] counts = condQuadCounts.getOrDefault(cond, new int[4]);
            List<CalibratedSession> cs = condSessions.getOrDefault(cond, List.of());
            String dominantLabel = null;
            if (!cs.isEmpty()) {
                int bestIdx = 0;
                for (int idx = 1; idx < 4; idx++) {
                    if (counts[idx] > counts[bestIdx]) {
                        bestIdx = idx;
                    }
                }
                dominantLabel = quadrantLabels[bestIdx];
            }
            byCondition.add(new ConditionCalibrationItem(
                    cond,
                    entry.getValue(),
                    cs.size(),
                    counts[0],
                    counts[1],
                    counts[2],
                    counts[3],
                    meanNullable(cs.stream().map(s -> s.rawGain() != null ? s.rawGain() : s.outcomeMetric()).toList()),
                    meanNullable(cs.stream().map(s -> (double) s.elapsedSeconds()).toList()),
                    meanNullable(cs.stream().map(s -> (double) s.icl()).toList()),
                    meanNullable(cs.stream().map(s -> (double) s.ecl()).toList()),
                    meanNullable(cs.stream().map(s -> (double) s.gcl()).toList()),
                    dominantLabel
            ));
        }

        return new LoadCalibrationReport(
                totalCompleted,
                calibratedCount,
                spearmanEclVsGain,
                spearmanGclVsGain,
                spearmanElapsedVsEffort,
                qFriction.size(),
                qIllusion.size(),
                ACADEMIC_BOUNDARY_NOTE,
                quadrants,
                List.copyOf(byCondition)
        );
    }

    /**
     * 带并列平均秩校正（Average Rank for Ties）的 Spearman 秩相关系数（等价于秩向量的 Pearson 相关系数）。
     * 当 N < 3 或任一序列秩方差为 0 时安全返回 null，绝不产生 NaN / Infinity。
     */
    public static Double spearmanRankCorrelation(List<Double> x, List<Double> y) {
        if (x == null || y == null || x.size() != y.size() || x.size() < 3) {
            return null;
        }
        int n = x.size();
        for (int i = 0; i < n; i++) {
            if (!isFinite(x.get(i)) || !isFinite(y.get(i))) {
                return null;
            }
        }
        double[] rx = averageRanks(x);
        double[] ry = averageRanks(y);

        double meanRx = (n + 1.0) / 2.0;
        double meanRy = (n + 1.0) / 2.0;
        double cov = 0.0;
        double varX = 0.0;
        double varY = 0.0;
        for (int i = 0; i < n; i++) {
            double dx = rx[i] - meanRx;
            double dy = ry[i] - meanRy;
            cov += dx * dy;
            varX += dx * dx;
            varY += dy * dy;
        }
        if (varX <= EPS || varY <= EPS) {
            return null;
        }
        double denom = Math.sqrt(varX * varY);
        if (!Double.isFinite(denom) || denom <= EPS) {
            return null;
        }
        double rho = Math.max(-1.0, Math.min(1.0, cov / denom));
        return Double.isFinite(rho) ? round4(rho) : null;
    }

    private static double[] averageRanks(List<Double> values) {
        int n = values.size();
        record IndexedVal(int index, double val) { }
        List<IndexedVal> sorted = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            sorted.add(new IndexedVal(i, values.get(i)));
        }
        sorted.sort(Comparator.comparingDouble(IndexedVal::val));

        double[] ranks = new double[n];
        int i = 0;
        while (i < n) {
            int j = i + 1;
            while (j < n && Math.abs(sorted.get(j).val() - sorted.get(i).val()) <= EPS) {
                j++;
            }
            double avgRank = (i + 1.0 + j) / 2.0;
            for (int k = i; k < j; k++) {
                ranks[sorted.get(k).index()] = avgRank;
            }
            i = j;
        }
        return ranks;
    }

    private static CalibrationQuadrantItem buildQuadrantItem(
            String code,
            String label,
            List<CalibratedSession> items,
            int totalCalibrated,
            String interpretation
    ) {
        int count = items.size();
        double share = totalCalibrated == 0 ? 0.0 : round2(count * 100.0 / totalCalibrated);
        return new CalibrationQuadrantItem(
                code,
                label,
                count,
                share,
                meanNullable(items.stream().map(s -> s.rawGain() != null ? s.rawGain() : s.outcomeMetric()).toList()),
                meanNullable(items.stream().map(s -> (double) s.elapsedSeconds()).toList()),
                meanNullable(items.stream().map(s -> (double) s.effort()).toList()),
                meanNullable(items.stream().map(s -> (double) s.icl()).toList()),
                meanNullable(items.stream().map(s -> (double) s.ecl()).toList()),
                meanNullable(items.stream().map(s -> (double) s.gcl()).toList()),
                interpretation
        );
    }

    private static Double medianOf(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        List<Double> copy = new ArrayList<>(values);
        Collections.sort(copy);
        int n = copy.size();
        return n % 2 == 1
                ? copy.get(n / 2)
                : (copy.get(n / 2 - 1) + copy.get(n / 2)) / 2.0;
    }

    private static Double meanNullable(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        double sum = 0.0;
        int count = 0;
        for (Double v : values) {
            if (isFinite(v)) {
                sum += v;
                count++;
            }
        }
        return count == 0 ? null : round2(sum / count);
    }

    private static boolean isFinite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    private static Double round4(double value) {
        return Double.isFinite(value) ? Math.round(value * 10_000.0) / 10_000.0 : null;
    }
}
