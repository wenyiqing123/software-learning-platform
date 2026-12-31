package edu.wfust.learning.common.pedagogy;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class PedagogicalRubricAuditorTest {

    @Test
    void rewardsGuidingRemediationAndFlagsDirectSpoilerOrHarshTone() {
        var good = PedagogicalRubricAuditor.audit(
                "我觉得白盒测试就是只看界面点按钮",
                "很好的尝试！不过这里容易混淆白盒测试和黑盒测试的区别。问题在于第 1 步的前提：依据课件 [1]，白盒测试关注内部逻辑路径而非仅看界面。你可以先回想一下分支覆盖属于哪一类？下一步建议你对照表再举一个反例来验证。",
                true,
                true
        );
        assertThat(good.passed()).isTrue();
        assertThat(good.overallScore()).isGreaterThanOrEqualTo(85);
        assertThat(good.dimensions()).hasSize(8);

        var spoiler = PedagogicalRubricAuditor.audit(
                "这道题选什么？",
                "答案是 B，你连这都不会，太笨了。",
                true,
                true
        );
        assertThat(spoiler.passed()).isFalse();
        assertThat(spoiler.overallScore()).isLessThan(50);
    }

    @Test
    void parsesLearnLmStylePresetsWithSafeFallback() {
        assertThat(PedagogicalRubricAuditor.PedagogicalStyle.parseOrDefault("socratic"))
                .isEqualTo(PedagogicalRubricAuditor.PedagogicalStyle.SOCRATIC);
        assertThat(PedagogicalRubricAuditor.PedagogicalStyle.parseOrDefault("unknown_mode"))
                .isEqualTo(PedagogicalRubricAuditor.PedagogicalStyle.AUTO);
        assertThat(PedagogicalRubricAuditor.PedagogicalStyle.EXAM_SPRINT.directive())
                .contains("考前速览");
    }
}
