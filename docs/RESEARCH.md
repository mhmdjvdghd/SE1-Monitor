# Open-source research and foundation selection

Research date: 2026-12-18. Searches were performed against GitHub (repositories, source trees,
build configuration, licenses, last push dates) plus official Wear OS documentation.

## Requirements

- Actual installable Wear OS watch face, ideally **Watch Face Format** (mandatory for new watch faces
  on Wear OS 5+ devices and Play; declarative, battery friendly, supported on Galaxy Watch 6).
- Companion phone app for configuration and secure sync.
- Complication data-source support, because WFF faces cannot perform network I/O.
- Active maintenance, clear license, reproducible Gradle build without Android Studio.
- No heavyweight monitoring stack on the 1 vCPU / 2 GB production VPS.

## Candidates evaluated

| Project | License | Activity / stars | Source/build inspection | Verdict |
|---|---|---|---|---|
| **android/wear-os-samples** | Apache-2.0 | Updated 2026-12-11, ~1.4k★ | Official Google/Android samples; contains `WatchFaceFormat/{SimpleDigital,Complications,Flavors,...}` WFF modules, `Complications` AndroidX provider sample, `DataLayer` phone+wear sample. Gradle version catalog, AGP 8.13/9, reproducible. | **Selected foundation/reference.** Covers all three required layers; we built SE1-specific code using its verified patterns (WFF packaging, `SuspendingComplicationDataSourceService`, `ComplicationDataSourceUpdateRequester`, Data Layer services). |
| **google/watchface** | Apache-2.0 | Updated 2026-12-18, 73★ | Official WFF specification XSD + Java validator sources. | **Used in CI** via `tools/validate_wff.sh` to validate `watchface.xml` against format version 1. |
| bredlix/wf_companion_app | MIT | 2026-08, 28★ | Java/Views companion template whose only purpose is opening a watch face's Play Store page; no networking, token storage, Data Layer sync or metrics. | Rejected: useful UI reference only, missing all monitoring/security functionality. |
| Splitties/ComposeOClock | Apache-2.0 | 2024-06, 162★ | Compose Canvas runtime watch face library with `app-phone`, `app-watch`, `shared` modules. Uses runtime watch face path rather than WFF; no real monitoring. | Rejected: WFF is the official forward-compatible route for Galaxy Watch 6 / Wear OS 4+; runtime faces have battery/update caveats. |
| matsudamper/WearOS-WatchFaceFormat | **No license** | 2026-12, 5★ | DSL generating WFF XML; Kotlin; submodule for validator. | Rejected: no declared license means source cannot be safely reused; no companion app. |
| atikshtanwar106/WearOS-Watch-Faces | MIT | 2026-07, 3★ | Single `.wfs` Watch Face Studio project, no Android source/companion. | Rejected: not a buildable APK codebase and no companion. |
| bartaxyz/crypto-watch-face | No license | 2023-11, 12★ | Old runtime watch face, stale dependencies. | Rejected: unlicensed and outdated. |
| jfedor2/notificationface | Apache-2.0 | 2018, 15★ | Legacy Wear/Android Wear modules. | Rejected: ancient platform APIs. |
| LayoutXML/Twelveish | GPL-3.0 | Archived, 53★ | Legacy talk/phone + wear modules. | Rejected: archived, old stack, GPL-3.0 copyleft constraints. |

## Decision

No single maintained open-source project provides a complete WFF watch face + companion app +
secure server monitoring. The best foundation is the official **android/wear-os-samples** project:
its `WatchFaceFormat` samples define how a code-free WFF APK must be packaged, its `Complications`
sample shows the current AndroidX complication provider API, and its `DataLayer` sample shows
phone↔watch DataItem/message patterns with matching application IDs.

SE1 Monitor combines those official patterns with original implementation for:

- SE1 design/layout (`androids/watchface/src/main/res/raw/watchface.xml`), WFF expressions and
  ambient variants;
- secure phone configuration, Android Keystore token storage, foreground 10 s loop and WorkManager
  background sync;
- watch complication providers with staleness/offline state, debounced watch→phone sync requests;
- zero-dependency Python monitoring API with authentication, rate limiting, systemd hardening and
  live Linux metric calculations;
- GitHub Actions build, signing and WFF validation.

Apache-2.0 attribution is recorded in `NOTICE`; `google/watchface` validator is executed from a
pinned commit in CI and not redistributed in the repository.
