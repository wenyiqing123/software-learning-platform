package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.Difficulty;
import edu.wfust.learning.common.pedagogy.KgParsonsPuzzleEngine.GraphEdgeInput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KgParsonsPuzzleEngineTest {

    @Test
    void generatesShuffledTemplatePuzzleWithTieredDistractorsAndExactScoring() {
        var guided = KgParsonsPuzzleEngine.generate("黑盒测试设计", Difficulty.GUIDED, List.of(), 42L);
        assertThat(guided.source()).isEqualTo("SE_TEMPLATE_FALLBACK");
        assertThat(guided.distractorStepIds()).isEmpty();
        assertThat(guided.shuffledBlocks().getFirst().locked()).isTrue();

        var challenge = KgParsonsPuzzleEngine.generate("软件开发 V 模型", Difficulty.CHALLENGE, List.of(), 7L);
        assertThat(challenge.distractorStepIds()).hasSize(2);
        assertThat(challenge.shuffledBlocks().stream().map(b -> b.stepId()).toList())
                .doesNotContainSequence(challenge.expectedStepIds());

        var exact = KgParsonsPuzzleEngine.verify(
                challenge.expectedStepIds(), challenge.distractorStepIds(),
                challenge.stepLabelById(), challenge.expectedStepIds());
        assertThat(exact.exactMatch()).isTrue();
        assertThat(exact.score()).isEqualTo(100);
        assertThat(exact.passed()).isTrue();

        List<String> reversedWithDistractor = new ArrayList<>(challenge.expectedStepIds());
        Collections.reverse(reversedWithDistractor);
        reversedWithDistractor.add(challenge.distractorStepIds().iterator().next());
        var wrong = KgParsonsPuzzleEngine.verify(
                challenge.expectedStepIds(), challenge.distractorStepIds(),
                challenge.stepLabelById(), reversedWithDistractor);
        assertThat(wrong.passed()).isFalse();
        assertThat(wrong.kendallConsistency()).isZero();
        assertThat(wrong.includedDistractors()).hasSize(1);
    }

    @Test
    void usesGraphChainWhenAtLeastFourEdgesExist() {
        var graphPuzzle = KgParsonsPuzzleEngine.generate(
                "需求分析",
                Difficulty.STANDARD,
                List.of(
                        new GraphEdgeInput("需求获取", "输入", "需求分析"),
                        new GraphEdgeInput("需求分析", "输出", "SRS"),
                        new GraphEdgeInput("SRS", "指导", "概要设计"),
                        new GraphEdgeInput("概要设计", "细化", "详细设计")
                ),
                99L
        );
        assertThat(graphPuzzle.source()).isEqualTo("KG_CHAIN");
        assertThat(graphPuzzle.expectedStepIds()).hasSize(4);
        assertThat(graphPuzzle.distractorStepIds()).hasSize(1);
    }
}
