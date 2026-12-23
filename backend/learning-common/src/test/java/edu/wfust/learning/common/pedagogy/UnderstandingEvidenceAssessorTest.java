package edu.wfust.learning.common.pedagogy;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.MisconceptionFinding;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.PedagogicalMove;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentInput;
import edu.wfust.learning.common.pedagogy.PedagogicalModels.UnderstandingAssessmentResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

class UnderstandingEvidenceAssessorTest {

    @Test
    void distinguishesIsolatedConceptMentionFromVerifiedRelationLink() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "两阶段锁", "通过划分加锁阶段与解锁阶段保证", "冲突可串行化",
                        "严格两阶段锁通过划分加锁阶段与解锁阶段保证并发调度的冲突可串行化。", List.of()),
                new EvidenceTripleInput(2, "两阶段锁", "可能导致", "死锁",
                        "两阶段锁在循环等待资源时可能导致死锁。", List.of())
        );

        UnderstandingAssessmentResult result = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "两阶段锁在这门课里到底怎么理解它的核心作用呢？我还是不太确定",
                        null,
                        triples,
                        Set.of(),
                        List.of(),
                        0.50,
                        false,
                        false,
                        List.of()
                )
        );

        assertThat(result.newlyVerifiedLinkKeys()).isEmpty();
        assertThat(result.isolatedEntities()).contains("两阶段锁");
        assertThat(result.understandingScore()).isLessThan(0.55);
        assertThat(result.targetMissingLink()).isNotNull();
        assertThat(result.targetMissingLink().subject()).isEqualTo("两阶段锁");
        assertThat(result.targetMissingLink().nonSpoilerHint())
                .contains("两阶段锁")
                .doesNotContain("冲突可串行化");
        assertThat(PedagogicalMove.TARGETED_LINK_PROBE.label()).isEqualTo("遗漏联系定点追问");
    }

    @Test
    void verifiesCompleteSubjectPredicateObjectLinkAndComputesHighScore() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "两阶段锁", "保证", "冲突可串行化",
                        "两阶段锁通过加锁阶段与解锁阶段分离保证冲突可串行化。", List.of()),
                new EvidenceTripleInput(2, "冲突可串行化", "等价于", "某串行调度",
                        "冲突可串行化调度在冲突操作顺序上等价于某串行调度。", List.of())
        );

        String key1 = UnderstandingEvidenceAssessor.tripleKey("两阶段锁", "保证", "冲突可串行化");
        UnderstandingAssessmentResult result = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "我明白了，两阶段锁通过加锁与解锁阶段分离来保证冲突可串行化，而且冲突可串行化在冲突顺序上等价于某串行调度",
                        "两阶段锁",
                        triples,
                        Set.of(),
                        List.of(),
                        0.76,
                        false,
                        false,
                        List.of()
                )
        );

        assertThat(result.newlyVerifiedLinkKeys()).contains(key1);
        assertThat(result.verifiedLinkKeys()).hasSize(2);
        assertThat(result.understandingScore()).isGreaterThanOrEqualTo(0.72);
        assertThat(result.misconceptions()).isEmpty();
    }

    @Test
    void detectsDirectionInversionAndNegationConflictAsMisconceptions() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "单元测试", "前置于", "集成测试",
                        "软件测试流程中单元测试前置于集成测试。", List.of()),
                new EvidenceTripleInput(2, "两阶段锁", "不能完全避免", "死锁",
                        "两阶段锁不能完全避免死锁，仍需死锁检测或预防。", List.of())
        );

        UnderstandingAssessmentResult inverted = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "我觉得软件测试里是集成测试前置于单元测试吧",
                        "单元测试",
                        triples,
                        Set.of(),
                        List.of(),
                        0.48,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(inverted.verifiedLinkKeys()).isEmpty();
        assertThat(inverted.misconceptions())
                .extracting(MisconceptionFinding::kind)
                .contains("DIRECTION_INVERSION");
        assertThat(inverted.targetMissingLink()).isNotNull();
        assertThat(inverted.targetMissingLink().tripleIndex()).isEqualTo(1);

        UnderstandingAssessmentResult negConflict = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "所以两阶段锁能够完全避免死锁的发生",
                        "两阶段锁",
                        triples,
                        Set.of(),
                        List.of(),
                        0.48,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(negConflict.verifiedLinkKeys()).isEmpty();
        assertThat(negConflict.misconceptions())
                .extracting(MisconceptionFinding::kind)
                .contains("NEGATION_CONFLICT");
    }

    @Test
    void emptyClaimedUnderstandingDoesNotSetExplicitUnderstoodConfirmed() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "B+树索引", "利用双向链表加速", "范围查询",
                        "B+树叶子节点通过双向链表连接以加速范围查询。", List.of())
        );

        UnderstandingAssessmentResult emptyClaim = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "我已理解，请总结一下",
                        "B+树索引",
                        triples,
                        Set.of(),
                        List.of(),
                        0.45,
                        false,
                        false,
                        List.of()
                )
        );

        assertThat(emptyClaim.explicitUnderstoodConfirmed()).isFalse();
        assertThat(emptyClaim.newlyVerifiedLinkKeys()).isEmpty();
    }

    @Test
    void prioritizesMatchingFeynmanGapAndIgnoresUnrelatedTopicFeynmanGap() {
        List<EvidenceTripleInput> tcpTriples = List.of(
                new EvidenceTripleInput(1, "TCP三次握手", "第三次ACK防止", "历史失效连接请求初始化",
                        "第三次握手防止已失效的连接请求报文段突然又传送到服务端产生错误。", List.of()),
                new EvidenceTripleInput(2, "SYN洪泛攻击", "耗尽", "半连接队列",
                        "SYN洪泛攻击通过大量伪造SYN报文耗尽服务端半连接队列。", List.of())
        );

        String staleTestingGap = UnderstandingEvidenceAssessor.tripleKey("黑盒测试", "包括", "边界值分析");
        UnderstandingAssessmentResult crossTopic = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "为什么TCP三次握手不能改成两次握手？",
                        null,
                        tcpTriples,
                        Set.of(),
                        List.of(staleTestingGap),
                        0.50,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(crossTopic.targetMissingLink()).isNotNull();
        assertThat(crossTopic.targetMissingLink().subject()).isEqualTo("TCP三次握手");
        assertThat(crossTopic.targetMissingLink().selectionReason()).doesNotContain("费曼");

        String matchingSecondGap = UnderstandingEvidenceAssessor.tripleKey("SYN洪泛攻击", "耗尽", "半连接队列");
        UnderstandingAssessmentResult matchedFeynman = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "TCP连接建立过程中有哪些安全隐患？",
                        null,
                        tcpTriples,
                        Set.of(),
                        List.of(staleTestingGap, matchingSecondGap),
                        0.50,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(matchedFeynman.targetMissingLink()).isNotNull();
        assertThat(matchedFeynman.targetMissingLink().tripleKey()).isEqualTo(matchingSecondGap);
        assertThat(matchedFeynman.targetMissingLink().selectionReason()).contains("费曼");
    }

    @Test
    void flagsSingleFactLookupForSimpleDefinitionQueries() {
        List<EvidenceTripleInput> singleTriple = List.of(
                new EvidenceTripleInput(1, "HTTPS", "默认端口号", "443", "HTTPS默认使用TCP 443端口。", List.of())
        );
        UnderstandingAssessmentResult simple = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "HTTPS默认端口号是多少？",
                        null,
                        singleTriple,
                        Set.of(),
                        List.of(),
                        0.50,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(simple.singleFactLookup()).isTrue();

        List<EvidenceTripleInput> multiTriples = List.of(
                new EvidenceTripleInput(1, "两阶段锁", "保证", "冲突可串行化", "", List.of()),
                new EvidenceTripleInput(2, "两阶段锁", "可能导致", "死锁", "", List.of())
        );
        UnderstandingAssessmentResult relational = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "为什么两阶段锁能保证冲突可串行化却还会导致死锁？",
                        null,
                        multiTriples,
                        Set.of(),
                        List.of(),
                        0.50,
                        false,
                        false,
                        List.of()
                )
        );
        assertThat(relational.singleFactLookup()).isFalse();
    }

    @Test
    void executesUnderBoundedLatencyWithNullSafeInputs() {
        UnderstandingAssessmentResult empty = UnderstandingEvidenceAssessor.assess(null);
        assertThat(empty.understandingScore()).isEqualTo(0.0);
        assertThat(empty.targetMissingLink()).isNull();
        assertThat(empty.verifiedLinkKeys()).isEmpty();

        List<EvidenceTripleInput> defTriples = List.of(
                new EvidenceTripleInput(1, "黑盒测试", "定义", "依据外部功能规约设计用例", "", List.of())
        );
        UnderstandingAssessmentResult metaDef = UnderstandingEvidenceAssessor.assess(
                new UnderstandingAssessmentInput(
                        "明白了，黑盒测试只依据外部功能规约来设计测试用例",
                        null, defTriples, Set.of(), List.of(), 0.50, false, false, List.of()
                )
        );
        assertThat(metaDef.newlyVerifiedLinkKeys()).hasSize(1);
    }
}
