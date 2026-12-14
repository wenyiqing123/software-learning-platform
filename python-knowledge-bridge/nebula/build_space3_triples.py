from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path
from typing import Any, Dict, List


def build_space3_artifacts(edc_beko_dir: Path, out_dir: Path) -> Dict[str, Any]:
    """从只读 EDC+BEKO 产物目录生成图空间 3 的三元组 CSV 与全量中文学科溯源 Sidecar JSON。"""
    catalog_path = edc_beko_dir / "catalog.json"
    combined_jsonl = edc_beko_dir / "combined" / "all_beko_ekg_triples.jsonl"

    catalog = json.loads(catalog_path.read_text(encoding="utf-8"))
    subjects = catalog.get("subjects", [])

    # 收集每个学科原始 provenance_sidecar 条目并补充中文 subjectId / subjectName
    prov_lookup: Dict[str, Dict[str, Any]] = {}
    for sub in subjects:
        slug = str(sub["subject_id"]).strip()
        cname = str(sub["subject_name"]).strip()
        sub_prov_path = edc_beko_dir / "subjects" / slug / "provenance_sidecar.json"
        if not sub_prov_path.exists():
            continue
        sub_prov = json.loads(sub_prov_path.read_text(encoding="utf-8"))
        for key, entry in (sub_prov.get("entries") or {}).items():
            normalized = dict(entry)
            normalized["subjectId"] = slug
            normalized["subjectName"] = cname
            prov_lookup[key] = normalized

    out_dir.mkdir(parents=True, exist_ok=True)
    csv_path = out_dir / "space3_triples.csv"
    prov_path = out_dir / "space3_provenance.json"

    triples: List[tuple[str, str, str]] = []
    entries: Dict[str, Dict[str, Any]] = {}
    seen_keys: set[str] = set()
    quote_covered = 0
    qualifier_covered = 0

    with combined_jsonl.open("r", encoding="utf-8") as fh:
        for raw_line in fh:
            line = raw_line.strip()
            if not line:
                continue
            row = json.loads(line)
            if row.get("guard_status") != "pass":
                continue
            s = str(row["subject"]).strip()
            p = str(row["predicate"]).strip()
            o = str(row["object"]).strip()
            if not s or not p or not o:
                continue
            key = f"{s}\t{p}\t{o}"
            if key in seen_keys:
                continue
            seen_keys.add(key)
            triples.append((s, p, o))

            prov_entry = prov_lookup.get(key)
            if prov_entry is not None:
                entries[key] = prov_entry
            else:
                entries[key] = {
                    "subjectId": str(row.get("subject_id") or "").strip(),
                    "subjectName": str(row.get("subject_name") or "").strip(),
                    "sourceDocument": str(row.get("source") or "").strip() or None,
                    "section": str(row.get("section") or "").strip() or None,
                    "slideNumbers": list(row.get("slides") or []),
                }

            cur = entries[key]
            if cur.get("evidenceQuote"):
                quote_covered += 1
            if cur.get("qualifiers"):
                qualifier_covered += 1

    with csv_path.open("w", encoding="utf-8", newline="") as cf:
        writer = csv.writer(cf)
        writer.writerow(["subject", "predicate", "object"])
        for triple in triples:
            writer.writerow(triple)

    payload = {
        "schemaVersion": "ekg-provenance-v1",
        "spaceId": 3,
        "spaceName": "multi_subject_kg",
        "tripleCount": len(triples),
        "quoteCoveredCount": quote_covered,
        "qualifierCoveredCount": qualifier_covered,
        "entries": entries,
    }
    prov_path.write_text(json.dumps(payload, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    return {
        "csvPath": str(csv_path),
        "provenancePath": str(prov_path),
        "tripleCount": len(triples),
        "quoteCoveredCount": quote_covered,
        "qualifierCoveredCount": qualifier_covered,
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="Build Nebula space 3 triples CSV and provenance sidecar.")
    default_root = Path(__file__).resolve().parents[3] / "edc" / "output" / "edc+beko"
    default_out = Path(__file__).resolve().parent
    parser.add_argument("--edc-beko-dir", type=Path, default=default_root)
    parser.add_argument("--out-dir", type=Path, default=default_out)
    args = parser.parse_args()
    summary = build_space3_artifacts(args.edc_beko_dir, args.out_dir)
    print(json.dumps(summary, ensure_ascii=False, indent=2))


if __name__ == "__main__":
    main()
