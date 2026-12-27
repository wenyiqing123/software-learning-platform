from __future__ import annotations

import asyncio
import unittest
from unittest.mock import patch

import httpx

from test_tts_service import _load_isolated_app


class AppObservabilityTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app_module = _load_isolated_app()

    async def _request(self, method: str, path: str, **kwargs) -> httpx.Response:
        transport = httpx.ASGITransport(app=self.app_module.app)
        async with httpx.AsyncClient(transport=transport, base_url="http://testserver") as client:
            return await client.request(method, path, **kwargs)

    def test_propagates_valid_request_id_and_sanitizes_invalid_header(self):
        resp = asyncio.run(
            self._request("GET", "/health", headers={"X-Request-Id": "trace-py-123"})
        )
        self.assertEqual(resp.status_code, 200)
        self.assertEqual(resp.headers.get("x-request-id"), "trace-py-123")

        bad = asyncio.run(
            self._request("GET", "/health", headers={"X-Request-Id": "bad header with spaces!!"})
        )
        self.assertEqual(bad.status_code, 200)
        regenerated = bad.headers.get("x-request-id")
        self.assertIsNotNone(regenerated)
        self.assertRegex(regenerated, r"^[0-9a-f]{32}$")

    def test_retrieve_and_file_parse_errors_sanitize_details_and_preserve_request_id(self):
        with patch.object(
            self.app_module.knowledge_service,
            "retrieve",
            side_effect=RuntimeError("nebula://secret-internal:9669 auth failed"),
        ):
            retrieve_err = asyncio.run(
                self._request(
                    "POST",
                    "/api/knowledge/retrieve",
                    json={"question": "什么是内聚性？"},
                    headers={"X-Request-Id": "trace-retrieve-503"},
                )
            )
        self.assertEqual(retrieve_err.status_code, 503)
        self.assertEqual(retrieve_err.headers.get("x-request-id"), "trace-retrieve-503")
        self.assertNotIn("secret-internal", retrieve_err.text)

        with patch.object(
            self.app_module,
            "parse_file_bytes",
            side_effect=RuntimeError("C:\\secret\\internal\\parser crash"),
        ):
            parse_err = asyncio.run(
                self._request(
                    "POST",
                    "/api/files/parse",
                    files={"files": ("demo.txt", b"hello", "text/plain")},
                    headers={"X-Request-Id": "trace-parse-500"},
                )
            )
        self.assertEqual(parse_err.status_code, 500)
        self.assertEqual(parse_err.headers.get("x-request-id"), "trace-parse-500")
        self.assertNotIn("C:\\secret\\internal", parse_err.text)

    def test_health_does_not_leak_host_paths_or_internal_nebula_endpoint(self):
        resp = asyncio.run(self._request("GET", "/health"))
        self.assertEqual(resp.status_code, 200)
        payload = resp.json()
        self.assertEqual(payload.get("status"), "UP")
        self.assertNotIn("project_root", payload)
        self.assertNotIn("scoring_model_path", payload)
        self.assertNotIn("nebula", payload)
        self.assertTrue(payload.get("nebulaConfigured"))
        self.assertTrue(payload.get("scoringModelConfigured"))

    def test_lifespan_tracks_and_cancels_warmup_task_on_shutdown(self):
        import threading

        started = threading.Event()
        release = threading.Event()

        def slow_warmup():
            started.set()
            release.wait(timeout=5)

        async def run_lifecycle():
            try:
                with patch.object(self.app_module, "warmup_voice_clone", side_effect=slow_warmup), patch.object(
                    self.app_module.knowledge_service, "close"
                ) as mock_close:
                    async with self.app_module.lifespan(self.app_module.app):
                        task = getattr(self.app_module.app.state, "warmup_task", None)
                        self.assertIsNotNone(task)
                        await asyncio.sleep(0.05)
                    self.assertTrue(task.done())
                    mock_close.assert_called_once()
            finally:
                release.set()

        asyncio.run(run_lifecycle())


if __name__ == "__main__":
    unittest.main()
