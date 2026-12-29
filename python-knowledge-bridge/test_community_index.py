from __future__ import annotations

import unittest
from pathlib import Path
from unittest.mock import MagicMock

from community_index import TopicCommunityIndex
from config import Settings
from models import RetrieveRequest, TripleProvenance
from service import KnowledgeService


class TestTopicCommunityIndex(unittest.TestCase):
    def setUp(self) -> None:
        self.triples = [
            ["需求分析", "前置于", "概要设计"],
            ["概要设计", "前置于", "详细设计"],
            ["需求分析", "产出", "软件需求规格说明书"],
            ["黑盒测试", "包含", "等价类划分"],
            ["黑盒测试", "包含", "边界值分析"],
            ["白盒测试", "包含", "路径覆盖"],
        ]
        self.provenance = {
            "需求分析|||前置于|||概要设计": TripleProvenance(section="需求与设计阶段"),
            "概要设计|||前置于|||详细设计": TripleProvenance(section="需求与设计阶段"),
            "需求分析|||产出|||软件需求规格说明书": TripleProvenance(section="需求与设计阶段"),
            "黑盒测试|||包含|||等价类划分": TripleProvenance(section="软件测试方法"),
            "黑盒测试|||包含|||边界值分析": TripleProvenance(section="软件测试方法"),
            "白盒测试|||包含|||路径覆盖": TripleProvenance(section="软件测试方法"),
        }

    def test_deterministic_community_partition_and_global_activation(self) -> None:
        idx1 = TopicCommunityIndex(self.triples, self.provenance)
        idx2 = TopicCommunityIndex(self.triples, self.provenance)
        self.assertGreaterEqual(idx1.community_count, 2)
        self.assertTrue(idx1.should_activate_dual_level("请系统对比软件工程各阶段的联系与区别", ["需求分析"]))
        self.assertTrue(idx1.should_activate_dual_level("需求与测试怎么衔接", ["需求分析", "黑盒测试"]))

        hits1, bridges1 = idx1.retrieve_communities("对比各阶段", ["需求分析", "黑盒测试"], max_communities=2)
        hits2, bridges2 = idx2.retrieve_communities("对比各阶段", ["需求分析", "黑盒测试"], max_communities=2)
        self.assertEqual([h.community_id for h in hits1], [h.community_id for h in hits2])
        self.assertEqual(bridges1, bridges2)
        self.assertEqual(len(hits1), 2)
        self.assertTrue(all(h.summary for h in hits1))

    def test_space1_and_topk0_strictly_isolated_from_dual_level(self) -> None:
        settings = Settings(
            bridge_root=Path("."),
            project_root=Path("."),
            nebula_host="localhost",
            nebula_port=9669,
            nebula_account="root",
            nebula_password="nebula",
            scoring_model_path=Path("."),
            scoring_device="cpu",
            default_space_id=1,
            host="127.0.0.1",
            port=8999,
            entity_cache_seconds=300,
            dual_level_community_enabled=True,
        )
        service = KnowledgeService(settings)
        service.retriever = MagicMock()
        service.retriever.list_triples.return_value = self.triples
        service.retriever.search.return_value = [self.triples[0]]
        service.resolver = MagicMock()
        from models import EntityHit
        service.resolver.resolve.return_value = [
            EntityHit(raw_text="需求分析", canonical_name="需求分析", source="mock", confidence=0.95)
        ]
        service.scorer = MagicMock()
        service.scorer.score.side_effect = lambda q, ts, **kw: [0.9 for _ in ts]

        resp_space1 = service.retrieve(
            RetrieveRequest(question="请系统对比软件工程各阶段的区别", space_id=1, top_k=10)
        )
        self.assertEqual(resp_space1.retrieval_level, "LOW_LEVEL")
        self.assertEqual(resp_space1.community_summaries, [])

        resp_topk0 = service.retrieve(
            RetrieveRequest(question="请系统对比软件工程各阶段的区别", space_id=3, top_k=0)
        )
        self.assertEqual(resp_topk0.retrieval_level, "LOW_LEVEL")
        self.assertEqual(resp_topk0.community_summaries, [])

        resp_space3 = service.retrieve(
            RetrieveRequest(question="请系统对比软件工程各阶段的区别", space_id=3, top_k=10)
        )
        self.assertEqual(resp_space3.retrieval_level, "DUAL_LEVEL")
        self.assertGreaterEqual(len(resp_space3.community_summaries), 1)


if __name__ == "__main__":
    unittest.main()
