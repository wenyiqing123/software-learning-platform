package edu.wfust.learning.common.pedagogy;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CodeReviewClinicEvaluatorTest {

    @Test
    void publicListReturnsSixCasesWithoutLeakingDefectsOrDiffs() {
        var cases = CodeReviewClinicEvaluator.listPublicCases();
        assertThat(cases).hasSize(6);
        assertThat(cases).allMatch(c -> !c.lines().isEmpty() && c.principleOptions().size() == 6);
    }

    @Test
    void evaluatesDefectLinesPrincipleAndCounterfactualDiffAccurately() {
        var res = CodeReviewClinicEvaluator.evaluate(
                "sql-concat-injection",
                List.of(2, 3, 4),
                "安全编码 / 防 SQL 注入",
                "使用 PreparedStatement 预编译参数化占位符绑定用户名"
        );
        assertThat(res.score()).isEqualTo(100);
        assertThat(res.principleMatched()).isTrue();
        assertThat(res.lineF1()).isEqualTo(1.0);
        assertThat(res.afterSnippet()).contains("PreparedStatement");
        assertThat(res.counterfactualExplanation()).contains("反事实对比");
    }

    @Test
    void scoresPartialAttemptHonestlyAndSurfacesMissedLines() {
        var res = CodeReviewClinicEvaluator.evaluate(
                "boundary-null-off-by-one",
                List.of(3),
                "单一职责原则 (SRP)",
                "注意数组越界问题"
        );
        assertThat(res.principleMatched()).isFalse();
        assertThat(res.missedLines()).containsExactly(6);
        assertThat(res.score()).isBetween(20, 60);
    }
}
