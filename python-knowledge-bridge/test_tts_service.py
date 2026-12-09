from __future__ import annotations

import asyncio
import importlib
import sys
import types
import unittest
from pathlib import Path
from unittest.mock import patch

import httpx

BRIDGE_DIR = Path(__file__).resolve().parent
if str(BRIDGE_DIR) not in sys.path:
    sys.path.insert(0, str(BRIDGE_DIR))

import tts_service  # noqa: E402


def _load_isolated_app():
    fake_config = types.ModuleType("config")

    class FakeSettings:
        host = "127.0.0.1"
        port = 8999
        project_root = BRIDGE_DIR
        scoring_model_path = BRIDGE_DIR
        nebula_host = "127.0.0.1"
        nebula_port = 9669

        @classmethod
        def from_env(cls):
            return cls()

    fake_config.Settings = FakeSettings

    fake_service = types.ModuleType("service")

    class FakeKnowledgeService:
        def __init__(self, settings):
            self.settings = settings

        def retrieve(self, request):
            return {
                "question": request.question,
                "entities": [],
                "triples": [],
                "prompt": "",
                "hasEvidence": False,
            }

        def close(self):
            return None

    fake_service.KnowledgeService = FakeKnowledgeService

    original_config = sys.modules.get("config")
    original_service = sys.modules.get("service")
    original_app = sys.modules.get("app")
    sys.modules["config"] = fake_config
    sys.modules["service"] = fake_service
    if "app" in sys.modules:
        del sys.modules["app"]
    try:
        app_module = importlib.import_module("app")
        return app_module
    finally:
        if original_config is not None:
            sys.modules["config"] = original_config
        else:
            sys.modules.pop("config", None)
        if original_service is not None:
            sys.modules["service"] = original_service
        else:
            sys.modules.pop("service", None)
        if original_app is not None:
            sys.modules["app"] = original_app


class FakeCommunicate:
    def __init__(self, chunks=None, exc: Exception | None = None):
        self._chunks = chunks or []
        self._exc = exc
        self.calls = []

    def __call__(self, text: str, voice: str, rate: str = "+0%"):
        self.calls.append((text, voice, rate))
        chunks = self._chunks
        exc = self._exc

        class _Runner:
            async def stream(self_inner):
                if exc is not None:
                    raise exc
                for ch in chunks:
                    yield ch

        return _Runner()


class FakeConverter:
    def __init__(self, ready: bool = True, converted: bytes = b"CLONED-MP3", exc: Exception | None = None):
        self._ready = ready
        self._converted = converted
        self._exc = exc
        self.calls = []

    def has_full_profile(self) -> bool:
        return self._ready

    def convert_mp3_bytes(self, raw_audio: bytes, tau=None) -> bytes:
        self.calls.append((raw_audio, tau))
        if self._exc is not None:
            raise self._exc
        return self._converted


