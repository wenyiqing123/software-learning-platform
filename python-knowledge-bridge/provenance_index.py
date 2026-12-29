from __future__ import annotations

import json
import logging
import os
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
        runtime_sidecars: Optional[Mapping[int, Path]] = None,
    ) -> None:
        self._sidecar_path = sidecar_path
        # 安全兜底：space_id=1（原始基准图空间）始终隔离禁止返回旁路溯源
        self._enabled_space_ids = frozenset(int(sid) for sid in enabled_space_ids if int(sid) != 1)
        self._entries_by_space: Dict[int, Dict[str, TripleProvenance]] = {}
        self._runtime_sidecars: Dict[int, Path] = {}
        self._runtime_entries_by_space: Dict[int, Dict[str, TripleProvenance]] = {}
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

        if runtime_sidecars:
            for sid, path in runtime_sidecars.items():
                int_sid = int(sid)
                # 仅允许 space_id=3 拥有运行时增量持久化旁路文件；space 1/2 严格锁定只读
                if int_sid != 3 or int_sid not in self._enabled_space_ids or path is None:
                    continue
                resolved = Path(path).resolve()
                self._runtime_sidecars[int_sid] = resolved
                runtime_loaded = self._load_file(resolved)
                self._runtime_entries_by_space[int_sid] = dict(runtime_loaded)
                if runtime_loaded:
                    self._entries_by_space.setdefault(int_sid, {}).update(runtime_loaded)

    @property
    def size(self) -> int:
        if len(self._entries_by_space) == 1:
            return len(next(iter(self._entries_by_space.values())))
        return sum(len(entries) for entries in self._entries_by_space.values())

    def size_for_space(self, space_id: int) -> int:
        return len(self._entries_by_space.get(int(space_id), {}))

    def entries_for_space(self, space_id: int) -> Dict[str, TripleProvenance]:
        """返回指定图空间的只读溯源快照浅拷贝；space_id=1 或未启用空间严格返回空字典。"""
        int_sid = int(space_id)
        if int_sid == 1 or int_sid not in self._enabled_space_ids:
            return {}
        with self._lock:
            entries = self._entries_by_space.get(int_sid)
            if not entries:
                return {}
            return dict(entries)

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
        """注册运行时入库三元组的溯源索引，并在启用可写旁路时原子持久化 space_id=3 增量旁路文件。"""
        int_sid = int(space_id)
        if int_sid not in self._enabled_space_ids or not new_entries:
            return 0
        with self._lock:
            bucket = self._entries_by_space.setdefault(int_sid, {})
            runtime_bucket = self._runtime_entries_by_space.setdefault(int_sid, {})
            added = 0
            for key, prov in new_entries.items():
                if key and prov is not None:
                    bucket[key] = prov
                    if int_sid == 3:
                        runtime_bucket[key] = prov
                    added += 1
            if added > 0 and int_sid == 3 and int_sid in self._runtime_sidecars:
                self._persist_runtime_sidecar(self._runtime_sidecars[int_sid], runtime_bucket)
            return added

    def _persist_runtime_sidecar(self, target_path: Path, runtime_entries: Mapping[str, TripleProvenance]) -> None:
        serialized: Dict[str, dict] = {}
        for key, prov in runtime_entries.items():
            entry: Dict[str, object] = {}
            if prov.source_document:
                entry["sourceDocument"] = prov.source_document
            if prov.section:
                entry["section"] = prov.section
            if prov.slide_numbers:
                entry["slideNumbers"] = list(prov.slide_numbers)
            if prov.evidence_quote:
                entry["evidenceQuote"] = prov.evidence_quote
            if prov.qualifiers:
                entry["qualifiers"] = [{"kind": q.kind, "text": q.text} for q in prov.qualifiers]
            if prov.subject_id:
                entry["subjectId"] = prov.subject_id
            if prov.subject_name:
                entry["subjectName"] = prov.subject_name
            if entry:
                serialized[key] = entry

        payload = {
            "spaceId": 3,
            "entryCount": len(serialized),
            "entries": serialized,
        }
        tmp_path = target_path.with_name(f".{target_path.name}.{os.getpid()}.tmp")
        try:
            target_path.parent.mkdir(parents=True, exist_ok=True)
            with tmp_path.open("w", encoding="utf-8") as fh:
                json.dump(payload, fh, ensure_ascii=False, indent=2)
            os.replace(tmp_path, target_path)
        except OSError as exc:
            LOG.warning("运行时溯源旁路写入 %s 失败，已安全降级为内存模式: %s", target_path, exc)
            try:
                if tmp_path.exists():
                    tmp_path.unlink()
            except OSError:
                pass
