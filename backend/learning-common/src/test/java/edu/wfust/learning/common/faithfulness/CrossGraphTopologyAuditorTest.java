package edu.wfust.learning.common.faithfulness;

import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.CandidateTriple;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.CrossGraphFinding;
import edu.wfust.learning.common.faithfulness.CrossGraphTopologyAuditor.ExistingTriple;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class CrossGraphTopologyAuditorTest {

    @Test
    void detectsMultiHopPrereqCycleAcrossForwardAndInversePredicates() {
        // 存量图谱：A 前置于 B (A -> B)；C 先修 B (归一化后同样为 B -> C)
        List<ExistingTriple> existing = List.of(
                new ExistingTriple("程序设计基础", "前置于", "数据结构"),
                new ExistingTriple("算法设计与分析", "先修", "数据结构")
        );
        // 待审校新课件：尝试插入 C 前置于 A (C -> A)，将闭合 3 跳有向环：算法设计与分析 -> 程序设计基础 -> 数据结构 -> 算法设计与分析
        List<CandidateTriple> candidates = List.of(
                new CandidateTriple("cand-1", "算法设计与分析", "前置于", "程序设计基础")
        );

        Map<String, CrossGraphFinding> findings = CrossGraphTopologyAuditor.audit(
                candidates, existing, Set.of("程序设计基础", "数据结构", "算法设计与分析"));

        CrossGraphFinding f = findings.get("cand-1");
        assertNotNull(f);
        assertTrue(f.hasBlockingConflict());
        assertTrue(f.flags().contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_PREREQ_CYCLE));
        assertTrue(f.conflictDetail().contains("程序设计基础"));
        assertTrue(f.conflictDetail().contains("数据结构"));
        assertTrue(f.conflictDetail().contains("算法设计与分析"));
    }

    @Test
    void detectsCrossGraphAsymmetricAndOppositePolarityConflicts() {
        List<ExistingTriple> existing = List.of(
                new ExistingTriple("黑盒测试", "前置于", "等价类划分"),
                new ExistingTriple("UDP协议", "支持", "无连接传输"),
                new ExistingTriple("TCP协议", "不支持", "广播通信")
        );
        List<CandidateTriple> candidates = List.of(
                new CandidateTriple("c-asym", "等价类划分", "前置于", "黑盒测试"),
                new CandidateTriple("c-opp1", "UDP协议", "不支持", "无连接传输"),
                new CandidateTriple("c-opp2", "TCP协议", "支持", "广播通信"),
                new CandidateTriple("c-clean", "边界值分析", "补充", "等价类划分")
        );

        Map<String, CrossGraphFinding> findings = CrossGraphTopologyAuditor.audit(candidates, existing, Set.of());

        CrossGraphFinding asym = findings.get("c-asym");
        assertTrue(asym.hasBlockingConflict());
        assertTrue(asym.flags().contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_ASYMMETRIC_CONFLICT));

        CrossGraphFinding opp1 = findings.get("c-opp1");
        assertTrue(opp1.hasBlockingConflict());
        assertTrue(opp1.flags().contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT));

        CrossGraphFinding opp2 = findings.get("c-opp2");
        assertTrue(opp2.hasBlockingConflict());
        assertTrue(opp2.flags().contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_OPPOSITE_CONFLICT));

        CrossGraphFinding clean = findings.get("c-clean");
        assertFalse(clean.hasBlockingConflict());
        assertTrue(clean.flags().isEmpty());
    }

    @Test
    void terminatesSafelyWhenExistingGraphAlreadyContainsDirtyCycle() {
        // 存量含历史局部脏环 X <-> Y，验证对无关合法新边 M -> N 有界终止且零误报
        List<ExistingTriple> existing = List.of(
                new ExistingTriple("脏节点X", "前置于", "脏节点Y"),
                new ExistingTriple("脏节点Y", "前置于", "脏节点X")
        );
        List<CandidateTriple> candidates = List.of(
                new CandidateTriple("c-safe", "单元测试", "前置于", "集成测试")
        );

        Map<String, CrossGraphFinding> findings = CrossGraphTopologyAuditor.audit(candidates, existing, Set.of());
        CrossGraphFinding safe = findings.get("c-safe");
        assertNotNull(safe);
        assertFalse(safe.hasBlockingConflict());
        assertFalse(safe.flags().contains(CrossGraphTopologyAuditor.FLAG_CROSS_GRAPH_PREREQ_CYCLE));
    }

    @Test
    void suggestsPostHocCanonicalEntityMergeWithoutBlockingSelection() {
        Set<String> existingEntities = Set.of("SpringBoot", "TCP协议", "等价类划分");
        List<CandidateTriple> candidates = List.of(
                new CandidateTriple("c-canon", "SpringBoot框架", "集成", "TCP 协议")
        );

        Map<String, CrossGraphFinding> findings = CrossGraphTopologyAuditor.audit(
                candidates, List.of(), existingEntities);

        CrossGraphFinding canon = findings.get("c-canon");
        assertNotNull(canon);
        assertFalse(canon.hasBlockingConflict(), "单纯同义实体归并建议不强制阻断默认勾选");
        assertTrue(canon.flags().contains(CrossGraphTopologyAuditor.FLAG_ENTITY_CANONICAL_SUGGESTION));
        assertEquals("SpringBoot", canon.canonicalSubjectSuggestion());
        assertEquals("TCP协议", canon.canonicalObjectSuggestion());
    }
}
