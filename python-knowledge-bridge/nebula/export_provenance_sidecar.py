# -*- coding: utf-8 -*-
"""Export read-only EDC courseware provenance metadata into a self-contained sidecar JSON.

严格只读读取 `edc` 目录已生成的 JSON/JSONL 产物，不导入、不修改 `edc` 任何代码或产物。
为 `space_id = 2`（`textbook_ch3_pptx`）提供 EKG 原文溯源旁路索引（页码、小节、逐字证据句、限定词）。
"""
from __future__ import annotations

import argparse
import json
import re
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple

VALID_QUALIFIER_KINDS = frozenset({"condition", "scope", "negation", "time"})
_HEADER_RE = re.compile(r"^【[^】]{1,80}】\s*")
_SENTENCE_SPLIT_RE = re.compile(r"[。！？；\n]+")
MAX_QUOTE_LEN = 200


def triple_key(subject: str, predicate: str, obj: str) -> str:
    return f"{subject.strip()}\t{predicate.strip()}\t{obj.strip()}"


def _clean_text(value: Any) -> Optional[str]:
    if not isinstance(value, str):
        return None
    cleaned = value.strip()
    return cleaned or None


def _normalize_slides(raw: Any) -> List[int]:
    if not isinstance(raw, list):
        return []
    slides: List[int] = []
    for item in raw:
        try:
            num = int(item)
            if num > 0 and num not in slides:
                slides.append(num)
        except (TypeError, ValueError):
            continue
    return sorted(slides)


def _normalize_qualifiers(raw: Any) -> List[Dict[str, str]]:
    if not isinstance(raw, list):
        return []
    out: List[Dict[str, str]] = []
    seen = set()
    for item in raw:
        if not isinstance(item, dict):
            continue
        kind = _clean_text(item.get("kind"))
        text = _clean_text(item.get("text"))
        if kind not in VALID_QUALIFIER_KINDS or not text:
            continue
        dedup = (kind, text)
        if dedup not in seen:
            seen.add(dedup)
            out.append({"kind": kind, "text": text})
    return out


def _truncate_quote(text: str, limit: int = MAX_QUOTE_LEN) -> str:
    text = text.strip()
    if len(text) <= limit:
        return text
    return text[: limit - 1].rstrip() + "…"


def _extract_verbatim_quotes(evidence: Any, source_text: Optional[str]) -> List[str]:
    if not isinstance(evidence, list):
        return []
    quotes: List[str] = []
    for item in evidence:
        raw_quote = item.get("quote") if isinstance(item, dict) else item
        quote = _clean_text(raw_quote)
        if not quote:
            continue
        if source_text is not None and quote not in source_text:
            continue
        if quote not in quotes:
            quotes.append(quote)
    return quotes


def _pick_best_quote(
    quotes: Sequence[str],
    subject: str,
    obj: str,
) -> Optional[str]:
    if not quotes:
        return None
    s = subject.strip()
    o = obj.strip()
    scored: List[Tuple[int, int, str]] = []
    for idx, q in enumerate(quotes):
        score = 0
        if s and s in q:
            score += 2
        if o and len(o) >= 2 and o in q:
            score += 3
        scored.append((score, -idx, q))
    scored.sort(reverse=True)
    return _truncate_quote(scored[0][2])


def extract_verbatim_sentence_from_chunk(
    chunk_text: str,
    subject: str,
    obj: str,
) -> Optional[str]:
    """从原始文档切片中确定性定位包含三元组主/客体的逐字连续原句，不编造任何文字。"""
    if not isinstance(chunk_text, str) or not chunk_text.strip():
        return None
    body = _HEADER_RE.sub("", chunk_text.strip())
    sentences = [seg.strip() for seg in _SENTENCE_SPLIT_RE.split(body) if seg.strip()]
    if not sentences:
        return None

    s = subject.strip()
    o = obj.strip()

    # 优先选同时逐字包含 subject 和 object 的句子
    both = [seg for seg in sentences if s and s in seg and o and o in seg]
    if both:
        cand = min(both, key=len)
        if cand in chunk_text:
            return _truncate_quote(cand)

    # 其次优先包含较具体客体（长度 >= 2）的句子
    if len(o) >= 2:
        obj_hits = [seg for seg in sentences if o in seg]
        if obj_hits:
            cand = min(obj_hits, key=len)
            if cand in chunk_text:
                return _truncate_quote(cand)

    # 再次包含主体的句子
    if len(s) >= 2:
        subj_hits = [seg for seg in sentences if s in seg]
        if subj_hits:
            cand = min(subj_hits, key=len)
            if cand in chunk_text:
                return _truncate_quote(cand)

    return None


