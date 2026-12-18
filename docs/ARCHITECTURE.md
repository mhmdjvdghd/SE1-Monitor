# SE1 Monitor Architecture

## 1. Components

```
 Ubuntu VPS SE1                                           Android phone                         Galaxy Watch 6 (Wear OS)
┌─────────────────────────────┐   HTTPS/Bearer    ┌──────────────────────────┐  Wearable  ┌────────────────────────────┐
│ /proc, statvfs             │◄──────────────────│ SE1 Monitor companion    │  DataLayer │ SE1 Monitor Wear app       │
│ se1-metrics (systemd)      │   JSON metrics    │  - endpoint/token UI     │◄──────────►│  - WearableListenerService │
│ 127.0.0.1:8787              │                   │  - token in Keystore     │ DataItem   │  - SharedPreferences cache │
│ Apache HTTPS vhost          │                   │  - visible 10s loop      │ + Message  │  - 7 complication services │
│ Let's Encrypt TLS           │                   │  - WorkManager 15 min    │            │  - watch status UI         │
└─────────────────────────────┘                   │  - Data Layer push       │            └─────────────┬──────────────┘
                                                  └──────────────────────────┘                          │ binds via
                                                                                                         │ DefaultProviderPolicy
                                                                                               ┌─────────▼──────────────┐
                                                                                               │ SE1 Monitor watch face │
                                                                                               │ WFF v1 XML (no code)   │
                                                                                               │ ir.se1.monitor.face    │
                                                                                               └────────────────────────┘
```

### Server (`server/monitoring-api`, deployed to `/opt/se1-monitor`)

- `se1_metrics.py`: parses `/proc/stat`, `/proc/meminfo`, `/proc/loadavg`, `/proc/uptime`,
  `/proc/net/dev` and `os.statvfs("/")`. No third-party packages.
- `se1_server.py`: `ThreadingHTTPServer` on `127.0.0.1:8787`, Bearer auth, token-bucket rate limiter,
  security headers, no CORS, no token logging.
- systemd unit `se1-monitor-api.service`: unprivileged `se1-monitor` user, `ProtectSystem=strict`,
  `ProtectHome=true`, `NoNewPrivileges=true`, `MemoryMax=64M`, `CPUQuota=15%`, read-only code.
- Apache vhost `se1-monitor.conf`: dedicated hostname `se1-monitor.146-19-248-163.sslip.io`,
  HTTP-01 webroot for Let's Encrypt, HTTPS reverse proxy only for `/api/` and `/healthz`.
  Other production vhosts were not modified.

### Phone companion (`android/companion`, package `ir.se1.monitor`)

- Material 3 dark UI: server name, API endpoint, token input (password field), test connection,
  connection/server status, watch connection status, last successful sync, summary metrics,
  refresh interval (10/30/60 s), stale threshold (60/120/300/900 s).
- `SecureTokenStore`: AES-256-GCM encryption using an Android Keystore key; only IV+ciphertext stored
  in private SharedPreferences. `allowBackup=false`, cleartext traffic disabled.
- `ApiClient`: `HttpsURLConnection`-style `HttpURLConnection`, HTTPS-only, 12 s timeouts, redirects
  disabled, Bearer header, no token logging.
- Foreground loop: `Handler` runnable active only between `onResume()` and `onPause()`, default 10 s.
  Each tick performs an authenticated fetch, updates local cache and pushes a DataItem.
- Background: WorkManager periodic work every 15 min (platform minimum), network-constrained.
- Data Layer:
  - Push: `PutDataMapRequest` at `/se1_monitor/metrics`, key `payload` containing the full JSON.
  - Receive: `WearableListenerService` handles `/se1_monitor/request_sync` messages from the watch
    and enqueues an immediate one-time WorkManager sync.
- Both phone and wear modules use `applicationId = "ir.se1.monitor"` because Wearable Data Layer
  routes between matching packages. They are distinct APKs (different target devices/features).

### Wear app (`android/wear`, package `ir.se1.monitor`)

- `WearDataListenerService`: receives `DATA_CHANGED` for `/se1_monitor/*`, validates payload size and
  JSON shape, stores it in SharedPreferences, then calls `ComplicationDataSourceUpdateRequester`
  for all seven providers.
- `Se1ComplicationService` subclasses:
  - `StatusComplicationService` (RANGED_VALUE 0..1: 1=ONLINE, 0.5=STALE, 0=OFFLINE/NO DATA)
  - `CpuComplicationService`, `RamComplicationService`, `DiskComplicationService` (RANGED_VALUE 0..100
    with text `24%` / `—`)
  - `NetComplicationService` (`↑120K ↓850K` from bytes/sec)
  - `UptimeComplicationService` (`12d 08h`)
  - `SyncComplicationService` (`12:45:30`, or `18/12 22:10` if older than a day, `NEVER` if none)
- Each provider on request also calls `WatchSyncRequester.maybeRequestSync` when cached data is
  older than 20 s, debounced via SharedPreferences. It sends a tiny Data Layer message to the phone.
- `MainActivity`: compact Wear UI showing status, last sync and all metrics, with **SYNC NOW**
  that sends a request to the phone.
- Uses `androidx.wear.watchface:watchface-complications-data-source-ktx:1.2.1`.

### Watch face (`android/watchface`, package `ir.se1.monitor.face`)

- Watch Face Format **version 1** (`com.google.wear.watchface.format.version=1`), compatible with
  Galaxy Watch 6 launch Wear OS 4 and later Wear OS versions.
- `android:hasCode="false"`, no executable code; XML in `res/raw/watchface.xml`, metadata in
  `res/xml/watch_face_info.xml`, preview PNG 480x480.
