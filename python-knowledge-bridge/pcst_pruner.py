from __future__ import annotations

import heapq
from collections import defaultdict, deque
from typing import Dict, List, Sequence, Set, Tuple


def _edge_key(triple: Sequence[str]) -> Tuple[str, str, str]:
    return (str(triple[0]).strip(), str(triple[1]).strip(), str(triple[2]).strip())


def prune_connected_subgraph(
    triples: Sequence[Sequence[str]],
    scores: Sequence[float],
    top_k: int,
    *,
    edge_cost: float = 0.22,
    max_bridge_hops: int = 2,
    min_kept: int = 2,
) -> Tuple[List[List[str]], List[float]]:
    """
    基于 G-Retriever（NeurIPS 2024, arXiv:2402.07630）带奖励斯坦纳树（PCST）与
    MiniRAG（ACL 2025, arXiv:2501.06713）轻量化拓扑组织思想的近似连通子图剪枝器。

    纯 Python 标准库实现，零外部重依赖：
    - 将候选三元组按归一化得分视为边奖励（Prize），以连通性优先逐轮扩展最小高价值树；
    - 当存在高奖赏孤立簇时，通过有界最短路（<= max_bridge_hops）尝试桥接；
    - 若全图本就稀疏不连通，按奖励兜底补齐至 min_kept / top_k，绝不丢弃合法教学证据；
    - 最终输出按从高奖赏根出发的 BFS 拓扑顺序排列，降低本地 2B 小模型多跳断链噪声。
    """
    n = min(len(triples), len(scores))
    if n == 0:
        return [], []
    limit = top_k if (top_k and top_k > 0) else n
    if n <= 1 or limit <= 1:
        best_idx = max(range(n), key=lambda i: float(scores[i]))
        return [list(map(str, triples[best_idx][:3]))], [float(scores[best_idx])]

    clean_triples: List[List[str]] = []
    clean_scores: List[float] = []
    seen_keys: Set[Tuple[str, str, str]] = set()
    for i in range(n):
        row = triples[i]
        if len(row) < 3:
            continue
        k = _edge_key(row)
        if not k[0] or not k[1] or not k[2] or k in seen_keys:
            continue
        seen_keys.add(k)
        clean_triples.append([k[0], k[1], k[2]])
        clean_scores.append(float(scores[i]))

    m = len(clean_triples)
    if m == 0:
        return [], []
    if m <= 1:
        return clean_triples, clean_scores

    # 归一化边奖励至 [0, 1]，确保 edge_cost 阈值与原始分值量纲解耦
    max_sc = max(clean_scores)
    min_sc = min(clean_scores)
    span = max_sc - min_sc
    if span > 1e-6:
        prizes = [(sc - min_sc) / span for sc in clean_scores]
    else:
        prizes = [1.0 for _ in clean_scores]

    # 构建无向邻接表（节点 -> [(邻居节点, 边索引)]）
    adj: Dict[str, List[Tuple[str, int]]] = defaultdict(list)
    for idx, (s, _, o) in enumerate(clean_triples):
        adj[s].append((o, idx))
        if o != s:
            adj[o].append((s, idx))

    # 选择奖励最高且不是纯孤立低分边作为根节点
    seed_edge = max(range(m), key=lambda i: (prizes[i], clean_scores[i], -i))
    selected_edges: Set[int] = {seed_edge}
    tree_nodes: Set[str] = {clean_triples[seed_edge][0], clean_triples[seed_edge][2]}

    def shortest_bridge(target_node: str) -> List[int]:
        """从当前树节点集合到目标节点的最短有界桥接边序列。"""
        if target_node in tree_nodes:
            return []
        queue: deque[Tuple[str, List[int]]] = deque()
        visited: Set[str] = set(tree_nodes)
        for tn in sorted(tree_nodes):
            queue.append((tn, []))
        while queue:
            cur, path = queue.popleft()
            if len(path) >= max_bridge_hops:
                continue
            for nb, e_idx in adj.get(cur, ()):
                if nb in visited:
                    continue
                next_path = path + [e_idx]
                if nb == target_node:
                    return next_path
                visited.add(nb)
                queue.append((nb, next_path))
        return []

    # 阶段 1：贪心 PCST 扩展 — 优先吸收贴靠当前树的净正收益边，否则尝试有界桥接高价值孤立边
    while len(selected_edges) < limit:
        best_gain = 0.0
        best_bundle: List[int] = []

        # 候选直接连接边（开销 = edge_cost）
        for idx in range(m):
            if idx in selected_edges:
                continue
            s, _, o = clean_triples[idx]
            if s in tree_nodes or o in tree_nodes:
                gain = prizes[idx] - edge_cost
                if gain > best_gain + 1e-9:
                    best_gain = gain
                    best_bundle = [idx]

        # 若无直接正收益边，检查是否存在值得通过 <= max_bridge_hops 桥接的高奖赏孤立边
        if not best_bundle:
            disconnected = [
                i for i in range(m)
                if i not in selected_edges and clean_triples[i][0] not in tree_nodes and clean_triples[i][2] not in tree_nodes
            ]
            disconnected.sort(key=lambda i: (prizes[i], clean_scores[i]), reverse=True)
            for idx in disconnected[:8]:
                s, _, o = clean_triples[idx]
                bridge_s = shortest_bridge(s)
                bridge_o = shortest_bridge(o)
                bridge = bridge_s if (bridge_s and (not bridge_o or len(bridge_s) <= len(bridge_o))) else bridge_o
                if not bridge:
                    continue
                bundle = list(dict.fromkeys(bridge + [idx]))
                if len(selected_edges) + len(bundle) > limit:
                    continue
                bundle_prize = sum(prizes[b] for b in bundle)
                net_gain = bundle_prize - edge_cost * len(bundle)
                if net_gain > best_gain + 1e-9:
                    best_gain = net_gain
                    best_bundle = bundle

        if not best_bundle:
            break
        for b in best_bundle:
            if len(selected_edges) >= limit:
                break
            selected_edges.add(b)
            tree_nodes.add(clean_triples[b][0])
            tree_nodes.add(clean_triples[b][2])

    # 阶段 2：若树边少于 min_kept（或全图本就稀疏不连通），按高分兜底补齐不丢失证据
    target_floor = min(limit, max(min_kept, 1))
    if len(selected_edges) < target_floor:
        remaining = sorted(
            (i for i in range(m) if i not in selected_edges),
            key=lambda i: (prizes[i], clean_scores[i], -i),
            reverse=True,
        )
        for idx in remaining:
            if len(selected_edges) >= target_floor:
                break
            selected_edges.add(idx)

    # 阶段 3：按高奖赏根出发的 BFS 拓扑序输出，强化上下文链条连贯性
    ordered_indices: List[int] = []
    emitted: Set[int] = set()
    pq: List[Tuple[float, float, int]] = [(-prizes[seed_edge], -clean_scores[seed_edge], seed_edge)]
    visited_nodes: Set[str] = {clean_triples[seed_edge][0], clean_triples[seed_edge][2]}
    while pq:
        _, _, cur_edge = heapq.heappop(pq)
        if cur_edge in emitted:
            continue
        emitted.add(cur_edge)
        ordered_indices.append(cur_edge)
        for node in (clean_triples[cur_edge][0], clean_triples[cur_edge][2]):
            if node not in visited_nodes:
                visited_nodes.add(node)
            for _, nb_edge in adj.get(node, ()):
                if nb_edge in selected_edges and nb_edge not in emitted:
                    heapq.heappush(pq, (-prizes[nb_edge], -clean_scores[nb_edge], nb_edge))

    for idx in sorted(selected_edges - emitted, key=lambda i: (clean_scores[i], -i), reverse=True):
        ordered_indices.append(idx)

    ordered_indices = ordered_indices[:limit]
    return [clean_triples[i] for i in ordered_indices], [clean_scores[i] for i in ordered_indices]
