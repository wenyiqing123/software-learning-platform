package edu.wfust.learning.ai;

import edu.wfust.learning.ai.CounterfactualChallengeController.GenerateRequest;
import edu.wfust.learning.ai.CounterfactualChallengeController.ValidatedEdge;
import edu.wfust.learning.ai.CounterfactualChallengeController.VerifyRequest;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CounterfactualChallengeControllerTest {

    @Test
    void generatesAndVerifiesWithStrictStudentOwnership() {
        CounterfactualChallengeController ctrl = new CounterfactualChallengeController();
        var s1 = new UsernamePasswordAuthenticationToken("u-1", "n/a");
        var s2 = new UsernamePasswordAuthenticationToken("u-2", "n/a");

        var gen = ctrl.generate(new GenerateRequest(List.of(new ValidatedEdge("集成测试", "依赖", "单元测试"))), s1);
        assertThat(gen.challengeId()).startsWith("cf_");

        assertThatThrownBy(() -> ctrl.verify(new VerifyRequest(gen.challengeId(), "会导致风险并需要隔离测试"), s2))
                .isInstanceOf(ResponseStatusException.class)
                .hasMessageContaining("404");

        var verified = ctrl.verify(new VerifyRequest(gen.challengeId(), "取消单元测试会导致集成测试定位失败风险，需补充隔离与契约测试兜底"), s1);
        assertThat(verified.passed()).isTrue();
    }
}
