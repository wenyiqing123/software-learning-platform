package edu.wfust.learning.platform.evaluation;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

public final class EvaluationStatistics {
    private static final double EPS = 1e-12;
    private static final double SQRT_2 = Math.sqrt(2.0);

    private EvaluationStatistics() { }

    public record Row(
            Long userId,
            String conditionKey,
            String taskKey,
            String taskOrder,
            Integer elapsedSeconds,
            Integer effort,
            Double preScore,
            Double postScore,
            Double delayedScore,
            Integer iclScore,
            Integer eclScore,
            Integer gclScore
    ) {
        /** 兼容既有 9 参调用与历史单测 */
        public Row(Long userId, String conditionKey, String taskKey, String taskOrder,
                   Integer elapsedSeconds, Integer effort, Double preScore, Double postScore, Double delayedScore) {
            this(userId, conditionKey, taskKey, taskOrder, elapsedSeconds, effort, preScore, postScore, delayedScore,
                    null, null, null);
        }
    }

    public record EfficiencyPoint(
            Double zPerformance,
            Double zEffort,
            Double instructionalEfficiency,
            Double germaneLoadRatio
    ) { }

    public record Summary(
            String conditionKey,
            int sampleCount,
            Double meanPreScore,
            Double medianPreScore,
            Double stddevPreScore,
            Double iqrPreScore,
            Double meanPostScore,
            Double medianPostScore,
            Double stddevPostScore,
            Double iqrPostScore,
            Double meanDelayedScore,
            Double medianDelayedScore,
            Double stddevDelayedScore,
            Double iqrDelayedScore,
            Double meanGain,
            Double meanEffort,
            Double medianEffort,
            Double stddevEffort,
            Double iqrEffort,
            Double meanElapsedSeconds,
            Double medianElapsedSeconds,
            Double stddevElapsedSeconds,
            Double iqrElapsedSeconds,
            Double meanInstructionalEfficiency,
            Double medianInstructionalEfficiency,
            Double meanZPerformance,
            Double meanZEffort,
            Double meanGermaneLoadRatio,
            Integer orderABCount,
            Integer orderBACount,
            String orderBalanceStatus
    ) {
        /** 兼容既有 23 参构造器 */
        public Summary(String conditionKey, int sampleCount, Double meanPreScore, Double medianPreScore, Double stddevPreScore, Double iqrPreScore,
                       Double meanPostScore, Double medianPostScore, Double stddevPostScore, Double iqrPostScore,
                       Double meanDelayedScore, Double medianDelayedScore, Double stddevDelayedScore, Double iqrDelayedScore,
                       Double meanGain, Double meanEffort, Double medianEffort, Double stddevEffort, Double iqrEffort,
                       Double meanElapsedSeconds, Double medianElapsedSeconds, Double stddevElapsedSeconds, Double iqrElapsedSeconds) {
            this(conditionKey, sampleCount, meanPreScore, medianPreScore, stddevPreScore, iqrPreScore,
                    meanPostScore, medianPostScore, stddevPostScore, iqrPostScore,
                    meanDelayedScore, medianDelayedScore, stddevDelayedScore, iqrDelayedScore,
                    meanGain, meanEffort, medianEffort, stddevEffort, iqrEffort,
                    meanElapsedSeconds, medianElapsedSeconds, stddevElapsedSeconds, iqrElapsedSeconds,
                    null, null, null, null, null, 0, 0, "UNASSIGNED");
        }
    }

