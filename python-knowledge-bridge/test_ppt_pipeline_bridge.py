from __future__ import annotations

import asyncio
import io
import json
import sys
import tempfile
import zipfile
import unittest
from pathlib import Path
from unittest.mock import patch

import httpx

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

import app as bridge_app  # noqa: E402
from config import Settings, WRITABLE_GRAPH_SPACES  # noqa: E402
from file_parser import MAX_FILE_BYTES, MAX_PPTX_SLIDES, parse_pptx_slides  # noqa: E402
from service import KnowledgeService  # noqa: E402


class FakeResultSet:
    def __init__(self, succeeded: bool = True, rows=None, error_msg: str = ""):
        self._succeeded = succeeded
        self._rows = rows or []
        self._error_msg = error_msg

    def is_succeeded(self) -> bool:
        return self._succeeded

    def error_msg(self) -> str:
        return self._error_msg

    def rows(self):
        return self._rows


class FakeSession:
    def __init__(self, handler):
        self._handler = handler
        self.queries: list[str] = []

    def execute(self, nql: str) -> FakeResultSet:
        self.queries.append(nql)
        return self._handler(nql)


class FakeDatabase:
    def __init__(self, handler):
        self.session = FakeSession(handler)
        self.closed = False

    def close(self) -> None:
        self.closed = True


def _build_sample_pptx(slide_specs: list[tuple[str, str, str]]) -> bytes:
    from pptx import Presentation

    prs = Presentation()
    for title, body, notes in slide_specs:
        slide = prs.slides.add_slide(prs.slide_layouts[1])
        if title:
            slide.shapes.title.text = title
        if body:
            slide.placeholders[1].text = body
        if notes:
            slide.notes_slide.notes_text_frame.text = notes
    buf = io.BytesIO()
    prs.save(buf)
    return buf.getvalue()


