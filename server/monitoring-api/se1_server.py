"""SE1 Monitor API server.

A tiny stdlib HTTP API intended to run on 127.0.0.1 behind Apache/HTTPS.
Endpoints:
  GET /api/v1/metrics   (Bearer token required)
  GET /healthz          (liveness only, not exposed by the Apache config)
"""

from __future__ import annotations

import argparse
import hmac
import json
import logging
import os
import signal
import sys
import threading
import time
from dataclasses import dataclass
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Callable
from urllib.parse import urlsplit

from se1_metrics import MetricsCollector

LOG = logging.getLogger("se1_monitor_api")
METRICS_PATH = "/api/v1/metrics"
HEALTH_PATH = "/healthz"


def _utc_iso(epoch: float) -> str:
    from datetime import datetime, timezone

    return datetime.fromtimestamp(epoch, tz=timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


class TokenStore:
    """Loads one or more valid API tokens from a root/owner-protected file.

    Supports token rotation without restarting: edit the file, and the next
    request reloads it (keyed on mtime + size). Empty lines and comments (#)
    are ignored. All comparisons are constant-time.
    """

    def __init__(self, path: str) -> None:
        self.path = path
        self._lock = threading.Lock()
        self._stamp: tuple[int, int] | None = None
        self._tokens: list[bytes] = []

    def _reload_if_needed(self) -> list[bytes]:
        try:
            stat = os.stat(self.path)
        except FileNotFoundError:
            LOG.error("token file not found: %s", self.path)
            self._stamp = None
            self._tokens = []
            return []
        stamp = (stat.st_mtime_ns, stat.st_size)
        if self._stamp == stamp:
            return self._tokens
        with open(self.path, "r", encoding="utf-8") as handle:
            tokens = [
                line.strip().encode("utf-8")
                for line in handle
                if line.strip() and not line.lstrip().startswith("#")
            ]
        self._stamp = stamp
        self._tokens = tokens
        LOG.info("loaded %d API token(s) from %s", len(tokens), self.path)
        return tokens

    def is_valid(self, candidate: str | None) -> bool:
        if not candidate:
            return False
        encoded = candidate.encode("utf-8")
        with self._lock:
            tokens = self._reload_if_needed()
        matched = False
        for token in tokens:
            # Do not short-circuit so timing does not reveal token position.
            if hmac.compare_digest(encoded, token):
                matched = True
        return matched


class RateLimiter:
    """In-memory token bucket per client IP (monotonic clock)."""

    def __init__(
        self,
        requests_per_minute: int = 120,
        burst: int = 20,
        monotonic: Callable[[], float] = time.monotonic,
    ) -> None:
        self.requests_per_minute = max(1, int(requests_per_minute))
        self.burst = max(1, int(burst))
        self._monotonic = monotonic
        self._lock = threading.Lock()
        self._buckets: dict[str, tuple[float, float]] = {}

    def allow(self, client_key: str) -> tuple[bool, int]:
        now = self._monotonic()
        refill_per_second = self.requests_per_minute / 60.0
        with self._lock:
            tokens, last = self._buckets.get(client_key, (float(self.burst), now))
            tokens = min(float(self.burst), tokens + (now - last) * refill_per_second)
            if tokens >= 1.0:
                self._buckets[client_key] = (tokens - 1.0, now)
                return True, 0
            retry_after = max(1, int(round((1.0 - tokens) / refill_per_second)))
            self._buckets[client_key] = (tokens, now)
            return False, retry_after


@dataclass
class ApiConfig:
    host: str = "127.0.0.1"
    port: int = 8787
    token_file: str = "/etc/se1-monitor/token"
    server_name: str = "SE1"
    rate_limit_per_minute: int = 120
    rate_limit_burst: int = 20
    proc_root: str = "/proc"
    disk_path: str = "/"


class MonitorServer(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, config: ApiConfig, collector: MetricsCollector) -> None:
        self.config = config
        self.collector = collector
        self.token_store = TokenStore(config.token_file)
        self.rate_limiter = RateLimiter(
            config.rate_limit_per_minute, config.rate_limit_burst
        )
        super().__init__((config.host, config.port), MonitorRequestHandler)


class MonitorRequestHandler(BaseHTTPRequestHandler):
    server: MonitorServer
    server_version = "SE1MonitorAPI/1.0"
    sys_version = ""

    def log_message(self, format: str, *args: object) -> None:
        LOG.info("%s - %s", self.address_string(), format % args)

    def _send_json(
        self,
        status: int,
        payload: dict[str, object],
        extra_headers: dict[str, str] | None = None,
    ) -> None:
        body = json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store, max-age=0")
        self.send_header("Pragma", "no-cache")
        self.send_header("X-Content-Type-Options", "nosniff")
        self.send_header("Referrer-Policy", "no-referrer")
        self.send_header("Content-Security-Policy", "default-src 'none'; frame-ancestors 'none'")
        if extra_headers:
            for key, value in extra_headers.items():
                self.send_header(key, value)
        self.end_headers()
        self.wfile.write(body)

    def _bearer_token(self) -> str | None:
        header = self.headers.get("Authorization")
        if not header:
            return None
        parts = header.strip().split(None, 1)
        if len(parts) != 2 or parts[0].lower() != "bearer":
            return None
        token = parts[1].strip()
        return token or None

    def _client_key(self) -> str:
        # Apache runs on the same host and sets X-Forwarded-For. Only trust the
        # first hop's value because the API is bound to loopback; fall back to
        # the socket address when accessed directly.
        forwarded = self.headers.get("X-Forwarded-For", "")
        if forwarded:
            first = forwarded.split(",")[0].strip()
            if first:
                return first
        return self.client_address[0]

    def _reject_method(self) -> None:
        self._send_json(405, {"error": "method_not_allowed"}, {"Allow": "GET"})

    def do_GET(self) -> None:  # noqa: N802
        parsed = urlsplit(self.path)
        path = parsed.path
        if path == HEALTH_PATH:
            self._send_json(200, {"status": "ok"})
            return
        if path not in (METRICS_PATH, METRICS_PATH + "/"):
            self._send_json(404, {"error": "not_found"})
            return

        allowed, retry_after = self.server.rate_limiter.allow(self._client_key())
        if not allowed:
            LOG.warning("rate limit exceeded for %s", self._client_key())
            self._send_json(
                429,
                {"error": "rate_limited"},
                {"Retry-After": str(retry_after)},
            )
            return
        if not self.server.token_store.is_valid(self._bearer_token()):
            self._send_json(
                401,
                {"error": "unauthorized"},
                {"WWW-Authenticate": 'Bearer realm="SE1 Monitor"'},
            )
            return
        try:
            metrics = self.server.collector.collect()
        except Exception:
            LOG.exception("failed to collect metrics")
            self._send_json(500, {"error": "metrics_unavailable"})
            return
        self._send_json(200, metrics)

    def do_HEAD(self) -> None:  # noqa: N802
        self._reject_method()

    def do_POST(self) -> None:  # noqa: N802
        self._reject_method()

    def do_PUT(self) -> None:  # noqa: N802
        self._reject_method()

    def do_DELETE(self) -> None:  # noqa: N802
        self._reject_method()

    def do_PATCH(self) -> None:  # noqa: N802
        self._reject_method()

    def do_OPTIONS(self) -> None:  # noqa: N802
        self._reject_method()


def load_config_from_env() -> ApiConfig:
    return ApiConfig(
        host=os.environ.get("SE1_MONITOR_HOST", "127.0.0.1"),
        port=int(os.environ.get("SE1_MONITOR_PORT", "8787")),
        token_file=os.environ.get("SE1_MONITOR_TOKEN_FILE", "/etc/se1-monitor/token"),
        server_name=os.environ.get("SE1_SERVER_NAME", "SE1"),
        rate_limit_per_minute=int(os.environ.get("SE1_RATE_LIMIT_PER_MINUTE", "120")),
        rate_limit_burst=int(os.environ.get("SE1_RATE_LIMIT_BURST", "20")),
        proc_root=os.environ.get("SE1_PROC_ROOT", "/proc"),
        disk_path=os.environ.get("SE1_DISK_PATH", "/"),
    )


def serve(config: ApiConfig) -> None:
    collector = MetricsCollector(
        proc_root=config.proc_root,
        disk_path=config.disk_path,
        server_name=config.server_name,
    )
    collector.prime()
    stop_event = threading.Event()
    sampler = threading.Thread(
        target=collector.run_sampler,
        kwargs={"interval_seconds": 1.0, "stop_event": stop_event},
        name="se1-metrics-sampler",
        daemon=True,
    )
    sampler.start()
    server = MonitorServer(config, collector)

    def _shutdown(signum: int, _frame: object) -> None:
        LOG.info("received signal %s, shutting down", signum)
        stop_event.set()
        threading.Thread(target=server.shutdown, daemon=True).start()

    signal.signal(signal.SIGTERM, _shutdown)
    signal.signal(signal.SIGINT, _shutdown)
    LOG.info(
        "SE1 Monitor API listening on http://%s:%d (rate %d/min, burst %d)",
        config.host,
        config.port,
        config.rate_limit_per_minute,
        config.rate_limit_burst,
    )
    try:
        server.serve_forever(poll_interval=0.5)
    finally:
        stop_event.set()
        server.server_close()
        LOG.info("stopped")


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="SE1 Monitor monitoring API")
    parser.add_argument("--host", help="bind address (default 127.0.0.1)")
    parser.add_argument("--port", type=int, help="bind port (default 8787)")
    parser.add_argument("--token-file", help="path to token file")
    parser.add_argument("--server-name", help="display server name")
    args = parser.parse_args(argv)
    config = load_config_from_env()
    if args.host:
        config.host = args.host
    if args.port:
        config.port = args.port
    if args.token_file:
        config.token_file = args.token_file
    if args.server_name:
        config.server_name = args.server_name
    logging.basicConfig(
        level=logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
        stream=sys.stderr,
    )
    serve(config)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