    /**
     * 在全体合并有效行上计算 Paas & Van Merriënboer (1993) 相对教学效率 E = (Z_P - Z_M) / sqrt(2)
     * 以及三维关联认知负荷结构比 R_GCL = GCL / (ICL + ECL + GCL)。
     * 严格防御 N < 2 或标准差为 0，绝不返回 NaN / Infinity。
     */
    public static List<EfficiencyPoint> computeEfficiencyPoints(List<Row> pooledRows) {
        if (pooledRows == null || pooledRows.isEmpty()) {
            return List.of();
        }
        List<Double> validPost = new ArrayList<>();
        List<Double> validEffort = new ArrayList<>();
        for (Row row : pooledRows) {
            if (row != null && isFinite(row.postScore()) && row.effort() != null) {
                validPost.add(row.postScore());
                validEffort.add(row.effort().doubleValue());
            }
        }
        Double meanP = null;
        Double sdP = null;
        Double meanM = null;
        Double sdM = null;
        if (validPost.size() >= 2) {
            meanP = rawMean(validPost);
            sdP = sampleStddev(validPost);
            meanM = rawMean(validEffort);
            sdM = sampleStddev(validEffort);
        }
        boolean canStandardize = meanP != null && meanM != null
                && sdP != null && sdM != null
                && sdP > EPS && sdM > EPS;

        List<EfficiencyPoint> points = new ArrayList<>(pooledRows.size());
        for (Row row : pooledRows) {
            Double zP = null;
            Double zM = null;
            Double eff = null;
            if (canStandardize && row != null && isFinite(row.postScore()) && row.effort() != null) {
                double zpRaw = (row.postScore() - meanP) / sdP;
                double zmRaw = (row.effort().doubleValue() - meanM) / sdM;
                double eRaw = (zpRaw - zmRaw) / SQRT_2;
                zP = round4(zpRaw);
                zM = round4(zmRaw);
                eff = round4(eRaw);
            }
            Double rGcl = null;
            if (row != null && row.iclScore() != null && row.eclScore() != null && row.gclScore() != null) {
                int total = row.iclScore() + row.eclScore() + row.gclScore();
                if (total > 0) {
                    rGcl = round4((double) row.gclScore() / total);
                }
            }
            points.add(new EfficiencyPoint(zP, zM, eff, rGcl));
        }
        return points;
    }

    public static Summary summarize(String conditionKey, List<Row> pooledRows) {
        List<Row> safeRows = pooledRows == null ? List.of() : pooledRows;
        List<EfficiencyPoint> points = computeEfficiencyPoints(safeRows);

        List<Row> filtered = new ArrayList<>();
        List<Double> effValues = new ArrayList<>();
        List<Double> zPValues = new ArrayList<>();
        List<Double> zMValues = new ArrayList<>();
        List<Double> rGclValues = new ArrayList<>();
        int orderAB = 0;
        int orderBA = 0;

        for (int i = 0; i < safeRows.size(); i++) {
            Row row = safeRows.get(i);
            if (conditionKey != null && !conditionKey.equals(row.conditionKey())) {
                continue;
            }
            filtered.add(row);
            EfficiencyPoint pt = points.get(i);
            if (isFinite(pt.instructionalEfficiency())) {
                effValues.add(pt.instructionalEfficiency());
            }
            if (isFinite(pt.zPerformance())) {
                zPValues.add(pt.zPerformance());
            }
            if (isFinite(pt.zEffort())) {
                zMValues.add(pt.zEffort());
            }
            if (isFinite(pt.germaneLoadRatio())) {
                rGclValues.add(pt.germaneLoadRatio());
            }
            int orderKind = classifyOrder(row.taskOrder());
            if (orderKind == 1) {
                orderAB++;
            } else if (orderKind == 2) {
                orderBA++;
            }
        }
        Collections.sort(effValues);

        var pre = values(filtered, Row::preScore);
        var post = values(filtered, Row::postScore);
        var delayed = values(filtered, Row::delayedScore);
        var effort = values(filtered, row -> row.effort() == null ? null : row.effort().doubleValue());
        var elapsed = values(filtered, row -> row.elapsedSeconds() == null ? null : row.elapsedSeconds().doubleValue());
        Double gain = mean(filtered.stream()
                .filter(row -> isFinite(row.preScore()) && isFinite(row.postScore()))
                .map(row -> row.postScore() - row.preScore())
                .toList());

        return new Summary(
                conditionKey,
                filtered.size(),
                mean(pre), median(pre), stddev(pre), iqr(pre),
                mean(post), median(post), stddev(post), iqr(post),
                mean(delayed), median(delayed), stddev(delayed), iqr(delayed),
                gain,
                mean(effort), median(effort), stddev(effort), iqr(effort),
                mean(elapsed), median(elapsed), stddev(elapsed), iqr(elapsed),
                mean4(effValues), median4(effValues), mean4(zPValues), mean4(zMValues), mean4(rGclValues),
                orderAB, orderBA, resolveOrderBalanceStatus(orderAB, orderBA)
        );
    }

