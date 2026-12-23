# Gapp

Gapp is an Android VPN client powered by Xray-core and libXray.

## Features
- VLESS, VMess, Trojan, and Shadowsocks
- Import nodes and subscriptions from links, clipboard, and QR codes
- Per-app split tunneling and custom routing rules
- DNS and IPv6 settings
- Connection statistics, latency tests, and logs
- Quick Settings tile for connecting and disconnecting
- JSON backup and restore

## Requirements
- Android 8.0 (API 26) or newer

## Build
A functional VPN build requires the native `libXray.aar`.

Run `scripts/fetch-or-build-libxray.sh` to build libXray and prepare the geo data, then:

```bash
./gradlew assembleDebug
Without libXray.aar, Gradle uses a compile-only stub; that APK can’t run a real VPN tunnel.
License
Not specified yet.
