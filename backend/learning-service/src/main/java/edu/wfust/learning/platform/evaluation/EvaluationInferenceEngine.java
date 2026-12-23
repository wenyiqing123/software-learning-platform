package edu.wfust.learning.platform.evaluation;

import edu.wfust.learning.platform.evaluation.EvaluationStatistics.EfficiencyPoint;
import edu.wfust.learning.platform.evaluation.EvaluationStatistics.Row;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

/**
 * 纯 JDK 21 零外部依赖的双条件非参数统计检验引擎（IE-STAT）。
 * 支持 Mann-Whitney U（含并列秩方差修正与连续性修正）、配对 Wilcoxon 符号秩检验、
 * Cliff's delta 效应量、Hedges' g 修正效应量与顺序平衡审计，严格杜绝 NaN / Infinity 输出。
 */
public final class EvaluationInferenceEngine {
    private static final double EPS = 1e-12;
    private static final double SQRT_2 = Math.sqrt(2.0);
    private static final String COMPLIANCE_NOTICE =
            "仅反映当前已采集样本的条件分布与非参数统计检验结果，不构成普遍因果结论；小样本（n < 3）与零方差情形已按统计学规范标注。";

    private EvaluationInferenceEngine() {
    }

    public record MetricComparison(
            String metricKey,
            String metricLabel,
            String status,
            int nA,
            int nB,
            Double meanA,
            Double meanB,
            Double medianA,
            Double medianB,
            Double medianDiff,
            Double mannWhitneyU,
            Double mannWhitneyZ,
            Double mannWhitneyPValue,
            Double cliffsDelta,
            String cliffsMagnitude,
            Double hedgesG,
            int pairedN,
            Double pairedMedianDiff,
            Double wilcoxonW,
            Double wilcoxonPValue
    ) { }

    public record OrderBalanceSummary(
            int conditionAOrderAB,
            int conditionAOrderBA,
            String conditionABalanceStatus,
            int conditionBOrderAB,
            int conditionBOrderBA,
            String conditionBBalanceStatus
    ) { }

    public record ComparisonReport(
            String conditionA,
            String conditionB,
            int sampleCountA,
            int sampleCountB,
            int pairedParticipants,
            OrderBalanceSummary orderBalance,
            List<MetricComparison> metrics,
            String complianceNotice
    ) { }

    private record IndexedRow(Row row, EfficiencyPoint eff) { }

    public static ComparisonReport compare(String conditionA, String conditionB, List<Row> allCompletedRows) {
        List<Row> safeAll = allCompletedRows == null ? List.of() : allCompletedRows;
        List<Row> subset = new ArrayList<>();
        for (Row row : safeAll) {
            if (row != null && (conditionA.equals(row.conditionKey()) || conditionB.equals(row.conditionKey()))) {
                subset.add(row);
            }
        }
        List<EfficiencyPoint> pooledEff = EvaluationStatistics.computeEfficiencyPoints(subset);

        List<IndexedRow> rowsA = new ArrayList<>();
        List<IndexedRow> rowsB = new ArrayList<>();
        Set<Long> usersA = new LinkedHashSet<>();
        Set<Long> usersB = new LinkedHashSet<>();
        int abA = 0, baA = 0, abB = 0, baB = 0;

        for (int i = 0; i < subset.size(); i++) {
            Row r = subset.get(i);
            IndexedRow ir = new IndexedRow(r, pooledEff.get(i));
            int orderKind = EvaluationStatistics.classifyOrder(r.taskOrder());
            if (conditionA.equals(r.conditionKey())) {
                rowsA.add(ir);
                if (r.userId() != null) usersA.add(r.userId());
                if (orderKind == 1) abA++; else if (orderKind == 2) baA++;
            } else if (conditionB.equals(r.conditionKey())) {
                rowsB.add(ir);
                if (r.userId() != null) usersB.add(r.userId());
                if (orderKind == 1) abB++; else if (orderKind == 2) baB++;
            }
        }

        int pairedParticipants = 0;
        for (Long uid : usersA) {
            if (usersB.contains(uid)) {
                pairedParticipants++;
            }
        }

        OrderBalanceSummary orderBalance = new OrderBalanceSummary(
                abA, baA, EvaluationStatistics.resolveOrderBalanceStatus(abA, baA),
                abB, baB, EvaluationStatistics.resolveOrderBalanceStatus(abB, baB)
        );

        List<MetricComparison> metrics = List.of(
                compareMetric("postScore", "后测成绩", rowsA, rowsB, ir -> ir.row().postScore()),
                compareMetric("gain", "前后测增益", rowsA, rowsB, ir ->
                        (isFinite(ir.row().preScore()) && isFinite(ir.row().postScore()))
                                ? ir.row().postScore() - ir.row().preScore() : null),
                compareMetric("psychologicalEffort", "Paas 心理努力", rowsA, rowsB, ir ->
                        ir.row().effort() == null ? null : ir.row().effort().doubleValue()),
                compareMetric("instructionalEfficiency", "相对教学效率 E", rowsA, rowsB, ir ->
                        ir.eff().instructionalEfficiency()),
                compareMetric("eclScore", "外在认知负荷 ECL", rowsA, rowsB, ir ->
                        ir.row().eclScore() == null ? null : ir.row().eclScore().doubleValue()),
                compareMetric("gclScore", "关联认知负荷 GCL", rowsA, rowsB, ir ->
                        ir.row().gclScore() == null ? null : ir.row().gclScore().doubleValue()),
                compareMetric("elapsedSeconds", "任务用时（秒）", rowsA, rowsB, ir ->
                        ir.row().elapsedSeconds() == null ? null : ir.row().elapsedSeconds().doubleValue())
        );

        return new ComparisonReport(
                conditionA,
                conditionB,
                rowsA.size(),
                rowsB.size(),
                pairedParticipants,
                orderBalance,
                metrics,
                COMPLIANCE_NOTICE
        );
    }

