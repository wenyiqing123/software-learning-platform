package edu.wfust.learning.ai;

import edu.wfust.learning.ai.TripleContentOrderingPlanner.CognitiveSlot;
import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.ai.client.PythonTriple.TripleProvenance;
import edu.wfust.learning.ai.client.PythonTriple.TripleQualifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class TripleContentOrderingPlannerTest {

    @Test
    void deduplicatesNormalizedTriplesKeepingRicherEvidenceQuote() {
        PythonTriple shortQuote = new PythonTriple(
                "数据流图DFD", "定义", "描述信息流与变换", 0.90,
                new TripleProvenance("doc.pptx", "s1", List.of(1), "短原文", List.of())
        );
        PythonTriple richQuote = new PythonTriple(
                " 数据流图 DFD ", "定义", "描述信息流与变换", 0.80,
                new TripleProvenance("doc.pptx", "s1", List.of(1), "数据流图是一种图形化工具，用于描述信息流与数据变换过程。", List.of())
        );
        List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
                "什么是数据流图", List.of(shortQuote, richQuote));

        assertThat(ordered).hasSize(1);
        assertThat(ordered.getFirst().provenance().evidenceQuote()).contains("图形化工具");
    }

    @Test
    void preservesOriginalOrderForSmallSetsBelowThree() {
        PythonTriple first = new PythonTriple("数据流", "命名规则", "采用名词短语", 0.90);
        PythonTriple second = new PythonTriple("数据流", "定义", "数据传播路径", 0.55);

        List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
                "数据流如何命名？", List.of(first, second));

        assertThat(ordered).containsExactly(first, second);
    }

    @Test
    void groupsMultiFactTriplesByRoleAndOrdersWithinGroupByFiveCognitiveSlots() {
        List<PythonTriple> raw = List.of(
                new PythonTriple("数据流", "命名规则", "名词短语", 0.70),
                new PythonTriple("加工", "边界条件", "子图输入输出必须守恒", 0.85,
                        new TripleProvenance("dfd.pptx", "s3", List.of(3), "父图与子图之间必须保持数据流平衡。", List.of(new TripleQualifier("condition", "分解为子图时")))),
                new PythonTriple("数据流图DFD", "注意事项", "禁止出现黑洞加工", 0.88),
                new PythonTriple("数据流图DFD", "包含", "加工、数据流、数据存储、外部实体", 0.76),
                new PythonTriple("数据流图DFD", "定义", "描绘业务数据变换的图形工具", 0.72),
                new PythonTriple("数据流图DFD", "属于", "结构化分析方法", 0.65),
                new PythonTriple("数据流图DFD", "绘制步骤", "先画顶层图再逐层分解", 0.81),
                new PythonTriple("背景概念", "说明", "用于需求沟通", 0.60)
        );

        List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
                "数据流图DFD的结构与绘制规则是什么？",
                raw,
                Set.of("数据流图DFD"),
                List.of("加工"),
                Set.of("数据流")
        );

        // 前 5 条应为 PRIMARY_FOCUS(数据流图DFD) 且严格遵循 分类 -> 定义 -> 组成 -> 规则 -> 边界
        List<String> primaryPredicates = ordered.subList(0, 5).stream().map(PythonTriple::predicate).toList();
        assertThat(primaryPredicates).containsExactly("属于", "定义", "包含", "绘制步骤", "注意事项");
        assertThat(ordered.get(5).subject()).isEqualTo("加工");
        assertThat(ordered.get(6).subject()).isEqualTo("背景概念");
        // 前缀噪声必须垫底
        assertThat(ordered.getLast().subject()).isEqualTo("数据流");
        assertThat(TripleContentOrderingPlanner.classifySlot(ordered.get(5)))
                .isEqualTo(CognitiveSlot.SLOT_5_BOUNDARY_CONSTRAINT);
    }

    @Test
    void promotesSecondEntityToContrastFocusOnComparisonQueries() {
        List<PythonTriple> raw = List.of(
                new PythonTriple("白盒测试", "定义", "关注内部逻辑结构", 0.80),
                new PythonTriple("等价类划分", "说明", "属于常用设计技术", 0.90),
                new PythonTriple("黑盒测试", "定义", "关注输入输出功能规约", 0.75)
        );

        List<PythonTriple> ordered = TripleContentOrderingPlanner.orderTriples(
                "黑盒测试与白盒测试的区别是什么？",
                raw,
                Set.of("黑盒测试", "白盒测试"),
                List.of(),
                Set.of()
        );

        assertThat(ordered).extracting(PythonTriple::subject)
                .containsExactly("黑盒测试", "白盒测试", "等价类划分");

        var groups = TripleContentOrderingPlanner.groupInCurrentOrder(
                "黑盒测试与白盒测试的区别是什么？",
                ordered,
                Set.of("黑盒测试", "白盒测试"),
                List.of()
        );
        assertThat(groups).hasSize(3);
        assertThat(groups.get(0).role().label()).isEqualTo("核心概念");
        assertThat(groups.get(1).role().label()).isEqualTo("对比概念");
    }

    @Test
    void relationClusterQuotaLimitsRepeatedPredicatesBeforeRefillingOverflow() {
        var s1 = new KnowledgeRetrievalEnhancer.ScoredTriple(new PythonTriple("DFD", "包含", "加工", 0.95), 0.95);
        var s2 = new KnowledgeRetrievalEnhancer.ScoredTriple(new PythonTriple("DFD", "包含", "数据流", 0.93), 0.93);
        var s3 = new KnowledgeRetrievalEnhancer.ScoredTriple(new PythonTriple("DFD", "包含", "数据存储", 0.91), 0.91);
        var s4 = new KnowledgeRetrievalEnhancer.ScoredTriple(new PythonTriple("DFD", "定义", "图形化工具", 0.80), 0.80);

        var diversified = KnowledgeRetrievalEnhancer.applyRelationClusterQuota(List.of(s1, s2, s3, s4), 2);
        assertThat(diversified).hasSize(4);
        assertThat(diversified.subList(0, 3)).extracting(i -> i.triple().object())
                .containsExactly("加工", "数据流", "图形化工具");
        assertThat(diversified.get(3).triple().object()).isEqualTo("数据存储");
    }
}
