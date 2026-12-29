package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Edge;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CounterfactualChallengeBuilderTest {

    @Test
    void selectsConstraintPredicateAndVerifiesReasoningDimensions() {
        var challenge = CounterfactualChallengeBuilder.build(List.of(
                new Edge("软件测试", "包含", "黑盒测试"),
                new Edge("集成测试", "依赖", "单元测试")
        ));
        assertThat(challenge.anchorSubject()).isEqualTo("集成测试");
        assertThat(challenge.scenarioPrompt()).contains("单元测试");

        var pass = CounterfactualChallengeBuilder.verify(
                challenge, "若取消单元测试依赖，集成测试会出现定位失败风险，需要补充契约测试与隔离兜底。");
        assertThat(pass.passed()).isTrue();
        assertThat(pass.score()).isEqualTo(100);

        var weak = CounterfactualChallengeBuilder.verify(challenge, "不知道");
        assertThat(weak.passed()).isFalse();
    }
}
