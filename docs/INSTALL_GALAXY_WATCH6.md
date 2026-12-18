# Installing SE1 Monitor on Galaxy Watch 6 (via phone + Bugjaeger)

No computer or Windows machine is needed. All three APKs are built and released by GitHub
Actions; download them on the phone, install the companion normally, and sideload the two watch
APKs with **Bugjaeger Mobile ADB** over wireless ADB (already paired).

## 0. Files to download

From the latest GitHub Release (or the `se1-monitor-apks` workflow artifact):

- <https://github.com/mhmdjvdghd/SE1-Monitor/releases/latest>
  - `se1-monitor-companion.apk` → install on **phone**
  - `se1-monitor-wear.apk` → install on **watch** (SE1 Watch app: complication providers, Data Layer listener, watch UI)
  - `se1-monitor-watchface.apk` → install on **watch** (SE1 Monitor Watch Face Format face)
  - `SHA256SUMS.txt`

Versions/packages:

| APK | Package / applicationId | minSdk | Target device |
|---|---|---|---|
| `se1-monitor-companion.apk` | `ir.se1.monitor` | 26 | Android phone |
| `se1-monitor-wear.apk` | `ir.se1.monitor` (watch app) | 30 | Wear OS 3+ (Galaxy Watch 6) |
| `se1-monitor-watchface.apk` | `ir.se1.monitor.face` | 33 | Wear OS 4+ (Galaxy Watch 6), WFF v1 |

The phone and watch apps share `applicationId = ir.se1.monitor` on purpose: Wearable Data Layer
routes DataItems/messages between paired apps with the same package name. They are separate APKs
and go to different devices. The watch face must have a separate package (`ir.se1.monitor.face`)
because WFF packages contain resources only (`hasCode=false`).

Server values needed on the phone:

- **API endpoint**: `https://se1-monitor.146-19-248-163.sslip.io/api/v1/metrics`
- **API token**: read on the VPS with `cat /etc/se1-monitor/token` (or
  `cat /root/SE1-Monitor/secrets/api-token`). Treat it like a password; do not paste it into chats
  or repositories. You can copy it to the phone via a password manager / secure note.

## 1. Install and configure the phone companion

1. On the phone, download `se1-monitor-companion.apk` from the release page.
2. Open the downloaded APK. Allow "Install unknown apps" for the browser/file manager when prompted
   and install **SE1 Monitor**.
3. Open **SE1 Monitor**.
4. Enter:
   - **Server name**: `SE1`
   - **API endpoint**: `https://se1-monitor.146-19-248-163.sslip.io/api/v1/metrics`
   - **API token**: paste the token from the VPS
   - **Foreground refresh interval**: `10 seconds` (default)
   - **Show STALE on the watch after**: `120 seconds` (default; increase if you prefer fewer STALE states)
5. Tap **TEST**. Expected message:
   `Connected • HTTP 200 • NNN ms • CPU NN% • RAM NN% • DISK NN%`.
   The refresh interval/token input remains in the form until you tap **SAVE**.
6. Tap **SAVE**. The token is encrypted with Android Keystore and the "Token stored securely…"
   hint appears; the token field clears.
7. Tap **SYNC NOW**. The LIVE STATUS card should show `Server: ONLINE`, watch status, last sync
   time and live metrics. `Watch: connected (...)` appears once the watch APK is installed and
   Wear OS reports a connected node.
8. Keep SE1 Monitor in the foreground for 10-second refreshes; after leaving the app, background
   sync uses WorkManager (15-minute platform minimum) plus watch-triggered one-shot requests.

If `Watch: not connected` appears while the watch is paired, open the Galaxy Wearable app once,
confirm the watch is connected, then reopen SE1 Monitor.

## 2. Enable Bugjaeger wireless ADB on the phone

Assuming the existing pairing is still active (Developer options → ADB debugging + Wireless
debugging enabled on the watch, Bugjaeger connected):

1. On the watch: **Settings → About watch → Software information** → tap **Software version** 5
   times if Developer options is not enabled (already done per your setup). Ensure **ADB debugging**
   and **Wireless debugging** are on.