    private static MetricComparison compareMetric(
            String key,
            String label,
            List<IndexedRow> rowsA,
            List<IndexedRow> rowsB,
            Function<IndexedRow, Double> extractor
    ) {
        List<Double> valsA = extractValues(rowsA, extractor);
        List<Double> valsB = extractValues(rowsB, extractor);
        int nA = valsA.size();
        int nB = valsB.size();

        Double meanA = round4(rawMean(valsA));
        Double meanB = round4(rawMean(valsB));
        Double medianA = round4(median(valsA));
        Double medianB = round4(median(valsB));
        Double medianDiff = (medianA != null && medianB != null) ? round4(medianA - medianB) : null;

        PairedResult paired = computePairedWilcoxon(rowsA, rowsB, extractor);

        if (nA < 3 || nB < 3) {
            return new MetricComparison(
                    key, label, "INSUFFICIENT_SAMPLE", nA, nB,
                    meanA, meanB, medianA, medianB, medianDiff,
                    null, null, null, null, null, null,
                    paired.pairedN(), paired.pairedMedianDiff(), paired.wilcoxonW(), paired.wilcoxonP()
            );
        }

        MannWhitneyResult mw = computeMannWhitney(valsA, valsB);
        double delta = computeCliffsDelta(valsA, valsB);
        Double hedgesG = computeHedgesG(valsA, valsB);

        return new MetricComparison(
                key, label, "OK", nA, nB,
                meanA, meanB, medianA, medianB, medianDiff,
                round4(mw.u()), round4(mw.z()), round4(mw.pTwoTailed()),
                round4(delta), cliffsMagnitude(delta), round4(hedgesG),
                paired.pairedN(), paired.pairedMedianDiff(), paired.wilcoxonW(), paired.wilcoxonP()
        );
    }

    static MannWhitneyResult computeMannWhitney(List<Double> a, List<Double> b) {
        int nA = a.size();
        int nB = b.size();
        int nTotal = nA + nB;
        List<RankedValue> combined = new ArrayList<>(nTotal);
        for (double v : a) combined.add(new RankedValue(v, true));
        for (double v : b) combined.add(new RankedValue(v, false));
        combined.sort(Comparator.comparingDouble(RankedValue::value));

        double rankSumA = 0.0;
        double tieCorrectionSum = 0.0;
        int i = 0;
        while (i < nTotal) {
            int j = i;
            while (j < nTotal && Math.abs(combined.get(j).value() - combined.get(i).value()) <= EPS) {
                j++;
            }
            int tieCount = j - i;
            double avgRank = (i + 1 + j) / 2.0;
            for (int k = i; k < j; k++) {
                if (combined.get(k).groupA()) {
                    rankSumA += avgRank;
                }
            }
            if (tieCount > 1) {
                tieCorrectionSum += (double) tieCount * tieCount * tieCount - tieCount;
            }
            i = j;
        }

        double uA = rankSumA - (nA * (nA + 1.0)) / 2.0;
        double uB = (double) nA * nB - uA;
        double u = Math.min(uA, uB);
        double mu = (double) nA * nB / 2.0;
        double varianceTerm = (nTotal + 1.0) - (tieCorrectionSum / ((double) nTotal * (nTotal - 1.0)));
        double variance = ((double) nA * nB / 12.0) * Math.max(0.0, varianceTerm);
        double sigma = Math.sqrt(variance);
        if (!Double.isFinite(sigma) || sigma <= EPS) {
            return new MannWhitneyResult(u, 0.0, 1.0);
        }
        double z = Math.max(0.0, Math.abs(u - mu) - 0.5) / sigma;
        double p = twoTailedNormalP(z);
        return new MannWhitneyResult(u, z, p);
    }

