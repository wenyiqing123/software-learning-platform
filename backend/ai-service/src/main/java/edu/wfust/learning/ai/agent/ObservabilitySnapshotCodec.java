package edu.wfust.learning.ai.agent;

import java.util.Arrays;
import java.util.Deque;

/**
 * 观测台指标窗口分位数、数值舍入与脱敏键归并辅助编解码器（从超长类 AgentObservabilityStore 无损抽离）。
 */
final class ObservabilitySnapshotCodec {

    private ObservabilitySnapshotCodec() {
    }

    static void appendBoundedSample(Deque<Long> target, long value, int maxLen) {
        target.addLast(Math.max(0L, value));
        while (target.size() > maxLen) {
            target.removeFirst();
        }
    }

    static long computeP95(Deque<Long> samples) {
        if (samples == null || samples.isEmpty()) {
            return 0L;
        }
        long[] sorted = new long[samples.size()];
        int i = 0;
        for (Long v : samples) {
            sorted[i++] = v == null ? 0L : v;
        }
        Arrays.sort(sorted);
        int idx = Math.max(0, Math.min(sorted.length - 1, (int) Math.ceil(0.95 * sorted.length) - 1));
        return sorted[idx];
    }

    static double roundOneDecimal(double val) {
        return Double.isFinite(val) ? Math.round(val * 10.0) / 10.0 : 0.0;
    }

    static double roundFourDecimals(double val) {
        return Double.isFinite(val) ? Math.round(val * 10_000.0) / 10_000.0 : 0.0;
    }

    static double finiteOrZero(Double val) {
        return (val == null || !Double.isFinite(val)) ? 0.0 : val;
    }
}
