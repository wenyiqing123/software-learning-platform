from __future__ import annotations

from collections import OrderedDict
import copy
import logging
import re
import threading
import time
from typing import Dict, List, Optional, Sequence, Tuple

LOG = logging.getLogger("knowledge_service")

from config import Settings
from entity_resolver import EntityResolver
from models import (
    CommunityHit,
    EntityHit,
    FailedTripleItem,
    GraphSnapshotResponse,
    RetrieveRequest,
    RetrieveResponse,
    TripleHit,
    TripleProvenance,
    TriplesUpsertRequest,
    TriplesUpsertResponse,
)
from community_index import TopicCommunityIndex
from nebula_retriever import NebulaRetriever
from ppr_hybrid_ranker import PprHybridIndex
from prompt_builder import build_original_prompt
from provenance_index import ProvenanceIndex, make_triple_key
from scoring import SemanticScorer

_STOP_BIGRAMS = {
    "如何", "怎么", "怎样", "什么", "哪些", "是否", "应该", "应当",
    "需要", "可以", "一般", "通常", "请问", "说明", "介绍", "解释",
    "含义", "区别", "作用", "中的", "之间", "相关", "主要", "具体",
    "之后", "就会", "如果", "只要", "直接", "任何", "这个", "那个",
    "案例", "问题", "系统", "进行", "操作", "一个", "一种",
}


