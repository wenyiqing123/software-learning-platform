from __future__ import annotations

import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest.mock import patch

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

from config import Settings, WRITABLE_GRAPH_SPACES  # noqa: E402
from models import (  # noqa: E402
    EntityHit,
    RetrieveRequest,
    TripleProvenance,
    TripleUpsertItem,
    TriplesUpsertRequest,
)
from ppr_hybrid_ranker import PprHybridIndex  # noqa: E402
from provenance_index import ProvenanceIndex, make_triple_key  # noqa: E402
from service import KnowledgeService  # noqa: E402


class _DeterministicScorer:
    """按预设映射返回确定性稠密余弦分，用于精确验证 Recognition Memory 与 RRF 融合行为。"""

    def __init__(self, score_map: dict[tuple[str, str, str], float], default: float = 0.30):
        self.score_map = score_map
        self.default = default

    def score(self, question: str, triples, space_id: int = 3) -> list[float]:
        return [
            float(self.score_map.get((str(t[0]), str(t[1]), str(t[2])), self.default))
            for t in triples
        ]


class _InMemorySpaceRetriever:
    """内存态图空间检索桩，模拟 NebulaGraph 的 search / list_triples / upsert_triples。"""

    def __init__(self, initial_by_space: dict[int, list[list[str]]]):
        self.by_space: dict[int, list[list[str]]] = {
            sid: [list(row) for row in rows] for sid, rows in initial_by_space.items()
        }

    def list_entities(self, space_id: int) -> list[str]:
        seen = []
        seen_set = set()
        for s, _, o in self.by_space.get(int(space_id), []):
            for ent in (s, o):
                if ent not in seen_set:
                    seen_set.add(ent)
                    seen.append(ent)
        return seen

    def list_triples(self, space_id: int, limit: int = 5000) -> list[list[str]]:
        return [list(r) for r in self.by_space.get(int(space_id), [])[:limit]]

    def search(self, entity_name: str, relation: str | None = None, space_id: int = 3) -> list[list[str]]:
        rows = []
        for s, p, o in self.by_space.get(int(space_id), []):
            if relation and p != relation:
                continue
            if s == entity_name or o == entity_name:
                rows.append([s, p, o])
        return rows

    def upsert_triples(self, space_id: int, triples: list[tuple[str, str, str]]) -> dict:
        bucket = self.by_space.setdefault(int(space_id), [])
        existing_entities = set(self.list_entities(space_id))
        existing_triples = {tuple(r) for r in bucket}
        inserted_v = 0
        inserted_e = 0
        skipped = 0
        affected = []
        for s, p, o in triples:
            for ent in (s, o):
                if ent not in existing_entities:
                    existing_entities.add(ent)
                    inserted_v += 1
                if ent not in affected:
                    affected.append(ent)
            if (s, p, o) in existing_triples:
                skipped += 1
            else:
                bucket.append([s, p, o])
                existing_triples.add((s, p, o))
                inserted_e += 1
        return {
            "insertedVertices": inserted_v,
            "insertedEdges": inserted_e,
            "skippedDuplicates": skipped,
            "failedItems": [],
            "affectedEntities": affected,
        }

    def close(self) -> None:
        pass


