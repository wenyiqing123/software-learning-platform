from __future__ import annotations

import json
import logging
import threading
from pathlib import Path
from typing import Collection, Dict, Mapping, Optional

from models import TripleProvenance, TripleQualifier

LOG = logging.getLogger("knowledge_service")


def make_triple_key(subject: str, predicate: str, obj: str) -> str:
    return f"{subject.strip()}\t{predicate.strip()}\t{obj.strip()}"


class ProvenanceIndex:
    """只读 EKG 课件原文溯源旁路索引（支持 space_id=2 与 space_id=3 多空间独立挂载）。

    严禁向原始只读图空间（space_id=1 / air_ticket）附加任何旁路溯源；
    旁路索引缺失或格式损坏时安全降级为空，绝不阻断主知识检索。
    """

    def __init__(
        self,
        sidecar_path: Optional[Path] = None,
        enabled_space_ids: Collection[int] = (2,),
        space_sidecars: Optional[Mapping[int, Path]] = None,
    ) -> None:
        self._sidecar_path = sidecar_path
        # 安全兜底：space_id=1（原始基准图空间）始终隔离禁止返回旁路溯源
        self._enabled_space_ids = frozenset(int(sid) for sid in enabled_space_ids if int(sid) != 1)
        self._entries_by_space: Dict[int, Dict[str, TripleProvenance]] = {}
        self._lock = threading.RLock()

        if space_sidecars is not None:
            for sid, path in space_sidecars.items():
                int_sid = int(sid)
                if int_sid not in self._enabled_space_ids or path is None:
                    continue
                self._entries_by_space[int_sid] = self._load_file(path)
        elif sidecar_path is not None:
            loaded = self._load_file(sidecar_path)
            for sid in self._enabled_space_ids:
                self._entries_by_space[sid] = loaded

    @property
    def size(self) -> int:
        if len(self._entries_by_space) == 1:
            return len(next(iter(self._entries_by_space.values())))
        return sum(len(entries) for entries in self._entries_by_space.values())

    def size_for_space(self, space_id: int) -> int:
        return len(self._entries_by_space.get(int(space_id), {}))

    def _load_file(self, path: Path) -> Dict[str, TripleProvenance]:
        if not path.is_file():
            LOG.info("未发现可选课件溯源旁路文件 %s，将仅返回图谱三元组。", path)
            return {}
        try:
            with path.open("r", encoding="utf-8-sig") as fh:
                payload = json.load(fh)
        except Exception as exc:
            LOG.warning("读取课件溯源旁路文件 %s 失败，已安全降级: %s", path, exc)
            return {}

        raw_entries = payload.get("entries") if isinstance(payload, dict) else None
        if not isinstance(raw_entries, dict):
            LOG.warning("课件溯源旁路文件 %s 缺少有效 entries 映射，已安全降级。", path)
            return {}

        parsed: Dict[str, TripleProvenance] = {}
        for key, raw in raw_entries.items():
            if not isinstance(key, str) or not isinstance(raw, dict):
                continue
            qualifiers = []
            raw_qualifiers = raw.get("qualifiers")
            if isinstance(raw_qualifiers, list):
                for q in raw_qualifiers:
                    if isinstance(q, dict) and isinstance(q.get("kind"), str) and isinstance(q.get("text"), str):
                        kind = q["kind"].strip()
                        text = q["text"].strip()
                        if kind and text:
                            qualifiers.append(TripleQualifier(kind=kind, text=text))

            slides = []
            raw_slides = raw.get("slideNumbers")
            if isinstance(raw_slides, list):
                for s in raw_slides:
                    try:
                        num = int(s)
                        if num > 0:
                            slides.append(num)
                    except (TypeError, ValueError):
                        continue

            source_document = raw.get("sourceDocument") if isinstance(raw.get("sourceDocument"), str) else None
            section = raw.get("section") if isinstance(raw.get("section"), str) else None
            evidence_quote = raw.get("evidenceQuote") if isinstance(raw.get("evidenceQuote"), str) else None
            subject_id = raw.get("subjectId") if isinstance(raw.get("subjectId"), str) and raw.get("subjectId").strip() else None
            subject_name = raw.get("subjectName") if isinstance(raw.get("subjectName"), str) and raw.get("subjectName").strip() else None

            if any((source_document, section, slides, evidence_quote, qualifiers, subject_id, subject_name)):
                parsed[key] = TripleProvenance(
                    source_document=source_document,
                    section=section,
                    slide_numbers=slides,
                    evidence_quote=evidence_quote,
                    qualifiers=qualifiers,
                    subject_id=subject_id,
                    subject_name=subject_name,
                )
        return parsed

    def lookup(
        self,
        space_id: int,
        subject: str,
        predicate: str,
        obj: str,
    ) -> Optional[TripleProvenance]:
        int_sid = int(space_id)
        if int_sid not in self._enabled_space_ids:
            return None
        with self._lock:
            entries = self._entries_by_space.get(int_sid)
            if not entries:
                return None
            return entries.get(make_triple_key(subject, predicate, obj))

    def register_entries(self, space_id: int, new_entries: Mapping[str, TripleProvenance]) -> int:
        """在内存中增量注册运行时入库三元组的溯源索引，不触碰只读磁盘目录。"""
        int_sid = int(space_id)
        if int_sid not in self._enabled_space_ids or not new_entries:
            return 0
        with self._lock:
            bucket = self._entries_by_space.setdefault(int_sid, {})
            added = 0
            for key, prov in new_entries.items():
                if key and prov is not None:
                    bucket[key] = prov
                    added += 1
            return added
