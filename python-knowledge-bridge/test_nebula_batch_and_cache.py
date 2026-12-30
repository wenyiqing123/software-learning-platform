from __future__ import annotations

import sys
import unittest
from pathlib import Path
from unittest.mock import MagicMock

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

from config import Settings
from models import RetrieveRequest
from nebula_retriever import NebulaRetriever
from service import KnowledgeService


class NebulaBatchTests(unittest.TestCase):
    def _settings(self) -> Settings:
        return Settings(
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

    def test_search_batch_executes_two_go_queries_for_multiple_entities(self):
        retriever = NebulaRetriever(self._settings())
        executed_nqls: list[str] = []
        fake_res = MagicMock()
        fake_res.is_succeeded.return_value = True
        fake_db = MagicMock()

        def fake_exec(nql: str):
            executed_nqls.append(nql)
            return fake_res

        fake_db.session.execute.side_effect = fake_exec
        retriever._parse_result = lambda _: [["需求分析", "包含", "用例建模"]]
        retriever._resolve_space_name = lambda sid: "multi_subject_kg"
        retriever._use_space_checked = lambda db, sid, name: None
        retriever._run_with_reconnect = lambda op: op(fake_db)

        rows = retriever.search_batch(["需求分析", "软件测试", "需求分析"], relation="包含", space_id=3)
        self.assertEqual(rows, [["需求分析", "包含", "用例建模"]])
        self.assertEqual(len(executed_nqls), 2)
        self.assertIn("GO FROM", executed_nqls[0])
        self.assertIn("REVERSELY", executed_nqls[1])
        self.assertIn("WHERE properties(edge).name == '包含'", executed_nqls[0])

    def test_service_uses_search_batch_when_multiple_entities_resolved(self):
        svc = KnowledgeService(self._settings())
        mock_retriever = MagicMock()
        mock_retriever.search_batch.return_value = [["需求分析", "先修", "软件设计"]]
        mock_retriever.list_entities.return_value = ["需求分析", "软件设计"]
        mock_retriever.list_triples.return_value = [["需求分析", "先修", "软件设计"]]
        svc.retriever = mock_retriever
        svc.resolver.retriever = mock_retriever
        mock_scorer = MagicMock()
        mock_scorer.score.return_value = [0.85]
        svc.scorer = mock_scorer

        res = svc.retrieve(RetrieveRequest(question="需求分析与软件设计关系", entities=["需求分析", "软件设计"], space_id=3, top_k=5))
        self.assertTrue(res.has_evidence)
        mock_retriever.search_batch.assert_called_once()
        mock_retriever.search.assert_not_called()


if __name__ == "__main__":
    unittest.main()
