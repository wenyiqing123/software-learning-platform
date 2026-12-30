from __future__ import annotations

import types
import unittest
from pathlib import Path
from unittest.mock import patch

import sys

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

from config import Settings
from models import RetrieveRequest, TripleUpsertItem, TriplesUpsertRequest
from service import KnowledgeService


class FakeRetriever:
    def __init__(self) -> None:
        self.search_calls = 0

    def search(self, entity_name: str, relation: str | None = None, space_id: int | None = None):
        self.search_calls += 1
        return [["需求分析", "包含", "用例建模"]]

    def list_entities(self, space_id: int):
        return ["需求分析", "用例建模"]

    def list_triples(self, space_id: int):
        return [["需求分析", "包含", "用例建模"]]

    def upsert_triples(self, space_id: int, triples):
        return {
            "insertedVertices": 1,
            "insertedEdges": len(triples),
            "skippedDuplicates": 0,
            "failedItems": [],
            "affectedEntities": ["需求分析"],
        }

    def close(self) -> None:
        pass


class FakeScorer:
    def __init__(self) -> None:
        self.calls = 0

    def score(self, question: str, triples, space_id: int = 3):
        self.calls += 1
        return [0.9 for _ in triples]


class RetrieveCacheTests(unittest.TestCase):
    def _build_service(self) -> tuple[KnowledgeService, FakeRetriever, FakeScorer]:
        settings = Settings(
            project_root=BRIDGE_DIR,
            bridge_root=BRIDGE_DIR,
            nebula_host="127.0.0.1",
            nebula_port=9669,
            nebula_account="root",
            nebula_password="nebula",
            scoring_model_path=None,
            scoring_device="cpu",
            host="127.0.0.1",
            port=8999,
            default_space_id=3,
            entity_cache_seconds=300,
        )
        svc = KnowledgeService(settings)
        fake_retriever = FakeRetriever()
        fake_scorer = FakeScorer()
        svc.retriever = fake_retriever
        svc.resolver.retriever = fake_retriever
        svc.scorer = fake_scorer
        return svc, fake_retriever, fake_scorer

    def test_retrieve_cache_hits_and_invalidates_on_upsert(self):
        svc, retriever, scorer = self._build_service()
        req = RetrieveRequest(question="什么是需求分析？", entities=["需求分析"], space_id=3, top_k=5)

        first = svc.retrieve(req)
        second = svc.retrieve(req)

        self.assertEqual(first.has_evidence, True)
        self.assertEqual(second.prompt, first.prompt)
        self.assertEqual(retriever.search_calls, 1)
        self.assertEqual(scorer.calls, 1)

        # 返回深拷贝，防止调用方原地修改污染缓存
        first.triples.clear()
        third = svc.retrieve(req)
        self.assertEqual(len(third.triples), 1)
        self.assertEqual(retriever.search_calls, 1)

        # upsert Space 3 后精准失效对应空间查询缓存
        svc.upsert_triples(
            TriplesUpsertRequest(
                space_id=3,
                triples=[TripleUpsertItem(subject="需求分析", predicate="关联", object="软件设计")],
            )
        )
        svc.retrieve(req)
        self.assertEqual(retriever.search_calls, 2)
        self.assertEqual(scorer.calls, 2)


if __name__ == "__main__":
    unittest.main()
