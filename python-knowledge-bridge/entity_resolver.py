from __future__ import annotations

import re
import threading
import time
from typing import Dict, List, Sequence, Tuple

from config import Settings
from models import EntityHit
from nebula_retriever import NebulaRetriever


class EntityResolver:
    """Resolve user text to canonical entity names without changing the source project."""

    FOLLOW_UP_MARKERS = ("它", "该系统", "该功能", "这个", "上述", "前者", "后者", "继续")

    def __init__(self, settings: Settings, retriever: NebulaRetriever):
        self.settings = settings
        self.retriever = retriever
        self._catalog_cache: Dict[int, Tuple[float, List[str]]] = {}
        self._lock = threading.RLock()

    def resolve(
        self,
        question: str,
        supplied_entities: Sequence[str] | None = None,
        history_entities: Sequence[str] | None = None,
        space_id: int = 1,
    ) -> List[EntityHit]:
        history_entities = list(history_entities or [])
        supplied_entities = list(supplied_entities or [])
        catalog = self._entity_catalog(space_id)
        canonical_map = {self._normalize(name): name for name in catalog}

        hits: List[EntityHit] = []
        seen = set()

        def add(raw: str, source: str, confidence: float) -> None:
            raw = str(raw).strip()
            if not raw:
                return
            canonical = canonical_map.get(self._normalize(raw), raw)
            key = self._normalize(canonical)
            if key in seen:
                return
            seen.add(key)
            hits.append(EntityHit(
                raw_text=raw,
                canonical_name=canonical,
                source=source,
                confidence=confidence,
            ))

        for item in supplied_entities:
            add(item, "request", 1.0 if self._normalize(item) in canonical_map else 0.7)

        # Longest-first matching avoids selecting nested, low-information names
        # such as “机票” or one-character names such as “包” when the question
        # already contains the canonical entity “机票预定系统”.
        normalized_question = self._normalize(question)
        selected_normalized = []
        for name in sorted(catalog, key=lambda item: len(self._normalize(item)), reverse=True):
            normalized_name = self._normalize(name)
            if len(normalized_name) < 2 or not normalized_name or normalized_name not in normalized_question:
                continue
            if any(normalized_name in selected for selected in selected_normalized):
                continue
            add(name, "dictionary", 1.0)
            selected_normalized.append(normalized_name)

        if not hits and history_entities and any(marker in question for marker in self.FOLLOW_UP_MARKERS):
            for item in history_entities:
                add(item, "history", 0.8)

        return hits

    def _entity_catalog(self, space_id: int) -> List[str]:
        now = time.time()
        with self._lock:
            cached = self._catalog_cache.get(space_id)
            if cached and now - cached[0] < self.settings.entity_cache_seconds:
                return list(cached[1])
            names = self.retriever.list_entities(space_id)
            self._catalog_cache[space_id] = (now, names)
            return list(names)

    @staticmethod
    def _normalize(value: str) -> str:
        value = value.strip().lower()
        value = re.sub(r"[\s，。！？、；：,.!?;:（）()【】\[\]{}]", "", value)
        return value
