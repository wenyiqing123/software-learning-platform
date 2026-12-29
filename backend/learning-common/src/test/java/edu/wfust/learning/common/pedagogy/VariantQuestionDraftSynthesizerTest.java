package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.KgMisconceptionInjector.TripleFact;
import edu.wfust.learning.common.pedagogy.VariantQuestionDraftSynthesizer.VariantQuestionDraft;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

class VariantQuestionDraftSynthesizerTest {

    private static final List<TripleFact> SAMPLE_TRIPLES = List.of(
            new TripleFact("需求分析", "前置于", "概要设计"),
            new TripleFact("概要设计", "前置于", "详细设计"),
            new TripleFact("黑盒测试", "包含", "等价类划分"),
            new TripleFact("黑盒测试", "包含", "边界值分析"),
            new TripleFact("白盒测试", "包含", "路径覆盖")
    );

    @Test
    void returnsEmptyListWhenNoGraphTriplesProvided() {
        List<VariantQuestionDraft> drafts = VariantQuestionDraftSynthesizer.synthesize(
                1L, 10L, "软件测试", "UNDERSTAND", 3, List.of());
        assertThat(drafts).isEmpty();
    }

    @Test
    void synthesizesDistinctOptionsWithValidV12ImportSchemaAndNoTrueFactCollision() {
        List<VariantQuestionDraft> drafts = VariantQuestionDraftSynthesizer.synthesize(
                2L, 15L, "软件工程过程", "APPLY", 3, SAMPLE_TRIPLES);

        assertThat(drafts).hasSize(3);
        Set<String> trueStatements = SAMPLE_TRIPLES.stream()
                .map(t -> "「" + t.subject() + "」" + t.predicate() + "「" + t.object() + "」。")
                .collect(Collectors.toSet());

        for (VariantQuestionDraft draft : drafts) {
            assertThat(draft.type()).isEqualTo("SINGLE");
            assertThat(draft.options()).hasSize(4);
            assertThat(draft.answer()).hasSize(1);
            assertThat(draft.distractorRationales()).hasSize(3);
            assertThat(draft.difficulty()).isBetween(1, 5);
            assertThat(draft.difficultySignals().bloomLevel()).isEqualTo("APPLY");

            Set<String> uniqueTexts = draft.options().stream()
                    .map(VariantQuestionDraftSynthesizer.OptionItem::text)
                    .collect(Collectors.toSet());
            assertThat(uniqueTexts).hasSize(4);

            String answerKey = draft.answer().get(0);
            for (VariantQuestionDraftSynthesizer.OptionItem opt : draft.options()) {
                if (!opt.key().equals(answerKey)) {
                    assertThat(trueStatements).doesNotContain(opt.text());
                } else {
                    assertThat(trueStatements).contains(opt.text());
                }
            }

            Map<String, Object> row = draft.toV12ImportRow();
            assertThat(row).containsKeys("courseId", "knowledgePointId", "type", "stem", "options", "answer", "explanation", "difficulty");
            assertThat(row.get("courseId")).isEqualTo(2L);
            assertThat(row.get("knowledgePointId")).isEqualTo(15L);
            assertThat(row.get("answer")).isEqualTo(List.of(answerKey));
        }
    }

    @Test
    void scalesDifficultyMonotonicallyAcrossBloomLevels() {
        VariantQuestionDraft remember = VariantQuestionDraftSynthesizer.synthesize(
                1L, 1L, "需求分析", "REMEMBER", 1, SAMPLE_TRIPLES).get(0);
        VariantQuestionDraft understand = VariantQuestionDraftSynthesizer.synthesize(
                1L, 1L, "需求分析", "UNDERSTAND", 1, SAMPLE_TRIPLES).get(0);
        VariantQuestionDraft apply = VariantQuestionDraftSynthesizer.synthesize(
                1L, 1L, "需求分析", "APPLY", 1, SAMPLE_TRIPLES).get(0);
        VariantQuestionDraft analyze = VariantQuestionDraftSynthesizer.synthesize(
                1L, 1L, "需求分析", "ANALYZE", 1, SAMPLE_TRIPLES).get(0);

        assertThat(remember.difficulty()).isLessThan(understand.difficulty());
        assertThat(understand.difficulty()).isLessThan(apply.difficulty());
        assertThat(apply.difficulty()).isLessThan(analyze.difficulty());
    }

    @Test
    void fillsThreeDistinctDistractorsEvenWithSingleTriple() {
        List<VariantQuestionDraft> drafts = VariantQuestionDraftSynthesizer.synthesize(
                1L, 3L, "单元测试", "REMEMBER", 2, List.of(new TripleFact("单元测试", "验证", "模块功能")));
        assertThat(drafts).hasSize(1);
        assertThat(drafts.get(0).options()).hasSize(4);
        long distinctTexts = drafts.get(0).options().stream().map(VariantQuestionDraftSynthesizer.OptionItem::text).distinct().count();
        assertThat(distinctTexts).isEqualTo(4);
    }
}