class HippoRag2BipartitePprTests(unittest.TestCase):
    def _make_settings(
        self,
        *,
        default_space_id: int = 3,
        provenance_sidecars: dict[int, Path] | None = None,
        runtime_space3_path: Path | None = None,
        passage_weight: float = 0.05,
        recognition_filter: bool = True,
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
            provenance_sidecars=provenance_sidecars or {},
            runtime_space3_sidecar_path=runtime_space3_path,
            writable_space_ids=WRITABLE_GRAPH_SPACES,
            internal_token="bridge-secret-123",
            hybrid_ppr_enabled=True,
            scoring_cache_size=256,
            hybrid_ppr_passage_weight=passage_weight,
            hybrid_ppr_recognition_filter=recognition_filter,
        )

    def test_provenance_entries_for_space_snapshot_isolates_space1_and_returns_shallow_copy(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            s2_file = tmp_dir / "s2.json"
            s2_file.write_text(
                '{"entries": {"问题定义\\t输出\\t问题定义报告": {"sourceDocument": "CH3.pptx", "slideNumbers": [6], "evidenceQuote": "输出问题定义报告"}}}',
                encoding="utf-8",
            )
            s3_file = tmp_dir / "s3.json"
            s3_file.write_text(
                '{"entries": {"黑盒测试\\t包含\\t等价类划分": {"sourceDocument": "ST01.pptx", "slideNumbers": [12], "evidenceQuote": "黑盒测试包含等价类划分"}}}',
                encoding="utf-8",
            )
            index = ProvenanceIndex(
                sidecar_path=s2_file,
                enabled_space_ids=(1, 2, 3),
                space_sidecars={1: s2_file, 2: s2_file, 3: s3_file},
            )
            index.register_entries(
                3,
                {
                    make_triple_key("因果图法", "适用于", "多输入组合约束"): TripleProvenance(
                        source_document="教师答疑#19",
                        section="黑盒测试进阶",
                        evidence_quote="当输入条件存在组合约束时使用因果图法",
                        subject_name="软件测试",
                    )
                },
            )

            # space_id=1 必须绝对隔离返回空字典
            self.assertEqual(index.entries_for_space(1), {})
            # 未启用空间返回空字典
            self.assertEqual(index.entries_for_space(99), {})

            s2_snap = index.entries_for_space(2)
            self.assertEqual(len(s2_snap), 1)
            self.assertIn(make_triple_key("问题定义", "输出", "问题定义报告"), s2_snap)

            s3_snap = index.entries_for_space(3)
            self.assertEqual(len(s3_snap), 2)
            self.assertIn(make_triple_key("因果图法", "适用于", "多输入组合约束"), s3_snap)

            # 篡改返回快照绝不影响内部存储（浅拷贝保护）
            s3_snap.clear()
            self.assertEqual(len(index.entries_for_space(3)), 2)

    def test_bipartite_passage_node_recovers_cross_triple_concepts_in_same_slide_excerpt(self):
        # 同一页课件同一摘录下的两条三元组无任何直接共享实体：
        # (可行性研究报告, 核心组成部分, 成本效益分析结论)  与  (净现值与投资回收期, 量化评估, 项目经济可行性)
        shared_quote = (
            "可行性研究报告的核心组成部分包括成本效益分析结论，"
            "通常采用净现值与投资回收期量化评估项目经济可行性。"
        )
        triples = [
            ["可行性研究报告", "核心组成部分", "成本效益分析结论"],
            ["净现值与投资回收期", "量化评估", "项目经济可行性"],
            ["数据字典", "定义", "数据流图中各要素的具体含义"],
            ["状态转换图", "刻画", "系统随外部事件发生的状态迁移"],
        ]
        prov_map = {
            make_triple_key("可行性研究报告", "核心组成部分", "成本效益分析结论"): TripleProvenance(
                source_document="CH3项目可行性研究.pptx",
                section="成本效益分析",
                slide_numbers=[31],
                evidence_quote=shared_quote,
            ),
            make_triple_key("净现值与投资回收期", "量化评估", "项目经济可行性"): TripleProvenance(
                source_document="CH3项目可行性研究.pptx",
                section="成本效益分析",
                slide_numbers=[31],
                evidence_quote=shared_quote,
            ),
            make_triple_key("数据字典", "定义", "数据流图中各要素的具体含义"): TripleProvenance(
                source_document="CH3项目可行性研究.pptx",
                section="数据字典",
                slide_numbers=[40],
                evidence_quote="数据字典集中定义数据流图中各要素的具体含义。",
            ),
        }

        # 对照基线：无双部图段落节点时，仅靠 "可行性研究报告" 无法跨过断开的组件召回第二条三元组
        plain_index = PprHybridIndex(triples)
        plain_supp = plain_index.supplement_candidates(
            question="可行性研究报告还涉及哪些内容",
            seed_entities=["可行性研究报告"],
            existing_seen={("可行性研究报告", "核心组成部分", "成本效益分析结论")},
        )
        self.assertNotIn(["净现值与投资回收期", "量化评估", "项目经济可行性"], plain_supp)

        # 实验组：挂载双部图 Passage Node 后，通过 Phrase A -> __passage__ -> Phrase B 跨三元组召回
        bipartite_index = PprHybridIndex(triples, provenance_entries=prov_map)
        bi_supp = bipartite_index.supplement_candidates(
            question="可行性研究报告还涉及哪些内容",
            seed_entities=["可行性研究报告"],
            existing_seen={("可行性研究报告", "核心组成部分", "成本效益分析结论")},
        )
        self.assertIn(["净现值与投资回收期", "量化评估", "项目经济可行性"], bi_supp)
        # 绝不污染输出实体名，且不误拉入其他页无关三元组
        for s, p, o in bi_supp:
            self.assertFalse(s.startswith("__passage__:"))
            self.assertFalse(o.startswith("__passage__:"))
        self.assertNotIn(["状态转换图", "刻画", "系统随外部事件发生的状态迁移"], bi_supp)

        # 在 fuse_and_rank 中同样赋予同段跨三元组正向拓扑协同加成，排在同稠密分的其他页无关边之前
        ranked, scores = bipartite_index.fuse_and_rank(
            question="可行性研究报告还涉及哪些内容",
            seed_entities=["可行性研究报告"],
            candidate_triples=triples,
            dense_scores=[0.85, 0.56, 0.58, 0.58],
            top_k=2,
        )
        self.assertEqual(
            [tuple(r) for r in ranked],
            [
                ("可行性研究报告", "核心组成部分", "成本效益分析结论"),
                ("净现值与投资回收期", "量化评估", "项目经济可行性"),
            ],
        )
        self.assertEqual(len(scores), 2)

    def test_passage_reset_weight_005_activates_passage_without_overwhelming_phrase_seeds(self):
        triples = [
            ["等价类划分", "核心原则", "从每个等价类中选取一个代表性输入设计用例"],
            ["软件危机历史案例", "背景记述", "早期大型机系统延期交付引发工程反思"],
            ["平时成绩", "考核构成", "线上编程实验按时提交率"],
        ]
        prov_map = {
            make_triple_key(*triples[0]): TripleProvenance(
                source_document="01_软件测试.pptx",
                section="黑盒测试方法",
                slide_numbers=[15],
                evidence_quote="等价类划分从每个等价类中选取代表性输入设计用例。",
            ),
            make_triple_key(*triples[1]): TripleProvenance(
                source_document="01_软件测试.pptx",
                section="绪论背景延伸案例分析",
                slide_numbers=[3],
                evidence_quote="绪论背景延伸案例分析：探讨设计思路与典型工程历史案例背景回顾。",
            ),
            make_triple_key(*triples[2]): TripleProvenance(
                source_document="01_软件测试.pptx",
                section="雪梨作业与课程考核说明",
                slide_numbers=[2],
                evidence_quote="雪梨作业占总评成绩重要比例，实验提交率计入平时考核。",
            ),
        }

        # 1) 当查询仅命中课件段落原文（"雪梨作业" 只在段落文本中，不在任何三元组主谓宾字面中）时：
        # passage_weight_factor=0.05 能通过段落节点重置激活并补召回该段落三元组；而 0.0 则完全不激活
        idx_default = PprHybridIndex(triples, provenance_entries=prov_map, passage_weight_factor=0.05)
        idx_zero_pw = PprHybridIndex(triples, provenance_entries=prov_map, passage_weight_factor=0.0)

        supp_from_passage = idx_default.supplement_candidates(
            question="雪梨作业是什么",
            seed_entities=[],
        )
        self.assertIn(["平时成绩", "考核构成", "线上编程实验按时提交率"], supp_from_passage)

        supp_zero_pw = idx_zero_pw.supplement_candidates(
            question="雪梨作业是什么",
            seed_entities=[],
        )
        self.assertNotIn(["平时成绩", "考核构成", "线上编程实验按时提交率"], supp_zero_pw)

        # 2) 稳定性：当存在精确短语种子 "等价类划分" 时，0.05 的轻量段落权重绝不会让撞上多个背景词的段落压过主短语种子
        ranked, _ = idx_default.fuse_and_rank(
            question="等价类划分在延伸案例分析中的设计思路",
            seed_entities=["等价类划分"],
            candidate_triples=[triples[0], triples[1]],
            dense_scores=[0.74, 0.72],
            top_k=2,
        )
        self.assertEqual(tuple(ranked[0]), tuple(triples[0]))

    def test_recognition_memory_filters_single_bigram_false_positive_noise_seeds_in_fuse_and_rank(self):
        # 构造真 2-hop 路径 + 单二元组偶然撞词 ("检验" / "设计") 的跨领域假阳性噪声链
        triples = [
            ["边界值分析", "选取规则", "正好等于或刚刚超越边界的数值"],
            ["正好等于或刚刚超越边界的数值", "用于构造", "高检出率检验数据集"],
            ["税务稽核模块", "年度例行", "财务凭证抽样检验"],  # 仅偶然撞上单个二元组 "检验"，dense 很低
            ["税务稽核模块", "自动打印", "纸质归档回执单"],      # 与假阳性种子相连的迷惑邻边
            ["数据库模式设计", "规范化", "消除传递函数依赖"],    # 仅偶然撞上单个二元组 "设计"
        ]
        index = PprHybridIndex(triples, recognition_filter_enabled=True)

        dense_scores = [
            0.84,  # 边界值分析 -> 正好等于或刚刚超越边界的数值 (真 1-hop)
            0.72,  # 正好等于... -> 高检出率检验数据集 (真 2-hop，多词元锚点 + 高 dense)
            0.24,  # 税务稽核模块 -> 财务凭证抽样检验 (单二元组假阳性撞词，低 dense)
            0.73,  # 税务稽核模块 -> 纸质归档回执单 (若税务稽核模块被误设为 0.35 种子则会被错误顶上去！)
            0.59,  # 数据库模式设计 -> 消除传递函数依赖 (仅单二元组 "设计" 偶然撞词)
        ]
        question = "边界值分析如何设计高检出率的检验数据集"

        ranked, _ = index.fuse_and_rank(
            question=question,
            seed_entities=["边界值分析"],
            candidate_triples=triples,
            dense_scores=dense_scores,
            top_k=2,
        )
        top2_set = {tuple(r) for r in ranked}
        self.assertEqual(
            top2_set,
            {
                ("边界值分析", "选取规则", "正好等于或刚刚超越边界的数值"),
                ("正好等于或刚刚超越边界的数值", "用于构造", "高检出率检验数据集"),
            },
        )
        self.assertNotIn(("税务稽核模块", "自动打印", "纸质归档回执单"), top2_set)
        self.assertNotIn(("数据库模式设计", "规范化", "消除传递函数依赖"), top2_set)

    def test_supplement_candidates_enforces_bm25_specificity_and_suppresses_unseeded_hubs(self):
        triples = [
            ["因果图法", "导出结构", "判定表驱动测试规则"],
            ["判定表驱动测试规则", "覆盖目标", "多输入条件组合约束桩"],
            # 泛化大枢纽 "软件工程总论"（度数 10 > max(6, median_deg * 4)）撞上未覆盖词
            ["软件工程总论", "泛化提及", "多输入条件组合总览"],
            # 弱单二元组撞词边（仅撞 "规则" 1 个词元，BM25 显著低于 max(1.1, 0.55 * top1_bm25)）
            ["考勤管理制度", "附加条款", "请假审批规则"],
            ["考勤管理制度", "关联表单", "行政签呈单"],
        ]
        for idx in range(1, 10):
            triples.append(["软件工程总论", f"目录分节{idx}", f"通识子话题{idx}"])

        index = PprHybridIndex(triples, recognition_filter_enabled=True)
        supplements = index.supplement_candidates(
            question="因果图法如何处理多输入条件组合约束规则",
            seed_entities=["因果图法"],
            existing_seen={("因果图法", "导出结构", "判定表驱动测试规则")},
            max_add=10,
        )
        supp_set = {tuple(r) for r in supplements}
        # 真 2-hop 边被成功补召回
        self.assertIn(("判定表驱动测试规则", "覆盖目标", "多输入条件组合约束桩"), supp_set)
        # 未被点名的泛化大枢纽 "软件工程总论" 被抑制为非种子，其纯拓扑分支边绝不混入补召回池
        for idx in range(1, 10):
            self.assertNotIn(("软件工程总论", f"目录分节{idx}", f"通识子话题{idx}"), supp_set)
        # 低特异性单二元组撞词边的邻居 "行政签呈单" 同样被阻断
        self.assertNotIn(("考勤管理制度", "关联表单", "行政签呈单"), supp_set)

    def test_upsert_triples_teacher_qa_provenance_immediately_rebuilds_bipartite_ppr_index(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            runtime_sidecar = tmp_dir / "space3_runtime.json"
            cfg = self._make_settings(
                default_space_id=3,
                provenance_sidecars={3: tmp_dir / "nonexistent_base.json"},
                runtime_space3_path=runtime_sidecar,
            )
            svc = KnowledgeService(cfg)
            fake_ret = _InMemorySpaceRetriever(
                {
                    3: [
                        ["事务ACID特性", "包含", "隔离性"],
                        ["B+树聚簇索引", "叶子节点存储", "完整行记录"],
                    ]
                }
            )
            svc.retriever = fake_ret
            svc.resolver.retriever = fake_ret
            svc.scorer = _DeterministicScorer(
                {
                    ("可重复读隔离级别", "读取机制", "MVCC一致性视图"): 0.88,
                    ("临键锁NextKeyLock", "封锁范围", "索引记录与前开后闭间隙"): 0.62,
                    ("B+树聚簇索引", "叶子节点存储", "完整行记录"): 0.64,
                    ("事务ACID特性", "包含", "隔离性"): 0.55,
                }
            )

            # 先触发一次 Space 3 检索，预热 _triple_cache 与 _ppr_index_cache
            warm_res = svc.retrieve(RetrieveRequest(question="事务ACID特性是什么", space_id=3, top_k=5))
            self.assertTrue(warm_res.has_evidence)
            self.assertIn(3, svc._ppr_index_cache)

            # 模拟教师答疑反哺写入两条共享同一答疑段落（教师答疑#88）但无直接实体相连的新三元组
            qa_quote = (
                "在MySQL可重复读隔离级别下普通查询依靠MVCC一致性视图，"
                "而当前读借助临键锁NextKeyLock封锁索引记录与前开后闭间隙以防止幻读。"
            )
            upsert_resp = svc.upsert_triples(
                TriplesUpsertRequest(
                    space_id=3,
                    subject_name="MySQL与数据库",
                    triples=[
                        TripleUpsertItem(
                            subject="可重复读隔离级别",
                            predicate="读取机制",
                            object="MVCC一致性视图",
                            source_document="教师答疑#88",
                            section="并发控制与幻读治理",
                            evidence_quote=qa_quote,
                        ),
                        TripleUpsertItem(
                            subject="临键锁NextKeyLock",
                            predicate="封锁范围",
                            object="索引记录与前开后闭间隙",
                            source_document="教师答疑#88",
                            section="并发控制与幻读治理",
                            evidence_quote=qa_quote,
                        ),
                    ],
                )
            )
            self.assertEqual(upsert_resp.inserted_edges, 2)

            # 立即检索：仅提及 "可重复读隔离级别"，必须借助新建双部图中的 教师答疑#88 段落节点跨三元组召回临键锁三元组！
            after_res = svc.retrieve(
                RetrieveRequest(
                    question="可重复读隔离级别在答疑里还涉及什么机制",
                    entities=["可重复读隔离级别"],
                    space_id=3,
                    top_k=3,
                )
            )
            hit_map = {(h.subject, h.predicate, h.object): h for h in after_res.triples}
            self.assertIn(("可重复读隔离级别", "读取机制", "MVCC一致性视图"), hit_map)
            self.assertIn(("临键锁NextKeyLock", "封锁范围", "索引记录与前开后闭间隙"), hit_map)
            bridged_hit = hit_map[("临键锁NextKeyLock", "封锁范围", "索引记录与前开后闭间隙")]
            self.assertIsNotNone(bridged_hit.provenance)
            assert bridged_hit.provenance is not None
            self.assertEqual(bridged_hit.provenance.source_document, "教师答疑#88")

    def test_space1_physical_isolation_and_topk0_ablation_unchanged_with_provenance_present(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            s2_file = tmp_dir / "space2.json"
            shared_quote = "机票预订完成后系统签发电子客票行程单，同时退改签规则约束舱位费率。"
            s2_file.write_text(
                (
                    '{"entries": {'
                    '"机票预订\\t产出\\t电子客票行程单": {"sourceDocument": "CH3.pptx", "slideNumbers": [9], "evidenceQuote": "' + shared_quote + '"},'
                    '"退改签规则\\t约束\\t舱位费率阶梯": {"sourceDocument": "CH3.pptx", "slideNumbers": [9], "evidenceQuote": "' + shared_quote + '"}'
                    '}}'
                ),
                encoding="utf-8",
            )
            cfg = self._make_settings(
                default_space_id=1,
                provenance_sidecars={2: s2_file},
            )
            svc = KnowledgeService(cfg)
            shared_catalog = [
                ["机票预订", "产出", "电子客票行程单"],
                ["退改签规则", "约束", "舱位费率阶梯"],
            ]
            fake_ret = _InMemorySpaceRetriever({1: shared_catalog, 2: shared_catalog})
            svc.retriever = fake_ret
            svc.resolver.retriever = fake_ret
            svc.resolver.resolve = lambda question, supplied_entities=None, history_entities=None, space_id=1: [
                EntityHit(raw_text="机票预订", canonical_name="机票预订", source="exact", confidence=1.0)
            ]
            svc.scorer = _DeterministicScorer(
                {
                    ("机票预订", "产出", "电子客票行程单"): 0.90,
                    ("退改签规则", "约束", "舱位费率阶梯"): 0.75,
                }
            )

            # space_id=1 严禁启用双部图段落桥接，也严禁挂载任何 provenance
            res_s1 = svc.retrieve(RetrieveRequest(question="机票预订相关内容", space_id=1, top_k=10))
            self.assertEqual(
                [(t.subject, t.predicate, t.object) for t in res_s1.triples],
                [("机票预订", "产出", "电子客票行程单")],
            )
            self.assertIsNone(res_s1.triples[0].provenance)
            self.assertNotIn(1, svc._ppr_index_cache)
            self.assertIsNone(svc._ppr_index(1))

            # space_id=2 且 top_k>0 时正常启用双部图桥接召回同段另一条三元组
            res_s2 = svc.retrieve(RetrieveRequest(question="机票预订相关内容", space_id=2, top_k=10))
            self.assertEqual(
                {(t.subject, t.predicate, t.object) for t in res_s2.triples},
                {
                    ("机票预订", "产出", "电子客票行程单"),
                    ("退改签规则", "约束", "舱位费率阶梯"),
                },
            )

            # space_id=2 且 top_k=0 原始消融模式保持零双部图扩召回、零 provenance
            res_s2_ablation = svc.retrieve(RetrieveRequest(question="机票预订相关内容", space_id=2, top_k=0))
            self.assertEqual(
                [(t.subject, t.predicate, t.object) for t in res_s2_ablation.triples],
                [("机票预订", "产出", "电子客票行程单")],
            )
            self.assertIsNone(res_s2_ablation.triples[0].provenance)

    def test_settings_from_env_parses_hipporag2_passage_weight_and_recognition_filter(self):
        with patch.dict(os.environ, {}, clear=False):
            os.environ.pop("HYBRID_PPR_PASSAGE_WEIGHT", None)
            os.environ.pop("HYBRID_PPR_RECOGNITION_FILTER", None)
            default_cfg = Settings.from_env()
            self.assertAlmostEqual(default_cfg.hybrid_ppr_passage_weight, 0.05, places=6)
            self.assertTrue(default_cfg.hybrid_ppr_recognition_filter)

        with patch.dict(
            os.environ,
            {
                "HYBRID_PPR_PASSAGE_WEIGHT": "0.08",
                "HYBRID_PPR_RECOGNITION_FILTER": "false",
            },
            clear=False,
        ):
            custom_cfg = Settings.from_env()
            self.assertAlmostEqual(custom_cfg.hybrid_ppr_passage_weight, 0.08, places=6)
            self.assertFalse(custom_cfg.hybrid_ppr_recognition_filter)

        with patch.dict(
            os.environ,
            {
                "HYBRID_PPR_PASSAGE_WEIGHT": "not-a-float",
                "HYBRID_PPR_RECOGNITION_FILTER": "1",
            },
            clear=False,
        ):
            fallback_cfg = Settings.from_env()
            self.assertAlmostEqual(fallback_cfg.hybrid_ppr_passage_weight, 0.05, places=6)
            self.assertTrue(fallback_cfg.hybrid_ppr_recognition_filter)

        # 原无额外参数调用 PprHybridIndex(triples) 保持 100% 向后兼容
        compat_idx = PprHybridIndex([["A", "rel", "B"]])
        self.assertEqual(len(compat_idx.triples), 1)


if __name__ == "__main__":
    unittest.main()
