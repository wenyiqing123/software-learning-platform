package edu.wfust.learning.ai;

import edu.wfust.learning.ai.client.PythonTriple;
import edu.wfust.learning.ai.client.PythonTriple.TripleProvenance;
import edu.wfust.learning.ai.client.PythonTriple.TripleQualifier;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgePromptLinearizerTest {

    @Test
    void rendersGroupedHeadersWithLockedOneBasedIndicesAndDeduplicatedQuotes() {
        PythonTriple t1 = new PythonTriple(
                "数据流图DFD", "定义", "描述数据流动", 0.9,
                new TripleProvenance("ch2.pptx", "s1", List.of(1),
                        "数据流图是一种用于描绘系统内信息流和数据变换过程的图形化分析工具。",
                        List.of(new TripleQualifier("scope", "结构化分析阶段")))
        );
        // 重复原文应被去重
        PythonTriple t2 = new PythonTriple(
                "数据流图DFD", "特点", "直观表达变换", 0.85,
                new TripleProvenance("ch2.pptx", "s1", List.of(1),
                        "数据流图是一种用于描绘系统内信息流和数据变换过程的图形化分析工具。",
                        List.of())
        );
        // 短且无增量信息的原文应被过滤
        PythonTriple t3 = new PythonTriple(
                "加工", "规则", "采用动宾短语描述处理动作", 0.80,
                new TripleProvenance("ch2.pptx", "s2", List.of(2), "采用动宾短语描述", List.of())
        );

        String rendered = KnowledgePromptLinearizer.formatGroupedDualSource(
                "数据流图DFD是什么", List.of(t1, t2, t3), 1, true);

        assertThat(rendered).contains("【主题组 1：数据流图DFD（核心概念）】");
        assertThat(rendered).contains("【主题组 2：加工（细化展开）】");
        assertThat(rendered).contains("[1] 数据流图DFD — 定义 — 描述数据流动（限定：结构化分析阶段） ｜ 课件原文：“");
        assertThat(rendered).contains("[2] 数据流图DFD — 特点 — 直观表达变换");
        assertThat(rendered).contains("[3] 加工 — 规则 — 采用动宾短语描述处理动作");
        // 原文仅出现一次（去重 + 过滤低信息短原文）
        assertThat(rendered.split("课件原文：", -1).length - 1).isEqualTo(1);
    }

    @Test
    void enforcesTopSixQuoteCapPerQuoteLengthAndTotalQuoteBudget() {
        List<PythonTriple> triples = new ArrayList<>();
        for (int i = 1; i <= 10; i++) {
            String longQuote = "第" + i + "条课件详细解释：" + "甲乙丙丁戊己庚辛壬癸".repeat(15);
            triples.add(new PythonTriple(
                    "概念A", "规则" + i, "要点" + i, 0.9 - i * 0.01,
                    new TripleProvenance("doc.pptx", "s" + i, List.of(i), longQuote, List.of())
            ));
        }

        String rendered = KnowledgePromptLinearizer.formatGroupedDualSource("概念A规则", triples, 1, true);
        String[] parts = rendered.split("课件原文：“", -1);
        int quoteCount = parts.length - 1;
        assertThat(quoteCount).isEqualTo(KnowledgePromptLinearizer.MAX_QUOTED_TRIPLES);

        int totalChars = 0;
        for (int i = 1; i < parts.length; i++) {
            int endIdx = parts[i].indexOf('”');
            String q = parts[i].substring(0, endIdx);
            assertThat(q.length()).isLessThanOrEqualTo(KnowledgePromptLinearizer.MAX_SINGLE_QUOTE_CHARS);
            totalChars += q.length();
        }
        assertThat(totalChars).isLessThanOrEqualTo(KnowledgePromptLinearizer.MAX_TOTAL_QUOTE_CHARS);
    }

    @Test
    void formatsFlatTriplesWithoutHeadersOrQuotes() {
        PythonTriple t = new PythonTriple(
                "黑盒测试", "别名", "功能测试", 0.9,
                new TripleProvenance("test.pptx", "s1", List.of(1), "黑盒测试又称功能测试或数据驱动测试，不关心内部结构。", List.of())
        );
        String flat = KnowledgePromptLinearizer.formatFlatTriples(List.of(t), 3);
        assertThat(flat).isEqualTo("[3] 黑盒测试 — 别名 — 功能测试");
        assertThat(flat).doesNotContain("主题组", "课件原文");
    }
}
