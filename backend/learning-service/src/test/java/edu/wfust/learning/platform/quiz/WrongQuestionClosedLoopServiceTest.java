package edu.wfust.learning.platform.quiz;

import edu.wfust.learning.platform.entity.WrongQuestionEntity;
import edu.wfust.learning.platform.entity.WrongQuestionRemediationLogEntity;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class WrongQuestionClosedLoopServiceTest {

    @Test
    void normalizeOptionsKey_sortsAndJoinsWithoutNulls() {
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(null)).isEmpty();
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(List.of())).isEmpty();
        assertThat(WrongQuestionClosedLoopService.normalizeOptionsKey(List.of("C", "A", "B"))).isEqualTo("A,B,C");
    }

    @Test
    void verificationSatisfied_requiresOriginalPlusOneSimilarOrTwoDistinctSimilars() {
        WrongQuestionRemediationLogEntity originalOk = log(10L, "ORIGINAL_REDO", true);
        WrongQuestionRemediationLogEntity sim1Ok = log(11L, "SIMILAR_VARIANT", true);
        WrongQuestionRemediationLogEntity sim2Ok = log(12L, "SIMILAR_VARIANT", true);
        WrongQuestionRemediationLogEntity sim1Fail = log(11L, "SIMILAR_VARIANT", false);

        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk))).isFalse();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk, sim1Fail))).isFalse();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(originalOk, sim1Ok))).isTrue();
        assertThat(WrongQuestionClosedLoopService.isVerificationSatisfied(List.of(sim1Ok, sim2Ok))).isTrue();
        assertThat(WrongQuestionClosedLoopService.countEffectiveVerifications(List.of(sim1Ok, sim1Ok, sim2Ok))).isEqualTo(2);
    }

    @Test
    void resolveRemediationStatus_transitionsCorrectly() {
        WrongQuestionEntity open = new WrongQuestionEntity();
        open.setStatus("UNMASTERED");

        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, false, List.of())).isEqualTo("PENDING");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, true, List.of())).isEqualTo("ANALYZED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(open, true, List.of(log(11L, "SIMILAR_VARIANT", true)))).isEqualTo("VERIFYING");

        WrongQuestionEntity mastered = new WrongQuestionEntity();
        mastered.setStatus("MASTERED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(mastered, false, List.of())).isEqualTo("MANUAL_MASTERED");
        assertThat(WrongQuestionClosedLoopService.resolveRemediationStatus(mastered, true,
                List.of(log(10L, "ORIGINAL_REDO", true), log(11L, "SIMILAR_VARIANT", true)))).isEqualTo("VERIFIED");
    }

    @Test
    void aiClientRuleFallback_producesStructuredDiagnosis() {
        var result = AiWrongQuestionClient.ruleFallback(
                List.of("A"),
                List.of("B"),
                "用例图关注参与者与功能边界。",
                List.of(new AiWrongQuestionClient.StaticDiagnosis("A", "混淆了前置条件与用例目标")),
                "UML 用例图",
                List.of(new AiWrongQuestionClient.TripleEvidence("UML用例图", "描述", "功能需求", 0.9))
        );
        assertThat(result.source()).isEqualTo("RULE_FALLBACK");
        assertThat(result.rootCause()).contains("A").contains("B");
        assertThat(result.relatedTriples()).hasSize(1);
        assertThat(result.remediationSteps()).isNotEmpty();
    }

    private static WrongQuestionRemediationLogEntity log(Long attemptQId, String mode, boolean correct) {
        WrongQuestionRemediationLogEntity e = new WrongQuestionRemediationLogEntity();
        e.setAttemptQuestionId(attemptQId);
        e.setVerificationMode(mode);
        e.setIsCorrect(correct);
        return e;
    }
}
