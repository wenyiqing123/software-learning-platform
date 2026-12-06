# -*- coding: utf-8 -*-
"""Create/initialize a NebulaGraph space and import triples from CSV safely."""
from __future__ import annotations

import argparse
import csv
import os
import time
from collections import defaultdict
from pathlib import Path

from NebulaDatabase import murmur64, nebula_database, space_dict


def _escape(value: str) -> str:
    return value.replace("\\", "\\\\").replace("'", "\\'")


def ensure_space_ready(db: nebula_database, space_name: str) -> None:
    res = db.session.execute(
        f"CREATE SPACE IF NOT EXISTS {space_name} "
        f"(partition_num=10, replica_factor=1, vid_type=FIXED_STRING(64));"
    )
    if not res.is_succeeded():
        raise RuntimeError(f"创建图空间失败: {res.error_msg()}")

    # 等待 Meta 心跳同步新空间
    for _ in range(30):
        use_res = db.session.execute(f"USE {space_name};")
        if use_res.is_succeeded():
            break
        time.sleep(1)
    else:
        raise RuntimeError(f"等待图空间 {space_name} 就绪超时")

    created_schema = False
    for name_check, ddl in (
        ("entity", "CREATE TAG IF NOT EXISTS entity(name string);"),
    ):
        existed = db.session.execute(f"USE {space_name}; DESC TAG {name_check};").is_succeeded()
        r = db.session.execute(f"USE {space_name}; {ddl}")
        if not r.is_succeeded():
            raise RuntimeError(f"创建 Tag 失败 ({ddl}): {r.error_msg()}")
        if not existed:
            created_schema = True

    existed_edge = db.session.execute(f"USE {space_name}; DESC EDGE relation;").is_succeeded()
    r = db.session.execute(f"USE {space_name}; CREATE EDGE IF NOT EXISTS relation(name string);")
    if not r.is_succeeded():
        raise RuntimeError(f"创建 Edge 失败: {r.error_msg()}")
    if not existed_edge:
        created_schema = True

    if created_schema:
        time.sleep(11)

    created_idx = False
    for idx_name, idx_ddl in (
        ("entity_name_index", "CREATE TAG INDEX IF NOT EXISTS entity_name_index ON entity(name(256));"),
        ("relation_name_index", "CREATE EDGE INDEX IF NOT EXISTS relation_name_index ON relation(name(256));"),
    ):
        desc_idx = db.session.execute(
            f"USE {space_name}; DESC {'TAG' if 'TAG' in idx_ddl else 'EDGE'} INDEX {idx_name};"
        ).is_succeeded()
        r = db.session.execute(f"USE {space_name}; {idx_ddl}")
        if not r.is_succeeded():
            raise RuntimeError(f"创建索引失败 ({idx_ddl}): {r.error_msg()}")
        if not desc_idx:
            created_idx = True

    if created_idx:
        time.sleep(11)


def load_csv_triples(csv_path: Path) -> list[tuple[str, str, str]]:
    triples: list[tuple[str, str, str]] = []
    seen = set()
    with csv_path.open("r", encoding="utf-8-sig", newline="") as handle:
        reader = csv.reader(handle)
        header = next(reader, None)
        if header and [c.strip().lower() for c in header] != ["subject", "predicate", "object"]:
            if len(header) >= 3:
                item = (header[0].strip(), header[1].strip(), header[2].strip())
                if all(item):
                    seen.add(item)
                    triples.append(item)
        for row in reader:
            if len(row) < 3:
                continue
            item = (row[0].strip(), row[1].strip(), row[2].strip())
            if all(item) and item not in seen:
                seen.add(item)
                triples.append(item)
    return triples


