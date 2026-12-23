# Gapp — MVP Product & Technical Specification

## Stack & Pinned Versions
- App Identity: `applicationId = "com.gapp.proxy"`, single `:app` module, `minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, JVM `17`.
- Build Toolchain: Gradle `8.11.1`, AGP `8.7.3`, Kotlin `2.0.21`, KSP `2.0.21-1.0.28`, Kotlin Serialization `1.7.3`, Coroutines `1.9.0`.
- UI & Navigation: Compose BOM `2024.11.00` (Material 3, `material-icons-extended`), `activity-compose:1.9.3`, `lifecycle-runtime-compose:2.8.7`, `lifecycle-viewmodel-compose:2.8.7`, `navigation-compose:2.8.4`.
- DI & Persistence: Hilt `2.52` (`hilt-navigation-compose:1.2.0`, `hilt-work:1.2.0`), Room `2.6.1`, DataStore Preferences `1.1.1`.
- Networking, Background & QR: OkHttp `4.12.0`, WorkManager `2.10.0`, CameraX `1.4.0` (16 KB ELF page-aligned) + ZXing Core `3.5.3` (F-Droid-clean QR scan & generation, zero Google Play Services).
- Unit Testing: JUnit `4.13.2`, `kotlinx-coroutines-test:1.9.0`, Turbine `1.2.0`, Robolectric `4.14.1`, `androidx.test:core-ktx:1.6.1`, `room-testing:2.6.1`, OkHttp `mockwebserver:4.12.0`.

## Key Technical Decisions
- Single Native Engine (`libXray.aar`): Uses `XTLS/libXray` (`v26.11+`, gomobile Java package `libXray`, API v3 JSON `LibXray.invoke(requestJson)`).
- Built-in Xray TUN (No External `tun2socks`): Go prohibits loading two Go runtimes in one OS process; Xray-core v26's built-in `"protocol": "tun"` user-space TCP/IP stack consumes `VpnService.Builder.establish().fd` via root config `"env": {"xray.tun.fd": "<fd>", "xray.location.asset": "<filesDir>/geo", "libxray.conntrack": "true"}`.
- Offline/CI Compile Seam: `app/build.gradle.kts` links `files("libs/libXray.aar")` when present and otherwise compiles `app/src/xrayStub/kotlin` (matching `package libXray` gomobile signatures) so `./gradlew assembleDebug testDebugUnitTest` always compiles cleanly without prebuilt native binaries.
- Single-Process Architecture: `GappVpnService` runs in the main process to share Room, DataStore, `VpnController` `StateFlow`, `LogRingBuffer`, and direct in-process `VpnService.protect(fd)` callbacks without IPC/FD-passing fragility.
- Socket Loop & DNS Loop Prevention: Process-singleton `DelegatingDialerController` registered once before first `runXray` delegates `protectFd(fd: Long)` to active `GappVpnService.protect(fd.toInt())`; `LibXray.setDNS(controller, "<directDnsIp>:53")` protects Go's bootstrap resolver.
- Seamless Handover: `ConnectivityManager.NetworkCallback` detects default network transitions (Wi-Fi ↔ Cellular) and invokes `libXray` `resetConnections` (`SO_LINGER 0`) without tearing down the TUN `ParcelFileDescriptor`.
- Live Stats & Logs: Xray `"metrics": {"listen": "127.0.0.1:<freePort>"}` is polled at 1 Hz via `GET /debug/vars` for rx/tx byte deltas; Xray `"log"` writes to `<cacheDir>/xray.log` tailed into a 500-line `LogRingBuffer`.
- Real-Delay Ping: Active-tunnel ping sends HTTP `GET` to `generate_204` through Xray's local `127.0.0.1:10808` SOCKS5 inbound via OkHttp; batch ping invokes `libXray` `pingBatch` (briefly pausing/resuming `runXray` on the still-open TUN fd if VPN is connected).

## MVP Scope Boundaries
- Outbound Protocols: URI import & Xray v26 flat-settings JSON generation for `vless://` (RAW/TCP, XTLS-Vision, TLS, REALITY, WS, gRPC, XHTTP), `vmess://` (Base64 JSON & URL), `trojan://`, and `ss://` (SIP002, 2022-blake3 plain userinfo, legacy Base64).
- Subscriptions: Raw/Base64 payload decoding, clipboard & CameraX QR import, HTTP response header parsing (`subscription-userinfo`, `profile-title`, `profile-update-interval`), manual refresh & WorkManager periodic refresh.
- VPN Lifecycle: Android 8–15 foreground `GappVpnService` (`specialUse` FGS subtype `vpn`), live speed/node notification with Disconnect action, Always-on VPN / boot recovery, bundled + downloadable `geoip.dat` & `geosite.dat`.
- Routing & Network Controls: Per-app Split Tunneling (`ALL`, `ALLOWLIST`, `DENYLIST`), presets (`ALL_PROXY`, `BYPASS_LAN_AND_COUNTRY`, `ADBLOCK`), prioritized custom rules, DNS modes (`DOH`, `UDP`, `FAKEDNS`), IPv6 toggle, Sniffing toggle, TLS Hello Fragment (`finalmask.tcp`).
- Diagnostics & System UX: Single & batch HTTP 204 latency ping + sort by delay, live searchable log screen, Quick Settings `GappTileService`, SAF JSON backup export/import.

## Out of Scope (Non-MVP)
- Non-Xray or excluded protocols (`hysteria2://`, `tuic://`, WireGuard/MASQUE UI, SSH, Shadowsocks SIP003 external binary plugins).
- Multi-hop proxy chains (`dialerProxy` UI), load-balancer groups, server/inbound hosting, or raw free-form Xray JSON editor.
- Root transparent proxy (`iptables`/`nftables`/`TProxy`), home-screen Glance widgets, multi-device cloud sync, ads, analytics, or billing.
