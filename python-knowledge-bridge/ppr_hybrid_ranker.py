from __future__ import annotations

import math
import re
from collections import defaultdict
from typing import Dict, Iterable, List, Mapping, Optional, Sequence, Set, Tuple

from models import TripleProvenance
from pcst_pruner import prune_connected_subgraph
from provenance_index import make_triple_key

_PASSAGE_NODE_PREFIX = "__passage__:"

_STOP_BIGRAMS = {
    "如何", "怎么", "怎样", "什么", "哪些", "是否", "应该", "应当",
    "需要", "可以", "一般", "通常", "请问", "说明", "介绍", "解释",
    "含义", "区别", "作用", "中的", "之间", "相关", "主要", "具体",
    "之后", "就会", "如果", "只要", "直接", "任何", "这个", "那个",
    "案例", "问题", "系统", "进行", "操作", "一个", "一种", "通过",
    "得到", "哪些", "为什么", "为何",
}


def tokenize_kg_text(text: str, covered_entities: Iterable[str] = ()) -> List[str]:
    """提取用于稀疏 BM25 检索的中文二元组与英文/数字词元。"""
    covered_norm = {re.sub(r"\s+", "", (e or "").lower()) for e in covered_entities if e}
    tokens: List[str] = []
    for seg in re.findall(r"[\u4e00-\u9fff]{2,}", text or ""):
        for idx in range(len(seg) - 1):
            bg = seg[idx : idx + 2]
            if bg in _STOP_BIGRAMS:
                continue
            if covered_norm and any(bg in c for c in covered_norm):
                continue
            tokens.append(bg)
    for alpha in re.findall(r"[a-z0-9]{2,}", (text or "").lower()):
        if covered_norm and any(alpha in c for c in covered_norm):
            continue
        tokens.append(alpha)
    return tokens