2. Open **Bugjaeger** on the phone and connect to the watch (Wireless debugging pairing/connection
   already completed). The watch must show as connected in Bugjaeger. Keep the watch on its charger
   or with sufficient battery and near the phone.
3. Download `se1-monitor-wear.apk` and `se1-monitor-watchface.apk` to the phone (e.g. `Download/`).

## 3. Install the two watch APKs with Bugjaeger

**Install the Wear app first**, then the watch face. The watch face's complication slots use
`DefaultProviderPolicy.primaryProvider` pointing to the Wear app; installing the provider before
adding the face ensures the slots bind immediately.

### Via Bugjaeger UI

1. In Bugjaeger, open the connected watch's **Apps** tab (or menu → **Install APK**).
2. Select `se1-monitor-wear.apk` and confirm installation.
3. Select `se1-monitor-watchface.apk` and confirm installation.
4. If Bugjaeger shows a package picker/confirmation, verify the package names:
   - Wear app: `ir.se1.monitor`
   - Watch face: `ir.se1.monitor.face`

### Via Bugjaeger terminal / ADB shell (equivalent commands)

If you prefer Bugjaeger's terminal (or `adb` on a phone shell app with access to the APK paths):

```bash
adb install -r "/sdcard/Download/se1-monitor-wear.apk"
adb install -r "/sdcard/Download/se1-monitor-watchface.apk"

# Verify both packages are installed on the watch
adb shell pm list packages | grep ir.se1.monitor
# Expected:
# package:ir.se1.monitor
# package:ir.se1.monitor.face

# Optional: open the SE1 watch app directly (also verifies the activity starts)
adb shell am start -n ir.se1.monitor/ir.se1.monitor.wear.MainActivity
```

Bugjaeger's "install APK" uses the same package manager operation; paths differ only in how the
APK file is selected.

> Do not connect to the watch from the VPS. The watch is paired to the phone; Bugjaeger performs
> the wireless ADB install from the phone.

## 4. Activate the SE1 Monitor watch face

1. On the watch, press and hold the current watch face (or go to **Settings → Watch faces**).
2. Swipe through the face list and select **SE1 Monitor**.
   - You can also pick it from the Galaxy Wearable app → **Watch faces** on the phone.
3. Return to the watch face. After the phone companion has synced at least once, you should see:
   - Time + date, server status dot/text (`ONLINE`), CPU/RAM/DISK percentages with bars,
     NET (`↑120K ↓850K`), UPTIME, SYNC time, and watch `BAT NN%`.
4. If the phone app is open, values should refresh about every 10 seconds while the watch face is
   interactive. Tap any metric on the face to open the SE1 watch app; tap **SYNC NOW** in the watch
   app to ask the phone for an immediate refresh.
5. Optional verification of the face package:
   ```bash
   adb shell dumpsys package ir.se1.monitor.face | head -20
   ```
   Watch face selection itself is done from the watch UI (Samsung One UI Watch picker); ADB cannot
   reliably select a third-party face on all One UI Watch builds.

## 5. Expected status states on the watch

| Status | Meaning |
|---|---|
| `ONLINE` (green) | Last successful phone fetch is newer than the stale threshold; server returned HTTP 200 |
| `STALE` (amber) | Cached data is older than the configured threshold (default 120 s), e.g. phone app backgrounded or disconnected |
| `OFFLINE` (red) | Phone's latest fetch failed (server unreachable, network/TLS error, or bad token); last known metrics and sync time remain |
| `NO DATA` (red) | Nothing has been synced to the watch yet |

`SYNC` shows the last successful sync timestamp (watch local time). If data has never synced it
shows `NEVER`.

## 6. Troubleshooting

