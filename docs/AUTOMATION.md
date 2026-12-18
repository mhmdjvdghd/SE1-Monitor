# Automation and CI

## GitHub Actions workflow

Workflow: `.github/workflows/android.yml` → **Build SE1 Monitor**

Triggers: push to `main` or `development`, `v*` tags, pull requests, manual `workflow_dispatch`.

Jobs:

1. **Monitoring API tests** (`server-tests`)
   - Python 3.12, `py_compile`, and `unittest` suite (`tests/test_metrics.py`, `tests/test_api.py`).
   - Covers CPU delta calculations, memory fallback, disk calculation, network speed, collector
     schema, auth rejection, live endpoint schema, method rejection, token rotation, missing token
     file, comments in token file, rate limiting.
2. **Build signed APKs** (`android-build`)
   - Setup Temurin JDK 17.
   - Validate Watch Face Format XML via `tools/validate_wff.sh` (downloads Google `watchface`
     validator at pinned commit `97e90252f2a6a05e5abb792d5ac86402e9997c45`, compiles with
     `javac`, runs format version 1 validation).
   - Ensure Android SDK `platforms;android-36` and `build-tools;36.0.0`.
   - Decode release keystore from `SE1_KEYSTORE_B64` into `$RUNNER_TEMP` (not workspace). If the
     secret is absent on a fork/PR, falls back to debug APKs with a warning.
   - Run `:shared:testDebugUnitTest` and assemble release APKs for `:companion`, `:wear`,
     `:watchface` (AGP 8.9.1, Kotlin 2.1.0, Gradle 8.11.1, Java 17).
   - Verify with `aapt2 dump badging`: package names, minSdk (26/30/33), INTERNET permission,
     watch feature, WFF raw XML + info XML + format version property + hasCode; run
     `apksigner verify --print-certs`.
   - Stage `se1-monitor-companion.apk`, `se1-monitor-wear.apk`, `se1-monitor-watchface.apk` and
     `SHA256SUMS.txt`; upload artifact `se1-monitor-apks`.
3. **Publish GitHub release** (`release`, on `v*` tags only)
   - Downloads artifact and runs `gh release create` with APK assets and checksums. Produces direct
     download links on the public repository.

## Local reproduction

```bash
# Server tests
cd server/monitoring-api
python3 -m unittest discover -s tests -v

# WFF XML validation (needs JDK 17 + python3 + curl)
bash tools/validate_wff.sh

# Watch face preview image
python3 tools/generate_preview.py
```

Android builds are intended to run in GitHub Actions so no Android SDK/Studio is needed on the VPS.

## Signing

Keystore generated on the VPS with `keytool` (RSA 4096, PKCS12, alias `se1monitor`, validity 10000
days) and stored only in `/root/SE1-Monitor/secrets/` (gitignored) and GitHub Secrets. Gradle reads
`SE1_KEYSTORE_PATH`, `SE1_KEYSTORE_TYPE`, `SE1_KEYSTORE_PASSWORD`, `SE1_KEY_ALIAS`,
`SE1_KEY_PASSWORD` environment variables. Keep the keystore and password backed up offline: Android
requires the same signing key for in-place updates of installed APKs.

## Release process

```bash
git checkout main
git pull
git tag -a v0.1.0 -m "SE1 Monitor 0.1.0"
git push origin v0.1.0
# Workflow builds, verifies, and publishes GitHub Release assets.
```

## Rebuilding server on VPS

After changing files under `server/monitoring-api/`:

```bash
install -m 0644 server/monitoring-api/se1_metrics.py /opt/se1-monitor/se1_metrics.py
install -m 0644 server/monitoring-api/se1_server.py /opt/se1-monitor/se1_server.py
install -m 0755 server/monitoring-api/run.py /opt/se1-monitor/run.py
systemctl restart se1-monitor-api.service
systemctl status --no-pager se1-monitor-api.service
```

No third-party Python packages are required.