def import_triples(db: nebula_database, space_name: str, triples: list[tuple[str, str, str]]) -> dict[str, int]:
    use_res = db.session.execute(f"USE {space_name};")
    if not use_res.is_succeeded():
        raise RuntimeError(f"切换图空间失败: {use_res.error_msg()}")

    vertices: dict[str, str] = {}
    for h, _, t in triples:
        vertices.setdefault(str(murmur64(h.encode("utf-8"))), h)
        vertices.setdefault(str(murmur64(t.encode("utf-8"))), t)

    vertex_items = list(vertices.items())
    batch_size = 50
    for start in range(0, len(vertex_items), batch_size):
        chunk = vertex_items[start : start + batch_size]
        values = ", ".join(f"'{vid}':('{_escape(name)}')" for vid, name in chunk)
        nql = f"INSERT VERTEX IF NOT EXISTS entity(name) VALUES {values};"
        r = db.session.execute(nql)
        if not r.is_succeeded():
            raise RuntimeError(f"批量写入顶点失败: {r.error_msg()}")

    pair_rank: dict[tuple[str, str], int] = defaultdict(int)
    edge_clauses: list[str] = []
    for h, rel, t in triples:
        h_vid = str(murmur64(h.encode("utf-8")))
        t_vid = str(murmur64(t.encode("utf-8")))
        rank = pair_rank[(h_vid, t_vid)]
        pair_rank[(h_vid, t_vid)] = rank + 1
        edge_clauses.append(f"'{h_vid}'->'{t_vid}'@{rank}:('{_escape(rel)}')")

    for start in range(0, len(edge_clauses), batch_size):
        chunk = edge_clauses[start : start + batch_size]
        nql = f"INSERT EDGE IF NOT EXISTS relation(name) VALUES {', '.join(chunk)};"
        r = db.session.execute(nql)
        if not r.is_succeeded():
            raise RuntimeError(f"批量写入边失败: {r.error_msg()}")

    for rebuild_stmt in (
        "REBUILD TAG INDEX entity_name_index;",
        "REBUILD EDGE INDEX relation_name_index;",
    ):
        r = db.session.execute(rebuild_stmt)
        if not r.is_succeeded():
            raise RuntimeError(f"重建索引失败: {r.error_msg()}")
    time.sleep(2)

    v_cnt_res = db.session.execute("MATCH (v:entity) RETURN count(v);")
    e_cnt_res = db.session.execute("MATCH (v1:entity)-[e:relation]->(v2:entity) RETURN count(e);")
    v_count = v_cnt_res.row_values(0)[0].as_int() if v_cnt_res.is_succeeded() and v_cnt_res.row_size() else -1
    e_count = e_cnt_res.row_values(0)[0].as_int() if e_cnt_res.is_succeeded() and e_cnt_res.row_size() else -1
    return {
        "inputTriples": len(triples),
        "uniqueVertices": len(vertices),
        "dbVertices": v_count,
        "dbEdges": e_count,
    }


def _default_csv_path() -> Path:
    parents = Path(__file__).resolve().parents
    anchor = parents[3] if len(parents) > 3 else parents[-1]
    return anchor / "edc" / "output" / "textbook_ch3_pptx" / "triples.csv"


def main() -> None:
    default_csv = _default_csv_path()
    parser = argparse.ArgumentParser(description="Import EDC CSV triples into a NebulaGraph space.")
    parser.add_argument("--csv", type=Path, default=default_csv)
    parser.add_argument("--space-id", type=int, default=2)
    parser.add_argument("--space-name", type=str, default=None)
    parser.add_argument("--host", type=str, default=os.getenv("NEBULA_HOST", "localhost"))
    parser.add_argument("--port", type=int, default=int(os.getenv("NEBULA_PORT", "9669")))
    parser.add_argument("--account", type=str, default=os.getenv("NEBULA_ACCOUNT", "root"))
    parser.add_argument("--password", type=str, default=os.getenv("NEBULA_PASSWORD", "nebula"))
    args = parser.parse_args()

    space_name = args.space_name or space_dict.get(args.space_id)
    if not space_name:
        raise ValueError(f"未配置 space_id={args.space_id} 对应的图空间名称")

    triples = load_csv_triples(args.csv)
    db = nebula_database(
        account=args.account,
        password=args.password,
        ip=args.host,
        port=args.port,
        max_try=5,
    )
    try:
        ensure_space_ready(db, space_name)
        stats = import_triples(db, space_name, triples)
        print(f"导入成功 -> space_id={args.space_id} ({space_name}): {stats}")
    finally:
        db.close()


if __name__ == "__main__":
    main()
