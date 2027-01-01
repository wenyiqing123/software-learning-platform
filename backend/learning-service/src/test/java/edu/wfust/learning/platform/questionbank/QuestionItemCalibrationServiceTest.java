package edu.wfust.learning.platform.questionbank;

import edu.wfust.learning.platform.mapper.QuestionCalibrationMapper;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class QuestionItemCalibrationServiceTest {

    @Test
    void computesEmpiricalPassRatePointBiserialAndHealthyStatusWithoutNaN() {
        QuestionCalibrationMapper mapper = mock(QuestionCalibrationMapper.class);
        when(mapper.findQuestions(1L)).thenReturn(List.of(
                new QuestionCalibrationMapper.QuestionRow(10L, 1L, "核心题", 3, "需求分析"),
                new QuestionCalibrationMapper.QuestionRow(11L, 1L, "全对常量题", 2, "等价类"),
                new QuestionCalibrationMapper.QuestionRow(12L, 1L, "低样本题", 4, "边界值")
        ));
        // 6 个学生：高能力者答对题 10 和辅助题 99，低能力者答错
        when(mapper.findRecentAttempts(1L)).thenReturn(List.of(
                new QuestionCalibrationMapper.AttemptRow(10L, 1L, true),
                new QuestionCalibrationMapper.AttemptRow(99L, 1L, true),
                new QuestionCalibrationMapper.AttemptRow(10L, 2L, true),
                new QuestionCalibrationMapper.AttemptRow(99L, 2L, true),
                new QuestionCalibrationMapper.AttemptRow(10L, 3L, true),
                new QuestionCalibrationMapper.AttemptRow(99L, 3L, true),
                new QuestionCalibrationMapper.AttemptRow(10L, 4L, false),
                new QuestionCalibrationMapper.AttemptRow(99L, 4L, false),
                new QuestionCalibrationMapper.AttemptRow(10L, 5L, false),
                new QuestionCalibrationMapper.AttemptRow(99L, 5L, false),
                new QuestionCalibrationMapper.AttemptRow(10L, 6L, false),
                new QuestionCalibrationMapper.AttemptRow(99L, 6L, false),
                // 题目 11：全对零方差
                new QuestionCalibrationMapper.AttemptRow(11L, 1L, true),
                new QuestionCalibrationMapper.AttemptRow(11L, 2L, true),
                new QuestionCalibrationMapper.AttemptRow(11L, 3L, true),
                new QuestionCalibrationMapper.AttemptRow(11L, 4L, true),
                new QuestionCalibrationMapper.AttemptRow(11L, 5L, true),
                // 题目 12：仅 2 个样本
                new QuestionCalibrationMapper.AttemptRow(12L, 1L, false),
                new QuestionCalibrationMapper.AttemptRow(12L, 2L, true)
        ));

        QuestionItemCalibrationService service = new QuestionItemCalibrationService(mapper);
        var items = service.calibrate(1L);

        assertThat(items).hasSize(3);
        var q10 = items.get(0);
        assertThat(q10.sampleSize()).isEqualTo(6);
        assertThat(q10.empiricalPassRate()).isEqualTo(0.5);
        assertThat(q10.pointBiserial()).isGreaterThan(0.5);
        assertThat(Double.isFinite(q10.pointBiserial())).isTrue();
        assertThat(q10.calibratedDifficulty()).isEqualTo(3);
        assertThat(q10.status()).isEqualTo("HEALTHY");

        var q11 = items.get(1);
        assertThat(q11.pointBiserial()).isZero();
        assertThat(Double.isNaN(q11.pointBiserial())).isFalse();
        assertThat(q11.status()).isEqualTo("REVIEW_REQUIRED");

        var q12 = items.get(2);
        assertThat(q12.status()).isEqualTo("LOW_SAMPLE");
        assertThat(service.loadCalibrationMap(1L)).containsKeys(10L, 11L).doesNotContainKey(12L);
    }

    @Test
    void applyCalibratedDifficultyRejectsLowSampleAndUpdatesQualifiedItem() {
        QuestionCalibrationMapper mapper = mock(QuestionCalibrationMapper.class);
        when(mapper.findQuestions(null)).thenReturn(List.of(
                new QuestionCalibrationMapper.QuestionRow(20L, 1L, "过易题", 4, "测试"),
                new QuestionCalibrationMapper.QuestionRow(21L, 1L, "新题", 3, "测试")
        ));
        when(mapper.findRecentAttempts(null)).thenReturn(List.of(
                new QuestionCalibrationMapper.AttemptRow(20L, 1L, true),
                new QuestionCalibrationMapper.AttemptRow(20L, 2L, true),
                new QuestionCalibrationMapper.AttemptRow(20L, 3L, true),
                new QuestionCalibrationMapper.AttemptRow(20L, 4L, true),
                new QuestionCalibrationMapper.AttemptRow(20L, 5L, true),
                new QuestionCalibrationMapper.AttemptRow(21L, 1L, true)
        ));

        QuestionItemCalibrationService service = new QuestionItemCalibrationService(mapper);
        var updated = service.applyCalibratedDifficulty(20L);
        assertThat(updated.currentDifficulty()).isEqualTo(1);
        verify(mapper).updateDifficulty(20L, 1);

        assertThatThrownBy(() -> service.applyCalibratedDifficulty(21L))
                .isInstanceOf(ResponseStatusException.class);
    }
}
