from __future__ import annotations

import unittest
from pathlib import Path

from config import Settings
from models import RetrieveRequest
from service import KnowledgeService


class FakeRetriever:
    def __init__(self):
        self.triples = [
            ["旅客", "动作", "交款取票"],
            ["订票", "处理逻辑", "旅客选中具体航班，输入预订票数，即可完成预订信息的填写"],
            ["订票", "说明", "通过身份验证的旅客，对有余票的航班进行订票操作"],
        ]

    def list_entities(self, space_id: int):
        return ["旅客", "订票", "航班"]

    def list_triples(self, space_id: int, limit: int = 5000):
        return list(self.triples)

    def search(self, entity_name: str, relation: str | None, space_id: int):
        return [t for t in self.triples if t[0] == entity_name or t[2] == entity_name]

    def close(self):
        pass


class FakeScorer:
    def score(self, question: str, triples):
        return [
            0.95 if t[1] == "说明" else 0.70 if t[1] == "处理逻辑" else 0.30
            for t in triples
        ]


class HybridRetrievalTests(unittest.TestCase):
    def make_service(self) -> KnowledgeService:
        settings = Settings.from_env()
        service = KnowledgeService(settings)
        service.retriever = FakeRetriever()
        service.resolver.retriever = service.retriever
        service.scorer = FakeScorer()
        return service

    def test_hybrid_supplement_recovers_booking_explanation_from_synonym_question(self):
        service = self.make_service()
        response = service.retrieve(
            RetrieveRequest(question="旅客通过身份验证后，就可以预订任何航班吗？", spaceId=2, topK=20)
        )
        triples = [(t.subject, t.predicate, t.object) for t in response.triples]
        self.assertIn(("订票", "说明", "通过身份验证的旅客，对有余票的航班进行订票操作"), triples)

    def test_untruncated_baseline_skips_hybrid_supplement(self):
        service = self.make_service()
        response = service.retrieve(
            RetrieveRequest(question="旅客通过身份验证后，就可以预订任何航班吗？", spaceId=2, topK=0)
        )
        triples = [(t.subject, t.predicate, t.object) for t in response.triples]
        self.assertEqual(triples, [("旅客", "动作", "交款取票")])

    def test_nebula_list_triples_failure_propagates_honestly_instead_of_returning_empty(self):
        service = self.make_service()

        def failing_list_triples(space_id: int, limit: int = 5000):
            raise RuntimeError("NebulaGraph connection lost")

        service.retriever.list_triples = failing_list_triples
        with self.assertRaisesRegex(RuntimeError, "NebulaGraph connection lost"):
            service.retrieve(
                RetrieveRequest(question="旅客如何取票？", spaceId=2, topK=20)
            )


if __name__ == "__main__":
    unittest.main()