class PprHybridIndex:
    """
    HippoRAG 2（ICML 2025）启发式轻量双部图多跳混合索引（纯 Python 标准库实现，零外部重依赖）：
    1. Okapi BM25 稀疏词法路（三元组 + 课件段落 Passage Node 双通道）；
    2. 课件段落—短语实体双部图（Passage-Phrase Bipartite Graph）度惩罚个性化网页排名（PPR, T=12, alpha=0.15）；
    3. 确定性识别记忆（Recognition Memory）高置信种子过滤 + 加权倒数秩融合（Weighted RRF）。
    """

    def __init__(
        self,
        triples: Sequence[Sequence[str]],
        *,
        k1: float = 1.5,
        b: float = 0.75,
        provenance_entries: Optional[Mapping[str, TripleProvenance]] = None,
        passage_weight_factor: float = 0.05,
        recognition_filter_enabled: bool = True,
        pcst_prune_enabled: bool = False,
    ):
        self.k1 = k1
        self.b = b
        self.passage_weight_factor = max(0.0, float(passage_weight_factor))
        self.recognition_filter_enabled = bool(recognition_filter_enabled)
        self.pcst_prune_enabled = bool(pcst_prune_enabled)
        self.triples: List[List[str]] = []
        self._key_to_idx: Dict[Tuple[str, str, str], int] = {}

        for row in triples:
            if len(row) < 3:
                continue
            s, p, o = str(row[0]).strip(), str(row[1]).strip(), str(row[2]).strip()
            if not s or not p or not o:
                continue
            key = (s, p, o)
            if key not in self._key_to_idx:
                self._key_to_idx[key] = len(self.triples)
                self.triples.append([s, p, o])

        n_docs = len(self.triples)
        self._doc_lens: List[int] = [0] * n_docs
        self._postings: Dict[str, List[Tuple[int, int]]] = defaultdict(list)
        self._idf: Dict[str, float] = {}

        neighbors: Dict[str, Set[str]] = defaultdict(set)
        self._norm_to_canonical: Dict[str, str] = {}

        # Passage Node 聚合索引（内部节点名固定以 __passage__:<idx> 命名，绝不暴露至输出实体）
        self._passage_nodes: List[str] = []
        self._passage_texts: List[str] = []
        self._triple_to_passage: Dict[int, str] = {}
        passage_sig_to_id: Dict[Tuple[str, str, Tuple[int, ...], str], str] = {}

        total_len = 0
        for idx, (s, p, o) in enumerate(self.triples):
            doc_tokens = tokenize_kg_text(f"{s} {p} {o}")
            self._doc_lens[idx] = max(1, len(doc_tokens))
            total_len += self._doc_lens[idx]
            tf_map: Dict[str, int] = defaultdict(int)
            for tok in doc_tokens:
                tf_map[tok] += 1
            for tok, tf in tf_map.items():
                self._postings[tok].append((idx, tf))

            if s != o:
                neighbors[s].add(o)
                neighbors[o].add(s)
            self._norm_to_canonical.setdefault(self._norm_entity(s), s)
            self._norm_to_canonical.setdefault(self._norm_entity(o), o)

            if provenance_entries:
                prov = provenance_entries.get(make_triple_key(s, p, o))
                if prov is not None:
                    sig = self._make_passage_signature(prov)
                    if sig is not None:
                        p_node = passage_sig_to_id.get(sig)
                        if p_node is None:
                            p_node = f"{_PASSAGE_NODE_PREFIX}{len(self._passage_nodes)}"
                            passage_sig_to_id[sig] = p_node
                            self._passage_nodes.append(p_node)
                            p_text = f"{prov.section or ''} {prov.evidence_quote or ''}".strip()
                            if not p_text:
                                p_text = prov.source_document or ""
                            self._passage_texts.append(p_text)
                        self._triple_to_passage[idx] = p_node
                        neighbors[p_node].add(s)
                        neighbors[s].add(p_node)
                        neighbors[p_node].add(o)
                        neighbors[o].add(p_node)

        self._avg_dl = (total_len / n_docs) if n_docs > 0 else 1.0
        for tok, plist in self._postings.items():
            df = len(plist)
            self._idf[tok] = math.log(1.0 + (n_docs - df + 0.5) / (df + 0.5))

        # 为 Passage Nodes 构建独立轻量 BM25 索引
        n_passages = len(self._passage_nodes)
        self._passage_doc_lens: List[int] = [0] * n_passages
        self._passage_postings: Dict[str, List[Tuple[int, int]]] = defaultdict(list)
        self._passage_idf: Dict[str, float] = {}
        passage_total_len = 0
        for p_idx, p_text in enumerate(self._passage_texts):
            p_tokens = tokenize_kg_text(p_text)
            self._passage_doc_lens[p_idx] = max(1, len(p_tokens))
            passage_total_len += self._passage_doc_lens[p_idx]
            p_tf: Dict[str, int] = defaultdict(int)
            for tok in p_tokens:
                p_tf[tok] += 1
            for tok, tf in p_tf.items():
                self._passage_postings[tok].append((p_idx, tf))
        self._passage_avg_dl = (passage_total_len / n_passages) if n_passages > 0 else 1.0
        for tok, plist in self._passage_postings.items():
            df = len(plist)
            self._passage_idf[tok] = math.log(1.0 + (n_passages - df + 0.5) / (df + 0.5))

        # 统计各短语实体的邻居度数中位数，用于识别度数 > max(6, median_deg * 4) 的泛化学科大枢纽
        self._phrase_only_degree: Dict[str, int] = {
            node: sum(1 for nb in adj if not nb.startswith(_PASSAGE_NODE_PREFIX))
            for node, adj in neighbors.items()
            if not node.startswith(_PASSAGE_NODE_PREFIX)
        }
        degree_sample = [max(1, deg) for deg in self._phrase_only_degree.values()]
        if degree_sample:
            sorted_degs = sorted(degree_sample)
            mid = len(sorted_degs) // 2
            self._median_phrase_degree = (
                float(sorted_degs[mid])
                if len(sorted_degs) % 2 == 1
                else 0.5 * float(sorted_degs[mid - 1] + sorted_degs[mid])
            )
        else:
            self._median_phrase_degree = 1.0

        self._degree: Dict[str, int] = {node: len(adj) for node, adj in neighbors.items()}
        self._transitions: Dict[str, List[Tuple[str, float]]] = {}
        for u, adj in neighbors.items():
            if not adj:
                continue
            raw_weights = []
            weight_sum = 0.0
            for v in adj:
                # HippoRAG Specificity 逆度惩罚：目标节点度数越高，转移权重按 1/(1+deg) 衰减，阻断泛化枢纽与超大目录页短路
                w = 1.0 / (1.0 + float(self._degree.get(v, 1)))
                raw_weights.append((v, w))
                weight_sum += w
            if weight_sum > 0.0:
                self._transitions[u] = [(v, w / weight_sum) for v, w in raw_weights]

    @staticmethod
    def _make_passage_signature(prov: TripleProvenance) -> Optional[Tuple[str, str, Tuple[int, ...], str]]:
        src = (prov.source_document or "").strip()
        sec = (prov.section or "").strip()
        slides = tuple(sorted({int(s) for s in (prov.slide_numbers or []) if int(s) > 0}))
        quote_head = re.sub(r"\s+", " ", (prov.evidence_quote or "").strip())[:80]
        if not any((src, sec, slides, quote_head)):
            return None
        return (src, sec, slides, quote_head)

    @staticmethod
    def _norm_entity(name: str) -> str:
        return re.sub(r"\s+", "", (name or "").strip().lower())

    def _resolve_graph_node(self, name: str) -> Optional[str]:
        if name in self._degree:
            return name
        if name.startswith(_PASSAGE_NODE_PREFIX):
            return None
        return self._norm_to_canonical.get(self._norm_entity(name))

    def _is_unseeded_hub(self, entity: str, explicit_seed_norms: Set[str]) -> bool:
        if self._norm_entity(entity) in explicit_seed_norms:
            return False
        deg = self._phrase_only_degree.get(entity, self._degree.get(entity, 0))
        hub_threshold = max(6.0, self._median_phrase_degree * 4.0)
        return float(deg) > hub_threshold

    def _score_bm25_all(self, query_tokens: Sequence[str]) -> Dict[int, float]:
        if not query_tokens or not self.triples:
            return {}
        scores: Dict[int, float] = defaultdict(float)
        unique_q = list(dict.fromkeys(query_tokens))
        for tok in unique_q:
            idf = self._idf.get(tok)
            if idf is None or idf <= 0.0:
                continue
            for doc_idx, tf in self._postings.get(tok, ()):
                dl = self._doc_lens[doc_idx]
                denom = tf + self.k1 * (1.0 - self.b + self.b * (dl / self._avg_dl))
                scores[doc_idx] += idf * (tf * (self.k1 + 1.0)) / max(1e-9, denom)
        return scores

    def _score_passage_bm25(self, query_tokens: Sequence[str]) -> Dict[str, float]:
        """计算双部图 Passage Nodes 的轻量 BM25 段落匹配分，并归一化到 [0, 1]。"""
        if not query_tokens or not self._passage_nodes or self.passage_weight_factor <= 0.0:
            return {}
        raw_scores: Dict[int, float] = defaultdict(float)
        unique_q = list(dict.fromkeys(query_tokens))
        for tok in unique_q:
            idf = self._passage_idf.get(tok)
            if idf is None or idf <= 0.0:
                continue
            for p_idx, tf in self._passage_postings.get(tok, ()):
                dl = self._passage_doc_lens[p_idx]
                denom = tf + self.k1 * (1.0 - self.b + self.b * (dl / self._passage_avg_dl))
                raw_scores[p_idx] += idf * (tf * (self.k1 + 1.0)) / max(1e-9, denom)
        if not raw_scores:
            return {}
        top_p_score = max(raw_scores.values())
        if top_p_score <= 1e-9:
            return {}
        # 取激活度靠前的最多 5 个课件段落节点并归一化至 [0, 1]
        ranked_passages = sorted(raw_scores.items(), key=lambda item: item[1], reverse=True)[:5]
        return {
            self._passage_nodes[p_idx]: (sc / top_p_score)
            for p_idx, sc in ranked_passages
            if sc >= max(0.5, 0.35 * top_p_score)
        }

    def _run_ppr(
        self,
        seed_weights: Dict[str, float],
        *,
        passage_scores: Optional[Mapping[str, float]] = None,
        steps: int = 12,
        alpha: float = 0.15,
    ) -> Dict[str, float]:
        valid_seeds: Dict[str, float] = {}
        for raw_node, w in seed_weights.items():
            if w <= 0.0:
                continue
            node = self._resolve_graph_node(raw_node)
            if node is not None:
                valid_seeds[node] = max(valid_seeds.get(node, 0.0), float(w))

        # HippoRAG 2 §3.2 & Table 5：按 passage_weight_factor（默认 0.05）融合激活的课件段落重置权重
        if passage_scores and self.passage_weight_factor > 0.0:
            for p_node, p_norm_score in passage_scores.items():
                if p_norm_score <= 0.0 or p_node not in self._degree:
                    continue
                weighted_p = self.passage_weight_factor * float(p_norm_score)
                if weighted_p > 0.0:
                    valid_seeds[p_node] = max(valid_seeds.get(p_node, 0.0), weighted_p)

        total_seed = sum(valid_seeds.values())
        if total_seed <= 0.0:
            return {}

        restart = {node: w / total_seed for node, w in valid_seeds.items()}
        prob = dict(restart)

        for _ in range(max(1, steps)):
            next_prob: Dict[str, float] = {node: alpha * rw for node, rw in restart.items()}
            damp = 1.0 - alpha
            for u, p_u in prob.items():
                if p_u <= 1e-9:
                    continue
                trans = self._transitions.get(u)
                if not trans:
                    next_prob[u] = next_prob.get(u, 0.0) + damp * p_u
                    continue
                share = damp * p_u
                for v, w_uv in trans:
                    next_prob[v] = next_prob.get(v, 0.0) + share * w_uv
            prob = next_prob

        return prob

    def _edge_ppr_score(self, node_probs: Dict[str, float], subject: str, obj: str) -> float:
        if not node_probs:
            return 0.0
        p_s = node_probs.get(subject, 0.0)
        p_o = node_probs.get(obj, 0.0)
        if p_s <= 0.0 and p_o <= 0.0:
            return 0.0
        # 逆度惩罚抑制泛化学科大枢纽的中心度膨胀，突出高特异性多跳桥接节点
        deg_s = self._phrase_only_degree.get(subject, self._degree.get(subject, 1))
        deg_o = self._phrase_only_degree.get(obj, self._degree.get(obj, 1))
        a_s = p_s / (1.0 + 0.5 * float(max(1, deg_s)))
        a_o = p_o / (1.0 + 0.5 * float(max(1, deg_o)))
        # 双端同时激活的多跳桥接边获得几何均值协同加成
        synergy = 2.5 * math.sqrt(a_s * a_o) if (a_s > 0.0 and a_o > 0.0) else 0.0
        return a_s + a_o + synergy

    def _select_recognition_memory_seeds(
        self,
        *,
        seed_entities: Sequence[str],
        uncovered_tokens: Sequence[str],
        all_query_tokens: Sequence[str],
        candidate_triples: Sequence[Sequence[str]],
        dense_scores: Sequence[float],
        uncovered_bm25: Mapping[int, float],
    ) -> Dict[str, float]:
        """HippoRAG 2 §3.3–3.4 确定性识别记忆（Recognition Memory）种子过滤（零 LLM 延迟）。

        联合评估候选三元组的稠密语义分 `dense_score` 与非停用词法/实体锚点，
        剔除单二元组偶然撞词的低置信假阳性三元组，仅保留真正受上下文支撑的辅助短语种子。
        """
        seed_weights: Dict[str, float] = {e: 1.0 for e in seed_entities if e}
        if not self.recognition_filter_enabled:
            if uncovered_bm25:
                for doc_idx, _ in sorted(uncovered_bm25.items(), key=lambda x: x[1], reverse=True)[:5]:
                    s, _, o = self.triples[doc_idx]
                    seed_weights.setdefault(s, 0.35)
                    seed_weights.setdefault(o, 0.35)
            return seed_weights

        if not candidate_triples or not dense_scores:
            return seed_weights

        explicit_norms = {self._norm_entity(e) for e in seed_entities if e}
        uncovered_set = set(uncovered_tokens)
        all_tok_set = set(all_query_tokens)
        active_tok_set = uncovered_set if explicit_norms else all_tok_set

        dense_vals = [float(sc) for sc in dense_scores]
        top1_dense = max(dense_vals, default=0.0)
        dense_gate = max(0.25, top1_dense * 0.68)

        # 按 dense_score 降序评估候选三元组，最多提拔前 5 条通过识别记忆门控的三元组
        accepted_aux = 0
        order = sorted(range(len(candidate_triples)), key=lambda idx: dense_vals[idx], reverse=True)
        for idx in order:
            if accepted_aux >= 5:
                break
            d_sc = dense_vals[idx]
            if d_sc < dense_gate:
                continue
            row = candidate_triples[idx]
            s, p, o = str(row[0]).strip(), str(row[1]).strip(), str(row[2]).strip()
            s_norm, o_norm = self._norm_entity(s), self._norm_entity(o)

            has_entity_anchor = (s_norm in explicit_norms) or (o_norm in explicit_norms)
            triple_toks = set(tokenize_kg_text(f"{s} {p} {o}"))
            lexical_hits = len(triple_toks & active_tok_set)

            # 门控条件：
            # 1) 极高置信语义榜首（dense_score == top1_dense >= 0.45）；或
            # 2) 已与显式种子相连且至少具备 1 个未覆盖词法锚点；或
            # 3) 具备 >= 2 个非停用词法锚点重叠（阻断仅凭单个二元组如 "检验"/"设计" 偶然撞词的跨领域噪声）
            is_top1_anchor = (abs(d_sc - top1_dense) <= 1e-6) and (top1_dense >= 0.45)
            has_strong_lexical_overlap = (has_entity_anchor and lexical_hits >= 1) or (lexical_hits >= 2)
            if not (is_top1_anchor or has_strong_lexical_overlap):
                continue

            accepted_aux += 1
            for endpoint in (s, o):
                if not self._is_unseeded_hub(endpoint, explicit_norms):
                    seed_weights.setdefault(endpoint, 0.35)

        return seed_weights

    def supplement_candidates(
        self,
        question: str,
        seed_entities: Sequence[str],
        relation: Optional[str] = None,
        max_add: int = 24,
        existing_seen: Optional[Set[Tuple[str, str, str]]] = None,
    ) -> List[List[str]]:
        """利用未覆盖词元 BM25 + 双部图（Passage-Phrase）拓扑 PPR 补召回多跳桥接三元组。"""
        if not self.triples or max_add <= 0:
            return []
        seen = existing_seen or set()
        explicit_norms = {self._norm_entity(e) for e in seed_entities if e}
        uncovered_tokens = tokenize_kg_text(question, covered_entities=seed_entities)
        all_query_tokens = tokenize_kg_text(question)
        bm25_scores = self._score_bm25_all(uncovered_tokens)
        passage_scores = self._score_passage_bm25(uncovered_tokens if seed_entities else all_query_tokens)

        seed_weights: Dict[str, float] = {e: 1.0 for e in seed_entities if e}
        if bm25_scores:
            top1_bm25 = max(bm25_scores.values(), default=0.0)
            bm25_gate = max(1.1, 0.55 * top1_bm25) if self.recognition_filter_enabled else 0.0
            top_bm25_docs = sorted(bm25_scores.items(), key=lambda item: item[1], reverse=True)[:5]
            for doc_idx, doc_bm25 in top_bm25_docs:
                if doc_bm25 < bm25_gate:
                    continue
                s, _, o = self.triples[doc_idx]
                s_is_hub = self.recognition_filter_enabled and self._is_unseeded_hub(s, explicit_norms)
                o_is_hub = self.recognition_filter_enabled and self._is_unseeded_hub(o, explicit_norms)
                # 若整条 BM25 命中边本身就是泛化大枢纽的目录边，抑制该边两端提拔为辅助种子，防止回跳到泛化大枢纽向外放射
                if s_is_hub or o_is_hub:
                    continue
                seed_weights.setdefault(s, 0.35)
                seed_weights.setdefault(o, 0.35)

        if not seed_weights and not bm25_scores and not passage_scores:
            return []

        # 允许触发多跳 PPR 的条件：
        # 1) >=2 个短语激活源；或 2) 存在未覆盖查询词元 BM25 命中；或 3) 启用了双部图 Passage Nodes（需召回同课件页跨三元组关联概念）
        has_bipartite_passages = bool(self._passage_nodes)
        allow_multi_hop_ppr = (
            (len(seed_weights) >= 2)
            or bool(bm25_scores)
            or bool(passage_scores)
            or (has_bipartite_passages and bool(seed_weights))
        )
        node_probs = (
            self._run_ppr(seed_weights, passage_scores=passage_scores)
            if allow_multi_hop_ppr
            else {}
        )

        # 若仅靠单个短语种子 + 双部图段落节点触发（无未覆盖词元），仅允许补召回被激活段落所包含的同段三元组或双端激活边，
        # 避免把其他无关段落的纯泛化远跳邻居混入单概念查询
        single_seed_bipartite_only = (
            len(seed_weights) == 1
            and not bm25_scores
            and not passage_scores
            and has_bipartite_passages
        )
        seed_passage_nodes: Set[str] = set()
        if single_seed_bipartite_only:
            only_seed = self._resolve_graph_node(next(iter(seed_weights.keys())))
            if only_seed is not None:
                for idx, (s, _, o) in enumerate(self.triples):
                    if (s == only_seed or o == only_seed) and idx in self._triple_to_passage:
                        seed_passage_nodes.add(self._triple_to_passage[idx])

        active_indices: List[int] = []
        ppr_by_idx: Dict[int, float] = {}
        for idx, (s, p, o) in enumerate(self.triples):
            if relation and p != relation:
                continue
            if (s, p, o) in seen:
                continue
            if single_seed_bipartite_only:
                p_node = self._triple_to_passage.get(idx)
                if p_node not in seed_passage_nodes:
                    continue
            b_sc = bm25_scores.get(idx, 0.0)
            p_sc = self._edge_ppr_score(node_probs, s, o) if node_probs else 0.0
            if b_sc > 1e-9 or p_sc > 1e-6:
                active_indices.append(idx)
                if p_sc > 1e-6:
                    ppr_by_idx[idx] = p_sc

        if not active_indices:
            return []

        sentinel_rank = len(self.triples) + 50
        ppr_ranked = {
            doc_idx: rank
            for rank, (doc_idx, _) in enumerate(
                sorted(ppr_by_idx.items(), key=lambda x: x[1], reverse=True), start=1
            )
        }
        bm25_ranked = {
            doc_idx: rank
            for rank, (doc_idx, _) in enumerate(
                sorted(
                    ((i, bm25_scores[i]) for i in active_indices if bm25_scores.get(i, 0.0) > 0.0),
                    key=lambda x: x[1],
                    reverse=True,
                ),
                start=1,
            )
        }

        scored_candidates: List[Tuple[float, float, int]] = []
        for idx in active_indices:
            r_p = ppr_ranked.get(idx, sentinel_rank)
            r_b = bm25_ranked.get(idx, sentinel_rank)
            rrf = (0.55 / (60.0 + r_p)) + (0.45 / (60.0 + r_b))
            scored_candidates.append((rrf, ppr_by_idx.get(idx, 0.0) + bm25_scores.get(idx, 0.0), idx))

        scored_candidates.sort(key=lambda item: (item[0], item[1]), reverse=True)
        return [list(self.triples[idx]) for _, _, idx in scored_candidates[:max_add]]

    def fuse_and_rank(
        self,
        question: str,
        seed_entities: Sequence[str],
        candidate_triples: Sequence[Sequence[str]],
        dense_scores: Sequence[float],
        top_k: int,
    ) -> Tuple[List[List[str]], List[float]]:
        """对候选池执行 Recognition Memory 过滤 + 双部图 (Dense, PPR, BM25) 加权 RRF 重排。"""
        n_cand = len(candidate_triples)
        if n_cand == 0:
            return [], []
        limit = top_k if (top_k and top_k > 0) else n_cand

        # 仅使用未被已知规范实体覆盖的剩余查询词元扩展辅助种子
        uncovered_tokens = tokenize_kg_text(question, covered_entities=seed_entities)
        all_query_tokens = tokenize_kg_text(question)
        uncovered_bm25 = self._score_bm25_all(uncovered_tokens)
        bm25_catalog = uncovered_bm25 if seed_entities else self._score_bm25_all(all_query_tokens)

        seed_weights = self._select_recognition_memory_seeds(
            seed_entities=seed_entities,
            uncovered_tokens=uncovered_tokens,
            all_query_tokens=all_query_tokens,
            candidate_triples=candidate_triples,
            dense_scores=dense_scores,
            uncovered_bm25=uncovered_bm25,
        )
        passage_scores = self._score_passage_bm25(uncovered_tokens if seed_entities else all_query_tokens)
        node_probs = (
            self._run_ppr(seed_weights, passage_scores=passage_scores)
            if (seed_weights or passage_scores)
            else {}
        )

        cand_ppr: List[float] = []
        cand_bm25: List[float] = []
        for row in candidate_triples:
            s, p, o = str(row[0]), str(row[1]), str(row[2])
            cand_ppr.append(self._edge_ppr_score(node_probs, s, o))
            cat_idx = self._key_to_idx.get((s, p, o))
            if cat_idx is not None:
                cand_bm25.append(bm25_catalog.get(cat_idx, 0.0))
            else:
                # 兜底计算未在目录缓存中的临时候选词面命中
                active_toks = uncovered_tokens if seed_entities else all_query_tokens
                hay = f"{s} {p} {o}".lower()
                cand_bm25.append(float(sum(1 for tok in set(active_toks) if tok in hay)))

        max_ppr = max(cand_ppr, default=0.0)
        max_bm25 = max(cand_bm25, default=0.0)
        if max_ppr <= 1e-9 and max_bm25 <= 1e-9:
            paired = sorted(
                zip([list(map(str, t[:3])) for t in candidate_triples], [float(s) for s in dense_scores]),
                key=lambda item: item[1],
                reverse=True,
            )[:limit]
            return [item[0] for item in paired], [item[1] for item in paired]

        sentinel_rank = float(n_cand + 30)
        dense_vals = [float(dense_scores[i]) for i in range(n_cand)]
        dense_order = sorted(range(n_cand), key=lambda i: dense_vals[i], reverse=True)
        # 对并列分采用平均秩（Average Tie Rank），避免并列噪声边凭原序白占高秩位
        dense_rank: Dict[int, float] = {}
        pos = 0
        while pos < n_cand:
            end = pos + 1
            base_val = dense_vals[dense_order[pos]]
            while end < n_cand and abs(dense_vals[dense_order[end]] - base_val) <= 1e-6:
                end += 1
            avg_r = 0.5 * ((pos + 1) + end)
            for k_idx in range(pos, end):
                dense_rank[dense_order[k_idx]] = avg_r
            pos = end

        ppr_order = sorted(
            (i for i in range(n_cand) if cand_ppr[i] > 1e-9),
            key=lambda i: cand_ppr[i],
            reverse=True,
        )
        ppr_rank = {idx: float(rank) for rank, idx in enumerate(ppr_order, start=1)}

        bm25_order = sorted(
            (i for i in range(n_cand) if cand_bm25[i] > 1e-9),
            key=lambda i: cand_bm25[i],
            reverse=True,
        )
        bm25_rank = {idx: float(rank) for idx, rank in ((i, r) for r, i in enumerate(bm25_order, start=1))}

        rrf_k = 12.0
        fused_items: List[Tuple[float, float, List[str], float]] = []
        for idx in range(n_cand):
            d_sc = dense_vals[idx]
            r_d = dense_rank[idx]
            r_p = ppr_rank.get(idx, sentinel_rank)
            r_b = bm25_rank.get(idx, sentinel_rank)
            rrf = (0.45 / (rrf_k + r_d)) + (0.35 / (rrf_k + r_p)) + (0.20 / (rrf_k + r_b))
            norm_ppr = (cand_ppr[idx] / max_ppr) if max_ppr > 1e-9 else 0.0
            boosted_score = max(d_sc, 0.75 * d_sc + 0.25 * norm_ppr)
            clamped_score = min(1.0, max(-1.0, boosted_score))
            row = [str(candidate_triples[idx][0]), str(candidate_triples[idx][1]), str(candidate_triples[idx][2])]
            fused_items.append((rrf, d_sc, row, clamped_score))

        fused_items.sort(key=lambda item: (item[0], item[1]), reverse=True)
        if self.pcst_prune_enabled and len(fused_items) > limit:
            cand_rows = [item[2] for item in fused_items]
            cand_scores = [item[3] for item in fused_items]
            return prune_connected_subgraph(cand_rows, cand_scores, top_k=limit)
        selected = fused_items[:limit]
        return [item[2] for item in selected], [item[3] for item in selected]
