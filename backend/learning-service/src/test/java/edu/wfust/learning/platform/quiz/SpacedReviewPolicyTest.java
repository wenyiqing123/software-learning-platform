package edu.wfust.learning.platform.quiz;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SpacedReviewPolicyTest {
    private final SpacedReviewPolicy policy = new SpacedReviewPolicy();

    @Test void schedulesTransparentIntervalsForCorrectAnswers() {
        assertThat(policy.nextIntervalMinutes(0, true)).isEqualTo(10);
        assertThat(policy.nextIntervalMinutes(1, true)).isEqualTo(1_440);
        assertThat(policy.nextIntervalMinutes(2, true)).isEqualTo(4_320);
        assertThat(policy.nextIntervalMinutes(3, true)).isEqualTo(10_080);
    }

    @Test void wrongAnswersCannotClaimGoodOrEasyRecall() {
        assertThat(policy.nextIntervalMinutes(0, false)).isEqualTo(10);
        assertThat(policy.nextIntervalMinutes(1, false)).isEqualTo(10);
        assertThat(policy.nextIntervalMinutes(2, false)).isEqualTo(10);
        assertThat(policy.nextIntervalMinutes(3, false)).isEqualTo(10);
    }

    @Test void rejectsGradesOutsideTheDefinedScale() {
        assertThatThrownBy(() -> policy.nextIntervalMinutes(-1, true)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> policy.nextIntervalMinutes(4, true)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void dsrGrowsStabilityBeyondSevenDaysAndRetainsPartialStabilityOnLapse() {
        var cold = policy.scheduleDsr(3, true, 0, 0, 0, 0.0);
        assertThat(cold.intervalMinutes()).isEqualTo(10_080);
        assertThat(cold.stabilityDays()).isEqualTo(7.0);
        assertThat(cold.lapsed()).isFalse();

        // 连续复习成功：间隔显著突破 7 天静态上限，且接近遗忘阈值时 R≈0.90
        var second = policy.scheduleDsr(3, true, 10_080, 1, 0, 7.0);
        assertThat(second.intervalMinutes()).isGreaterThan(10_080);
        assertThat(second.retrievability()).isBetween(0.88, 0.92);
        assertThat(second.lapsed()).isFalse();

        // 遗忘触发 10 分钟立即重学，但保留衰减后的历史稳定性（非归零）
        var lapsed = policy.scheduleDsr(0, true, 20_160, 2, 1, 14.0);
        assertThat(lapsed.intervalMinutes()).isEqualTo(10);
        assertThat(lapsed.stabilityDays()).isGreaterThan(0.5);
        assertThat(lapsed.lapsed()).isTrue();

        assertThat(policy.retrievability(14.0, 14.0)).isCloseTo(0.90, org.assertj.core.data.Offset.offset(0.01));
    }
}
