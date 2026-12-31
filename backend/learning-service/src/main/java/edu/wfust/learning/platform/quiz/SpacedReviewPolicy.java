package edu.wfust.learning.platform.quiz;

/**
 * 确定性 FSRS-DSR（难度 Difficulty / 稳定性 Stability / 可提取性 Retrievability）间隔重复调度策略。
 * <p>
 * 零外部依赖、完全可解释：
 * <ul>
 *   <li>冷启动（首次复习或无历史间隔）沿用直观先验：0=10 分钟，1=1 天，2=3 天，3=7 天。</li>
 *   <li>后续复习采用幂律遗忘曲线 {@code R(t, S) = (1 + F * t / S)^(-C)}（{@code F = 19/81, C = 0.5}，使 {@code R(S, S) = 0.90}）计算当前可提取性，
 *       结合题目难度与回忆质量动态拉伸稳定性 {@code S}，上限 180 天；</li>
 *   <li>答错或评分 0（忘记）立即安排 10 分钟重学步，同时以衰减因子保留部分历史稳定性估值（避免信息完全归零）。</li>
 * </ul>
 */
public final class SpacedReviewPolicy {
    private static final int[] INTERVAL_MINUTES = {10, 1_440, 4_320, 10_080};
    private static final int MINUTES_PER_DAY = 1_440;
    private static final int MAX_INTERVAL_MINUTES = 180 * MINUTES_PER_DAY;
    private static final double FSRS_FACTOR = 19.0 / 81.0;
    private static final double FSRS_DECAY = -0.5;
    private static final double DEFAULT_DIFFICULTY = 5.0;

    public int nextIntervalMinutes(int recallRating, boolean objectivelyCorrect) {
        if (recallRating < 0 || recallRating >= INTERVAL_MINUTES.length) {
            throw new IllegalArgumentException("回忆评分必须在 0 到 3 之间");
        }
        if (!objectivelyCorrect) return INTERVAL_MINUTES[0];
        return INTERVAL_MINUTES[recallRating];
    }

    /**
     * 基于 FSRS-DSR 幂律遗忘模型计算下一次复习间隔及记忆状态快照。
     */
    public DsrSchedule scheduleDsr(
            int recallRating,
            boolean objectivelyCorrect,
            int previousIntervalMinutes,
            int reviewCount,
            int wrongCount,
            double elapsedDays
    ) {
        if (recallRating < 0 || recallRating >= INTERVAL_MINUTES.length) {
            throw new IllegalArgumentException("回忆评分必须在 0 到 3 之间");
        }
        double priorStabilityDays = previousIntervalMinutes > 0
                ? Math.max(0.25, previousIntervalMinutes / (double) MINUTES_PER_DAY)
                : 0.0;
        double safeElapsedDays = Math.max(0.0, Double.isFinite(elapsedDays) ? elapsedDays : 0.0);
        double difficulty = clamp(
                DEFAULT_DIFFICULTY + Math.min(3.0, Math.max(0, wrongCount) * 0.55) - (recallRating - 1.5) * 0.65,
                1.0,
                10.0
        );

        // 冷启动或初次复习：返回先验间隔与初始稳定性
        if (reviewCount <= 0 || priorStabilityDays <= 0.0) {
            int coldMinutes = nextIntervalMinutes(recallRating, objectivelyCorrect);
            double coldStability = Math.max(0.1, coldMinutes / (double) MINUTES_PER_DAY);
            return new DsrSchedule(coldMinutes, round2(coldStability), round2(difficulty), 1.0, !objectivelyCorrect || recallRating == 0);
        }

        double retrievability = retrievability(safeElapsedDays, priorStabilityDays);
        if (!objectivelyCorrect || recallRating == 0) {
            double lapsedStability = Math.max(0.25, priorStabilityDays * 0.25);
            return new DsrSchedule(INTERVAL_MINUTES[0], round2(lapsedStability), round2(clamp(difficulty + 0.8, 1.0, 10.0)), round2(retrievability), true);
        }

        double ratingFactor = switch (recallRating) {
            case 1 -> 0.85;
            case 2 -> 1.15;
            default -> 1.45;
        };
        // 难度越低、复习越接近遗忘阈值（1 - R 越大），本次回忆带来的稳定性增益越强
        double difficultyBonus = 0.65 + (11.0 - difficulty) * 0.095;
        double retrievabilityBonus = 1.0 + 0.85 * Math.pow(1.0 - retrievability, 0.7);
        double nextStabilityDays = priorStabilityDays * Math.max(1.12, ratingFactor * difficultyBonus * retrievabilityBonus);
        int nextMinutes = (int) Math.min(MAX_INTERVAL_MINUTES, Math.max(INTERVAL_MINUTES[1], Math.round(nextStabilityDays * MINUTES_PER_DAY)));
        double clampedStabilityDays = Math.min(180.0, nextMinutes / (double) MINUTES_PER_DAY);
        return new DsrSchedule(nextMinutes, round2(clampedStabilityDays), round2(difficulty), round2(retrievability), false);
    }

    /**
     * FSRS 幂律可提取性估值：当 elapsedDays == stabilityDays 时精确等于 0.90。
     */
    public double retrievability(double elapsedDays, double stabilityDays) {
        if (stabilityDays <= 0.0) return 0.0;
        double t = Math.max(0.0, elapsedDays);
        return clamp(Math.pow(1.0 + FSRS_FACTOR * (t / stabilityDays), FSRS_DECAY), 0.0, 1.0);
    }

    private static double clamp(double value, double min, double max) {
        if (!Double.isFinite(value)) return min;
        return Math.max(min, Math.min(max, value));
    }

    private static double round2(double value) {
        return Math.round(value * 100.0) / 100.0;
    }

    /**
     * DSR 调度计算结果。
     */
    public record DsrSchedule(
            int intervalMinutes,
            double stabilityDays,
            double difficulty,
            double retrievability,
            boolean lapsed
    ) { }
}