| Symptom | Fix |
|---|---|
| Phone Test shows `Unauthorized - check the API token` | Token changed or has whitespace. On VPS `cat /etc/se1-monitor/token`, re-enter in phone app, **SAVE**, **TEST**. |
| Phone Test shows `TLS error` / `Server host not found` | Check phone internet/DNS; verify `https://se1-monitor.146-19-248-163.sslip.io/healthz` opens in the phone browser and returns `{"status":"ok"}`. |
| Phone Test shows `Rate limited` | Wait ~30–60 s; limit is 120 requests/min. Avoid repeatedly tapping TEST. |
| `Watch: not connected` | Ensure watch is paired and connected in Galaxy Wearable, Bluetooth on, both apps installed, open the watch SE1 app once. Data Layer connects through Google Play services on phone and watch. |
| Phone shows ONLINE but watch face slots show `—` / `NO DATA` | Ensure `se1-monitor-wear.apk` was installed **before** the face. Remove and re-add the **SE1 Monitor** face, or reboot watch; open the watch SE1 app and tap **SYNC NOW**; keep phone companion open and tap **SYNC NOW**. |
| Watch face shows all placeholders / default empty slots | The Wear app provider was not installed when the face was added. Open watch SE1 app once, then remove/re-add the watch face (or watch face settings → Complications if offered). |
| Face shows `OFFLINE` while server is fine | Phone may have lost network or be in Doze; open companion app. Verify `TEST` succeeds. |
| Face shows `STALE` even though the phone app is open | Increase "Show STALE after" or keep the companion in foreground; check that phone battery optimization is not killing the app during the foreground test. On Samsung phones, set SE1 Monitor battery usage to **Unrestricted** if background sync is delayed. |
| Bugjaeger install fails with `INSTALL_FAILED_UPDATE_INCOMPATIBLE` / signature mismatch | An older build signed with a different key is installed. Uninstall the old package first (`adb uninstall ir.se1.monitor` for watch app, `adb uninstall ir.se1.monitor.face` for face; note this clears cached watch data), then reinstall. Use only APKs from the same Release/Actions run. |
| Bugjaeger install fails `INSTALL_FAILED_INVALID_APK` / version downgrade | Use the latest release APK; if downgrading, uninstall old package first (`-r` only replaces same/higher version). |
| Watch face list does not show SE1 Monitor | Confirm `se1-monitor-watchface.apk` installed (`package:ir.se1.monitor.face`) and watch is Wear OS 4+ (Galaxy Watch 6 is supported). Reboot watch and check Settings → Watch faces. |
| Phone UI shows `No metrics yet` after opening | Enter token, tap **SAVE**, then **SYNC NOW**; or **TEST** for a read-only check. |
| Background data not updating fast | Expected: Android WorkManager minimum is 15 min; Wear OS throttle applies to complications. The 10 s cadence requires phone app visible. Use watch face tap → watch app **SYNC NOW** or keep companion open for live view. |
| Watch battery drain concerns | Watch does no network I/O; provider requests are debounced ≥20 s and manifest period is 60 s. If needed, you can remove the watch face or leave the phone app closed (background WorkManager only every 15 min). |

## 7. Updating later

1. Download new APKs from latest GitHub Release.
2. Phone: install `se1-monitor-companion.apk` over the existing app (same signing key; settings and
   encrypted token are retained).
3. Watch via Bugjaeger: `adb install -r se1-monitor-wear.apk` and
   `adb install -r se1-monitor-watchface.apk` (versionCode must increase; same signing key).
4. If the watch face XML/provider changes require it, remove/re-add the face.

## 8. Uninstall

```bash
# On phone: uninstall SE1 Monitor from Settings → Apps, or:
adb uninstall ir.se1.monitor

# On watch via Bugjaeger:
adb uninstall ir.se1.monitor.face
adb uninstall ir.se1.monitor
```

On the VPS (only if you really want to remove the API): `systemctl disable --now se1-monitor-api`,
`a2dissite se1-monitor && systemctl reload apache2`, and remove `/opt/se1-monitor`,
`/etc/se1-monitor`, `/etc/systemd/system/se1-monitor-api.service`, `/var/www/se1-monitor-acme`
plus the `se1-monitor.146-19-248-163.sslip.io` certbot certificate. Do not touch other vhosts.
