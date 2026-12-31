package edu.wfust.learning.common.pedagogy;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class InteractiveDebugLabEvaluatorTest {

    @Test
    void listsSixDeterministicCasesAndGuidesBreakpointInspection() {
        var cases = InteractiveDebugLabEvaluator.listCases();
        assertThat(cases).hasSize(6);

        var missed = InteractiveDebugLabEvaluator.inspectBreakpoints("DBG-01", List.of(9));
        assertThat(missed.hitFaultWindow()).isFalse();

        var hit = InteractiveDebugLabEvaluator.inspectBreakpoints("DBG-01", List.of(3, 4));
        assertThat(hit.hitFaultWindow()).isTrue();
        assertThat(hit.observations()).hasSize(2);
    }

    @Test
    void verifiesLineAndFixOptionAccuratelyAndRejectsUnknownCase() {
        var ok = InteractiveDebugLabEvaluator.verify("DBG-01", 3, "OPT-A", List.of(3));
        assertThat(ok.passed()).isTrue();
        assertThat(ok.score()).isEqualTo(100);

        var wrong = InteractiveDebugLabEvaluator.verify("DBG-01", 9, "OPT-B", List.of(9));
        assertThat(wrong.passed()).isFalse();
        assertThat(wrong.score()).isLessThan(50);

        assertThatThrownBy(() -> InteractiveDebugLabEvaluator.inspectBreakpoints("DBG-99", List.of(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