- 480x480 coordinate space, circular safe area, pure black scene.
- Slots (7): `status`, `cpu`, `ram`, `disk`, `net`, `uptime`, `sync`. Each has
  `DefaultProviderPolicy` with `primaryProvider="ir.se1.monitor/ir.se1.monitor.wear.complications.<Class>"`
  and `defaultSystemProvider="EMPTY"` fallback.
- Direct WFF expressions: date from `[DAY_OF_WEEK_S]`, `[DAY]`, `[MONTH_S]`; battery from
  `[BATTERY_PERCENT]`.
- Ambient variants: thinner clock version, ring alpha lowered, accent/bars hidden, labels dimmed,
  values remain visible.
- Validated in CI with Google's official WFF validator (format version 1).

## 2. Data flow

1. Phone activity (visible) or WorkManager triggers `SyncManager.syncNow()`.
2. `ApiClient` performs `GET https://…/api/v1/metrics` with `Authorization: Bearer <token>`.
3. On HTTP 200 with valid JSON, the payload is augmented with `schema`, `status=online`,
   `fetched_at_ms`, `last_sync_epoch_ms`, `last_attempt_ms`, `stale_after_seconds` and stored as
   last successful payload. It is pushed as a Wearable DataItem.
4. Watch `WearableListenerService` saves the payload, wakes complication providers and requests
   updates. WFF face redraws using new complication data.
5. On network error / HTTP error, phone keeps last successful metrics, pushes a payload with
   `status=offline` and `last_attempt_ms`, updates its own error state. Watch displays `OFFLINE`
   while retaining last known metric values and last sync timestamp.
6. Staleness is evaluated on the watch from `fetched_at_ms` and `stale_after_seconds`, so even if
   the phone is disconnected/cached, old data flips to `STALE` once it exceeds the threshold.

## 3. Wear OS refresh limitations

- **Watch Face Format** XML is declarative: no networking, no background services, no timers.
  Updates happen when the system redraws time or when complication data providers push updates.
- **Complication data sources** can be updated via `ComplicationDataSourceUpdateRequester`, but
  Wear OS throttles frequent updates. The manifest declares a 60 s requested update period
  (`UPDATE_PERIOD_SECONDS=60`); actual requests may be coalesced, delayed or skipped, especially
  in ambient mode or low-power states. We do **not** claim guaranteed 10 s background updates.
- **Phone foreground**: while `MainActivity` is resumed, a 10 s loop is supported and works as
  normal app execution. Android stops it when the activity is paused.
- **Phone background**: WorkManager periodic work is clamped by Android to a 15-minute minimum;
  exact timing is inexact (Doze/battery optimizations may delay it further). The watch can send a
  message to wake the phone app service for an immediate one-shot sync, which helps when the user
  looks at the watch and the phone is nearby, but delivery is best-effort.
- **Battery**: 10 s polling only happens when the user opens the companion app. The watch does no
  network I/O and stores only the latest payload. WorkManager uses network constraints and one
  periodic job; complication updates request fresh data at most once per ~20 s and only when the
  provider is invoked.

## 4. API schema and metric definitions

`GET /api/v1/metrics` (Bearer auth required):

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

Definitions:

- **CPU**: from `/proc/stat` aggregate `cpu` line. Background sampler takes a sample every 1 s;
  utilisation is `(delta_total - delta_idle) / delta_total * 100`, where idle includes `idle` and
  `iowait`. Clamped 0..100, one decimal.
- **Load average**: first three values from `/proc/loadavg`.
- **Memory**: `MemTotal` and `MemAvailable` (fallback `MemFree + Buffers + Cached + SReclaimable -
  Shmem`); used = total - available; MB = KiB/1024. Units are MiB labelled MB.
- **Disk**: `statvfs("/")`; total = blocks × fragment size; used = (blocks - free) × fragment;
  available = bavail × fragment; percent = used / (used + available) × 100 (matches `df`).
  GiB values labelled GB with one decimal.
- **Network**: sums RX/TX bytes over non-loopback, non-virtual interfaces (excludes `lo`, `docker`,
  `veth`, `br-`, `virbr`, `tun`, `tap`, `wg`). Rates from deltas between background samples.
  `kbps = bytes_per_sec * 8 / 1000`; `*_bytes_per_sec` are rounded integers. Counter resets clamp
  to 0.
- **Uptime**: seconds from `/proc/uptime`.
- **Timestamp**: UTC ISO-8601 `Z` at collection time.

## 5. Security model

See [SECURITY.md](SECURITY.md). Summary: TLS via Let's Encrypt on a dedicated vhost; Bearer token in
a mode-0600 file owned by the service user; token rotation without restart; per-IP token-bucket rate
limiting; constant-time token compare; security headers; no unauthenticated metrics; Android
Keystore AES-256-GCM for token at rest; cleartext traffic disabled; no credentials in git; GitHub
Secrets only for signing keystore.

## 6. Extension points

- Add a Wear Tile or richer Compose activity reading the same cached payload.
- Add per-metric thresholds / dynamic colors: provider can compute severity; WFF conditions can
  switch colors or icons using extra ranged slots (currently unused slot budget is 1: 7/8 used).
- Add multi-server support by extending payload schema and adding server selector in settings.
- Add push notifications (e.g., phone WorkManager alarm when CPU/RAM/disk/status threshold breached).
- Replace `sslip.io` hostname with a custom subdomain when DNS access is available; issue a new
  cert with `certbot --webroot` and update vhost + app default URL.
- For distribution, publish the WFF face and Wear app with the same signing key; companion + wear
  share `ir.se1.monitor`, face uses `ir.se1.monitor.face`.