def _load_corpus_meta(meta_path: Optional[Path]) -> List[Dict[str, Any]]:
    if not meta_path or not meta_path.is_file():
        return []
    with meta_path.open("r", encoding="utf-8-sig") as fh:
        data = json.load(fh)
    return data if isinstance(data, list) else []


def _load_final_graph_overrides(
    final_graph_path: Optional[Path],
) -> Dict[str, Dict[str, Any]]:
    overrides: Dict[str, Dict[str, Any]] = {}
    if not final_graph_path or not final_graph_path.is_file():
        return overrides
    with final_graph_path.open("r", encoding="utf-8-sig") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            item = json.loads(line)
            triple = item.get("triple")
            if not isinstance(triple, list) or len(triple) != 3:
                continue
            s, p, o = (str(triple[0]).strip(), str(triple[1]).strip(), str(triple[2]).strip())
            if not (s and p and o):
                continue
            source_text = _clean_text(item.get("source_text"))
            quotes = _extract_verbatim_quotes(item.get("evidence"), source_text)
            qualifiers = _normalize_qualifiers(item.get("qualifiers"))
            meta = item.get("source_metadata") if isinstance(item.get("source_metadata"), dict) else {}
            overrides[triple_key(s, p, o)] = {
                "evidence_quote": _pick_best_quote(quotes, s, o),
                "qualifiers": qualifiers,
                "slide_numbers": _normalize_slides(meta.get("slides")),
                "section": _clean_text(meta.get("section")),
            }
    return overrides


def _load_verification_overrides(
    verification_paths: Sequence[Path],
) -> Dict[str, Dict[str, Any]]:
    """仅采纳 `status == 'accepted'` 且 `origin == 'current'` 的已核验逐字证据与限定词。"""
    overrides: Dict[str, Dict[str, Any]] = {}
    for path in verification_paths:
        if not path or not path.is_file():
            continue
        with path.open("r", encoding="utf-8-sig") as fh:
            report = json.load(fh)
        candidates = report.get("candidates") if isinstance(report, dict) else None
        if not isinstance(candidates, list):
            continue
        for item in candidates:
            if not isinstance(item, dict):
                continue
            if item.get("status") != "accepted" or item.get("origin") != "current":
                continue
            triple = item.get("triple")
            if not isinstance(triple, list) or len(triple) != 3:
                continue
            s, p, o = (str(triple[0]).strip(), str(triple[1]).strip(), str(triple[2]).strip())
            if not (s and p and o):
                continue
            key = triple_key(s, p, o)
            if key in overrides:
                continue
            source_text = _clean_text(item.get("input_text"))
            quotes = _extract_verbatim_quotes(item.get("evidence"), source_text)
            qualifiers = _normalize_qualifiers(item.get("suggested_qualifiers"))
            meta = item.get("source_metadata") if isinstance(item.get("source_metadata"), dict) else {}
            quote = _pick_best_quote(quotes, s, o)
            if quote or qualifiers:
                overrides[key] = {
                    "evidence_quote": quote,
                    "qualifiers": qualifiers,
                    "slide_numbers": _normalize_slides(meta.get("slides")),
                    "section": _clean_text(meta.get("section")),
                }
    return overrides


