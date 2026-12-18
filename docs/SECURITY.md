# Security and secrets

## Monitoring API

- **Transport**: HTTPS only, Let's Encrypt certificate on a dedicated Apache vhost
  (`se1-monitor.146-19-248-163.sslip.io`). HTTP requests are redirected to HTTPS except ACME
  HTTP-01 challenge paths. The backend binds only `127.0.0.1:8787`; it is not reachable directly
  from the internet.
- **Authentication**: `Authorization: Bearer <token>` required for `/api/v1/metrics`. Tokens are
  compared in constant time across all configured tokens. Missing/wrong token → `401` with
  `WWW-Authenticate: Bearer`. No monitoring data is returned unauthenticated.
- **Token storage on VPS**: `/etc/se1-monitor/token`, owner `se1-monitor:se1-monitor`, mode `0600`.
  Service user has no login shell and no home. Token is read on each request only if file stat
  changed (mtime/size), enabling rotation without restart.
- **Rate limiting**: in-memory token bucket per client IP (trusts first `X-Forwarded-For` hop from
  loopback Apache; otherwise socket IP). Default 120 req/min, burst 20. Exceeded → `429` +
  `Retry-After`.
- **Request validation**: GET only; exact path; no request body; security headers include
  `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`, `Referrer-Policy: no-referrer`,
  `Content-Security-Policy: default-src 'none'`, HSTS from Apache. No CORS headers.
- **No credential exposure**: no SSH keys, root passwords, database credentials or tokens are read or
  returned. API logs method/path/status only; Authorization header is never logged. Error responses
  are generic JSON.
- **Service hardening**: `NoNewPrivileges=true`, `ProtectSystem=strict`, `ProtectHome=true`,
  `PrivateTmp=true`, `PrivateDevices=true`, `ProtectKernelTunables/Modules/ControlGroups=true`,
  `RestrictSUIDSGID=true`, `RestrictRealtime=true`, `LockPersonality=true`,
  `MemoryDenyWriteExecute=true`, `RestrictAddressFamilies=AF_INET AF_INET6`, empty capability set,
  `MemoryMax=64M`, `CPUQuota=15%`.

### Token rotation

1. Generate: `python3 -c 'import secrets; print(secrets.token_urlsafe(32))' > /etc/se1-monitor/token.new`
2. `chown se1-monitor:se1-monitor /etc/se1-monitor/token.new && chmod 600 /etc/se1-monitor/token.new`
3. `mv /etc/se1-monitor/token.new /etc/se1-monitor/token` (atomic replace; mtime changes)
4. Update the token in the phone companion (Save). The next request uses the new token; old token
   is immediately rejected. No restart required.
5. Optionally keep two lines in the token file during a short transition (both accepted), then
   remove the old line.

## Android

- API token encrypted with AES-256-GCM using a non-exportable Android Keystore key
  (`se1_monitor_api_token_v1`). Only random IV + ciphertext stored in private SharedPreferences.
- `android:allowBackup="false"` and `fullBackupContent="false"` on both apps.
- `usesCleartextTraffic="false"`; URL validation rejects non-`https://`; HTTP redirects disabled so
  the Bearer header cannot be forwarded to another host.
- Token field uses password input with toggle; token is never written to logs, Intents, Data Layer
  messages, or the watch. Only monitoring metrics and status are sent to the watch.
- Release APKs signed with a RSA-4096 PKCS12 keystore generated locally; only base64 keystore and
  passwords are stored in GitHub Secrets. They are never committed.

## Secrets inventory (not in git)

| Path | Contents | Notes |
|---|---|---|
| `/etc/se1-monitor/token` | API bearer token | Back up securely; required for phone config |
| `secrets/api-token` | Copy of API token | `secrets/` is gitignored |
| `secrets/se1-release.p12` | Release signing keystore | Losing it prevents in-place APK updates; back up offline |
| `secrets/keystore-password` | Keystore/key password | Back up with keystore |
| `secrets/se1-monitor.conf.pre-tls.bak` | Pre-TLS Apache vhost backup | Local only |

GitHub Secrets configured on `mhmdjvdghd/SE1-Monitor`: `SE1_KEYSTORE_B64`,
`SE1_KEYSTORE_PASSWORD`, `SE1_KEY_ALIAS`, `SE1_KEY_PASSWORD`.

## Production VPS rules respected

- No existing website, database, Apache vhost or certificate was modified or deleted.
- Only added a new Apache site file (`se1-monitor.conf`) and new certbot certificate for the new
  hostname; Apache was reloaded gracefully (`systemctl reload apache2`), not restarted.
- New systemd service is isolated and uses its own unprivileged user, port 8787 and directories.
- Monitoring stack is only Python stdlib + systemd; no Prometheus/Grafana installed.
