package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.BlackBoxTestLabEvaluator.TestCaseSubmission;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BlackBoxTestLabEvaluatorTest {

    @Test
    void listsSixClassicSpecsWithoutLeakingHiddenTargets() {
        var cases = BlackBoxTestLabEvaluator.listPublicCases();
        assertThat(cases).hasSize(6);
        assertThat(cases).allMatch(c -> c.validPartitionCount() >= 1 && c.invalidPartitionCount() >= 2 && c.boundaryTargetCount() >= 5);
    }

    @Test
    void scoresFullCoverageAndDetectsRedundantInputs() {
        var good = BlackBoxTestLabEvaluator.evaluate("exam-grade-tier", List.of(
                new TestCaseSubmission("-1", "非法"),
                new TestCaseSubmission("0", "不及格下界"),
                new TestCaseSubmission("59", "不及格上界"),
                new TestCaseSubmission("60", "及格下界"),
                new TestCaseSubmission("85", "良好"),
                new TestCaseSubmission("90", "优秀"),
                new TestCaseSubmission("100", "满分上界"),
                new TestCaseSubmission("101", "超分非法"),
                new TestCaseSubmission("85.5", "非整数")
        ));
        assertThat(good.passed()).isTrue();
        assertThat(good.validEpCoverage()).isEqualTo(1.0);
        assertThat(good.invalidEpCoverage()).isEqualTo(1.0);
        assertThat(good.bvaCoverage()).isEqualTo(1.0);
        assertThat(good.score()).isGreaterThanOrEqualTo(90);

        var dup = BlackBoxTestLabEvaluator.evaluate("exam-grade-tier", List.of(
                new TestCaseSubmission("85", ""),
                new TestCaseSubmission("85", ""),
                new TestCaseSubmission("82", "")
        ));
        assertThat(dup.passed()).isFalse();
        assertThat(dup.redundantCaseCount()).isGreaterThanOrEqualTo(2);
    }

    @Test
    void rejectsUnknownSpecId() {
        assertThatThrownBy(() -> BlackBoxTestLabEvaluator.evaluate("missing-spec", List.of()))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
