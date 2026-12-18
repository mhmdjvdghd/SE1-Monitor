# SE1 Monitor

Real-time health and resource monitoring for the **SE1 Ubuntu VPS** directly on a
**Samsung Galaxy Watch 6** (Wear OS), without opening the phone or logging into the server.

The project delivers four cooperating pieces:

| Piece | Package / location | Purpose |
|---|---|---|
| Phone companion APK | `ir.se1.monitor` (phone) | Configures endpoint/token, polls HTTPS API, pushes metrics to the watch |
| Wear OS app APK | `ir.se1.monitor` (watch) | Receives Data Layer payloads, stores cache, exposes 7 complication providers, watch UI |
| Watch face APK | `ir.se1.monitor.face` | **Watch Face Format v1** face with AMOLED dark design, live metrics, ambient/AOD variants |
| Monitoring API | Python 3 stdlib + systemd + Apache HTTPS | Reads real Linux metrics from `/proc` and `statvfs`, Bearer-token protected |

- GitHub repository: <https://github.com/mhmdjvdghd/SE1-Monitor>
- CI: [`.github/workflows/android.yml`](.github/workflows/android.yml)
- VPS deployment directory: `/root/SE1-Monitor`
- Installed service code: `/opt/se1-monitor` (systemd unit `se1-monitor-api.service`)
- Production API endpoint: `https://se1-monitor.146-19-248-163.sslip.io/api/v1/metrics`

> The API token is **not** committed. Retrieve it on the VPS with `cat /etc/se1-monitor/token`
> (or `/root/SE1-Monitor/secrets/api-token`). Never put it in GitHub or chat.

## Watch face layout

```
        SE1 MONITOR
            12:45
         Fri, 18 Dec
          ● ONLINE
     CPU      24%   [======    ]
     RAM      68%   [==========]
     DISK     42%   [======    ]
     NET   ↑120K ↓850K
     UPTIME  12d 08h
     SYNC   12:45:30
          BAT 85%
```

- Pure-black AMOLED background, charcoal ring, cyan (`#1FE0D0`) and green (`#2EE6A6`) accents.
- Status indicator changes colour: green `ONLINE`, amber `STALE`, red `OFFLINE` / `NO DATA`.
- Progress bars use complication ranged values; numbers come from live server data.
- Ambient/AOD variant keeps essential values, hides decorative bars, uses a thinner clock.
- Date and watch battery use Watch Face Format expressions (`[DAY_OF_WEEK_S]`, `[DAY]`,
  `[MONTH_S]`, `[BATTERY_PERCENT]`), so no extra slots are consumed.
- Seven complication slots fit within the Watch Face Format v1 limit of 8 and are pre-bound to the
  SE1 Wear app through `DefaultProviderPolicy.primaryProvider`.

## Refresh behaviour (honest constraints)

| Situation | Behaviour |
|---|---|
| Companion app visible (foreground) | Polls API at configured interval, default **10 s** (10/30/60 s), pushes each result to watch |
| Companion app background | WorkManager periodic sync, minimum **15 min** (Android platform minimum), network-constrained |
| Watch-initiated request | Complication provider or watch "Sync Now" sends Data Layer message; phone wakes and runs an immediate one-shot sync; locally debounced ~20 s |
| Watch face interactive | Renders latest cached values instantly; complication providers refresh when Wear OS requests them (60 s requested period, subject to system throttling) |
| Watch face ambient/AOD | System-controlled update cadence; cached values shown, stale detection continues |
| Server unreachable / bad token | Phone pushes offline payload: face shows **OFFLINE**, keeps last known metrics and last successful sync time |
| Cached data too old | Face shows **STALE** once `now - fetched_at_ms > stale_after_seconds` (default 120 s, configurable) |

A watch face cannot execute network requests, and Wear OS does not guarantee 10-second background
updates. **10-second refresh is only claimed while the companion app is actively running**; all
other paths use supported periodic/event-driven mechanisms. See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).

## Monitoring API

- Python 3.12 standard library only (no FastAPI/Flask/psutil/Prometheus stack).
- Binds `127.0.0.1:8787`, published through an isolated Apache HTTPS vhost with Let's Encrypt.
- Endpoint: `GET https://se1-monitor.146-19-248-163.sslip.io/api/v1/metrics`
- Auth header: `Authorization: Bearer <token>` (constant-time comparison, multiple tokens supported,
  token file reload on change for rotation).
