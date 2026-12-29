package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricCriterion;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricEvaluationReport;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricTriple;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KgRubricEvaluatorTest {

    @Test
    void scoresFullPartialMissingAndContradictedCriteriaDeterministically() {
        List<RubricCriterion> criteria = KgRubricEvaluator.buildCriteria("软件测试", List.of(
                new RubricTriple("需求分析", "前置于", "概要设计"),
                new RubricTriple("黑盒测试", "包含", "等价类划分"),
                new RubricTriple("白盒测试", "依赖", "程序源码")
        ));
        assertThat(criteria).hasSize(3);

        String answer = "在工程实践中，需求分析必须先于概要设计完成。但黑盒测试不能包含等价类划分。";
        RubricEvaluationReport report = KgRubricEvaluator.evaluate(answer, criteria);

        assertThat(report.fullCount()).isEqualTo(1);
        assertThat(report.contradictedCount()).isEqualTo(1);
        assertThat(report.missingCount()).isEqualTo(1);
        assertThat(report.brokenLinks()).hasSize(2);
        assertThat(report.totalScore()).isEqualTo(30);
    }

    @Test
    void recognizesOmittedSubjectAcrossAdjacentChineseClauses() {
        List<RubricCriterion> criteria = KgRubricEvaluator.buildCriteria("黑盒测试", List.of(
                new RubricTriple("黑盒测试", "包含", "等价类划分"),
                new RubricTriple("黑盒测试", "包含", "边界值分析")
        ));
        String answer = "黑盒测试包含等价类划分，并且常结合边界值分析设计用例。";
        RubricEvaluationReport report = KgRubricEvaluator.evaluate(answer, criteria);

        assertThat(report.fullCount()).isEqualTo(2);
        assertThat(report.totalScore()).isEqualTo(55);
        assertThat(report.brokenLinks()).isEmpty();
    }
}
