package edu.wfust.learning.common.pedagogy;

/**
 * 纯 JDK 21 学习判断（Judgment of Learning, JOL）元认知校准评估器。
 * 依据 Fan & Gašević et al. (BJET 2025) 与认知校准理论，量化学习者主观把握度与脱辅客观微测表现之间的偏差，
 * 识别“流畅性错觉（Illusion of Competence）”并触发后续补链追问。
 */
public final class MetacognitiveCalibrationEvaluator {

    private static final double HIGH_CONFIDENCE_THRESHOLD = 0.75;

    private MetacognitiveCalibrationEvaluator() {
    }

    public enum CalibrationQuadrant {
        CALIBRATED_MASTERY("元认知校准精准 · 已扎实掌握"),
        UNDERCONFIDENT_MASTERY("低估自身掌握 · 实际理解准确"),
        ILLUSION_OF_COMPETENCE("流畅性错觉预警 · 高自信但关系混淆"),
        CALIBRATED_GAP("盲区识别准确 · 已排入重点补链");

        private final String label;

        CalibrationQuadrant(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    public record CalibrationResult(
            CalibrationQuadrant quadrant,
            String quadrantLabel,
            double confidence,
            double signedBias,
            double absoluteError,
            double brierScore,
            String feedbackMessage,
            boolean shouldQueueRemediation
    ) {
    }

    public static CalibrationResult evaluate(
            int confidencePercent,
            boolean correct,
            String subject,
            String predicate,
            String object
    ) {
        int clampedPct = Math.max(0, Math.min(100, confidencePercent));
        double confidence = round4(clampedPct / 100.0);
        double outcome = correct ? 1.0 : 0.0;
        double diff = confidence - outcome;
        double signedBias = round4(diff);
        double absoluteError = round4(Math.abs(diff));
        double brierScore = round4(diff * diff);

        boolean highConfidence = confidence >= HIGH_CONFIDENCE_THRESHOLD;
        CalibrationQuadrant quadrant;
        if (correct) {
            quadrant = highConfidence
                    ? CalibrationQuadrant.CALIBRATED_MASTERY
                    : CalibrationQuadrant.UNDERCONFIDENT_MASTERY;
        } else {
            quadrant = highConfidence
                    ? CalibrationQuadrant.ILLUSION_OF_COMPETENCE
                    : CalibrationQuadrant.CALIBRATED_GAP;
        }

        String tripleText = formatTripleBrief(subject, predicate, object);
        String feedback = buildFeedback(quadrant, clampedPct, tripleText);
        return new CalibrationResult(
                quadrant,
                quadrant.label(),
                confidence,
                signedBias,
                absoluteError,
                brierScore,
                feedback,
                !correct
        );
    }

    private static String formatTripleBrief(String subject, String predicate, String object) {
        String s = subject == null ? "" : subject.strip();
        String p = predicate == null ? "" : predicate.strip();
        String o = object == null ? "" : object.strip();
        if (s.isEmpty() || o.isEmpty()) {
            return "当前核心概念联系";
        }
        return p.isEmpty()
                ? "「" + s + " ↔ " + o + "」"
                : "「" + s + " — " + p + " → " + o + "」";
    }

    private static String buildFeedback(CalibrationQuadrant quadrant, int pct, String tripleText) {
        return switch (quadrant) {
            case CALIBRATED_MASTERY ->
                    "你在脱辅状态下准确辨析了" + tripleText + "（自评把握 " + pct + "%），主观判断与真实掌握高度一致。";
            case UNDERCONFIDENT_MASTERY ->
                    "虽然你自评把握仅 " + pct + "%，但脱辅测试中准确掌握了" + tripleText + "，可适当增强自信并推进下一概念。";
            case ILLUSION_OF_COMPETENCE ->
                    "自评把握达 " + pct + "%，但脱辅辨析在" + tripleText + "出现偏差——阅读 AI 顺畅解释易产生“看懂即会”错觉，已将该联系排入后续重点巩固。";
            case CALIBRATED_GAP ->
                    "你准确预判了对" + tripleText + "尚不笃定（自评 " + pct + "%），系统已记录该知识联系供后续针对性补齐。";
        };
    }

    private static double round4(double value) {
        if (!Double.isFinite(value)) {
            return 0.0;
        }
        return Math.round(value * 10000.0) / 10000.0;
    }
}
