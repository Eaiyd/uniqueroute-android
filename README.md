<p align="center"><img src="docs/logo.png" width="128" alt="UniqueRoute Android Logo" /></p>

# UniqueRoute Android

No-root, per-app split-tunnel VPN for Android 10+ that routes **only** your selected app(s) through a rotating, never-before-used public IP using embedded Tor (`libtor.so`) + auto-scraped free SOCKS5/HTTP proxies, `hev-socks5-tunnel`, and a fail-closed kill-switch.

## Features
- **Per-App Split Tunneling (`VpnService`)**: Allowlist-only mode (`addAllowedApplication`). Blocks connect if 0 apps are selected. Every other app stays on normal mobile data/Wi-Fi.
- **Native TUN-to-SOCKS5 (`hev-socks5-tunnel` 2.21.0)**: Pinned official AAR (`SHA-256` verified in CI) with `mapdns` mapped DNS and low-RAM tuning for 4 GB phones.
- **Embedded Tor (`tor-android` 0.4.9.18.1)**: Extracts `libtor.so` (`arm64-v8a`, `armeabi-v7a`, `x86_64`) + `res/raw/geoip` only, saving ~16.7 MB vs full `geoip6`. Uses ControlPort cookie authentication and `ExitNodes` fingerprint pinning (`StrictNodes=1`).
- **Fail-Closed Kill-Switch**: Local Kotlin SOCKS5 server (`127.0.0.1:10808`) rejects connections when rotating or disconnected and forcibly closes active relays on **Refresh IP**.
- **Strict No-Repeat Guarantee**: Atomic `used_ips.txt` + `used_ips_log.jsonl` persistence plus permanent `SELF_IP_BLOCKED` detection.
- **One-Tap Rotation**: Persistent notification actions (`Refresh IP` / `Disconnect`) + Android Quick Settings Tile (`Rotate IP`).

## Build via GitHub Actions
Push this repository to GitHub (branch `main`). The workflow `.github/workflows/build-apk.yml` automatically:
1. Downloads and SHA-256 verifies `hev-socks5-tunnel.aar` v2.21.0 and `tor-android-0.4.9.18.1.aar`.
2. Extracts `libtor.so` and `geoip`.
3. Builds `arm64-v8a`, `armeabi-v7a`, and `universal` APKs using JDK 17, Gradle 8.13, AGP 8.13.2, Kotlin 2.2.21, and Android SDK 36.
4. Uploads downloadable APK artifacts (`UniqueRoute-arm64-v8a-debug`, `UniqueRoute-universal-debug`, `UniqueRoute-all-debug-apks`).
