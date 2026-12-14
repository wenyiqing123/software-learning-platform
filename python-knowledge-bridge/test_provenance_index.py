from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

from config import Settings
from models import RetrieveRequest
from nebula.export_provenance_sidecar import (
    build_provenance_sidecar,
    extract_verbatim_sentence_from_chunk,
)
from provenance_index import ProvenanceIndex
from service import KnowledgeService


class _FakeRetriever:
    def __init__(self) -> None:
        self.triples = [
            ["问题定义", "目标", "弄清用户需要计算机解决的问题根本所在"],
            ["订票", "说明", "通过身份验证的旅客，对有余票的航班进行订票操作"],
        ]

    def list_entities(self, space_id: int):
        return ["问题定义", "订票"]

    def list_triples(self, space_id: int, limit: int = 5000):
        return list(self.triples)

    def search(self, entity_name: str, relation: str | None, space_id: int):
        return [t for t in self.triples if t[0] == entity_name or t[2] == entity_name]

    def close(self) -> None:
        pass


class _FakeScorer:
    def score(self, question: str, triples):
        return [0.92 for _ in triples]


class ProvenanceIndexTests(unittest.TestCase):
    def _make_sidecar_file(self, directory: Path) -> Path:
        sidecar = directory / "space2_provenance.json"
        payload = {
            "schemaVersion": "ekg-provenance-v1",
            "spaceId": 2,
            "entries": {
                "问题定义\t目标\t弄清用户需要计算机解决的问题根本所在": {
                    "sourceDocument": "CH3项目可行性研究.pptx",
                    "section": "可行性研究任务",
                    "slideNumbers": [6],
                    "evidenceQuote": "其目的是弄清用户需要计算机解决的问题根本所在，以及项目所需的资源和经费。",
                    "qualifiers": [{"kind": "scope", "text": "拟研发的新软件"}],
                }
            },
        }
        sidecar.write_text(json.dumps(payload, ensure_ascii=False), encoding="utf-8")
        return sidecar

    def _make_service(self, sidecar_path: Path) -> KnowledgeService:
        base = Settings.from_env()
        settings = Settings(
            bridge_root=base.bridge_root,
            project_root=base.project_root,
            nebula_host=base.nebula_host,
            nebula_port=base.nebula_port,
            nebula_account=base.nebula_account,
            nebula_password=base.nebula_password,
            scoring_model_path=base.scoring_model_path,
            scoring_device=base.scoring_device,
            default_space_id=base.default_space_id,
            host=base.host,
            port=base.port,
            entity_cache_seconds=base.entity_cache_seconds,
            provenance_sidecar_path=sidecar_path,
        )
        service = KnowledgeService(settings)
        service.retriever = _FakeRetriever()
        service.resolver.retriever = service.retriever
        service.scorer = _FakeScorer()
        return service

    def test_space2_attaches_provenance_while_space1_and_top_k_zero_stay_clean(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            sidecar = self._make_sidecar_file(Path(tmp))
            service = self._make_service(sidecar)

            # space_id=2 常规检索应附带课件溯源
            res_space2 = service.retrieve(
                RetrieveRequest(question="问题定义的目标是什么？", entities=["问题定义"], spaceId=2, topK=20)
            )
            self.assertEqual(len(res_space2.triples), 1)
            prov = res_space2.triples[0].provenance
            self.assertIsNotNone(prov)
            assert prov is not None
            self.assertEqual(prov.source_document, "CH3项目可行性研究.pptx")
            self.assertEqual(prov.section, "可行性研究任务")
            self.assertEqual(prov.slide_numbers, [6])
            self.assertIn("弄清用户需要计算机解决的问题根本所在", prov.evidence_quote or "")
            self.assertEqual(len(prov.qualifiers), 1)
            self.assertEqual(prov.qualifiers[0].kind, "scope")

            # space_id=1（原始只读图空间）绝不附带旁路溯源
            res_space1 = service.retrieve(
                RetrieveRequest(question="问题定义的目标是什么？", entities=["问题定义"], spaceId=1, topK=20)
            )
            self.assertEqual(len(res_space1.triples), 1)
            self.assertIsNone(res_space1.triples[0].provenance)

            # topK=0（原始消融基线模式）绝不附带旁路溯源
            res_raw = service.retrieve(
                RetrieveRequest(question="问题定义的目标是什么？", entities=["问题定义"], spaceId=2, topK=0)
            )
            self.assertEqual(len(res_raw.triples), 1)
            self.assertIsNone(res_raw.triples[0].provenance)

    def test_missing_or_corrupt_sidecar_degrades_safely(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = Path(tmp) / "not-found.json"
            idx_missing = ProvenanceIndex(missing)
            self.assertEqual(idx_missing.size, 0)
            self.assertIsNone(idx_missing.lookup(2, "问题定义", "目标", "测试"))

            corrupt = Path(tmp) / "broken.json"
            corrupt.write_text("{not-valid-json", encoding="utf-8")
            idx_corrupt = ProvenanceIndex(corrupt)
            self.assertEqual(idx_corrupt.size, 0)
            self.assertIsNone(idx_corrupt.lookup(2, "问题定义", "目标", "测试"))

    def test_exporter_extracts_verbatim_quotes_and_ignores_unaccepted_verification(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            triples_jsonl = root / "triples.jsonl"
            triples_jsonl.write_text(
                "\n".join(
                    [
                        json.dumps(
                            {
                                "subject": "订票",
                                "predicate": "条件",
                                "object": "有余票",
                                "slide_numbers": [20],
                                "sections": ["数据流图示例"],
                                "source": "CH3项目可行性研究.pptx",
                            },
                            ensure_ascii=False,
                        ),
                        json.dumps(
                            {
                                "subject": "未命中实体",
                                "predicate": "包含",
                                "object": "外部臆造项",
                                "slide_numbers": [20],
                                "sections": ["数据流图示例"],
                                "source": "CH3项目可行性研究.pptx",
                            },
                            ensure_ascii=False,
                        ),
                    ]
                ),
                encoding="utf-8",
            )
            corpus_meta = root / "meta.json"
            chunk_text = "【数据流图示例（第20页）】只有通过身份验证且有余票的航班才能执行订票操作。系统随后生成账单。"
            corpus_meta.write_text(
                json.dumps(
                    [{"chunk_index": 0, "slides": [20], "section": "数据流图示例", "text": chunk_text}],
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )
            verify_json = root / "verification.json"
            verify_json.write_text(
                json.dumps(
                    {
                        "candidates": [
                            {
                                "triple": ["订票", "条件", "有余票"],
                                "origin": "current",
                                "status": "accepted",
                                "input_text": chunk_text,
                                "evidence": [{"quote": "只有通过身份验证且有余票的航班才能执行订票操作。"}],
                                "suggested_qualifiers": [{"kind": "condition", "text": "必须先通过身份验证"}],
                            },
                            {
                                "triple": ["未命中实体", "包含", "外部臆造项"],
                                "origin": "current",
                                "status": "not_supported",
                                "input_text": chunk_text,
                                "evidence": [{"quote": "编造的证据句"}],
                                "suggested_qualifiers": [{"kind": "condition", "text": "不应采纳"}],
                            },
                        ]
                    },
                    ensure_ascii=False,
                ),
                encoding="utf-8",
            )

            sidecar = build_provenance_sidecar(
                triples_jsonl=triples_jsonl,
                corpus_meta=corpus_meta,
                verification_jsons=[verify_json],
                space_id=2,
            )
            self.assertEqual(sidecar["tripleCount"], 2)
            accepted_entry = sidecar["entries"]["订票\t条件\t有余票"]
            self.assertEqual(accepted_entry["evidenceQuote"], "只有通过身份验证且有余票的航班才能执行订票操作。")
            self.assertEqual(accepted_entry["qualifiers"], [{"kind": "condition", "text": "必须先通过身份验证"}])

            unmatched_entry = sidecar["entries"]["未命中实体\t包含\t外部臆造项"]
            self.assertNotIn("evidenceQuote", unmatched_entry)
            self.assertNotIn("qualifiers", unmatched_entry)
            self.assertEqual(unmatched_entry["slideNumbers"], [20])

    def test_extract_verbatim_sentence_never_fabricates(self) -> None:
        chunk = "【可行性研究任务（第7页）】可行性研究的实质是大大压缩简化的系统分析和设计过程。"
        quote = extract_verbatim_sentence_from_chunk(chunk, "可行性研究", "系统分析")
        self.assertEqual(quote, "可行性研究的实质是大大压缩简化的系统分析和设计过程")
        self.assertIsNone(extract_verbatim_sentence_from_chunk(chunk, "区块链", "智能合约"))

    def test_bundled_space2_sidecar_loads_real_edc_entries(self) -> None:
        bundled = Path(__file__).resolve().parent / "nebula" / "space2_provenance.json"
        self.assertTrue(bundled.is_file(), "space2_provenance.json 必须随仓库一起内置")
        index = ProvenanceIndex(bundled)
        self.assertGreaterEqual(index.size, 900)
        hit = index.lookup(2, "问题定义", "输出", "问题定义报告")
        self.assertIsNotNone(hit)
        assert hit is not None
        self.assertEqual(hit.slide_numbers, [6])
        self.assertIn("问题定义报告", hit.evidence_quote or "")


if __name__ == "__main__":
    unittest.main()
