# Gapp — Execution Rules for Coding AI

## Workflow & Code Hygiene
- State Loop: Read `docs/STATE.md`, execute ONLY `Current task` in `docs/TASKS.md`, run its `Verify` command, and update `docs/TASKS.md` (`[x]`) + `docs/STATE.md` ONLY after `Verify` exits `0`.
- Zero Stubs: Never emit `TODO`, `FIXME`, `NotImplementedError`, empty method bodies, or dummy return values; only `app/src/xrayStub/` (defined in `T02` for native-less builds) may stub JNI calls.
- Strict Scope: Modify/create ONLY paths listed in the active task's `Files:` (plus `docs/TASKS.md` and `docs/STATE.md`); perform zero unrequested refactors and add zero dependencies outside `docs/SPEC.md`.
- Contract Fidelity: Match every package path, class/interface name, method signature, Room column, DataStore key, and JSON field in `docs/ARCH.md` verbatim.

## Exact Build & Test Commands
- Run all unit tests: `./gradlew testDebugUnitTest --stacktrace`
- Run targeted test class: `./gradlew testDebugUnitTest --tests "com.gapp.proxy.<ClassPattern>"`
- Build debug APK: `./gradlew assembleDebug --stacktrace`
- Run Android Lint: `./gradlew lintDebug`

## High-Risk Android & Xray-core v26 Pitfalls
- Socket Loop (`protect()`): Register process-singleton `DelegatingDialerController` with `LibXray.registerDialerController` and `LibXray.registerListenerController` **once per process** before first `runXray`; attach `VpnService.protect(fd.toInt())` and call `LibXray.setDNS(controller, "<directDnsIp>:53")` before `runXray`, and call `LibXray.resetDNS()` after `stopXray`.
- Gomobile Integer Mapping: `gomobile bind` maps Go `int` to Kotlin `Long`; `DialerController.protectFd(fd: Long): Boolean` and `ProcessFinder.findProcessByConnection(..., srcPort: Long, ..., destPort: Long): Long` MUST use `Long` parameters and cast `fd.toInt()` for `VpnService.protect(Int)`.
- Android TUN Inbound Restrictions: NEVER set `"autoOutboundsInterface"` or `"autoSystemRoutingTable"` in `"protocol": "tun"` settings (Android `tun_android.go` errors out on `"auto"`); Xray duplicates `xray.tun.fd` (`F_DUPFD_CLOEXEC`), so `GappVpnService` owns and closes `ParcelFileDescriptor` *after* `stopXray()`.
- Split-Tunnel Self-Exclusion: On `VpnService.Builder`, `ALL` and `DENYLIST` modes MUST call `addDisallowedApplication(packageName)`; `ALLOWLIST` mode MUST omit `packageName` and NEVER mix `addAllowedApplication` with `addDisallowedApplication` (throws `IllegalArgumentException`).
- Android 14/15 FGS (`targetSdk = 35`): Request `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, and `POST_NOTIFICATIONS`; declare `android:permission="android.permission.BIND_VPN_SERVICE"` and `android:foregroundServiceType="specialUse"` with `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="vpn" />`; invoke `ServiceCompat.startForeground(..., ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` within 5s.
- Hilt WorkManager Init: `GappApp` implements `Configuration.Provider` with `HiltWorkerFactory`; `AndroidManifest.xml` MUST remove default `androidx.work.WorkManagerInitializer` inside `androidx.startup.InitializationProvider` using `tools:node="remove"` or `@HiltWorker` crashes on startup.
- VpnService Concurrency: Guard all `start`/`stop`/`reload`/`resetConnections`/`pingBatch` operations with a single `kotlinx.coroutines.sync.Mutex` on `Dispatchers.IO`; `libXray` rejects `pingBatch` while `runXray` is active in the same process.
- Xray v26 Removed Legacy Fields: Outbound `"settings"` for `vless`/`vmess`/`trojan`/`shadowsocks` MUST use flat fields (`address`, `port`, `id`/`password`/`method`), NEVER legacy `vnext` or `servers`; NEVER emit `"allowInsecure": true` (removed in v26 — map `pcs` → `pinnedPeerCertSha256`, `vcn` → `verifyPeerCertByName`); put `host` directly in `wsSettings.host` and TLS fragmentation in `streamSettings.finalmask.tcp`.
- REALITY & XHTTP URI Edge Cases: REALITY permits only `raw`/`grpc`/`xhttp` transports, requires non-empty `fingerprint` (default `"chrome"`), `spiderX` starting with `"/"`, and even-length hex `shortId` (`0..16` chars); `flow="xtls-rprx-vision"` is valid ONLY for `vless` + `raw` + `tls`/`reality`; normalize `splithttp` → `xhttp`, parse URL-decoded `extra` JSON object, handle `[IPv6]:port`, URL-decode `#remark` & credentials, and accept padded/unpadded/URL-safe Base64.
