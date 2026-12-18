import os
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

from se1_metrics import (  # noqa: E402
    MetricsCollector,
    compute_cpu_percent,
    compute_disk,
    compute_memory,
    compute_network_rates,
    parse_loadavg,
    parse_meminfo,
    parse_net_dev,
    parse_proc_stat,
    parse_uptime,
)


class MetricsParsingTests(unittest.TestCase):
    def test_cpu_usage_uses_counter_deltas(self):
        prev = parse_proc_stat("cpu  100 0 50 850 0 0 0 0 0 0\ncpu0 100 0 50 850 0 0 0 0\n")
        curr = parse_proc_stat("cpu  140 0 60 900 0 0 0 0 0 0\ncpu0 140 0 60 900 0 0 0 0\n")
        self.assertEqual(prev, (1000, 850))
        self.assertEqual(curr, (1100, 900))
        self.assertEqual(compute_cpu_percent(prev, curr), 50.0)

    def test_cpu_usage_handles_no_delta_and_iowait(self):
        self.assertEqual(compute_cpu_percent(None, (100, 50)), 0.0)
        self.assertEqual(compute_cpu_percent((100, 50), (100, 50)), 0.0)
        # idle + iowait count as not busy
        prev = (1000, 800)
        curr = (1100, 890)
        self.assertEqual(compute_cpu_percent(prev, curr), 10.0)

    def test_cpu_usage_clamps_bad_data(self):
        self.assertEqual(compute_cpu_percent((100, 50), (120, 40)), 100.0)
        self.assertEqual(compute_cpu_percent((200, 50), (100, 40)), 0.0)

    def test_memory_prefers_memavailable(self):
        info = parse_meminfo(
            "MemTotal:        2097152 kB\n"
            "MemFree:          200000 kB\n"
            "MemAvailable:     786432 kB\n"
            "Buffers:           10000 kB\n"
            "Cached:           300000 kB\n"
        )
        self.assertEqual(
            compute_memory(info),
            {"used_mb": 1280, "total_mb": 2048, "usage_percent": 62.5},
        )

    def test_memory_fallback_without_memavailable(self):
        info = parse_meminfo(
            "MemTotal: 4096 kB\nMemFree: 1024 kB\nBuffers: 512 kB\nCached: 1536 kB\n"
        )
        self.assertEqual(compute_memory(info)["used_mb"], 1)
        self.assertEqual(compute_memory(info)["usage_percent"], 25.0)

    def test_memory_missing_total_is_error(self):
        with self.assertRaises(ValueError):
            compute_memory({})

    def test_disk_matches_statvfs_semantics(self):
        block = 4096
        gib_blocks = (1024**3) // block
        fake = SimpleNamespace(
            f_frsize=block,
            f_bsize=block,
            f_blocks=100 * gib_blocks,
            f_bfree=50 * gib_blocks,
            f_bavail=49 * gib_blocks,
        )
        disk = compute_disk(lambda _path: fake)
        self.assertEqual(disk["total_gb"], 100.0)
        self.assertEqual(disk["used_gb"], 50.0)
        self.assertEqual(disk["available_gb"], 49.0)
        self.assertEqual(disk["usage_percent"], 50.5)

    def test_loadavg_and_uptime(self):
        self.assertEqual(parse_loadavg("0.35 0.28 0.21 1/123 4567"), {"1m": 0.35, "5m": 0.28, "15m": 0.21})
        self.assertEqual(parse_uptime("1051200.55 123.0"), 1051200)

    def test_net_dev_excludes_loopback_and_virtual(self):
        text = (
            "Inter-|   Receive | Transmit\n"
            " face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n"
            "    lo: 999999999 1 0 0 0 0 0 0 999999999 1 0 0 0 0 0 0\n"
            "  eth0: 1000 10 0 0 0 0 0 0 2000 20 0 0 0 0 0 0\n"
            "docker0: 5000 1 0 0 0 0 0 0 6000 1 0 0 0 0 0 0\n"
        )
        self.assertEqual(parse_net_dev(text), (1000, 2000))

    def test_network_rates(self):
        prev = (1_000_000, 2_000_000)
        curr = (2_000_000, 2_100_000)
        rates = compute_network_rates(prev, curr, 2.0)
        self.assertEqual(rates["download_bytes_per_sec"], 500000)
        self.assertEqual(rates["upload_bytes_per_sec"], 50000)
        self.assertEqual(rates["download_kbps"], 4000.0)
        self.assertEqual(rates["upload_kbps"], 400.0)
        self.assertEqual(compute_network_rates(prev, (1_000_000, 2_000_000), 2.0)["download_kbps"], 0.0)
        # counter reset is clamped to zero instead of producing a negative speed
        self.assertEqual(compute_network_rates(prev, (0, 0), 1.0)["upload_kbps"], 0.0)
        self.assertEqual(compute_network_rates(None, curr, 2.0)["download_kbps"], 0.0)


