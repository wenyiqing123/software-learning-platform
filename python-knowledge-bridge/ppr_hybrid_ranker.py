from __future__ import annotations

import math
import re
from collections import defaultdict
from typing import Dict, Iterable, List, Optional, Sequence, Set, Tuple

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
    HippoRAG / HippoRAG-2 启发式轻量多跳混合索引（纯 Python 标准库实现，零外部重依赖）：
    1. Okapi BM25 稀疏词法路；
    2. 度惩罚（Hub-Suppressed）无向图个性化网页排名（Personalized PageRank, T=12, alpha=0.15）；
    3. 稀疏 + 图拓扑 + 稠密余弦的加权倒数秩融合（Weighted RRF, k=60）。
    """

    def __init__(self, triples: Sequence[Sequence[str]], *, k1: float = 1.5, b: float = 0.75):
        self.k1 = k1
        self.b = b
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

        self._avg_dl = (total_len / n_docs) if n_docs > 0 else 1.0
        for tok, plist in self._postings.items():
            df = len(plist)
            self._idf[tok] = math.log(1.0 + (n_docs - df + 0.5) / (df + 0.5))

        self._degree: Dict[str, int] = {node: len(adj) for node, adj in neighbors.items()}
        self._transitions: Dict[str, List[Tuple[str, float]]] = {}
        for u, adj in neighbors.items():
            if not adj:
                continue
            raw_weights = []
            weight_sum = 0.0
            for v in adj:
                # HippoRAG Specificity 逆度惩罚：目标节点度数越高，转移权重按 1/(1+deg) 衰减，阻断泛化枢纽短路
                w = 1.0 / (1.0 + float(self._degree.get(v, 1)))
                raw_weights.append((v, w))
                weight_sum += w
            if weight_sum > 0.0:
                self._transitions[u] = [(v, w / weight_sum) for v, w in raw_weights]

    @staticmethod
    def _norm_entity(name: str) -> str:
        return re.sub(r"\s+", "", (name or "").strip().lower())

    def _resolve_graph_node(self, name: str) -> Optional[str]:
        if name in self._degree:
            return name
        return self._norm_to_canonical.get(self._norm_entity(name))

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

    def _run_ppr(
        self,
        seed_weights: Dict[str, float],
        *,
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
        a_s = p_s / (1.0 + 0.5 * float(self._degree.get(subject, 1)))
        a_o = p_o / (1.0 + 0.5 * float(self._degree.get(obj, 1)))
        # 双端同时激活的多跳桥接边获得几何均值协同加成
        synergy = 2.5 * math.sqrt(a_s * a_o) if (a_s > 0.0 and a_o > 0.0) else 0.0
        return a_s + a_o + synergy

    def supplement_candidates(
        self,
        question: str,
        seed_entities: Sequence[str],
        relation: Optional[str] = None,
        max_add: int = 24,
        existing_seen: Optional[Set[Tuple[str, str, str]]] = None,
    ) -> List[List[str]]:
        """利用未覆盖词元 BM25 + 种子图拓扑 PPR 补召回多跳桥接三元组（零激活时绝不补入噪声）。"""
        if not self.triples or max_add <= 0:
            return []
        seen = existing_seen or set()
        uncovered_tokens = tokenize_kg_text(question, covered_entities=seed_entities)
        bm25_scores = self._score_bm25_all(uncovered_tokens)

        seed_weights: Dict[str, float] = {e: 1.0 for e in seed_entities if e}
        if bm25_scores:
            top_bm25_docs = sorted(bm25_scores.items(), key=lambda item: item[1], reverse=True)[:5]
            for doc_idx, _ in top_bm25_docs:
                s, _, o = self.triples[doc_idx]
                seed_weights.setdefault(s, 0.35)
                seed_weights.setdefault(o, 0.35)

        if not seed_weights and not bm25_scores:
            return []

        # 当仅存在单个已解析种子且无任何未覆盖查询词元时，若该种子的一跳边已由 search 覆盖，
        # 仅当存在 >=2 个激活源或存在 BM25 未覆盖词元时才向外做多跳拓扑扩散，防止单概念精确定义查询混入远跳边
        allow_multi_hop_ppr = (len(seed_weights) >= 2) or bool(bm25_scores)
        node_probs = self._run_ppr(seed_weights) if allow_multi_hop_ppr else {}

        active_indices: List[int] = []
        ppr_by_idx: Dict[int, float] = {}
        for idx, (s, p, o) in enumerate(self.triples):
            if relation and p != relation:
                continue
            if (s, p, o) in seen:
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
        """对候选池执行 (Dense, PPR, BM25) 加权 RRF 重排，并输出与 [0, 1] 余弦量纲对齐的融合相关度。"""
        n_cand = len(candidate_triples)
        if n_cand == 0:
            return [], []
        limit = top_k if (top_k and top_k > 0) else n_cand

        # 仅使用未被已知规范实体覆盖的剩余查询词元扩展辅助种子，防止 "测试用例" 的子串 "测试" 误把泛化枢纽 "软件测试" 提拔为种子
        uncovered_tokens = tokenize_kg_text(question, covered_entities=seed_entities)
        uncovered_bm25 = self._score_bm25_all(uncovered_tokens)
        bm25_catalog = uncovered_bm25 if seed_entities else self._score_bm25_all(tokenize_kg_text(question))

        seed_weights: Dict[str, float] = {e: 1.0 for e in seed_entities if e}
        if uncovered_bm25:
            for doc_idx, _ in sorted(uncovered_bm25.items(), key=lambda x: x[1], reverse=True)[:5]:
                s, _, o = self.triples[doc_idx]
                seed_weights.setdefault(s, 0.35)
                seed_weights.setdefault(o, 0.35)

        node_probs = self._run_ppr(seed_weights) if seed_weights else {}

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
                active_toks = uncovered_tokens if seed_entities else tokenize_kg_text(question)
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
        bm25_rank = {idx: float(rank) for rank, idx in enumerate(bm25_order, start=1)}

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
        selected = fused_items[:limit]
        return [item[2] for item in selected], [item[3] for item in selected]