class TtsServiceUnitTests(unittest.TestCase):
    def setUp(self):
        tts_service.clear_tts_cache()

    def tearDown(self):
        tts_service.clear_tts_cache()

    def test_normalize_rate_multiplier_and_percentage_clamping(self):
        self.assertEqual(tts_service.normalize_rate(None), "+0%")
        self.assertEqual(tts_service.normalize_rate(1.0), "+0%")
        self.assertEqual(tts_service.normalize_rate(1.15), "+15%")
        self.assertEqual(tts_service.normalize_rate(0.9), "-10%")
        self.assertEqual(tts_service.normalize_rate(3.0), "+50%")
        self.assertEqual(tts_service.normalize_rate(0.2), "-30%")
        self.assertEqual(tts_service.normalize_rate("1.25"), "+25%")
        self.assertEqual(tts_service.normalize_rate("+80%"), "+50%")
        self.assertEqual(tts_service.normalize_rate("-60%"), "-30%")

        with self.assertRaises(ValueError):
            tts_service.normalize_rate("fast")
        with self.assertRaises(ValueError):
            tts_service.normalize_rate(True)

    def test_resolve_voice_locked_to_cloned_voice(self):
        self.assertEqual(tts_service.resolve_voice(None), "custom-audio-clone")
        self.assertEqual(tts_service.resolve_voice("  "), "custom-audio-clone")
        self.assertEqual(tts_service.resolve_voice("custom-audio-clone"), "custom-audio-clone")
        for forbidden in ("zh-CN-XiaoxiaoNeural", "zh-CN-XiaoyiNeural", "zh-CN-YunxiNeural", "unknown-voice"):
            with self.assertRaises(ValueError):
                tts_service.resolve_voice(forbidden)

    def test_synthesize_speech_runs_voice_clone_uses_cache_and_never_switches_voice_on_error(self):
        fake_edge = FakeCommunicate(
            chunks=[
                {"type": "WordBoundary", "offset": 0},
                {"type": "audio", "data": b"ID3-chunk1-"},
                {"type": "audio", "data": b"chunk2"},
            ]
        )
        fake_conv = FakeConverter(ready=True, converted=b"CLONED-AUDIO")
        with patch.object(tts_service.edge_tts, "Communicate", fake_edge), patch.object(
            tts_service, "get_tone_converter", return_value=fake_conv
        ), patch.object(tts_service, "_load_clone_profile", return_value=("zh-CN-XiaoyiNeural", "+0Hz", 0.32)):
            audio, voice = asyncio.run(tts_service.synthesize_speech("你好，我是软件工程 AI 助教。", rate=1.15))
            cached_audio, cached_voice = asyncio.run(tts_service.synthesize_speech("你好，我是软件工程 AI 助教。", rate=1.15))

        self.assertEqual(audio, b"CLONED-AUDIO")
        self.assertEqual(voice, "custom-audio-clone")
        self.assertEqual(cached_audio, b"CLONED-AUDIO")
        self.assertEqual(cached_voice, "custom-audio-clone")
        self.assertEqual(len(fake_edge.calls), 1)
        self.assertEqual(fake_edge.calls[0][1], "zh-CN-XiaoyiNeural")
        self.assertEqual(fake_edge.calls[0][2], "+15%")
        self.assertEqual(fake_conv.calls, [(b"ID3-chunk1-chunk2", 0.32)])

        # 声纹转换异常时禁止静默回退到底模 XiaoyiNeural 冒充克隆音色
        broken_conv = FakeConverter(ready=True, exc=RuntimeError("ffmpeg failure"))
        with patch.object(tts_service.edge_tts, "Communicate", fake_edge), patch.object(
            tts_service, "get_tone_converter", return_value=broken_conv
        ), patch.object(tts_service, "_load_clone_profile", return_value=("zh-CN-XiaoyiNeural", "+0Hz", 0.32)):
            with self.assertRaises(RuntimeError):
                asyncio.run(tts_service.synthesize_speech("严禁切换音色测试。"))

    def test_explicit_other_voice_is_rejected(self):
        with self.assertRaises(ValueError):
            asyncio.run(
                tts_service.synthesize_speech("标准音色测试。", voice="zh-CN-XiaoxiaoNeural", rate=1.0)
            )


class TtsEndpointTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app_module = _load_isolated_app()

    def setUp(self):
        tts_service.clear_tts_cache()

    def tearDown(self):
        tts_service.clear_tts_cache()

    async def _post(self, path: str, payload: dict) -> httpx.Response:
        transport = httpx.ASGITransport(app=self.app_module.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            return await client.post(path, json=payload)

    def test_synthesize_endpoint_returns_mpeg_and_default_voice(self):
        fake = FakeCommunicate(chunks=[{"type": "audio", "data": b"\xff\xfb\x90\x00test-mp3"}])
        fake_conv = FakeConverter(ready=False)
        with patch.object(tts_service.edge_tts, "Communicate", fake), patch.object(
            tts_service, "get_tone_converter", return_value=fake_conv
        ):
            resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "需求分析输出软件需求规格说明书。", "rate": 1.15}))

        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.headers["content-type"], "audio/mpeg")
        self.assertEqual(resp.headers["x-tts-voice"], "custom-audio-clone")
        self.assertEqual(resp.content, b"\xff\xfb\x90\x00test-mp3")

    def test_synthesize_endpoint_rejects_invalid_voice_and_empty_or_oversize_text(self):
        bad_voice = asyncio.run(self._post("/api/tts/synthesize", {"text": "测试", "voice": "invalid-voice"}))
        self.assertEqual(bad_voice.status_code, 400)

        empty_text = asyncio.run(self._post("/api/tts/synthesize", {"text": "   "}))
        self.assertEqual(empty_text.status_code, 400)

        schema_empty = asyncio.run(self._post("/api/tts/synthesize", {"text": ""}))
        self.assertEqual(schema_empty.status_code, 422)

        oversize = asyncio.run(self._post("/api/tts/synthesize", {"text": "字" * 501}))
        self.assertEqual(oversize.status_code, 422)

    def test_synthesize_endpoint_returns_504_on_timeout_and_503_on_failure(self):
        class TimeoutCommunicate:
            def __call__(self, *args, **kwargs):
                class _Runner:
                    async def stream(self_inner):
                        await asyncio.sleep(0.05)
                        yield {"type": "audio", "data": b"late"}

                return _Runner()

        with patch.object(tts_service.edge_tts, "Communicate", TimeoutCommunicate()), patch.object(
            tts_service, "TTS_TIMEOUT_SECONDS", 0.005
        ):
            timeout_resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "测试超时"}))
        self.assertEqual(timeout_resp.status_code, 504)

        err_comm = FakeCommunicate(exc=RuntimeError("network down"))
        with patch.object(tts_service.edge_tts, "Communicate", err_comm):
            err_resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "测试故障"}))
        self.assertEqual(err_resp.status_code, 503)

    def test_synthesize_sets_degraded_header_and_enforces_single_total_budget(self):
        fake = FakeCommunicate(chunks=[{"type": "audio", "data": b"\xff\xfb\x90\x00test-mp3"}])
        with patch.object(tts_service.edge_tts, "Communicate", fake), patch.object(
            tts_service, "get_tone_converter", return_value=FakeConverter(ready=False)
        ):
            degraded_resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "无完整声纹降级"}))
        self.assertEqual(degraded_resp.status_code, 200)
        self.assertEqual(degraded_resp.headers.get("x-tts-degraded"), "true")

        tts_service.clear_tts_cache()
        with patch.object(tts_service.edge_tts, "Communicate", fake), patch.object(
            tts_service, "get_tone_converter", return_value=FakeConverter(ready=True, converted=b"CLONED")
        ):
            cloned_resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "完整声纹成功"}))
        self.assertEqual(cloned_resp.status_code, 200)
        self.assertEqual(cloned_resp.headers.get("x-tts-degraded"), "false")

        # Edge 阶段消耗预算后，转换阶段受剩余总预算限制超时返回 504
        tts_service.clear_tts_cache()
        import time as _time

        class SlowEdge:
            def __call__(self, *args, **kwargs):
                class _Runner:
                    async def stream(self_inner):
                        await asyncio.sleep(0.03)
                        yield {"type": "audio", "data": b"base"}

                return _Runner()

        class SlowConverter(FakeConverter):
            def convert_mp3_bytes(self, raw_audio: bytes, tau=None) -> bytes:
                _time.sleep(0.15)
                return b"LATE"

        with patch.object(tts_service.edge_tts, "Communicate", SlowEdge()), patch.object(
            tts_service, "get_tone_converter", return_value=SlowConverter(ready=True)
        ), patch.object(tts_service, "TTS_TIMEOUT_SECONDS", 0.06):
            budget_resp = asyncio.run(self._post("/api/tts/synthesize", {"text": "单一总预算超时"}))
        self.assertEqual(budget_resp.status_code, 504)

    def test_ffmpeg_subprocess_timeout_raises_timeout_error(self):
        import subprocess
        from openvoice_lite import converter

        with patch.object(
            converter.subprocess,
            "run",
            side_effect=subprocess.TimeoutExpired(cmd="ffmpeg", timeout=15),
        ):
            with self.assertRaises(TimeoutError):
                converter.decode_audio_to_float32(b"fake-audio")


if __name__ == "__main__":
    unittest.main()
