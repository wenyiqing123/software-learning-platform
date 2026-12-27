package edu.wfust.learning.common.faithfulness;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CragEvidenceGateTest {

    @Test
    void returnsCorrectWhenTriplesDirectlyCoverQuestionAndEntities() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "黑盒测试", "依据", "软件需求规格说明书"),
                new EvidenceTripleInput(2, "黑盒测试", "常用方法", "等价类划分")
        );

        CragEvidenceGate.CragGateResult result = CragEvidenceGate.evaluate(
                "黑盒测试的主要依据是什么？",
                List.of("黑盒测试"),
                triples
        );

        assertThat(result.verdict()).isEqualTo(CragEvidenceGate.VERDICT_CORRECT);
        assertThat(result.sufficiencyScore()).isGreaterThanOrEqualTo(0.62);
        assertThat(result.prunedCount()).isZero();
        assertThat(result.keptOriginalIndices()).containsExactly(0, 1);
    }

    @Test
    void prunesNoiseEdgesAndReordersOnAmbiguousEvidence() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "操作系统", "包含", "进程调度算法"),
                new EvidenceTripleInput(2, "计算机网络", "使用", "TCP三次握手"),
                new EvidenceTripleInput(3, "数据库", "支持", "B+树索引")
        );

        CragEvidenceGate.CragGateResult result = CragEvidenceGate.evaluate(
                "进程调度算法在多任务中如何区分优先权与时间片？",
                List.of("优先权调度", "进程调度"),
                triples
        );

        assertThat(result.verdict()).isEqualTo(CragEvidenceGate.VERDICT_AMBIGUOUS);
        assertThat(result.prunedCount()).isEqualTo(2);
        assertThat(result.keptOriginalIndices()).containsExactly(0);
    }

    @Test
    void returnsIncorrectWithRewriteQueryWhenEvidenceIsIrrelevantOrEmpty() {
        CragEvidenceGate.CragGateResult emptyResult = CragEvidenceGate.evaluate(
                "请帮我解释一下敏捷开发的核心概念？",
                List.of(),
                List.of()
        );
        assertThat(emptyResult.verdict()).isEqualTo(CragEvidenceGate.VERDICT_INCORRECT);
        assertThat(emptyResult.sufficiencyScore()).isZero();
        assertThat(emptyResult.rewriteQuery()).contains("敏捷开发");

        List<EvidenceTripleInput> irrelevant = List.of(
                new EvidenceTripleInput(1, "TCP协议", "属于", "传输层"),
                new EvidenceTripleInput(2, "IP地址", "用于", "网络寻址")
        );
        CragEvidenceGate.CragGateResult offTopic = CragEvidenceGate.evaluate(
                "请问白盒测试如何覆盖分支条件？",
                List.of("白盒测试"),
                irrelevant
        );
        assertThat(offTopic.verdict()).isEqualTo(CragEvidenceGate.VERDICT_INCORRECT);
        assertThat(offTopic.keptOriginalIndices()).isEmpty();
        assertThat(offTopic.prunedCount()).isEqualTo(2);
        assertThat(offTopic.rewriteQuery()).isEqualTo("白盒测试");
    }

    @Test
    void handlesExtremeNullAndBlankInputsWithoutNaN() {
        CragEvidenceGate.CragGateResult result = CragEvidenceGate.evaluate(null, null, List.of());
        assertThat(result.verdict()).isEqualTo(CragEvidenceGate.VERDICT_INCORRECT);
        assertThat(Double.isFinite(result.sufficiencyScore())).isTrue();
        assertThat(Double.isFinite(result.top1Score())).isTrue();
        assertThat(Double.isFinite(result.entityCoverage())).isTrue();
        assertThat(Double.isFinite(result.meanTop3Score())).isTrue();
    }
}
