from __future__ import annotations

import asyncio
import sys
import unittest
from pathlib import Path

import httpx
import torch

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

import app as bridge_app  # noqa: E402
from config import Settings, WRITABLE_GRAPH_SPACES  # noqa: E402
from models import EntityHit, RetrieveRequest  # noqa: E402
from scoring import SemanticScorer  # noqa: E402
from service import KnowledgeService  # noqa: E402


class FakeTwoArgScorer:
    """模拟历史仅接收 (question, triples) 两个参数的测试桩，验证向后兼容。"""

    def __init__(self, mapping: dict[str, float] | None = None):
        self.mapping = mapping or {}
        self.calls = 0

    def score(self, question: str, triples):
        self.calls += 1
        out = []
        for t in triples:
            text = " ".join(str(x) for x in t)
            out.append(float(self.mapping.get(text, 0.42)))
        return out


class FakeEmbeddingModel:
    def __init__(self):
        self.encoded_batches: list[list[str]] = []

    def encode(self, sentences, convert_to_tensor=True, batch_size=16, show_progress_bar=False):
        batch = [str(s) for s in sentences]
        self.encoded_batches.append(batch)
        rows = []
        for text in batch:
            h = sum((idx + 1) * ord(ch) for idx, ch in enumerate(text))
            vec = [
                float((h % 97) + 1),
                float(((h // 7) % 89) + 1),
                float(((h // 13) % 83) + 1),
                float((len(text) % 53) + 1),
            ]
            rows.append(vec)
        return torch.tensor(rows, dtype=torch.float32)


class FakeUtil:
    @staticmethod
    def cos_sim(a: torch.Tensor, b: torch.Tensor) -> torch.Tensor:
        a_norm = torch.nn.functional.normalize(a, p=2, dim=-1)
        b_norm = torch.nn.functional.normalize(b, p=2, dim=-1)
        return torch.matmul(a_norm, b_norm.transpose(0, 1))


class PprAndSnapshotTests(unittest.TestCase):
    def setUp(self) -> None:
        self._orig_settings = bridge_app.settings
        self._orig_service = bridge_app.knowledge_service

    def tearDown(self) -> None:
        bridge_app.settings = self._orig_settings
        bridge_app.knowledge_service = self._orig_service

    def _make_settings(
        self,
        *,
        default_space_id: int = 3,
        internal_token: str = "bridge-secret-123",
        hybrid_ppr_enabled: bool = True,
        scoring_cache_size: int = 2048,
    ) -> Settings:
        base = Settings.from_env()
        return Settings(
            bridge_root=base.bridge_root,
            project_root=base.project_root,
            nebula_host=base.nebula_host,
            nebula_port=base.nebula_port,
            nebula_account=base.nebula_account,
            nebula_password=base.nebula_password,
            scoring_model_path=base.scoring_model_path,
            scoring_device=base.scoring_device,
            default_space_id=default_space_id,
            host=base.host,
            port=base.port,
            entity_cache_seconds=300,
            provenance_sidecar_path=None,
            provenance_sidecars={3: base.bridge_root / "nebula" / "missing-sidecar.json"},
            writable_space_ids=WRITABLE_GRAPH_SPACES,
            internal_token=internal_token,
            hybrid_ppr_enabled=hybrid_ppr_enabled,
            scoring_cache_size=scoring_cache_size,
        )

    async def _request(self, method: str, path: str, **kwargs) -> httpx.Response:
        transport = httpx.ASGITransport(app=bridge_app.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            return await client.request(method, path, **kwargs)

    def test_ppr_recovers_two_hop_bridge_triple_on_space3(self):
        from ppr_hybrid_ranker import PprHybridIndex

        # 构造 2-hop 关键桥接链：需求规格说明 -> 等价类划分 -> 输入有效域 -> 测试用例
        # 其中中间桥接边 "等价类划分 -> 划分 -> 输入有效域" 与问题无直接实体重叠，但连接两端种子路径
        catalog = [
            ["需求规格说明", "导出方法", "等价类划分"],
            ["等价类划分", "划分", "输入有效域"],
            ["输入有效域", "生成", "测试用例"],
        ]
        # 挂载 16 条泛化枢纽 "软件测试" 的高噪声边
        for i in range(1, 17):
            catalog.append(["软件测试", f"包含泛化章节{i}", f"附录知识点{i}"])
        catalog.append(["需求规格说明", "属于学科", "软件测试"])
        catalog.append(["测试用例", "属于学科", "软件测试"])

        index = PprHybridIndex(catalog)
        supplements = index.supplement_candidates(
            question="需求规格说明如何通过中间步骤得到测试用例",
            seed_entities=["需求规格说明", "测试用例"],
            relation=None,
            max_add=8,
        )
        supp_keys = {tuple(item) for item in supplements}
        self.assertIn(("等价类划分", "划分", "输入有效域"), supp_keys)

        # 验证融合重排：即使中间桥接边的字面稠密分略低于枢纽噪声边，PPR 双端传播也会将其排入 Top-5
        candidates = list(catalog)
        dense_scores = []
        for s, p, o in candidates:
            if s == "软件测试":
                dense_scores.append(0.54)
            elif (s, p, o) == ("等价类划分", "划分", "输入有效域"):
                dense_scores.append(0.51)
            else:
                dense_scores.append(0.66)

        ranked_triples, ranked_scores = index.fuse_and_rank(
            question="需求规格说明如何通过中间步骤得到测试用例",
            seed_entities=["需求规格说明", "测试用例"],
            candidate_triples=candidates,
            dense_scores=dense_scores,
            top_k=5,
        )
        top5_keys = {tuple(t) for t in ranked_triples}
        self.assertIn(("需求规格说明", "导出方法", "等价类划分"), top5_keys)
        self.assertIn(("等价类划分", "划分", "输入有效域"), top5_keys)
        self.assertIn(("输入有效域", "生成", "测试用例"), top5_keys)
        self.assertTrue(all(0.0 <= sc <= 1.0 for sc in ranked_scores))

    def test_space1_and_topk0_bypass_ppr_completely_and_zero_match_no_noise(self):
        cfg = self._make_settings(default_space_id=1, hybrid_ppr_enabled=True)
        svc = KnowledgeService(cfg)
        catalog = [
            ["机票预订", "步骤", "选择航班"],
            ["选择航班", "下一步", "填写乘机人"],
            ["无关概念甲", "关联", "无关概念乙"],
        ]
        svc.retriever.list_triples = lambda sid: list(catalog)
        svc.retriever.search = lambda entity_name, relation=None, space_id=1: [
            row for row in catalog if row[0] == entity_name or row[2] == entity_name
        ]
        svc.resolver.resolve = lambda question, supplied_entities=None, history_entities=None, space_id=1: [
            EntityHit(raw_text="机票预订", canonical_name="机票预订", source="exact", confidence=1.0)
        ]
        svc.scorer = FakeTwoArgScorer({
            "机票预订 步骤 选择航班": 0.88,
            "选择航班 下一步 填写乘机人": 0.50,
            "无关概念甲 关联 无关概念乙": 0.95,
        })

        # space_id=1 严禁启用 PPR 补召回（即使无关概念乙 dense 分更高也不会混入）
        res_s1 = svc.retrieve(RetrieveRequest(question="机票预订流程", space_id=1, top_k=5))
        s1_triples = [(t.subject, t.predicate, t.object) for t in res_s1.triples]
        self.assertEqual(s1_triples, [("机票预订", "步骤", "选择航班")])

        # top_k=0 原始消融模式在 space_id=3 同样严格不触发补全与截断
        res_ablation = svc.retrieve(RetrieveRequest(question="机票预订流程", space_id=3, top_k=0))
        ablation_triples = [(t.subject, t.predicate, t.object) for t in res_ablation.triples]
        self.assertEqual(ablation_triples, [("机票预订", "步骤", "选择航班")])

        # space_id=3 零匹配查询不混入未激活噪声边
        svc.resolver.resolve = lambda question, supplied_entities=None, history_entities=None, space_id=3: []
        res_empty = svc.retrieve(RetrieveRequest(question="完全不存在的火星词汇xyz", space_id=3, top_k=5))
        self.assertEqual(res_empty.triples, [])
        self.assertFalse(res_empty.has_evidence)

    def test_semantic_scorer_lru_cache_hits_and_space_invalidation(self):
        cfg = self._make_settings(scoring_cache_size=64)
        scorer = SemanticScorer(cfg)
        fake_model = FakeEmbeddingModel()
        scorer._model = fake_model
        scorer._util = FakeUtil()

        triples = [
            ["黑盒测试", "方法", "等价类划分"],
            ["黑盒测试", "方法", "边界值分析"],
            ["白盒测试", "关注", "内部逻辑路径"],
        ]
        first_scores = scorer.score("黑盒测试有哪些方法", triples, space_id=3)
        self.assertEqual(len(first_scores), 3)
        # 第一次：编码 1 个问题 + 3 条新三元组（可合批或分批，共 4 条文本）
        first_total_encoded = sum(len(b) for b in fake_model.encoded_batches)
        self.assertEqual(first_total_encoded, 4)

        fake_model.encoded_batches.clear()
        second_scores = scorer.score("黑盒测试有哪些方法", triples, space_id=3)
        # 第二次：3 条三元组全部命中 LRU 缓存，仅需编码 1 条问题文本，且余弦分完全一致
        second_total_encoded = sum(len(b) for b in fake_model.encoded_batches)
        self.assertEqual(second_total_encoded, 1)
        for a, b in zip(first_scores, second_scores):
            self.assertAlmostEqual(a, b, places=5)

        # 写入 space_id=2 缓存后，仅失效 space_id=3 不影响 space_id=2
        scorer.score("软件工程阶段", [["需求分析", "前置于", "概要设计"]], space_id=2)
        scorer.invalidate_space(3)
        fake_model.encoded_batches.clear()
        scorer.score("软件工程阶段", [["需求分析", "前置于", "概要设计"]], space_id=2)
        self.assertEqual(sum(len(b) for b in fake_model.encoded_batches), 1)
        fake_model.encoded_batches.clear()
        scorer.score("黑盒测试有哪些方法", triples, space_id=3)
        self.assertEqual(sum(len(b) for b in fake_model.encoded_batches), 4)

    def test_graph_snapshot_requires_internal_token_and_forbids_space1_space2(self):
        cfg = self._make_settings(internal_token="bridge-secret-123")
        svc = KnowledgeService(cfg)
        svc.retriever.list_triples = lambda sid: [
            ["黑盒测试", "前置于", "等价类划分"],
            ["等价类划分", "设计", "测试用例"],
        ]
        bridge_app.settings = cfg
        bridge_app.knowledge_service = svc

        # 1. 无令牌 -> 401
        r_no_tok = asyncio.run(self._request("GET", "/internal/knowledge/graph-snapshot?spaceId=3"))
        self.assertEqual(r_no_tok.status_code, 401)

        # 2. 错令牌 -> 403
        r_bad_tok = asyncio.run(
            self._request(
                "GET",
                "/internal/knowledge/graph-snapshot?spaceId=3",
                headers={"X-Internal-Token": "wrong-token"},
            )
        )
        self.assertEqual(r_bad_tok.status_code, 403)

        # 3. spaceId=1 与 spaceId=2 -> 403（严格保护只读空间快照边界）
        headers = {"X-Internal-Token": "bridge-secret-123"}
        for forbidden_sid in (1, 2):
            r_forbidden = asyncio.run(
                self._request(
                    "GET",
                    f"/internal/knowledge/graph-snapshot?spaceId={forbidden_sid}",
                    headers=headers,
                )
            )
            self.assertEqual(r_forbidden.status_code, 403)

        # 4. spaceId=3 -> 200 并返回完整规范实体与三元组快照
        r_ok = asyncio.run(
            self._request("GET", "/internal/knowledge/graph-snapshot?spaceId=3", headers=headers)
        )
        self.assertEqual(r_ok.status_code, 200)
        payload = r_ok.json()
        self.assertEqual(payload["spaceId"], 3)
        self.assertEqual(payload["tripleCount"], 2)
        self.assertEqual(payload["entityCount"], 3)
        self.assertEqual(set(payload["entities"]), {"黑盒测试", "等价类划分", "测试用例"})
        self.assertEqual(
            payload["triples"],
            [["黑盒测试", "前置于", "等价类划分"], ["等价类划分", "设计", "测试用例"]],
        )


if __name__ == "__main__":
    unittest.main()