    static double computeCliffsDelta(List<Double> a, List<Double> b) {
        long greater = 0L;
        long lesser = 0L;
        for (double va : a) {
            for (double vb : b) {
                if (va > vb + EPS) {
                    greater++;
                } else if (va < vb - EPS) {
                    lesser++;
                }
            }
        }
        long denom = (long) a.size() * b.size();
        if (denom == 0L) {
            return 0.0;
        }
        double delta = (double) (greater - lesser) / denom;
        return Math.max(-1.0, Math.min(1.0, delta));
    }

    static String cliffsMagnitude(double delta) {
        double abs = Math.abs(delta);
        if (abs < 0.147) return "NEGLIGIBLE";
        if (abs < 0.33) return "SMALL";
        if (abs < 0.474) return "MEDIUM";
        return "LARGE";
    }

    static Double computeHedgesG(List<Double> a, List<Double> b) {
        int nA = a.size();
        int nB = b.size();
        int df = nA + nB - 2;
        if (df <= 0) {
            return null;
        }
        Double meanA = rawMean(a);
        Double meanB = rawMean(b);
        Double sdA = EvaluationStatistics.sampleStddev(a);
        Double sdB = EvaluationStatistics.sampleStddev(b);
        if (meanA == null || meanB == null || sdA == null || sdB == null) {
            return null;
        }
        double pooledVar = (((nA - 1.0) * sdA * sdA) + ((nB - 1.0) * sdB * sdB)) / df;
        double pooledSd = Math.sqrt(Math.max(0.0, pooledVar));
        if (!Double.isFinite(pooledSd) || pooledSd <= EPS) {
            return null;
        }
        double jDenom = 4.0 * (nA + nB) - 9.0;
        double j = jDenom > 0.0 ? (1.0 - 3.0 / jDenom) : 1.0;
        double g = j * ((meanA - meanB) / pooledSd);
        return safeFinite(g);
    }

