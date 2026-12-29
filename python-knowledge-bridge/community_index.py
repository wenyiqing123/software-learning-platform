from __future__ import annotations

import re
from collections import Counter, defaultdict
from dataclasses import dataclass
from typing import Dict, Iterable, List, Mapping, Optional, Sequence, Set, Tuple

from models import CommunityHit, TripleProvenance

_GLOBAL_QUERY_PATTERNS = re.compile(
    r"(整体|全局|体系|脉络|演变|演进|对比|区别|异同|各阶段|全部阶段|流程关系|内在联系|"
    r"综合比较|架构对比|总结|综述|概览|框架|全貌|横跨|跨章节|相互关系|怎么串联|如何衔接|区别与联系)"
)

_TOKEN_PATTERN = re.compile(r"[\u4e00-\u9fff]{2,}|[A-Za-z][A-Za-z0-9+#._-]{1,}")


@dataclass(frozen=True)
class CommunityRecord:
    community_id: str
    title: str
    hub_entities: Tuple[str, ...]
    key_relations: Tuple[str, ...]
    triple_count: int
    summary: str
    entities: frozenset[str]
    bridge_triples: Tuple[Tuple[str, str, str], ...]


class TopicCommunityIndex:
    """LightRAG 式轻量高阶主题社区索引（纯确定性标签传播 + 章节出处聚合）。

    仅服务于 space_id >= 2 且 top_k > 0 的双层检索（Low-level 局部多跳 + High-level 主题摘要），
    严禁写入外部图数据库，单图空间内存开销控制在数 MB 以内。
    """

    def __init__(
        self,
        triples: Sequence[Sequence[str]],
        provenance_entries: Optional[Mapping[str, TripleProvenance]] = None,
        max_lpa_iters: int = 10,
        max_bridge_triples: int = 6,
    ) -> None:
        self._triples: List[Tuple[str, str, str]] = []
        self._adjacency: Dict[str, Set[str]] = defaultdict(set)
        self._degree: Counter[str] = Counter()
        self._entity_to_community: Dict[str, str] = {}
        self._communities: List[CommunityRecord] = []

        cleaned: List[Tuple[str, str, str]] = []
        for row in triples or ():
            if not isinstance(row, (list, tuple)) or len(row) < 3:
                continue
            s, p, o = str(row[0]).strip(), str(row[1]).strip(), str(row[2]).strip()
            if not s or not p or not o or s == o:
                continue
            cleaned.append((s, p, o))
            self._adjacency[s].add(o)
            self._adjacency[o].add(s)
            self._degree[s] += 1
            self._degree[o] += 1

        self._triples = cleaned
        if not cleaned:
            return

        # 1) 优先从 provenance 提取每个实体最常见的章节/学科标签作为种子社区
        entity_section_votes: Dict[str, Counter[str]] = defaultdict(Counter)
        if provenance_entries:
            for s, p, o in cleaned:
                prov = (
                    provenance_entries.get(f"{s}|||{p}|||{o}")
                    or provenance_entries.get(f"{s}|{p}|{o}")
                )
                if prov is None:
                    continue
                label = (prov.section or prov.subject_name or "").strip()
                if label:
                    entity_section_votes[s][label] += 1
                    entity_section_votes[o][label] += 1

        # 2) 初始化标签并执行确定性同步/异步标签传播（按字典序打破平局，确保 100% 可复现）
        nodes = sorted(self._adjacency.keys())
        labels: Dict[str, str] = {}
        for node in nodes:
            if entity_section_votes.get(node):
                best_sec = sorted(
                    entity_section_votes[node].items(),
                    key=lambda kv: (-kv[1], kv[0]),
                )[0][0]
                labels[node] = f"sec:{best_sec}"
            else:
                labels[node] = f"ent:{node}"

        for _ in range(max(1, max_lpa_iters)):
            changed = False
            for node in nodes:
                neighbors = self._adjacency.get(node)
                if not neighbors:
                    continue
                votes: Dict[str, float] = defaultdict(float)
                for nb in neighbors:
                    deg_nb = max(1, self._degree[nb])
                    # 逆度数抑制超大枢纽吞并全部社区
                    votes[labels[nb]] += 1.0 / (deg_nb ** 0.35)
                best_label = sorted(votes.items(), key=lambda kv: (-round(kv[1], 6), kv[0]))[0][0]
                if best_label != labels[node]:
                    labels[node] = best_label
                    changed = True
            if not changed:
                break

        # 3) 按最终标签归组并构造压缩社区摘要
        groups: Dict[str, List[Tuple[str, str, str]]] = defaultdict(list)
        group_entities: Dict[str, Set[str]] = defaultdict(set)
        for s, p, o in cleaned:
            ls, lo = labels[s], labels[o]
            target_label = ls if self._degree[s] >= self._degree[o] else lo
            groups[target_label].append((s, p, o))
            group_entities[target_label].add(s)
            group_entities[target_label].add(o)

        ordered_groups = sorted(
            groups.items(),
            key=lambda kv: (-len(kv[1]), kv[0]),
        )
        records: List[CommunityRecord] = []
        for idx, (raw_label, edge_list) in enumerate(ordered_groups[:64], start=1):
            ents = group_entities[raw_label]
            local_deg: Counter[str] = Counter()
            rel_counter: Counter[str] = Counter()
            for s, p, o in edge_list:
                local_deg[s] += 1
                local_deg[o] += 1
                rel_counter[p] += 1

            hub_entities = tuple(
                name
                for name, _ in sorted(local_deg.items(), key=lambda kv: (-kv[1], kv[0]))[:5]
            )
            key_relations = tuple(
                rel
                for rel, _ in sorted(rel_counter.items(), key=lambda kv: (-kv[1], kv[0]))[:5]
            )
            if raw_label.startswith("sec:") and raw_label[4:].strip():
                title = raw_label[4:].strip()[:40]
            elif hub_entities:
                title = f"{hub_entities[0]}主题社区"
            else:
                title = f"课程主题 #{idx}"

            cid = f"comm-{idx}"
            for ent in ents:
                if ent not in self._entity_to_community or local_deg[ent] >= 2:
                    self._entity_to_community[ent] = cid

            ranked_bridges = sorted(
                edge_list,
                key=lambda e: (-(local_deg[e[0]] + local_deg[e[2]]), e[0], e[1], e[2]),
            )[:max_bridge_triples]

            summary_parts = [f"围绕「{title}」包含 {len(edge_list)} 条课程关系"]
            if hub_entities:
                summary_parts.append(f"核心概念：{'、'.join(hub_entities[:4])}")
            if key_relations:
                summary_parts.append(f"高频联系：{'、'.join(key_relations[:3])}")
            summary_text = "；".join(summary_parts)[:160]

            records.append(
                CommunityRecord(
                    community_id=cid,
                    title=title,
                    hub_entities=hub_entities,
                    key_relations=key_relations,
                    triple_count=len(edge_list),
                    summary=summary_text,
                    entities=frozenset(ents),
                    bridge_triples=tuple(ranked_bridges),
                )
            )
        self._communities = records

    @property
    def community_count(self) -> int:
        return len(self._communities)

    @staticmethod
    def is_global_or_comparative_query(question: str) -> bool:
        if not question:
            return False
        return bool(_GLOBAL_QUERY_PATTERNS.search(question))

    def should_activate_dual_level(self, question: str, seed_entities: Sequence[str]) -> bool:
        if not self._communities:
            return False
        if self.is_global_or_comparative_query(question):
            return True
        matched_cids = {
            self._entity_to_community[e]
            for e in seed_entities
            if e in self._entity_to_community
        }
        return len(matched_cids) >= 2

    def retrieve_communities(
        self,
        question: str,
        seed_entities: Sequence[str],
        max_communities: int = 3,
    ) -> Tuple[List[CommunityHit], List[List[str]]]:
        if not self._communities or max_communities <= 0:
            return [], []

        q_lower = (question or "").lower()
        q_terms = self._extract_terms(q_lower)
        seed_set = {s.strip() for s in seed_entities if s and s.strip()}

        scored: List[Tuple[float, CommunityRecord]] = []
        for rec in self._communities:
            score = 0.0
            for ent in seed_set:
                if ent in rec.entities:
                    score += 3.0
            if rec.title.lower() in q_lower:
                score += 2.5
            for hub in rec.hub_entities:
                if hub.lower() in q_lower:
                    score += 1.6
            haystack = f"{rec.title} {' '.join(rec.hub_entities)} {' '.join(rec.key_relations)}".lower()
            term_hits = sum(1 for t in q_terms if t in haystack)
            score += min(3.0, term_hits * 0.6)
            if score > 0:
                score += min(0.5, rec.triple_count / 100.0)
                scored.append((round(score, 4), rec))

        if not scored and self.is_global_or_comparative_query(question):
            for rec in self._communities[:max_communities]:
                scored.append((round(0.3 + min(0.4, rec.triple_count / 100.0), 4), rec))

        scored.sort(key=lambda item: (-item[0], -item[1].triple_count, item[1].community_id))
        top = scored[:max_communities]

        hits: List[CommunityHit] = []
        bridges: List[List[str]] = []
        seen_bridges: Set[Tuple[str, str, str]] = set()
        for sc, rec in top:
            hits.append(
                CommunityHit(
                    community_id=rec.community_id,
                    title=rec.title,
                    hub_entities=list(rec.hub_entities),
                    key_relations=list(rec.key_relations),
                    triple_count=rec.triple_count,
                    score=sc,
                    summary=rec.summary,
                )
            )
            for s, p, o in rec.bridge_triples[:2]:
                key = (s, p, o)
                if key not in seen_bridges:
                    seen_bridges.add(key)
                    bridges.append([s, p, o])
        return hits, bridges

    @staticmethod
    def _extract_terms(text_lower: str) -> List[str]:
        terms: List[str] = []
        seen: Set[str] = set()
        for token in _TOKEN_PATTERN.findall(text_lower):
            if re.fullmatch(r"[\u4e00-\u9fff]+", token) and len(token) >= 2:
                for i in range(len(token) - 1):
                    bg = token[i : i + 2]
                    if bg not in seen:
                        seen.add(bg)
                        terms.append(bg)
            else:
                if token not in seen:
                    seen.add(token)
                    terms.append(token)
        return terms[:24]
