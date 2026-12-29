package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.GraphTriple;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class MermaidModelingEvaluatorTest {

    @Test
    void detectsReversedDirectionAndMissingConceptHintsWithoutLeakingStandardGraph() {
        String mmd = """
                flowchart TD
                  A[软件设计] --> B[需求分析]
                  A --> C[编码实现]
                """;
        List<GraphTriple> triples = List.of(
                new GraphTriple("需求分析", "先修", "软件设计"),
                new GraphTriple("软件设计", "先修", "编码实现"),
                new GraphTriple("编码实现", "输出", "软件测试")
        );

        var res = MermaidModelingEvaluator.evaluate(mmd, triples);
        assertThat(res.diagramType()).isEqualTo("FLOWCHART");
        assertThat(res.syntaxValid()).isTrue();
        assertThat(res.issues()).anyMatch(i -> i.code().equals("RELATION_DIRECTION_REVERSED"));
        assertThat(res.coveredConcepts()).contains("需求分析", "软件设计", "编码实现");
        assertThat(res.missingConceptHints()).isNotEmpty();
        assertThat(res.missingConceptHints().getFirst()).doesNotContain("软件测试");
        assertThat(res.score()).isLessThan(90);
    }

    @Test
    void detectsReverseLayerDependencyAndMissingHeader() {
        String noHeader = "DAO[数据访问层] --> Controller[表现层]";
        var res = MermaidModelingEvaluator.evaluate(noHeader, List.of());
        assertThat(res.syntaxValid()).isFalse();
        assertThat(res.issues()).anyMatch(i -> i.code().equals("MISSING_HEADER"));
        assertThat(res.issues()).anyMatch(i -> i.code().equals("LAYER_REVERSE_DEPENDENCY"));
        assertThat(res.score()).isLessThan(70);
    }

    @Test
    void givesFullScoreForCleanAlignedFlowchart() {
        String clean = """
                flowchart LR
                  A[需求分析] -->|先修| B[软件设计]
                  B -->|先修| C[编码实现]
                """;
        List<GraphTriple> triples = List.of(
                new GraphTriple("需求分析", "先修", "软件设计"),
                new GraphTriple("软件设计", "先修", "编码实现")
        );
        var res = MermaidModelingEvaluator.evaluate(clean, triples);
        assertThat(res.syntaxValid()).isTrue();
        assertThat(res.score()).isEqualTo(100);
        assertThat(res.conceptCoverage()).isEqualTo(1.0);
        assertThat(res.issues()).isEmpty();
    }
}