class CollectorTests(unittest.TestCase):
    def _write(self, root: Path, name: str, content: str) -> None:
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    def test_collector_reads_live_files_and_builds_schema(self):
        with tempfile.TemporaryDirectory() as tmp:
            proc = Path(tmp)
            now = [100.0]
            self._write(proc, "stat", "cpu  100 0 50 850 0 0 0 0 0 0\n")
            self._write(
                proc,
                "net/dev",
                "Inter-| Receive | Transmit\n"
                " face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n"
                "    lo: 100 0 0 0 0 0 0 0 100 0 0 0 0 0 0 0\n"
                "  ens3: 1000000 0 0 0 0 0 0 0 2000000 0 0 0 0 0 0 0\n",
            )
            self._write(proc, "meminfo", "MemTotal: 2097152 kB\nMemAvailable: 786432 kB\n")
            self._write(proc, "loadavg", "0.35 0.28 0.21 1/123 4567\n")
            self._write(proc, "uptime", "1051200.55 0.0\n")
            block = 4096
            gib_blocks = (1024**3) // block
            fake_fs = SimpleNamespace(
                f_frsize=block,
                f_bsize=block,
                f_blocks=40 * gib_blocks,
                f_bfree=20 * gib_blocks,
                f_bavail=19 * gib_blocks,
            )
            collector = MetricsCollector(
                proc_root=str(proc),
                server_name="SE1",
                monotonic=lambda: now[0],
                wallclock=lambda: 1797638400.0,
                statvfs_fn=lambda _path: fake_fs,
            )
            collector.refresh()
            first = collector.collect()
            self.assertEqual(first["cpu_usage"], 0.0)
            self.assertEqual(first["network"]["download_kbps"], 0.0)

            now[0] = 102.0
            self._write(proc, "stat", "cpu  140 0 60 900 0 0 0 0 0 0\n")
            self._write(
                proc,
                "net/dev",
                "Inter-| Receive | Transmit\n"
                " face |bytes packets errs drop fifo frame compressed multicast|bytes packets errs drop fifo colls carrier compressed\n"
                "    lo: 100 0 0 0 0 0 0 0 100 0 0 0 0 0 0 0\n"
                "  ens3: 2000000 0 0 0 0 0 0 0 2100000 0 0 0 0 0 0 0\n",
            )
            collector.refresh()
            data = collector.collect()
            self.assertEqual(data["server"], "SE1")
            self.assertEqual(data["status"], "online")
            self.assertEqual(data["cpu_usage"], 50.0)
            self.assertEqual(data["load_average"], {"1m": 0.35, "5m": 0.28, "15m": 0.21})
            self.assertEqual(data["memory"], {"used_mb": 1280, "total_mb": 2048, "usage_percent": 62.5})
            self.assertEqual(data["disk"]["total_gb"], 40.0)
            self.assertEqual(data["disk"]["used_gb"], 20.0)
            self.assertEqual(data["disk"]["available_gb"], 19.0)
            self.assertEqual(data["network"]["download_kbps"], 4000.0)
            self.assertEqual(data["network"]["upload_kbps"], 400.0)
            self.assertEqual(data["network"]["download_bytes_per_sec"], 500000)
            self.assertEqual(data["uptime_seconds"], 1051200)
            self.assertTrue(data["timestamp"].endswith("Z"))
            self.assertEqual(set(data.keys()), {
                "server", "status", "cpu_usage", "load_average", "memory",
                "disk", "network", "uptime_seconds", "timestamp",
            })


if __name__ == "__main__":
    unittest.main()
