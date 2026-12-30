package edu.wfust.learning.common.pedagogy;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SrsAmbiguityClinicEvaluatorTest {

    @Test
    void listsSixCasesWithIeeeTagOptions() {
        var cases = SrsAmbiguityClinicEvaluator.listPublicCases();
        assertThat(cases).hasSize(6);
        assertThat(cases).allMatch(c -> c.tagOptions().size() == 6);
    }

    @Test
    void passesQuantifiedTestableRewriteAndFlagsVagueLeftovers() {
        var pass = SrsAmbiguityClinicEvaluator.evaluate(
                "login-fast-response",
                List.of("VAGUE_ADJECTIVE", "UNQUANTIFIED_NFR", "MISSING_EXCEPTION"),
                "当 500 并发用户登录时，P95 响应时间应 <= 1.5s；若密码连续错误 5 次则锁定 15 分钟并返回 HTTP 429。"
        );
        assertThat(pass.passed()).isTrue();
        assertThat(pass.tagF1()).isEqualTo(1.0);
        assertThat(pass.quantifiedMetricsFound()).isGreaterThanOrEqualTo(2);
        assertThat(pass.hasTestableCondition()).isTrue();
        assertThat(pass.remainingVagueTerms()).isEmpty();

        var fail = SrsAmbiguityClinicEvaluator.evaluate(
                "login-fast-response",
                List.of("PRONOUN_AMBIGUITY"),
                "系统还是尽量快速响应，大概友好一点。"
        );
        assertThat(fail.passed()).isFalse();
        assertThat(fail.remainingVagueTerms()).isNotEmpty();
        assertThat(fail.quantifiedMetricsFound()).isZero();
    }
}
