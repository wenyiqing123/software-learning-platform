package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.Triple;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class FadedWorkedExampleSynthesizerTest {

    @Test
    void synthesizesThreeStageChainWithDeterministicKeysAndSafeAcademicNote() {
        var result = FadedWorkedExampleSynthesizer.synthesize("需求分析", List.of(
                new Triple("需求分析", "输出", "需求规格说明书"),
                new Triple("需求规格说明书", "指导", "软件设计"),
                new Triple("软件设计", "验证依据", "集成测试")
        ));

        // 当候选 >= 3 时 Stage 1 仅示范锚点前驱步，避免提前剧透 Stage 2/3 标准答案
        assertThat(result.stage1Chain()).hasSize(1);
        assertThat(result.stage2Options()).hasSize(4);
        assertThat(result.stage3Options()).hasSize(4);
        assertThat(List.of("A", "B", "C", "D")).contains(result.stage2AnswerKey(), result.stage3AnswerKey());
        assertThat(result.academicNote()).doesNotContain("已证明降低认知负荷");
    }

    @Test
    void fallsBackGracefullyWhenTriplesEmpty() {
        var result = FadedWorkedExampleSynthesizer.synthesize("敏捷开发", List.of());
        assertThat(result.stage1Chain()).hasSize(1);
        assertThat(result.stage2Options()).hasSize(4);
    }
}
