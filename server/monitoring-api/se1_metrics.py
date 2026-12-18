"""SE1 Monitor - lightweight Linux metrics collection.

This module uses only the Python standard library and reads real kernel data from
/proc and statvfs. It intentionally has no third-party dependencies so the
monitoring API stays tiny on a 1 vCPU / 2 GB production VPS.
"""

from __future__ import annotations

import os
import threading
import time
from datetime import datetime, timezone
from typing import Callable, Iterable


VIRTUAL_IFACE_PREFIXES = (
    "lo",
    "docker",
    "veth",
    "br-",
    "virbr",
    "tun",
    "tap",
    "wg",
)


def parse_proc_stat(text: str) -> tuple[int, int]:
    """Return (total_ticks, idle_ticks) from the aggregate 'cpu' line."""
    for line in text.splitlines():
        fields = line.split()
        if fields and fields[0] == "cpu":
            if len(fields) < 5:
                raise ValueError("malformed /proc/stat cpu line")
            values = [int(value) for value in fields[1:]]
            # The kernel exposes user nice system idle iowait irq softirq steal
            # guest guest_nice. guest/guest_nice are already included in
            # user/nice, so only sum the first eight fields.
            while len(values) < 8:
                values.append(0)
            first_eight = values[:8]
            idle = first_eight[3] + first_eight[4]
            total = sum(first_eight)
            return total, idle
    raise ValueError("no aggregate cpu line in /proc/stat")


def compute_cpu_percent(
    previous: tuple[int, int] | None, current: tuple[int, int]
) -> float:
    """CPU utilisation from two /proc/stat samples, clamped to 0..100."""
    if previous is None:
        return 0.0
    total_delta = current[0] - previous[0]
    idle_delta = current[1] - previous[1]
    if total_delta <= 0:
        return 0.0
    idle_delta = max(0, min(idle_delta, total_delta))
    busy_delta = total_delta - idle_delta
    return round(max(0.0, min(100.0, (busy_delta / total_delta) * 100.0)), 1)


def parse_meminfo(text: str) -> dict[str, int]:
    """Parse /proc/meminfo into a dict of kB values."""
    result: dict[str, int] = {}
    for line in text.splitlines():
        if ":" not in line:
            continue
        key, raw = line.split(":", 1)
        parts = raw.strip().split()
        if not parts:
            continue
        try:
            result[key.strip()] = int(parts[0])
        except ValueError:
            continue
    return result


def compute_memory(info: dict[str, int]) -> dict[str, float | int]:
    """Calculate used memory using MemAvailable (falling back to free+cache)."""
    total_kb = int(info.get("MemTotal", 0))
    if total_kb <= 0:
        raise ValueError("MemTotal missing from /proc/meminfo")
    available_kb = info.get("MemAvailable")
    if available_kb is None:
        available_kb = (
            int(info.get("MemFree", 0))
            + int(info.get("Buffers", 0))
            + int(info.get("Cached", 0))
            + int(info.get("SReclaimable", 0))
            - int(info.get("Shmem", 0))
        )
    available_kb = max(0, min(int(available_kb), total_kb))
    used_kb = total_kb - available_kb
    used_mb = int(round(used_kb / 1024.0))
    total_mb = int(round(total_kb / 1024.0))
    usage_percent = round((used_kb / total_kb) * 100.0, 1)
    return {
        "used_mb": used_mb,
        "total_mb": total_mb,
        "usage_percent": usage_percent,
    }


def compute_disk(
    statvfs_fn: Callable[[str], os.statvfs_result] | object = os.statvfs,
    path: str = "/",
) -> dict[str, float]:
    """Filesystem capacity from statvfs, matching df's Used/Avail semantics."""
    stats = statvfs_fn(path)  # type: ignore[operator]
    fragment = getattr(stats, "f_frsize", 0) or getattr(stats, "f_bsize", 4096)
    total_bytes = stats.f_blocks * fragment
    free_bytes = stats.f_bfree * fragment
    available_bytes = stats.f_bavail * fragment
    used_bytes = max(0, total_bytes - free_bytes)
    denominator = used_bytes + available_bytes
    usage_percent = (used_bytes / denominator * 100.0) if denominator > 0 else 0.0
    gib = 1024.0**3
    return {
        "used_gb": round(used_bytes / gib, 1),
        "total_gb": round(total_bytes / gib, 1),
        "available_gb": round(available_bytes / gib, 1),
        "usage_percent": round(max(0.0, min(100.0, usage_percent)), 1),
    }


def parse_loadavg(text: str) -> dict[str, float]:
    fields = text.split()
    if len(fields) < 3:
        raise ValueError("malformed /proc/loadavg")
    return {
        "1m": round(float(fields[0]), 2),
        "5m": round(float(fields[1]), 2),
        "15m": round(float(fields[2]), 2),
    }


def parse_uptime(text: str) -> int:
    fields = text.split()
    if not fields:
        raise ValueError("malformed /proc/uptime")
    return int(float(fields[0]))