    static int classifyOrder(String taskOrder) {
        if (taskOrder == null || taskOrder.isBlank()) {
            return 0;
        }
        String norm = taskOrder.replace("->", "→").replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        if (norm.contains("A→B")) {
            return 1;
        }
        if (norm.contains("B→A")) {
            return 2;
        }
        return 0;
    }

    public static String resolveOrderBalanceStatus(int orderAB, int orderBA) {
        int total = orderAB + orderBA;
        if (total == 0) {
            return "UNASSIGNED";
        }
        if (orderAB >= 1 && orderBA >= 1 && (Math.abs(orderAB - orderBA) / (double) total) <= 0.25) {
            return "BALANCED";
        }
        return "IMBALANCED";
    }

    public static String participantCode(long userId) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(Long.toString(userId).getBytes(StandardCharsets.UTF_8));
            return "P-" + HexFormat.of().formatHex(digest).substring(0, 10).toUpperCase(Locale.ROOT);
        } catch (Exception exception) { throw new IllegalStateException("无法生成匿名参与者编号", exception); }
    }

    static Double sampleStddev(List<Double> values) {
        if (values == null || values.size() < 2) {
            return null;
        }
        Double mean = rawMean(values);
        if (mean == null) {
            return null;
        }
        double sumSq = 0.0;
        for (double v : values) {
            double diff = v - mean;
            sumSq += diff * diff;
        }
        double variance = sumSq / (values.size() - 1);
        if (!Double.isFinite(variance) || variance < 0.0) {
            return null;
        }
        return Math.sqrt(variance);
    }

    private static Double rawMean(List<Double> values) {
        if (values == null || values.isEmpty()) {
            return null;
        }
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double m = sum / values.size();
        return Double.isFinite(m) ? m : null;
    }

    private static boolean isFinite(Double value) {
        return value != null && Double.isFinite(value);
    }

    private static List<Double> values(List<Row> rows, java.util.function.Function<Row, Double> getter) {
        return rows.stream().map(getter).filter(EvaluationStatistics::isFinite).sorted().toList();
    }

    private static Double mean(List<Double> values) {
        return values.isEmpty() ? null : round(values.stream().mapToDouble(Double::doubleValue).average().orElse(0));
    }

    private static Double mean4(List<Double> values) {
        return values.isEmpty() ? null : round4(values.stream().mapToDouble(Double::doubleValue).average().orElse(0));
    }

    private static Double median(List<Double> values) {
        if (values.isEmpty()) return null;
        int n = values.size();
        return round(n % 2 == 1 ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2);
    }

    private static Double median4(List<Double> values) {
        if (values.isEmpty()) return null;
        int n = values.size();
        return round4(n % 2 == 1 ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2);
    }

    private static Double stddev(List<Double> values) {
        if (values.isEmpty()) return null;
        double mean = values.stream().mapToDouble(Double::doubleValue).average().orElse(0);
        return round(Math.sqrt(values.stream().mapToDouble(value -> Math.pow(value - mean, 2)).average().orElse(0)));
    }

    private static Double iqr(List<Double> values) {
        if (values.isEmpty()) return null;
        return round(percentile(values, .75) - percentile(values, .25));
    }

    private static double percentile(List<Double> values, double p) {
        if (values.size() == 1) return values.getFirst();
        double index = (values.size() - 1) * p;
        int lower = (int) Math.floor(index), upper = (int) Math.ceil(index);
        if (lower == upper) return values.get(lower);
        return values.get(lower) + (values.get(upper) - values.get(lower)) * (index - lower);
    }

    private static Double round(double value) {
        return Double.isFinite(value) ? Math.round(value * 100.0) / 100.0 : null;
    }

    private static Double round4(double value) {
        return Double.isFinite(value) ? Math.round(value * 10_000.0) / 10_000.0 : null;
    }
}
