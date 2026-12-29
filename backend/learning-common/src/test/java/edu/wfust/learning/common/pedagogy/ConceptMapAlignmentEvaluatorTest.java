package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ConceptMapEvaluation;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.ReferenceEdge;
import edu.wfust.learning.common.pedagogy.ConceptMapAlignmentEvaluator.StudentEdge;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ConceptMapAlignmentEvaluatorTest {

    private static final List<String> NODES = List.of("需求分析", "概要设计", "详细设计", "软件测试");
    private static final List<ReferenceEdge> REFS = List.of(
            new ReferenceEdge("需求分析", "前置于", "概要设计"),
            new ReferenceEdge("概要设计", "前置于", "详细设计"),
            new ReferenceEdge("需求分析", "验证", "软件测试"),
            new ReferenceEdge("详细设计", "前置于", "软件测试")
    );

    @Test
    void detectsNetworkTopologyAndPerfectSynonymAlignment() {
        List<StudentEdge> studentEdges = List.of(
                new StudentEdge("需求分析", "先修", "概要设计"),
                new StudentEdge("概要设计", "先于", "详细设计"),
                new StudentEdge("需求分析", "实现", "软件测试"),
                new StudentEdge("详细设计", "前置", "软件测试")
        );

        ConceptMapEvaluation eval = ConceptMapAlignmentEvaluator.evaluate(NODES, studentEdges, REFS);
        assertThat(eval.topologyType()).isEqualTo("NETWORK");
        assertThat(eval.matchedCount()).isEqualTo(4);
        assertThat(eval.reversedCount()).isZero();
        assertThat(eval.missingCount()).isZero();
        assertThat(eval.alignmentScore()).isEqualTo(100);
    }

    @Test
    void classifiesReversedMismatchExtraneousAndMissingEdges() {
        List<StudentEdge> studentEdges = List.of(
                new StudentEdge("概要设计", "前置于", "需求分析"),
                new StudentEdge("概要设计", "区别于", "详细设计"),
                new StudentEdge("软件测试", "包含", "需求分析")
        );

        ConceptMapEvaluation eval = ConceptMapAlignmentEvaluator.evaluate(NODES, studentEdges, REFS);
        assertThat(eval.reversedCount()).isGreaterThanOrEqualTo(1);
        assertThat(eval.relationMismatchCount()).isEqualTo(1);
        assertThat(eval.missingCount()).isGreaterThanOrEqualTo(2);
        assertThat(eval.edgeVerdicts()).anyMatch(v -> "REVERSED_DIRECTION".equals(v.status()));
        assertThat(eval.edgeVerdicts()).anyMatch(v -> "RELATION_MISMATCH".equals(v.status()));
    }

    @Test
    void classifiesIsolatedWhenStudentSubmitsNoEdges() {
        ConceptMapEvaluation eval = ConceptMapAlignmentEvaluator.evaluate(NODES, List.of(), REFS);
        assertThat(eval.topologyType()).isEqualTo("ISOLATED");
        assertThat(eval.alignmentScore()).isZero();
        assertThat(eval.missingKeyEdges()).hasSize(4);
    }
}