def parse_net_dev(text: str, excluded: Iterable[str] = VIRTUAL_IFACE_PREFIXES) -> tuple[int, int]:
    """Sum RX/TX byte counters over physical-looking interfaces (excluding lo)."""
    excluded = tuple(excluded)
    rx_total = 0
    tx_total = 0
    for line in text.splitlines():
        if ":" not in line:
            continue
        iface, raw = line.split(":", 1)
        iface = iface.strip()
        if not iface or iface.startswith(excluded):
            continue
        fields = raw.split()
        if len(fields) < 10:
            continue
        # /proc/net/dev: rx_bytes is field 0, tx_bytes is field 8.
        rx_total += int(fields[0])
        tx_total += int(fields[8])
    return rx_total, tx_total


def compute_network_rates(
    previous: tuple[int, int] | None,
    current: tuple[int, int],
    elapsed_seconds: float,
) -> dict[str, float]:
    """Return RX/TX rates from byte counter deltas.

    kbps values are kilobits per second (SI, 1 kbps = 1000 bits/s).
    bytes_per_sec values are kept so clients can display KB/s unambiguously.
    """
    if previous is None or elapsed_seconds <= 0:
        return {
            "upload_kbps": 0.0,
            "download_kbps": 0.0,
            "upload_bytes_per_sec": 0,
            "download_bytes_per_sec": 0,
        }
    prev_rx, prev_tx = previous
    curr_rx, curr_tx = current
    rx_delta = max(0, curr_rx - prev_rx)
    tx_delta = max(0, curr_tx - prev_tx)
    download_bps = rx_delta / elapsed_seconds
    upload_bps = tx_delta / elapsed_seconds
    return {
        "upload_kbps": round((upload_bps * 8.0) / 1000.0, 1),
        "download_kbps": round((download_bps * 8.0) / 1000.0, 1),
        "upload_bytes_per_sec": int(round(upload_bps)),
        "download_bytes_per_sec": int(round(download_bps)),
    }


class MetricsCollector:
    """Thread-safe collector that keeps the latest CPU and network rate samples."""

    def __init__(
        self,
        proc_root: str = "/proc",
        disk_path: str = "/",
        server_name: str = "SE1",
        monotonic: Callable[[], float] = time.monotonic,
        wallclock: Callable[[], float] = time.time,
        statvfs_fn: Callable[[str], os.statvfs_result] | object = os.statvfs,
    ) -> None:
        self.proc_root = proc_root
        self.disk_path = disk_path
        self.server_name = server_name
        self._monotonic = monotonic
        self._wallclock = wallclock
        self._statvfs_fn = statvfs_fn
        self._lock = threading.Lock()
        self._cpu_prev: tuple[int, int] | None = None
        self._net_prev: tuple[int, int] | None = None
        self._net_prev_time: float | None = None
        self._cpu_usage = 0.0
        self._net_rates = compute_network_rates(None, (0, 0), 0.0)

    def _read(self, relative_path: str) -> str:
        with open(os.path.join(self.proc_root, relative_path), "r", encoding="utf-8") as handle:
            return handle.read()

    def refresh(self) -> None:
        """Take a new CPU/network sample and update rates from the previous one."""
        now = self._monotonic()
        cpu_snapshot = parse_proc_stat(self._read("stat"))
        net_snapshot = parse_net_dev(self._read("net/dev"))
        with self._lock:
            new_cpu = compute_cpu_percent(self._cpu_prev, cpu_snapshot)
            if self._cpu_prev is not None:
                self._cpu_usage = new_cpu
            self._cpu_prev = cpu_snapshot

            if self._net_prev is not None and self._net_prev_time is not None:
                self._net_rates = compute_network_rates(
                    self._net_prev, net_snapshot, now - self._net_prev_time
                )
            self._net_prev = net_snapshot
            self._net_prev_time = now

    def prime(self, warmup_seconds: float = 0.25) -> None:
        """Collect two samples so the first request has real CPU/network values."""
        self.refresh()
        if warmup_seconds > 0:
            time.sleep(warmup_seconds)
        self.refresh()

    def run_sampler(self, interval_seconds: float = 1.0, stop_event: threading.Event | None = None) -> None:
        """Background loop; call from a daemon thread in the server process."""
        while stop_event is None or not stop_event.is_set():
            try:
                self.refresh()
            except Exception:  # pragma: no cover - keep service alive on transient proc errors
                pass
            if stop_event is not None:
                stop_event.wait(interval_seconds)
            else:
                time.sleep(interval_seconds)

    def collect(self) -> dict[str, object]:
        """Build the JSON-serializable monitoring response from live kernel data."""
        with self._lock:
            cpu_usage = self._cpu_usage
            net_rates = dict(self._net_rates)
        meminfo = parse_meminfo(self._read("meminfo"))
        loadavg = parse_loadavg(self._read("loadavg"))
        uptime_seconds = parse_uptime(self._read("uptime"))
        disk = compute_disk(self._statvfs_fn, self.disk_path)
        timestamp = datetime.fromtimestamp(
            self._wallclock(), tz=timezone.utc
        ).strftime("%Y-%m-%dT%H:%M:%SZ")
        return {
            "server": self.server_name,
            "status": "online",
            "cpu_usage": cpu_usage,
            "load_average": loadavg,
            "memory": compute_memory(meminfo),
            "disk": disk,
            "network": net_rates,
            "uptime_seconds": uptime_seconds,
            "timestamp": timestamp,
        }