def build_provenance_sidecar(
    *,
    triples_jsonl: Path,
    corpus_meta: Optional[Path] = None,
    verification_jsons: Sequence[Path] = (),
    final_graph_jsonl: Optional[Path] = None,
    space_id: int = 2,
) -> Dict[str, Any]:
    """根据只读 EDC 产物构建可序列化、确定性排序的旁路溯源字典。"""
    chunks = _load_corpus_meta(corpus_meta)
    slide_to_chunks: Dict[int, List[Dict[str, Any]]] = {}
    for chunk in chunks:
        if not isinstance(chunk, dict):
            continue
        for slide in _normalize_slides(chunk.get("slides")):
            slide_to_chunks.setdefault(slide, []).append(chunk)

    final_overrides = _load_final_graph_overrides(final_graph_jsonl)
    verify_overrides = _load_verification_overrides(verification_jsons)

    entries: Dict[str, Dict[str, Any]] = {}
    with triples_jsonl.open("r", encoding="utf-8-sig") as fh:
        for line in fh:
            line = line.strip()
            if not line:
                continue
            row = json.loads(line)
            s = _clean_text(row.get("subject"))
            p = _clean_text(row.get("predicate"))
            o = _clean_text(row.get("object"))
            if not (s and p and o):
                continue
            key = triple_key(s, p, o)
            source_doc = _clean_text(row.get("source"))
            slides = _normalize_slides(row.get("slide_numbers"))
            sections_raw = row.get("sections")
            section = (
                _clean_text(sections_raw[0])
                if isinstance(sections_raw, list) and sections_raw
                else _clean_text(row.get("section"))
            )

            evidence_quote: Optional[str] = None
            qualifiers: List[Dict[str, str]] = []

            override = final_overrides.get(key) or verify_overrides.get(key)
            if override:
                evidence_quote = override.get("evidence_quote")
                qualifiers = list(override.get("qualifiers") or [])
                if not slides and override.get("slide_numbers"):
                    slides = list(override["slide_numbers"])
                if not section and override.get("section"):
                    section = override["section"]

            if not evidence_quote and slides:
                candidate_chunks: List[Dict[str, Any]] = []
                seen_chunk_ids = set()
                for sl in slides:
                    for ch in slide_to_chunks.get(sl, ()):
                        cid = ch.get("chunk_index", id(ch))
                        if cid not in seen_chunk_ids:
                            seen_chunk_ids.add(cid)
                            candidate_chunks.append(ch)
                for ch in candidate_chunks:
                    quote = extract_verbatim_sentence_from_chunk(ch.get("text", ""), s, o)
                    if quote:
                        evidence_quote = quote
                        break

            record: Dict[str, Any] = {}
            if source_doc:
                record["sourceDocument"] = source_doc
            if section:
                record["section"] = section
            if slides:
                record["slideNumbers"] = slides
            if evidence_quote:
                record["evidenceQuote"] = evidence_quote
            if qualifiers:
                record["qualifiers"] = qualifiers

            if record:
                entries[key] = record

    ordered_entries = {k: entries[k] for k in sorted(entries)}
    return {
        "schemaVersion": "ekg-provenance-v1",
        "spaceId": space_id,
        "tripleCount": len(ordered_entries),
        "quoteCoveredCount": sum(1 for item in ordered_entries.values() if item.get("evidenceQuote")),
        "qualifierCoveredCount": sum(1 for item in ordered_entries.values() if item.get("qualifiers")),
        "entries": ordered_entries,
    }


def _workspace_edc_root() -> Path:
    parents = Path(__file__).resolve().parents
    anchor = parents[3] if len(parents) > 3 else parents[-1]
    return anchor / "edc"


def _default_verification_jsons(edc_root: Path) -> List[Path]:
    base = edc_root / "output" / "测试十页ppt三方法_qwen14b_v11" / "verification" / "deepseek_v4_1_flash"
    candidates = [
        base / "method2_edc_r" / "verification.json",
        base / "method1_edc" / "verification.json",
        base / "method3_edc_r_multi" / "verification.json",
    ]
    return [path for path in candidates if path.is_file()]


def main(argv: Optional[Iterable[str]] = None) -> int:
    edc_root = _workspace_edc_root()
    default_output = Path(__file__).resolve().parent / "space2_provenance.json"

    parser = argparse.ArgumentParser(
        description="Export read-only EDC courseware provenance sidecar for space 2."
    )
    parser.add_argument(
        "--triples-jsonl",
        type=Path,
        default=edc_root / "output" / "textbook_ch3_pptx" / "triples.jsonl",
    )
    parser.add_argument(
        "--corpus-meta",
        type=Path,
        default=edc_root / "datasets" / "textbook_ch3_pptx_meta.json",
    )
    parser.add_argument(
        "--verification-json",
        type=Path,
        action="append",
        default=None,
    )
    parser.add_argument(
        "--final-graph-jsonl",
        type=Path,
        default=None,
    )
    parser.add_argument(
        "--space-id",
        type=int,
        default=2,
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=default_output,
    )
    args = parser.parse_args(list(argv) if argv is not None else None)

    verification_paths = (
        list(args.verification_json)
        if args.verification_json is not None
        else _default_verification_jsons(edc_root)
    )
    payload = build_provenance_sidecar(
        triples_jsonl=args.triples_jsonl,
        corpus_meta=args.corpus_meta,
        verification_jsons=verification_paths,
        final_graph_jsonl=args.final_graph_jsonl,
        space_id=args.space_id,
    )
    args.output.parent.mkdir(parents=True, exist_ok=True)
    with args.output.open("w", encoding="utf-8", newline="\n") as fh:
        json.dump(payload, fh, ensure_ascii=False, indent=2)
        fh.write("\n")

    print(
        json.dumps(
            {
                "output": str(args.output),
                "spaceId": payload["spaceId"],
                "tripleCount": payload["tripleCount"],
                "quoteCoveredCount": payload["quoteCoveredCount"],
                "qualifierCoveredCount": payload["qualifierCoveredCount"],
            },
            ensure_ascii=False,
        )
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