    private static PairedResult computePairedWilcoxon(
            List<IndexedRow> rowsA,
            List<IndexedRow> rowsB,
            Function<IndexedRow, Double> extractor
    ) {
        Map<Long, List<Double>> userValsA = new LinkedHashMap<>();
        Map<Long, List<Double>> userValsB = new LinkedHashMap<>();
        for (IndexedRow ir : rowsA) {
            Double v = extractor.apply(ir);
            if (ir.row().userId() != null && isFinite(v)) {
                userValsA.computeIfAbsent(ir.row().userId(), k -> new ArrayList<>()).add(v);
            }
        }
        for (IndexedRow ir : rowsB) {
            Double v = extractor.apply(ir);
            if (ir.row().userId() != null && isFinite(v)) {
                userValsB.computeIfAbsent(ir.row().userId(), k -> new ArrayList<>()).add(v);
            }
        }

        List<Double> diffs = new ArrayList<>();
        for (Map.Entry<Long, List<Double>> entry : userValsA.entrySet()) {
            List<Double> vb = userValsB.get(entry.getKey());
            if (vb != null && !vb.isEmpty()) {
                Double ma = rawMean(entry.getValue());
                Double mb = rawMean(vb);
                if (ma != null && mb != null) {
                    diffs.add(ma - mb);
                }
            }
        }
        int pairedN = diffs.size();
        if (pairedN == 0) {
            return new PairedResult(0, null, null, null);
        }
        Collections.sort(diffs);
        Double pairedMedianDiff = round4(median(diffs));

        List<Double> nonZero = diffs.stream().filter(d -> Math.abs(d) > EPS).toList();
        int m = nonZero.size();
        if (m < 5) {
            return new PairedResult(pairedN, pairedMedianDiff, null, null);
        }

        List<AbsDiff> absDiffs = new ArrayList<>(m);
        for (double d : nonZero) {
            absDiffs.add(new AbsDiff(Math.abs(d), d > 0.0));
        }
        absDiffs.sort(Comparator.comparingDouble(AbsDiff::abs));

        double wPlus = 0.0;
        double wMinus = 0.0;
        double tieSum = 0.0;
        int i = 0;
        while (i < m) {
            int j = i;
            while (j < m && Math.abs(absDiffs.get(j).abs() - absDiffs.get(i).abs()) <= EPS) {
                j++;
            }
            int tieCount = j - i;
            double avgRank = (i + 1 + j) / 2.0;
            for (int k = i; k < j; k++) {
                if (absDiffs.get(k).positive()) {
                    wPlus += avgRank;
                } else {
                    wMinus += avgRank;
                }
            }
            if (tieCount > 1) {
                tieSum += (double) tieCount * tieCount * tieCount - tieCount;
            }
            i = j;
        }
        double w = Math.min(wPlus, wMinus);
        double mu = m * (m + 1.0) / 4.0;
        double variance = (m * (m + 1.0) * (2.0 * m + 1.0) - tieSum / 2.0) / 24.0;
        double sigma = Math.sqrt(Math.max(0.0, variance));
        if (!Double.isFinite(sigma) || sigma <= EPS) {
            return new PairedResult(pairedN, pairedMedianDiff, round4(w), 1.0);
        }
        double z = Math.max(0.0, Math.abs(w - mu) - 0.5) / sigma;
        double p = twoTailedNormalP(z);
        return new PairedResult(pairedN, pairedMedianDiff, round4(w), round4(p));
    }

    /**
     * Abramowitz–Stegun 7.1.26 高精度误差互补函数近似计算双尾正态 p 值（精度约 1.5e-7）。
     */
    static double twoTailedNormalP(double absZ) {
        if (!Double.isFinite(absZ) || absZ <= 0.0) {
            return 1.0;
        }
        double p = erfc(absZ / SQRT_2);
        return Math.max(0.0, Math.min(1.0, p));
    }

    private static double erfc(double x) {
        double z = Math.abs(x);
        double t = 1.0 / (1.0 + 0.3275911 * z);
        double poly = t * (0.254829592
                + t * (-0.284496736
                + t * (1.421413741
                + t * (-1.453152027
                + t * 1.061405429))));
        double approx = poly * Math.exp(-z * z);
        return x >= 0.0 ? approx : 2.0 - approx;
    }

    private static List<Double> extractValues(List<IndexedRow> rows, Function<IndexedRow, Double> extractor) {
        List<Double> out = new ArrayList<>();
        for (IndexedRow ir : rows) {
            Double v = extractor.apply(ir);
            if (isFinite(v)) {
                out.add(v);
            }
        }
        Collections.sort(out);
        return out;
    }

    private static Double rawMean(List<Double> values) {
        if (values == null || values.isEmpty()) return null;
        double sum = 0.0;
        for (double v : values) sum += v;
        return safeFinite(sum / values.size());
    }

    private static Double median(List<Double> sortedValues) {
        if (sortedValues == null || sortedValues.isEmpty()) return null;
        int n = sortedValues.size();
        double val = n % 2 == 1
                ? sortedValues.get(n / 2)
                : (sortedValues.get(n / 2 - 1) + sortedValues.get(n / 2)) / 2.0;
        return safeFinite(val);
    }

    private static boolean isFinite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private static Double safeFinite(Double value) {
        return (value == null || !Double.isFinite(value)) ? null : value;
    }

    private static Double round4(Double value) {
        if (value == null || !Double.isFinite(value)) {
            return null;
        }
        return Math.round(value * 10_000.0) / 10_000.0;
    }

    record MannWhitneyResult(double u, double z, double pTwoTailed) { }

    private record PairedResult(int pairedN, Double pairedMedianDiff, Double wilcoxonW, Double wilcoxonP) { }

    private record RankedValue(double value, boolean groupA) { }

    private record AbsDiff(double abs, boolean positive) { }
}
