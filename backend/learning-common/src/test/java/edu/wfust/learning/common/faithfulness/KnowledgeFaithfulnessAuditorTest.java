package edu.wfust.learning.common.faithfulness;

import edu.wfust.learning.common.faithfulness.FaithfulnessModels.EvidenceTripleInput;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.FaithfulnessAuditReport;
import edu.wfust.learning.common.faithfulness.FaithfulnessModels.QualifierInput;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class KnowledgeFaithfulnessAuditorTest {

    @Test
    void returnsEmptyForBlankAnswerEmptyTriplesOrHonestRefusalAndQuestionsOnly() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "黑盒测试", "定义", "依据外部功能规约设计测试用例")
        );
        assertThat(KnowledgeFaithfulnessAuditor.audit("q", "", triples)).isEmpty();
        assertThat(KnowledgeFaithfulnessAuditor.audit("q", "黑盒测试关注外部输入输出。", List.of())).isEmpty();
        assertThat(KnowledgeFaithfulnessAuditor.audit("q", "当前课程图谱未收录该知识点，建议转交教师解答？你觉得呢？", triples)).isEmpty();
    }

    @Test
    void producesVerifiedReportWithCoverageForWellGroundedAnswer() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "黑盒测试", "关注", "外部功能规约与输入输出",
                        "黑盒测试依据外部功能规约设计测试用例，覆盖等价类与边界值。", List.of()),
                new EvidenceTripleInput(2, "白盒测试", "依据", "程序内部逻辑与控制流",
                        "白盒测试依据程序内部逻辑与控制流设计路径用例。", List.of())
        );
        String answer = "黑盒测试关注外部功能规约与输入输出[1]。白盒测试依据程序内部逻辑与控制流设计路径用例[2]。";

        FaithfulnessAuditReport report = KnowledgeFaithfulnessAuditor.audit("黑盒与白盒区别", answer, triples).orElseThrow();
        assertThat(report.riskLevel()).isEqualTo(FaithfulnessModels.RISK_VERIFIED);
        assertThat(report.symbolicEntailment()).isEqualTo(1.0);
        assertThat(report.contradictionRate()).isZero();
        assertThat(report.netFidelity()).isEqualTo(1.0);
        assertThat(report.tripleCoverage()).isEqualTo(1.0);
        assertThat(report.qualifierPreservation()).isNull();
        assertThat(report.supportedClaims()).isEqualTo(2);
    }

    @Test
    void detectsDirectionInversionForAsymmetricRelations() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "数据结构", "前置于", "算法分析",
                        "数据结构前置于算法分析。", List.of())
        );
        // 反向主宾
        FaithfulnessAuditReport swapped = KnowledgeFaithfulnessAuditor.audit(
                "先修关系", "算法分析前置于数据结构，这是必修顺序[1]。", triples).orElseThrow();
        assertThat(swapped.riskLevel()).isEqualTo(FaithfulnessModels.RISK_CONTRADICTION_ALERT);
        assertThat(swapped.contradictedClaims()).isEqualTo(1);
        assertThat(swapped.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_DIRECTION_INVERSION);

        // 反向动词
        FaithfulnessAuditReport reversedVerb = KnowledgeFaithfulnessAuditor.audit(
                "先修关系", "数据结构依赖于算法分析的核心结论[1]。", triples).orElseThrow();
        assertThat(reversedVerb.riskLevel()).isEqualTo(FaithfulnessModels.RISK_CONTRADICTION_ALERT);
        assertThat(reversedVerb.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_DIRECTION_INVERSION);
    }

    @Test
    void detectsNegationConflictWhileExemptingDoubleNegationAndTechnicalTerms() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "哈希表", "支持", "常数级查找操作",
                        "哈希表支持常数级查找操作。", List.of()),
                new EvidenceTripleInput(2, "边界值分析", "配合", "无效等价类检查",
                        "边界值分析配合无效等价类检查。", List.of())
        );

        FaithfulnessAuditReport conflict = KnowledgeFaithfulnessAuditor.audit(
                "哈希表", "哈希表不支持常数级查找操作[1]。", triples).orElseThrow();
        assertThat(conflict.riskLevel()).isEqualTo(FaithfulnessModels.RISK_CONTRADICTION_ALERT);
        assertThat(conflict.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_NEGATION_CONFLICT);

        // 双重否定与技术专词"无效等价类"不应误报为矛盾
        FaithfulnessAuditReport clean = KnowledgeFaithfulnessAuditor.audit(
                "哈希表和边界值",
                "哈希表并非不支持常数级查找操作[1]。边界值分析配合无效等价类检查效果更稳妥[2]。",
                triples).orElseThrow();
        assertThat(clean.contradictedClaims()).isZero();
        assertThat(clean.riskLevel()).isEqualTo(FaithfulnessModels.RISK_VERIFIED);
    }

    @Test
    void checksQualifierPreservationAndEscalatesNegationQualifierOmission() {
        List<EvidenceTripleInput> condTriples = List.of(
                new EvidenceTripleInput(1, "二分查找", "实现", "对数时间查找",
                        "二分查找在数组有序时实现O(log n)查找。",
                        List.of(new QualifierInput("condition", "数组有序")))
        );
        FaithfulnessAuditReport omittedCond = KnowledgeFaithfulnessAuditor.audit(
                "二分查找", "二分查找实现O(log n)对数时间查找[1]。", condTriples).orElseThrow();
        assertThat(omittedCond.qualifierPreservation()).isEqualTo(0.0);
        assertThat(omittedCond.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_QUALIFIER_OMITTED);
        assertThat(omittedCond.riskLevel()).isEqualTo(FaithfulnessModels.RISK_CAUTION);

        FaithfulnessAuditReport keptCond = KnowledgeFaithfulnessAuditor.audit(
                "二分查找", "当数组有序时，二分查找实现O(log n)对数时间查找[1]。", condTriples).orElseThrow();
        assertThat(keptCond.qualifierPreservation()).isEqualTo(1.0);
        assertThat(keptCond.riskLevel()).isEqualTo(FaithfulnessModels.RISK_VERIFIED);

        List<EvidenceTripleInput> negQualTriples = List.of(
                new EvidenceTripleInput(1, "B树索引", "支持", "范围扫描操作",
                        "B树索引支持范围扫描，但不适用于非等值哈希桶。",
                        List.of(new QualifierInput("negation", "不适用于哈希桶")))
        );
        FaithfulnessAuditReport omittedNeg = KnowledgeFaithfulnessAuditor.audit(
                "B树索引", "B树索引支持范围扫描操作，性能良好[1]。", negQualTriples).orElseThrow();
        assertThat(omittedNeg.riskLevel()).isEqualTo(FaithfulnessModels.RISK_CONTRADICTION_ALERT);
        assertThat(omittedNeg.contradictedClaims()).isEqualTo(1);
    }

    @Test
    void detectsUnsupportedNumbersAndCitationMismatchWithinPerformanceBudget() {
        List<EvidenceTripleInput> triples = List.of(
                new EvidenceTripleInput(1, "快速排序", "平均复杂度", "O(n log n)",
                        "快速排序平均时间复杂度为O(n log n)。", List.of()),
                new EvidenceTripleInput(2, "冒泡排序", "作用", "相邻元素交换排序",
                        "冒泡排序通过相邻元素交换排序。", List.of())
        );

        FaithfulnessAuditReport numReport = KnowledgeFaithfulnessAuditor.audit(
                "排序复杂度",
                "快速排序平均复杂度为O(n log n)，但需要额外99%缓存且最坏复杂度为O(n^3)[1]。",
                triples).orElseThrow();
        assertThat(numReport.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_UNSUPPORTED_NUMBER);

        // 引用错位：[2] 指向冒泡排序，但内容精确匹配 [1] 快速排序
        FaithfulnessAuditReport mismatch = KnowledgeFaithfulnessAuditor.audit(
                "快速排序", "快速排序平均复杂度为O(n log n)[2]。", triples).orElseThrow();
        assertThat(mismatch.claimVerdicts().getFirst().issueFlags()).contains(FaithfulnessModels.FLAG_CITATION_MISMATCH);

        // 24 声明 × 20 三元组压力测试必须远小于 50ms
        List<EvidenceTripleInput> manyTriples = new ArrayList<>();
        for (int i = 1; i <= 20; i++) {
            manyTriples.add(new EvidenceTripleInput(i, "核心概念" + i, "关联", "关键性质" + i,
                    "核心概念" + i + "具有关键性质" + i + "并用于软件工程分析。", List.of()));
        }
        StringBuilder longAnswer = new StringBuilder();
        for (int i = 1; i <= 24; i++) {
            int idx = ((i - 1) % 20) + 1;
            longAnswer.append("核心概念").append(idx).append("具有关键性质").append(idx).append("[").append(idx).append("]。");
        }
        long startNs = System.nanoTime();
        FaithfulnessAuditReport perfReport = KnowledgeFaithfulnessAuditor.audit("压测", longAnswer.toString(), manyTriples).orElseThrow();
        long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
        assertThat(perfReport.totalClaims()).isEqualTo(24);
        assertThat(elapsedMs).isLessThan(50L);
    }
}
