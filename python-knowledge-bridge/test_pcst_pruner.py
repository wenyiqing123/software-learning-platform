import unittest

from pcst_pruner import prune_connected_subgraph


class PcstPrunerTest(unittest.TestCase):
    def test_prefers_connected_chain_and_drops_isolated_noise(self):
        triples = [
            ["需求分析", "输出", "SRS"],
            ["SRS", "指导", "系统设计"],
            ["系统设计", "包含", "模块划分"],
            ["孤立概念A", "无关", "孤立概念B"],
            ["无关概念C", "无关", "无关概念D"],
        ]
        scores = [0.95, 0.90, 0.85, 0.25, 0.15]

        kept, kept_scores = prune_connected_subgraph(triples, scores, top_k=3, edge_cost=0.30)
        self.assertEqual(len(kept), 3)
        self.assertNotIn(["孤立概念A", "无关", "孤立概念B"], kept)
        self.assertNotIn(["无关概念C", "无关", "无关概念D"], kept)
        self.assertEqual(kept[0], ["需求分析", "输出", "SRS"])
        self.assertEqual(len(kept_scores), 3)

    def test_bridges_high_value_disconnected_component_within_hops(self):
        triples = [
            ["黑盒测试", "包括", "等价类划分"],
            ["等价类划分", "配合", "边界值分析"],
            ["边界值分析", "检测", "临界缺陷"],
            ["孤立噪声", "关联", "噪声尾"],
        ]
        # 种子边最高分 + 远端高分边中间通过中等桥边相连
        scores = [0.98, 0.35, 0.94, 0.05]

        kept, _ = prune_connected_subgraph(triples, scores, top_k=3, edge_cost=0.30, max_bridge_hops=2)
        self.assertIn(["黑盒测试", "包括", "等价类划分"], kept)
        self.assertIn(["边界值分析", "检测", "临界缺陷"], kept)
        self.assertIn(["等价类划分", "配合", "边界值分析"], kept)
        self.assertNotIn(["孤立噪声", "关联", "噪声尾"], kept)

    def test_preserves_minimum_evidence_on_sparse_disconnected_graph(self):
        triples = [
            ["A", "r1", "B"],
            ["C", "r2", "D"],
        ]
        scores = [0.8, 0.7]
        kept, _ = prune_connected_subgraph(triples, scores, top_k=2, min_kept=2)
        self.assertEqual(len(kept), 2)


if __name__ == "__main__":
    unittest.main()