class KnowledgeService:
    def __init__(self, settings: Settings):
        self.settings = settings
        self.retriever = NebulaRetriever(settings)
        self.resolver = EntityResolver(settings, self.retriever)
        self.scorer = SemanticScorer(settings)
        runtime_sidecars = (
            {3: settings.runtime_space3_sidecar_path}
            if settings.runtime_space3_sidecar_path is not None
            else None
        )
        if settings.provenance_sidecars:
            enabled = tuple(sid for sid in settings.provenance_sidecars if int(sid) != 1)
            self.provenance_index = ProvenanceIndex(
                sidecar_path=settings.provenance_sidecar_path,
                enabled_space_ids=enabled or (2, 3),
                space_sidecars=settings.provenance_sidecars,
                runtime_sidecars=runtime_sidecars,
            )
        else:
            self.provenance_index = ProvenanceIndex(
                settings.provenance_sidecar_path,
                runtime_sidecars=runtime_sidecars,
            )
        self._triple_cache: Dict[int, Tuple[float, List[List[str]]]] = {}
        self._ppr_index_cache: Dict[int, Tuple[float, PprHybridIndex]] = {}
        self._community_index_cache: Dict[int, Tuple[float, TopicCommunityIndex]] = {}
        self._retrieve_cache: OrderedDict[tuple, Tuple[float, RetrieveResponse]] = OrderedDict()
        self._retrieve_cache_max_size = max(16, int(getattr(settings, "retrieve_cache_max_size", 256) or 256))
        self._retrieve_cache_ttl_seconds = float(getattr(settings, "retrieve_cache_ttl_seconds", 90.0) or 90.0)
        self._cache_lock = threading.RLock()
        self._space_locks: Dict[int, threading.Lock] = {}

    def _retrieve_cache_key(self, request: RetrieveRequest, space_id: int) -> tuple:
        norm_q = re.sub(r"\s+", " ", (request.question or "").strip().lower())
        return (
            int(space_id),
            norm_q,
            tuple(str(x).strip() for x in (request.entities or []) if x),
            tuple(str(x).strip() for x in (request.history_entities or []) if x),
            tuple(str(x).strip() for x in (request.history_messages or []) if x),
            (request.relation or "").strip() or None,
            int(request.top_k) if request.top_k is not None else None,
        )

    def _get_cached_retrieve(self, key: tuple) -> Optional[RetrieveResponse]:
        if self._retrieve_cache_ttl_seconds <= 0:
            return None
        now = time.monotonic()
        with self._cache_lock:
            entry = self._retrieve_cache.get(key)
            if entry is None:
                return None
            expires_at, response = entry
            if now >= expires_at:
                self._retrieve_cache.pop(key, None)
                return None
            self._retrieve_cache.move_to_end(key)
            return copy.deepcopy(response)

    def _put_cached_retrieve(self, key: tuple, response: RetrieveResponse) -> None:
        if self._retrieve_cache_ttl_seconds <= 0:
            return
        expires_at = time.monotonic() + self._retrieve_cache_ttl_seconds
        snapshot = copy.deepcopy(response)
        with self._cache_lock:
            self._retrieve_cache[key] = (expires_at, snapshot)
            self._retrieve_cache.move_to_end(key)
            while len(self._retrieve_cache) > self._retrieve_cache_max_size:
                self._retrieve_cache.popitem(last=False)

    def _invalidate_retrieve_cache_for_space(self, space_id: int) -> None:
        sid = int(space_id)
        with self._cache_lock:
            stale_keys = [k for k in self._retrieve_cache.keys() if k and k[0] == sid]
            for k in stale_keys:
                self._retrieve_cache.pop(k, None)

    def retrieve(self, request: RetrieveRequest) -> RetrieveResponse:
        space_id = request.space_id or self.settings.default_space_id
        cache_key = self._retrieve_cache_key(request, space_id)
        cached_resp = self._get_cached_retrieve(cache_key)
        if cached_resp is not None:
            return cached_resp
        entities = self.resolver.resolve(
            question=request.question,
            supplied_entities=request.entities,
            history_entities=request.history_entities,
            space_id=space_id,
        )

        # If this is a pronoun/follow-up, recover entity mentions from recent
        # turns, then resolve those mentions against this graph space's catalog.
        if not entities and request.history_messages:
            history_text = "\n".join(request.history_messages)
            entities = self.resolver.resolve(
                question=history_text,
                supplied_entities=request.history_entities,
                history_entities=[],
                space_id=space_id,
            )

        triples: List[List[str]] = []
        seen = set()
        if len(entities) >= 2 and hasattr(self.retriever, "search_batch"):
            rows = self.retriever.search_batch(
                entity_names=[e.canonical_name for e in entities if e.canonical_name],
                relation=request.relation,
                space_id=space_id,
            )
            for row in rows:
                if len(row) < 3:
                    continue
                triple = [str(row[0]), str(row[1]), str(row[2])]
                key = tuple(triple)
                if key not in seen:
                    seen.add(key)
                    triples.append(triple)
        else:
            for entity in entities:
                rows = self.retriever.search(
                    entity_name=entity.canonical_name,
                    relation=request.relation,
                    space_id=space_id,
                )
                for row in rows:
                    if len(row) < 3:
                        continue
                    triple = [str(row[0]), str(row[1]), str(row[2])]
                    key = tuple(triple)
                    if key not in seen:
                        seen.add(key)
                        triples.append(triple)

        use_hybrid_ppr = bool(
            request.top_k
            and space_id >= 2
            and getattr(self.settings, "hybrid_ppr_enabled", True)
        )
        ppr_index = self._ppr_index(space_id) if use_hybrid_ppr else None
        seed_names = [e.canonical_name for e in entities if e.canonical_name]

        if request.top_k:
            if ppr_index is not None:
                ppr_added = ppr_index.supplement_candidates(
                    question=request.question,
                    seed_entities=seed_names,
                    relation=request.relation,
                    max_add=24,
                    existing_seen=seen,
                )
                for row in ppr_added:
                    key = (row[0], row[1], row[2])
                    if key not in seen:
                        seen.add(key)
                        triples.append(row)
            else:
                self._hybrid_supplement(
                    question=request.question,
                    space_id=space_id,
                    relation=request.relation,
                    resolved_entities=entities,
                    seen=seen,
                    triples=triples,
                )

        use_dual_level = bool(
            request.top_k
            and space_id >= 2
            and getattr(self.settings, "dual_level_community_enabled", True)
        )
        community_hits: List[CommunityHit] = []
        retrieval_level = "LOW_LEVEL"
        if use_dual_level:
            comm_index = self._community_index(space_id)
            if comm_index is not None and comm_index.should_activate_dual_level(request.question, seed_names):
                max_comms = int(getattr(self.settings, "dual_level_max_communities", 3))
                community_hits, bridge_rows = comm_index.retrieve_communities(
                    request.question, seed_names, max_communities=max_comms
                )
                if community_hits:
                    retrieval_level = "DUAL_LEVEL"
                for row in bridge_rows:
                    key = (row[0], row[1], row[2])
                    if key not in seen:
                        seen.add(key)
                        triples.append(row)

        scores = self._invoke_scorer(request.question, triples, space_id=space_id)

        # Select the highest scoring candidates first. Prompt formatting itself
        # remains the original make_qa4ft.py template and ordering behavior.
        if use_hybrid_ppr and ppr_index is not None and triples:
            triples, scores = ppr_index.fuse_and_rank(
                question=request.question,
                seed_entities=seed_names,
                candidate_triples=triples,
                dense_scores=scores,
                top_k=request.top_k,
            )
        elif request.top_k and len(triples) > request.top_k:
            ranked = sorted(zip(triples, scores), key=lambda item: item[1], reverse=True)
            ranked = ranked[: request.top_k]
            triples = [item[0] for item in ranked]
            scores = [item[1] for item in ranked]

        prompt = build_original_prompt(
            question=request.question,
            triples=triples,
            scores=scores,
            is_sort=True,
            is_score=True,
        )

        triple_hits = [
            TripleHit(
                subject=triple[0],
                predicate=triple[1],
                object=triple[2],
                score=score,
                provenance=(
                    self.provenance_index.lookup(space_id, triple[0], triple[1], triple[2])
                    if request.top_k
                    else None
                ),
            )
            for triple, score in zip(triples, scores)
        ]

        response = RetrieveResponse(
            question=request.question,
            entities=entities,
            triples=triple_hits,
            prompt=prompt,
            has_evidence=bool(triple_hits),
            community_summaries=community_hits,
            retrieval_level=retrieval_level,
        )
        self._put_cached_retrieve(cache_key, response)
        return response

    def _space_lock(self, space_id: int) -> threading.Lock:
        with self._cache_lock:
            lock = self._space_locks.get(space_id)
            if lock is None:
                lock = threading.Lock()
                self._space_locks[space_id] = lock
            return lock

    def _triple_catalog(self, space_id: int) -> List[List[str]]:
        if not hasattr(self.retriever, "list_triples"):
            return []
        now = time.time()
        with self._cache_lock:
            cached = self._triple_cache.get(space_id)
            if cached and now - cached[0] < self.settings.entity_cache_seconds:
                return cached[1]
        # 按 space_id 分锁加载，避免全图 RPC 阻塞其它图空间查询
        with self._space_lock(space_id):
            now = time.time()
            with self._cache_lock:
                cached = self._triple_cache.get(space_id)
                if cached and now - cached[0] < self.settings.entity_cache_seconds:
                    return cached[1]
            try:
                rows = self.retriever.list_triples(space_id)
            except Exception as exc:
                LOG.warning("NebulaGraph list_triples failed for space_id=%s (%s): %s", space_id, type(exc).__name__, exc)
                raise
            cleaned = [
                [str(r[0]), str(r[1]), str(r[2])]
                for r in rows
                if isinstance(r, (list, tuple)) and len(r) >= 3
            ]
            with self._cache_lock:
                self._triple_cache[space_id] = (now, cleaned)
                self._ppr_index_cache.pop(space_id, None)
                self._community_index_cache.pop(space_id, None)
            return cleaned

    def _invoke_scorer(self, question: str, triples: Sequence[Sequence[str]], space_id: int) -> List[float]:
        try:
            return self.scorer.score(question, triples, space_id=space_id)
        except TypeError:
            return self.scorer.score(question, triples)

    def _ppr_index(self, space_id: int) -> Optional[PprHybridIndex]:
        int_sid = int(space_id)
        if int_sid < 2:
            return None
        catalog = self._triple_catalog(int_sid)
        if not catalog:
            return None
        with self._cache_lock:
            triple_entry = self._triple_cache.get(int_sid)
            stamp = triple_entry[0] if triple_entry else time.time()
            cached = self._ppr_index_cache.get(int_sid)
            if cached and cached[0] == stamp:
                return cached[1]
        provenance_entries = self.provenance_index.entries_for_space(int_sid)
        index = PprHybridIndex(
            catalog,
            provenance_entries=provenance_entries or None,
            passage_weight_factor=float(getattr(self.settings, "hybrid_ppr_passage_weight", 0.05)),
            recognition_filter_enabled=bool(getattr(self.settings, "hybrid_ppr_recognition_filter", True)),
            pcst_prune_enabled=bool(getattr(self.settings, "hybrid_pcst_prune_enabled", True)),
        )
        with self._cache_lock:
            self._ppr_index_cache[int_sid] = (stamp, index)
        return index

    def _community_index(self, space_id: int) -> Optional[TopicCommunityIndex]:
        int_sid = int(space_id)
        if int_sid < 2:
            return None
        catalog = self._triple_catalog(int_sid)
        if not catalog:
            return None
        with self._cache_lock:
            triple_entry = self._triple_cache.get(int_sid)
            stamp = triple_entry[0] if triple_entry else time.time()
            cached = self._community_index_cache.get(int_sid)
            if cached and cached[0] == stamp:
                return cached[1]
        provenance_entries = self.provenance_index.entries_for_space(int_sid)
        index = TopicCommunityIndex(catalog, provenance_entries=provenance_entries or None)
        with self._cache_lock:
            self._community_index_cache[int_sid] = (stamp, index)
        return index

    def get_graph_snapshot(self, space_id: int = 3, max_triples: int = 10000) -> GraphSnapshotResponse:
        sid = int(space_id)
        writable = getattr(self.settings, "writable_space_ids", frozenset({3}))
        if sid not in writable:
            raise PermissionError(f"仅允许导出受控扩展图空间 {sorted(writable)} 的拓扑快照，拒绝 space_id={sid}")
        catalog = self._triple_catalog(sid)
        capped = [list(row[:3]) for row in catalog[: max(1, max_triples)] if len(row) >= 3]
        entity_set = []
        seen_entities = set()
        for s, _, o in capped:
            if s and s not in seen_entities:
                seen_entities.add(s)
                entity_set.append(s)
            if o and o not in seen_entities:
                seen_entities.add(o)
                entity_set.append(o)
        return GraphSnapshotResponse(
            space_id=sid,
            entity_count=len(entity_set),
            triple_count=len(capped),
            entities=entity_set,
            triples=capped,
        )

    @staticmethod
    def _uncovered_query_terms(question: str, resolved_entities: Sequence[EntityHit]) -> List[str]:
        covered = {EntityResolver._normalize(e.canonical_name) for e in resolved_entities if e.canonical_name}
        terms: List[str] = []
        seen_terms = set()
        for segment in re.findall(r"[\u4e00-\u9fff]{2,}", question or ""):
            for i in range(len(segment) - 1):
                bg = segment[i : i + 2]
                if bg in _STOP_BIGRAMS or any(bg in c for c in covered):
                    continue
                if bg not in seen_terms:
                    seen_terms.add(bg)
                    terms.append(bg)
        for alpha in re.findall(r"[A-Za-z0-9]{2,}", (question or "").lower()):
            if any(alpha in c for c in covered):
                continue
            if alpha not in seen_terms:
                seen_terms.add(alpha)
                terms.append(alpha)
        return terms

    def _hybrid_supplement(
        self,
        *,
        question: str,
        space_id: int,
        relation: str | None,
        resolved_entities: Sequence[EntityHit],
        seen: set[tuple[str, str, str]],
        triples: List[List[str]],
    ) -> None:
        terms = self._uncovered_query_terms(question, resolved_entities)
        if not terms:
            return
        catalog = self._triple_catalog(space_id)
        if not catalog:
            return
        matched: List[Tuple[int, List[str]]] = []
        for row in catalog:
            if relation and row[1] != relation:
                continue
            haystack = f"{row[0]} {row[1]} {row[2]}".lower()
            hits = sum(1 for term in terms if term in haystack)
            if hits > 0:
                matched.append((hits, row))
        if not matched:
            return
        matched.sort(key=lambda item: item[0], reverse=True)
        resolved_names = {e.canonical_name for e in resolved_entities if e.canonical_name}
        bridge_subjects: List[str] = []
        for _, row in matched[:16]:
            key = (row[0], row[1], row[2])
            if key not in seen:
                seen.add(key)
                triples.append(row)
            if row[0] not in resolved_names and row[0] not in bridge_subjects and len(bridge_subjects) < 2:
                bridge_subjects.append(row[0])
        for subj in bridge_subjects:
            for row in self.retriever.search(entity_name=subj, relation=relation, space_id=space_id):
                if len(row) < 3:
                    continue
                triple = [str(row[0]), str(row[1]), str(row[2])]
                key = tuple(triple)
                if key not in seen:
                    seen.add(key)
                    triples.append(triple)

    def upsert_triples(self, request: TriplesUpsertRequest) -> TriplesUpsertResponse:
        space_id = int(request.space_id)
        writable = getattr(self.settings, "writable_space_ids", frozenset({3}))
        if space_id not in writable:
            raise PermissionError(f"图空间 space_id={space_id} 为只读空间，仅允许写入 {sorted(writable)}")

        cleaned_triples: List[Tuple[str, str, str]] = []
        failed_items: List[FailedTripleItem] = []
        provenance_entries: Dict[str, TripleProvenance] = {}
        seen_batch: set[tuple[str, str, str]] = set()
        skipped_batch_duplicates = 0

        for item in request.triples:
            head = (item.subject or "").strip()
            rel = (item.predicate or "").strip()
            tail = (item.object or "").strip()
            if not head or not rel or not tail:
                failed_items.append(
                    FailedTripleItem(subject=head, predicate=rel, object=tail, reason="主语、关系或宾语不能为空")
                )
                continue
            if head.lower() == tail.lower():
                failed_items.append(
                    FailedTripleItem(subject=head, predicate=rel, object=tail, reason="已过滤自环三元组")
                )
                continue
            key_tuple = (head, rel, tail)
            if key_tuple in seen_batch:
                skipped_batch_duplicates += 1
                continue
            seen_batch.add(key_tuple)
            cleaned_triples.append(key_tuple)

            subject_name = (item.subject_name or request.subject_name or "").strip() or None
            slides = sorted({int(s) for s in (item.slide_numbers or []) if int(s) > 0})
            if any((item.source_document, item.section, slides, item.evidence_quote, subject_name)):
                provenance_entries[make_triple_key(head, rel, tail)] = TripleProvenance(
                    source_document=(item.source_document or "").strip() or None,
                    section=(item.section or "").strip() or None,
                    slide_numbers=slides,
                    evidence_quote=(item.evidence_quote or "").strip() or None,
                    subject_name=subject_name,
                )

        if not cleaned_triples:
            return TriplesUpsertResponse(
                space_id=space_id,
                inserted_vertices=0,
                inserted_edges=0,
                skipped_duplicates=skipped_batch_duplicates,
                failed_items=failed_items,
                affected_entities=[],
            )

        summary = self.retriever.upsert_triples(space_id=space_id, triples=cleaned_triples)
        db_failed = [
            FailedTripleItem(
                subject=str(f.get("subject", "")),
                predicate=str(f.get("predicate", "")),
                object=str(f.get("object", "")),
                reason=str(f.get("reason", "写入失败")),
            )
            for f in summary.get("failedItems", [])
        ]
        failed_items.extend(db_failed)

        # 先增量挂载本次溯源元数据，再统一清理 Bridge 缓存，避免并发重建双部图 PPR 时漏读新溯源
        if provenance_entries:
            self.provenance_index.register_entries(space_id, provenance_entries)
        with self.resolver._lock:
            self.resolver._catalog_cache.pop(space_id, None)
        with self._cache_lock:
            self._triple_cache.pop(space_id, None)
            self._ppr_index_cache.pop(space_id, None)
            self._community_index_cache.pop(space_id, None)
        self._invalidate_retrieve_cache_for_space(space_id)
        if hasattr(self.scorer, "invalidate_space"):
            self.scorer.invalidate_space(space_id)

        return TriplesUpsertResponse(
            space_id=space_id,
            inserted_vertices=int(summary.get("insertedVertices", 0)),
            inserted_edges=int(summary.get("insertedEdges", 0)),
            skipped_duplicates=skipped_batch_duplicates + int(summary.get("skippedDuplicates", 0)),
            failed_items=failed_items,
            affected_entities=list(summary.get("affectedEntities", [])),
        )

    def close(self) -> None:
        self.retriever.close()