- Rate limiting: 120 requests/minute, burst 20 per client IP, returns `429` with `Retry-After`.
- `GET /healthz` returns only `{"status":"ok"}` (no metrics) for liveness checks.
- JSON schema and metric semantics are documented in [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
- Tests: `cd server/monitoring-api && python3 -m unittest discover -s tests -v`

Example live response shape:

```json
{
  "server": "SE1",
  "status": "online",
  "cpu_usage": 24.5,
  "load_average": {"1m": 0.35, "5m": 0.28, "15m": 0.21},
  "memory": {"used_mb": 1320, "total_mb": 2048, "usage_percent": 64.5},
  "disk": {"used_gb": 18.2, "total_gb": 40.0, "available_gb": 21.8, "usage_percent": 45.5},
  "network": {
    "upload_kbps": 120.0,
    "download_kbps": 850.0,
    "upload_bytes_per_sec": 15360,
    "download_bytes_per_sec": 108800
  },
  "uptime_seconds": 1051200,
  "timestamp": "2026-12-19T00:00:00Z"
}
```

`kbps` is kilobits/second (SI); `*_bytes_per_sec` are included so clients can show KB/s
unambiguously.

## Repository structure

```
SE1-Monitor/
├── android/
│   ├── companion/     # phone app (config, encrypted token, sync loop, WorkManager)
│   ├── wear/          # Wear OS app (Data Layer listener, 7 complication providers, watch UI)
│   ├── watchface/     # Watch Face Format v1 XML + preview + watch_face_info
│   ├── shared/        # shared constants and formatting (JVM unit tested)
│   └── gradle/        # Gradle wrapper, version catalog
├── server/
│   └── monitoring-api/
│       ├── se1_metrics.py    # /proc + statvfs collectors, pure calculations
│       ├── se1_server.py     # stdlib HTTP server, auth, rate limiting
│       ├── tests/            # unittest metrics + HTTP API tests
│       └── config/           # systemd unit, env example, Apache example
├── .github/workflows/android.yml
├── tools/                    # WFF validator runner, preview generator
├── docs/                     # architecture, installation, security, research, automation
├── secrets/                  # NOT COMMITTED: API token, keystore, password
├── README.md
└── LICENSE, NOTICE
```

## Build and test

Local checks:

```bash
cd server/monitoring-api && python3 -m unittest discover -s tests -v
bash tools/validate_wff.sh
```

Android builds run on GitHub Actions (no local Android Studio/Windows required):

1. Push to `main` / `development` or run the **Build SE1 Monitor** workflow manually.
2. Workflow runs monitoring API tests, validates the WFF XML against Google's official schema
   validator, builds `:shared` unit tests, `:companion`, `:wear`, `:watchface` release APKs.
3. APKs are signed with the repository release keystore (stored only in GitHub Secrets), verified
   with `apksigner` and `aapt2`, and uploaded as the `se1-monitor-apks` artifact.
4. Pushing a `v*` tag also publishes a GitHub Release with direct APK asset links.

Release signing uses these GitHub Secrets: `SE1_KEYSTORE_B64`, `SE1_KEYSTORE_PASSWORD`,
`SE1_KEY_ALIAS`, `SE1_KEY_PASSWORD`. No key or password is in the repository.

## Installation

See [docs/INSTALL_GALAXY_WATCH6.md](docs/INSTALL_GALAXY_WATCH6.md) for the full Bugjaeger wireless
ADB walkthrough, package names, watch face activation and troubleshooting.

Short version:
1. Download `se1-monitor-companion.apk`, `se1-monitor-wear.apk`, `se1-monitor-watchface.apk`
   from the latest GitHub Release.
2. Install companion APK on the phone, enter API URL + token, tap **Test**, then **Save** / **Sync**.
3. Install watch APK first, then watch face APK on the Galaxy Watch 6 via Bugjaeger wireless ADB.
4. Pick **SE1 Monitor** in the watch face picker. The face slots bind automatically to the SE1
   Wear app.

## Documentation

- [Architecture and data flow](docs/ARCHITECTURE.md)
- [Galaxy Watch 6 installation guide](docs/INSTALL_GALAXY_WATCH6.md)
- [Security and secrets](docs/SECURITY.md)
- [Open-source research and selection](docs/RESEARCH.md)
- [Automation and CI](docs/AUTOMATION.md)

## Status / limitations

- Monitoring API, Apache HTTPS endpoint, header auth, rate limiting, metric calculations, WFF schema
  validation and GitHub Actions build are tested.
- Physical Galaxy Watch 6 / phone runtime testing (wireless ADB install, face picker, Data Layer
  delivery, actual watch battery impact, Samsung background restrictions) has **not** been possible
  from the VPS and remains for on-device verification.
- 10-second refresh works only while the phone companion activity is visible; background cadence is
  governed by WorkManager and Wear OS complication scheduling.
