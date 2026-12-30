package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.pedagogy.CounterfactualChallengeBuilder.Edge;
import edu.wfust.learning.common.pedagogy.FadedWorkedExampleSynthesizer.Triple;
import edu.wfust.learning.common.pedagogy.KgRubricEvaluator.RubricTriple;
import edu.wfust.learning.common.pedagogy.MermaidModelingEvaluator.GraphTriple;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class Stage12EvaluatorHardeningTest {

    @Test void fadedExampleHidesStage2And3AnswersFromStage1WhenChainHasThreeOrMoreSteps() {
        var syn = FadedWorkedExampleSynthesizer.synthesize(
                "需求分析",
                List.of(
                        new Triple("需求分析", "产出", "需求规格说明书"),
                        new Triple("需求规格说明书", "指导", "概要设计"),
                        new Triple("概要设计", "驱动", "详细设计")
                ),
                12345L
        );
        assertThat(syn.stage1Chain()).hasSize(1);
        assertThat(syn.stage1Chain().getFirst().object()).isEqualTo("需求规格说明书");
        assertThat(syn.stage3Options()).noneMatch(opt -> opt.text().contains("与之无关"));
    }

    @Test void kgRubricDetectsReversedDirectionInsteadOfAwardingFullScore() {
        var criteria = KgRubricEvaluator.buildCriteria(
                "软件过程",
                List.of(new RubricTriple("需求分析", "前置于", "系统设计"))
        );
        var reversed = KgRubricEvaluator.evaluate("在工程实践中系统设计前置于需求分析，二者十分重要。", criteria);
        assertThat(reversed.contradictedCount()).isEqualTo(1);
        assertThat(reversed.totalScore()).isZero();
        assertThat(reversed.criterionResults().getFirst().status()).isEqualTo("CONTRADICTED");
    }

    @Test void counterfactualBuilderRejectsNegatedRiskAndRemedyPhrases() {
        var ch = CounterfactualChallengeBuilder.build(List.of(new Edge("需求分析", "依赖于", "用户访谈")));
        var negated = CounterfactualChallengeBuilder.verify(ch, "取消该约束对需求分析没有风险，也完全不需要降级处理。");
        assertThat(negated.passed()).isFalse();
        assertThat(negated.score()).isLessThan(65);
    }

    @Test void mermaidEvaluatorParsesChainedEdgesClassInheritanceAndIgnoresSeqReturnReverseWarning() {
        var flow = MermaidModelingEvaluator.evaluate(
                "flowchart TD\nA[需求] --> B[设计] --> C[编码]\nA -- 校验 --> C",
                List.of(new GraphTriple("需求", "产出", "设计"))
        );
        assertThat(flow.syntaxValid()).isTrue();
        assertThat(flow.edgeCount()).isEqualTo(3);

        var seq = MermaidModelingEvaluator.evaluate(
                "sequenceDiagram\nService->>Database: 查询\nDatabase-->>Service: 返回数据",
                List.of()
        );
        assertThat(seq.issues()).noneMatch(i -> "LAYER_REVERSE_DEPENDENCY".equals(i.code()));

        var cls = MermaidModelingEvaluator.evaluate(
                "classDiagram\nParent <|-- Child",
                List.of(new GraphTriple("Child", "依赖于", "Parent"))
        );
        assertThat(cls.issues()).noneMatch(i -> "RELATION_DIRECTION_REVERSED".equals(i.code()));
    }

    @Test void simulacraEngineInvokesInjectedPolicyActionResolver() {
        int[] calls = {0};
        var report = StudentSimulacraEngine.runSimulation(
                StudentSimulacraEngine.DEFAULT_PERSONAS,
                Instant.parse("2026-12-30T00:00:00Z"),
                (u, l, probeStreak, turn, persona, arm) -> {
                    calls[0]++;
                    return l >= 0.5 ? "BUDGET_BAILOUT_EXPLAIN" : "TARGETED_LINK_PROBE";
                }
        );
        assertThat(calls[0]).isGreaterThanOrEqualTo(4 * 4);
        assertThat(report.armSummaries()).hasSize(3);
    }
}
