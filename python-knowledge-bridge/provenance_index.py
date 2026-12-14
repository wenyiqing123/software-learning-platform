from __future__ import annotations

import json
import logging
from pathlib import Path
from typing import Collection, Dict, Optional

from models import TripleProvenance, TripleQualifier

LOG = logging.getLogger("knowledge_service")


def make_triple_key(subject: str, predicate: str, obj: str) -> str:
    return f"{subject.strip()}\t{predicate.strip()}\t{obj.strip()}"


class ProvenanceIndex:
    """只读 EKG 课件原文溯源旁路索引（默认仅作用于扩展课件图空间 space_id=2）。

    严禁向原始只读图空间（space_id=1 / air_ticket）附加任何旁路溯源；
    旁路索引缺失或格式损坏时安全降级为空，绝不阻断主知识检索。
    """

    def __init__(
        self,
        sidecar_path: Optional[Path],
        enabled_space_ids: Collection[int] = (2,),
    ) -> None:
        self._sidecar_path = sidecar_path
        self._enabled_space_ids = frozenset(int(sid) for sid in enabled_space_ids)
        self._entries: Dict[str, TripleProvenance] = {}
        if sidecar_path is not None:
            self._load(sidecar_path)

    @property
    def size(self) -> int:
        return len(self._entries)

    def _load(self, path: Path) -> None:
        if not path.is_file():
            LOG.info("未发现可选课件溯源旁路文件 %s，将仅返回图谱三元组。", path)
            return
        try:
            with path.open("r", encoding="utf-8-sig") as fh:
                payload = json.load(fh)
        except Exception as exc:
            LOG.warning("读取课件溯源旁路文件 %s 失败，已安全降级: %s", path, exc)
            return

        raw_entries = payload.get("entries") if isinstance(payload, dict) else None
        if not isinstance(raw_entries, dict):
            LOG.warning("课件溯源旁路文件 %s 缺少有效 entries 映射，已安全降级。", path)
            return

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

            if any((source_document, section, slides, evidence_quote, qualifiers)):
                parsed[key] = TripleProvenance(
                    source_document=source_document,
                    section=section,
                    slide_numbers=slides,
                    evidence_quote=evidence_quote,
                    qualifiers=qualifiers,
                )
        self._entries = parsed

    def lookup(
        self,
        space_id: int,
        subject: str,
        predicate: str,
        obj: str,
    ) -> Optional[TripleProvenance]:
        if int(space_id) not in self._enabled_space_ids or not self._entries:
            return None
        return self._entries.get(make_triple_key(subject, predicate, obj))
