import http.client
import json
import os
import sys
import tempfile
import threading
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from se1_metrics import MetricsCollector  # noqa: E402
from se1_server import ApiConfig, MonitorServer, TokenStore  # noqa: E402


class RunningApi:
    def __init__(self, token="s3cret-token", **overrides):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.proc = self.root / "proc"
        (self.proc / "net").mkdir(parents=True)
        (self.proc / "stat").write_text("cpu  100 0 50 850 0 0 0 0 0 0\n")
        (self.proc / "net/dev").write_text(
            "Inter-| Receive | Transmit\n"
            " face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n"
            "  ens3: 1000 0 0 0 0 0 0 0 2000 0 0 0 0 0 0 0\n"
        )
        (self.proc / "meminfo").write_text("MemTotal: 2097152 kB\nMemAvailable: 1048576 kB\n")
        (self.proc / "loadavg").write_text("0.10 0.20 0.30 1/100 100\n")
        (self.proc / "uptime").write_text("3600.5 0.0\n")
        self.token_file = self.root / "token"
        self.token_file.write_text(token + "\n")
        os.chmod(self.token_file, 0o600)
        block = 4096
        gib = (1024**3) // block
        fake_fs = SimpleNamespace(
            f_frsize=block, f_bsize=block,
            f_blocks=40 * gib, f_bfree=20 * gib, f_bavail=18 * gib,
        )
        self.collector = MetricsCollector(
            proc_root=str(self.proc),
            monotonic=lambda: 100.0,
            wallclock=lambda: 1797638400.0,
            statvfs_fn=lambda _p: fake_fs,
        )
        self.collector.refresh()
        params = dict(
            host="127.0.0.1",
            port=0,
            token_file=str(self.token_file),
            rate_limit_per_minute=120,
            rate_limit_burst=50,
        )
        params.update(overrides)
        self.config = ApiConfig(**params)
        self.server = MonitorServer(self.config, self.collector)
        self.port = self.server.server_address[1]
        self.thread = threading.Thread(target=self.server.serve_forever, daemon=True)
        self.thread.start()

    def request(self, method="GET", path="/api/v1/metrics", headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.port, timeout=5)
        conn.request(method, path, headers=headers or {})
        resp = conn.getresponse()
        raw = resp.read()
        headers_out = {k.lower(): v for k, v in resp.getheaders()}
        conn.close()
        return resp.status, headers_out, raw

    def close(self):
        self.server.shutdown()
        self.server.server_close()
        self.thread.join(timeout=3)
        self.tmp.cleanup()


class ApiTests(unittest.TestCase):
    def setUp(self):
        self.api = RunningApi()

    def tearDown(self):
        self.api.close()

    def test_rejects_missing_and_wrong_token(self):
        status, headers, body = self.api.request()
        self.assertEqual(status, 401)
        self.assertIn("Bearer", headers.get("www-authenticate", ""))
        self.assertEqual(json.loads(body)["error"], "unauthorized")

        status, _, _ = self.api.request(headers={"Authorization": "Bearer nope"})
        self.assertEqual(status, 401)
        status, _, _ = self.api.request(headers={"Authorization": "Basic s3cret-token"})
        self.assertEqual(status, 401)

    def test_authenticated_metrics_returns_live_schema(self):
        status, headers, body = self.api.request(
            headers={"Authorization": "Bearer s3cret-token"}
        )
        self.assertEqual(status, 200)
        self.assertEqual(headers["content-type"], "application/json; charset=utf-8")
        self.assertIn("no-store", headers["cache-control"])
        self.assertEqual(headers["x-content-type-options"], "nosniff")
        self.assertNotIn("access-control-allow-origin", headers)
        data = json.loads(body)
        self.assertEqual(data["server"], "SE1")
        self.assertEqual(data["status"], "online")
        self.assertEqual(data["memory"]["total_mb"], 2048)
        self.assertEqual(data["memory"]["used_mb"], 1024)
        self.assertEqual(data["memory"]["usage_percent"], 50.0)
        self.assertEqual(data["disk"]["usage_percent"], 52.6)
        self.assertEqual(data["uptime_seconds"], 3600)
        self.assertEqual(data["timestamp"], "2026-12-19T00:00:00Z")
        for key in ("cpu_usage", "load_average", "network"):
            self.assertIn(key, data)

    def test_scheme_case_insensitive_and_trailing_slash(self):
        status, _, _ = self.api.request(
            path="/api/v1/metrics/",
            headers={"authorization": "bearer s3cret-token"},
        )
        self.assertEqual(status, 200)

    def test_non_get_methods_rejected(self):
        status, headers, _ = self.api.request(
            method="POST",
            headers={"Authorization": "Bearer s3cret-token"},
        )
        self.assertEqual(status, 405)
        self.assertEqual(headers.get("allow"), "GET")

    def test_unknown_path_404_and_healthz(self):
        status, _, _ = self.api.request(path="/api/v1/nope")
        self.assertEqual(status, 404)
        status, _, body = self.api.request(path="/healthz")
        self.assertEqual(status, 200)
        self.assertEqual(json.loads(body), {"status": "ok"})

    def test_token_rotation_without_restart(self):
        self.api.token_file.write_text("rotated-token\n")
        os.utime(self.api.token_file, ns=(1_800_000_000_000_000_000,) * 2)
        status, _, _ = self.api.request(headers={"Authorization": "Bearer s3cret-token"})
        self.assertEqual(status, 401)
        status, _, _ = self.api.request(headers={"Authorization": "Bearer rotated-token"})
        self.assertEqual(status, 200)

    def test_missing_token_file_denies_all(self):
        self.api.token_file.unlink()
        status, _, _ = self.api.request(headers={"Authorization": "Bearer s3cret-token"})
        self.assertEqual(status, 401)

    def test_token_store_ignores_comments(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "tokens"
            path.write_text("# comment\n\nfirst\nsecond\n")
            store = TokenStore(str(path))
            self.assertTrue(store.is_valid("first"))
            self.assertTrue(store.is_valid("second"))
            self.assertFalse(store.is_valid("comment"))


class RateLimitTests(unittest.TestCase):
    def test_rate_limit_returns_429_with_retry_after(self):
        api = RunningApi(rate_limit_per_minute=60, rate_limit_burst=2)
        try:
            auth = {"Authorization": "Bearer s3cret-token"}
            self.assertEqual(api.request(headers=auth)[0], 200)
            self.assertEqual(api.request(headers=auth)[0], 200)
            status, headers, body = api.request(headers=auth)
            self.assertEqual(status, 429)
            self.assertEqual(json.loads(body)["error"], "rate_limited")
            self.assertGreaterEqual(int(headers["retry-after"]), 1)
        finally:
            api.close()


if __name__ == "__main__":
    unittest.main()