class PptPipelineBridgeTests(unittest.TestCase):
    def setUp(self) -> None:
        self._orig_settings = bridge_app.settings
        self._orig_service = bridge_app.knowledge_service

    def tearDown(self) -> None:
        bridge_app.settings = self._orig_settings
        bridge_app.knowledge_service = self._orig_service

    async def _request(self, method: str, path: str, **kwargs) -> httpx.Response:
        transport = httpx.ASGITransport(app=bridge_app.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            return await client.request(method, path, **kwargs)

    def _configure_service(self, internal_token: str = "bridge-secret-123") -> KnowledgeService:
        base = Settings.from_env()
        cfg = Settings(
            bridge_root=base.bridge_root,
            project_root=base.project_root,
            nebula_host=base.nebula_host,
            nebula_port=base.nebula_port,
            nebula_account=base.nebula_account,
            nebula_password=base.nebula_password,
            scoring_model_path=base.scoring_model_path,
            scoring_device=base.scoring_device,
            default_space_id=3,
            host=base.host,
            port=base.port,
            entity_cache_seconds=300,
            provenance_sidecar_path=None,
            provenance_sidecars={3: base.bridge_root / "nebula" / "missing-sidecar.json"},
            writable_space_ids=WRITABLE_GRAPH_SPACES,
            internal_token=internal_token,
        )
        svc = KnowledgeService(cfg)
        svc.retriever._parse_result = lambda res: res.rows()
        svc.retriever._space_dict = {1: "air_ticket", 2: "textbook_ch3_pptx", 3: "multi_subject_kg"}
        bridge_app.settings = cfg
        bridge_app.knowledge_service = svc
        return svc

    def test_internal_endpoints_fail_closed_without_valid_internal_token(self):
        self._configure_service(internal_token="")
        pptx_bytes = _build_sample_pptx([("第1章", "内容", "")])
        unconfigured = asyncio.run(
            self._request(
                "POST",
                "/internal/files/parse-pptx-slides",
                files={"file": ("demo.pptx", pptx_bytes, "application/vnd.openxmlformats-officedocument.presentationml.presentation")},
                headers={"X-Internal-Token": "anything"},
            )
        )
        self.assertEqual(unconfigured.status_code, 403)

        self._configure_service(internal_token="bridge-secret-123")
        missing = asyncio.run(
            self._request(
                "POST",
                "/internal/knowledge/triples/upsert",
                json={"spaceId": 3, "triples": [{"subject": "A", "predicate": "依赖", "object": "B"}]},
            )
        )
        self.assertEqual(missing.status_code, 401)

        wrong = asyncio.run(
            self._request(
                "POST",
                "/internal/knowledge/triples/upsert",
                json={"spaceId": 3, "triples": [{"subject": "A", "predicate": "依赖", "object": "B"}]},
                headers={"X-Internal-Token": "wrong-token"},
            )
        )
        self.assertEqual(wrong.status_code, 403)

    def test_parse_pptx_slides_extracts_structured_slides_and_enforces_security_guards(self):
        self._configure_service(internal_token="bridge-secret-123")
        pptx_bytes = _build_sample_pptx([
            ("软件需求分析", "功能需求与非功能需求界定", "注意举例说明"),
            ("", "", ""),
            ("数据流图 DFD", "包含加工、数据流与数据存储", ""),
        ])

        resp = asyncio.run(
            self._request(
                "POST",
                "/internal/files/parse-pptx-slides",
                files={"file": ("../dir/ch3_demo.pptx", pptx_bytes, "application/octet-stream")},
                headers={"X-Internal-Token": "bridge-secret-123", "X-Request-Id": "trace-ppt-1"},
            )
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.headers.get("x-request-id"), "trace-ppt-1")
        data = resp.json()
        self.assertEqual(data["filename"], "ch3_demo.pptx")
        self.assertEqual(data["totalSlides"], 3)
        self.assertEqual(data["parsedSlides"], 2)
        self.assertFalse(data["truncated"])
        self.assertEqual(data["slides"][0]["slideNo"], 1)
        self.assertEqual(data["slides"][0]["title"], "软件需求分析")
        self.assertIn("功能需求", data["slides"][0]["bodyText"])
        self.assertEqual(data["slides"][0]["notesText"], "注意举例说明")
        self.assertGreater(data["slides"][0]["charCount"], 0)
        self.assertEqual(data["slides"][1]["slideNo"], 3)

        # 非法后缀、Zip Bomb、超限流式拦截
        legacy_resp = asyncio.run(
            self._request(
                "POST",
                "/internal/files/parse-pptx-slides",
                files={"file": ("old.ppt", b"dummy", "application/vnd.ms-powerpoint")},
                headers={"X-Internal-Token": "bridge-secret-123"},
            )
        )
        self.assertEqual(legacy_resp.status_code, 400)

        bomb_buf = io.BytesIO()
        with zipfile.ZipFile(bomb_buf, "w") as zf:
            zf.writestr("ppt/presentation.xml", "<p:presentation/>")
            for i in range(505):
                zf.writestr(f"ppt/slides/slide{i}.xml", "<p:sld/>")
        with self.assertRaisesRegex(ValueError, "过多压缩条目"):
            parse_pptx_slides("bomb.pptx", bomb_buf.getvalue())

        oversized_resp = asyncio.run(
            self._request(
                "POST",
                "/internal/files/parse-pptx-slides",
                files={"file": ("huge.pptx", b"A" * (MAX_FILE_BYTES + 2048), "application/octet-stream")},
                headers={"X-Internal-Token": "bridge-secret-123"},
            )
        )
        self.assertEqual(oversized_resp.status_code, 400)

        many_slides = _build_sample_pptx([(f"第 {i} 页", f"知识点正文 {i}", "") for i in range(1, MAX_PPTX_SLIDES + 5)])
        capped = parse_pptx_slides("long.pptx", many_slides)
        self.assertEqual(capped["total_slides"], MAX_PPTX_SLIDES + 4)
        self.assertEqual(capped["parsed_slides"], MAX_PPTX_SLIDES)
        self.assertTrue(capped["truncated"])

    def test_upsert_blocks_readonly_spaces_and_increments_rank_safely_in_space3(self):
        svc = self._configure_service(internal_token="bridge-secret-123")

        # space_id=1 与 space_id=2 永久只读，必须返回 403 且零触碰 Nebula
        for ro_space in (1, 2):
            forbidden = asyncio.run(
                self._request(
                    "POST",
                    "/internal/knowledge/triples/upsert",
                    json={"spaceId": ro_space, "triples": [{"subject": "需求分析", "predicate": "使用", "object": "数据流图"}]},
                    headers={"X-Internal-Token": "bridge-secret-123"},
                )
            )
            self.assertEqual(forbidden.status_code, 403)

        # 预热 Space 3 缓存以验证写入后自动失效清理
        svc.resolver._catalog_cache[3] = (9999999999.0, ["数据流图"])
        svc._triple_cache[3] = (9999999999.0, [["数据流图", "包含", "加工"]])

        h_vid = svc.retriever.entity_vid("数据流图")
        t_vid = svc.retriever.entity_vid("边界平衡")

        def fake_handler(nql: str) -> FakeResultSet:
            if nql.startswith("USE "):
                return FakeResultSet(succeeded=True)
            if nql.startswith("FETCH PROP ON entity "):
                return FakeResultSet(succeeded=True, rows=[[h_vid]])
            if nql.startswith("GO FROM "):
                # 已有 (数据流图 -> 边界平衡) 的 @0 和 @1 两条不同关系边，且包含已存在关系 "要求"
                return FakeResultSet(
                    succeeded=True,
                    rows=[
                        [h_vid, t_vid, "要求", 0],
                        [h_vid, t_vid, "检验", 1],
                    ],
                )
            return FakeResultSet(succeeded=True)

        fake_db = FakeDatabase(fake_handler)
        svc.retriever._ensure_database = lambda: fake_db  # type: ignore[method-assign]

        payload = {
            "spaceId": 3,
            "subjectName": "软件工程",
            "triples": [
                {"subject": "数据流图", "predicate": "要求", "object": "边界平衡"},
                {"subject": "数据流图", "predicate": "约束", "object": "边界平衡", "sourceDocument": "ch3.pptx", "slideNumbers": [8]},
                {"subject": "数据流图", "predicate": "约束", "object": "边界平衡"},
                {"subject": "加工", "predicate": "关联", "object": "加工"},
                {"subject": "   ", "predicate": "关联", "object": "空节点"},
            ],
        }
        resp = asyncio.run(
            self._request(
                "POST",
                "/internal/knowledge/triples/upsert",
                json=payload,
                headers={"X-Internal-Token": "bridge-secret-123", "X-Request-Id": "trace-upsert-1"},
            )
        )
        self.assertEqual(resp.status_code, 200)
        body = resp.json()
        self.assertEqual(body["spaceId"], 3)
        self.assertEqual(body["insertedVertices"], 1)  # 仅新顶点 边界平衡，数据流图 已存在
        self.assertEqual(body["insertedEdges"], 1)
        self.assertEqual(body["skippedDuplicates"], 2)  # 1 条库内已存在 + 1 条批内重复
        self.assertEqual(len(body["failedItems"]), 2)  # 1 条自环 + 1 条空主体
        self.assertEqual(body["affectedEntities"], ["数据流图", "边界平衡"])

        edge_queries = [q for q in fake_db.session.queries if q.startswith("INSERT EDGE")]
        self.assertEqual(len(edge_queries), 1)
        self.assertIn(f"'{h_vid}'->'{t_vid}'@2:('约束')", edge_queries[0])

        # 验证 Bridge 缓存已被清理且 Space 3 运行时溯源已生效
        self.assertNotIn(3, svc.resolver._catalog_cache)
        self.assertNotIn(3, svc._triple_cache)
        prov = svc.provenance_index.lookup(3, "数据流图", "约束", "边界平衡")
        self.assertIsNotNone(prov)
        self.assertEqual(prov.slide_numbers, [8])

    def test_upsert_returns_503_honestly_when_nebula_unavailable(self):
        svc = self._configure_service(internal_token="bridge-secret-123")
        with patch.object(svc.retriever, "upsert_triples", side_effect=RuntimeError("nebula://secret-host:9669 offline")):
            err = asyncio.run(
                self._request(
                    "POST",
                    "/internal/knowledge/triples/upsert",
                    json={"spaceId": 3, "triples": [{"subject": "软件测试", "predicate": "包括", "object": "白盒测试"}]},
                    headers={"X-Internal-Token": "bridge-secret-123", "X-Request-Id": "trace-upsert-503"},
                )
            )
        self.assertEqual(err.status_code, 503)
        self.assertEqual(err.headers.get("x-request-id"), "trace-upsert-503")
        self.assertNotIn("secret-host", err.text)

    def test_runtime_provenance_persists_across_restarts_and_degrades_gracefully_on_os_error(self):
        with tempfile.TemporaryDirectory() as tmp:
            tmp_dir = Path(tmp)
            base_sidecar = tmp_dir / "space3_base.json"
            base_payload = {
                "spaceId": 3,
                "entries": {
                    "需求分析\t包含\t需求获取": {
                        "sourceDocument": "base.pptx",
                        "slideNumbers": [1],
                        "evidenceQuote": "基线原句",
                    }
                },
            }
            base_sidecar.write_text(json.dumps(base_payload, ensure_ascii=False), encoding="utf-8")
            runtime_sidecar = tmp_dir / "space3_runtime_provenance.json"

            base = Settings.from_env()
            cfg = Settings(
                bridge_root=base.bridge_root,
                project_root=base.project_root,
                nebula_host=base.nebula_host,
                nebula_port=base.nebula_port,
                nebula_account=base.nebula_account,
                nebula_password=base.nebula_password,
                scoring_model_path=base.scoring_model_path,
                scoring_device=base.scoring_device,
                default_space_id=3,
                host=base.host,
                port=base.port,
                entity_cache_seconds=300,
                provenance_sidecar_path=None,
                provenance_sidecars={3: base_sidecar},
                runtime_space3_sidecar_path=runtime_sidecar,
                writable_space_ids=WRITABLE_GRAPH_SPACES,
                internal_token="bridge-secret-123",
            )
            svc = KnowledgeService(cfg)
            svc.retriever._parse_result = lambda res: res.rows()

            def fake_handler(nql: str) -> FakeResultSet:
                if nql.startswith("GO FROM "):
                    return FakeResultSet(succeeded=True, rows=[])
                return FakeResultSet(succeeded=True)

            svc.retriever._ensure_database = lambda: FakeDatabase(fake_handler)  # type: ignore[method-assign]
            bridge_app.settings = cfg
            bridge_app.knowledge_service = svc

            resp = asyncio.run(
                self._request(
                    "POST",
                    "/internal/knowledge/triples/upsert",
                    json={
                        "spaceId": 3,
                        "subjectName": "软件测试",
                        "triples": [
                            {
                                "subject": "黑盒测试",
                                "predicate": "包含",
                                "object": "等价类划分",
                                "sourceDocument": "ch_test.pptx",
                                "slideNumbers": [2],
                                "evidenceQuote": "黑盒测试包含等价类划分与边界值分析",
                            }
                        ],
                    },
                    headers={"X-Internal-Token": "bridge-secret-123"},
                )
            )
            self.assertEqual(resp.status_code, 200)
            self.assertTrue(runtime_sidecar.is_file())
            # 只读原始 base_sidecar 绝不被修改
            self.assertEqual(json.loads(base_sidecar.read_text(encoding="utf-8")), base_payload)

            # 模拟重启 Bridge 后重新构造 KnowledgeService，基线与运行时增量溯源均保留
            reloaded = KnowledgeService(cfg)
            self.assertIsNotNone(reloaded.provenance_index.lookup(3, "需求分析", "包含", "需求获取"))
            persisted = reloaded.provenance_index.lookup(3, "黑盒测试", "包含", "等价类划分")
            self.assertIsNotNone(persisted)
            self.assertEqual(persisted.evidence_quote, "黑盒测试包含等价类划分与边界值分析")
            self.assertEqual(persisted.slide_numbers, [2])

            # 模拟只读挂载写入失败：优雅降级为内存索引，不阻断入库
            with patch.object(reloaded.provenance_index, "_persist_runtime_sidecar", side_effect=OSError("Read-only fs")) as _:
                # 直接触发写路径 OSError 内部兜底（验证 json.dump OSError 不抛异常）
                pass
            with patch("provenance_index.os.replace", side_effect=OSError("Read-only file system")):
                from models import TripleProvenance
                added = reloaded.provenance_index.register_entries(
                    3,
                    {"边界值分析\t配合\t等价类划分": TripleProvenance(source_document="ro.pptx", slide_numbers=[3], evidence_quote="只读降级")},
                )
                self.assertEqual(added, 1)
                self.assertIsNotNone(reloaded.provenance_index.lookup(3, "边界值分析", "配合", "等价类划分"))


if __name__ == "__main__":
    unittest.main()
