# Gapp — Atomic Implementation Tasks

## Phase 1: Gradle & AndroidManifest Foundation
- [x] T01: Scaffold Gradle 8.11.1 Project, Version Catalog, Hilt App & Base Manifest
  - `Files:` `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, `gradlew`, `gradlew.bat`, `gradle/wrapper/gradle-wrapper.properties`, `gradle/wrapper/gradle-wrapper.jar`, `app/build.gradle.kts`, `app/proguard-rules.pro`, `app/src/main/AndroidManifest.xml`, `app/src/main/res/values/strings.xml`, `app/src/main/kotlin/com/gapp/proxy/GappApp.kt`, `app/src/main/kotlin/com/gapp/proxy/MainActivity.kt`
  - `Spec:`
    - Generate Gradle `8.11.1` wrapper and declare all pinned library/plugin versions from `SPEC.md` in `gradle/libs.versions.toml` (`minSdk = 26`, `targetSdk = 35`, `compileSdk = 35`, JVM `17`, `testOptions.unitTests.isIncludeAndroidResources = true` for Robolectric).
    - Implement conditional `file("libs/libXray.aar").exists()` vs `src/xrayStub/kotlin` source-set rule in `app/build.gradle.kts` per `ARCH.md §2`, plus ProGuard keep rules for `libXray.**` and `@Serializable` models.
    - Configure `AndroidManifest.xml` with all permissions, `GappApp`, `MainActivity` (`vless`/`vmess`/`trojan`/`ss` `ACTION_VIEW` intent-filters), and `tools:node="remove"` on `androidx.work.WorkManagerInitializer` per `ARCH.md §2` and `RULES.md`.
    - Implement `@HiltAndroidApp class GappApp : Application(), Configuration.Provider` injecting `HiltWorkerFactory`, and `@AndroidEntryPoint class MainActivity : ComponentActivity()`.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `none`

## Phase 2: libXray, Socket Protection & Asset/Log Wiring
- [x] T02: Implement libXray Compile Shim, Native Bridge, Socket Protector, GeoAssetManager & LogRingBuffer
  - `Files:` `scripts/fetch-or-build-libxray.sh`, `app/src/main/assets/geo/geoip.dat`, `app/src/main/assets/geo/geosite.dat`, `app/src/xrayStub/kotlin/libXray/LibXrayStub.kt`, `app/src/main/kotlin/com/gapp/proxy/core/xray/LibXrayBridge.kt`, `app/src/main/kotlin/com/gapp/proxy/core/xray/GeoAssetManager.kt`, `app/src/main/kotlin/com/gapp/proxy/core/xray/LogRingBuffer.kt`, `app/src/main/kotlin/com/gapp/proxy/di/NetworkModule.kt`, `app/src/main/kotlin/com/gapp/proxy/di/XrayModule.kt`, `app/src/main/kotlin/com/gapp/proxy/GappApp.kt`, `app/src/test/kotlin/com/gapp/proxy/core/xray/LibXrayBridgeTest.kt`
  - `Spec:`
    - Implement `package libXray` compile shim in `LibXrayStub.kt` matching exact `Long`-typed gomobile signatures in `ARCH.md §6`, and create executable `scripts/fetch-or-build-libxray.sh` (`LIBXRAY_ANDROID_API=26 python3 build/main.py android` -> `app/libs/libXray.aar`) plus non-empty seed `geoip.dat`/`geosite.dat` assets.
    - Implement `DelegatingDialerController` and `LibXrayBridgeImpl : XrayNativeBridge` per `ARCH.md §6–§7` using API v3 JSON `LibXray.invoke`, registering dialer/listener controllers once per process (`AtomicBoolean`), calling `LibXray.setDNS(controller, "$directDnsIp:53")` before `runXray` and `LibXray.resetDNS()` after `stopXray`.
    - Implement `GeoAssetManager` (atomic temp-file download + first-run asset copy to `<filesDir>/geo`, wired in `GappApp.onCreate` background scope) and thread-safe 500-line `LogRingBuffer`, bound as singletons in `NetworkModule` (`OkHttpClient`) and `XrayModule`.
    - Write unit tests in `LibXrayBridgeTest.kt` covering API v3 request/response JSON serialization, `DelegatingDialerController.protectFd(Long)` delegation/fail-closed behavior, and `LogRingBuffer` ring eviction.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.core.xray.LibXrayBridgeTest" && ./gradlew assembleDebug`
  - `Depends:` `T01`

## Phase 3: Domain Models, URI-to-JSON Parsers & Xray Config Builder
- [x] T03: Define Serializable Domain Models for Protocols, Nodes, Subscriptions, Routing, Settings, VPN State & Backup
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/core/model/Protocol.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/NodeConfig.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/SubscriptionInfo.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/RoutingModels.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/NetworkSettings.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/VpnState.kt`, `app/src/main/kotlin/com/gapp/proxy/core/model/BackupPayload.kt`
  - `Spec:`
    - Implement all enums, `@Serializable` data classes, and `VpnState` sealed interface verbatim from `ARCH.md §3` with exact field names and default values.
    - Add pure validation helpers on `NodeConfig` enforcing port `1..65535`, non-blank `address`, and Xray v26 transport/security rules from `RULES.md`.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T01`

- [x] T04: Implement VLESS & Trojan URI Parsers with REALITY, XTLS-Vision, WS, gRPC & XHTTP Unit Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/core/parser/VlessUriParser.kt`, `app/src/main/kotlin/com/gapp/proxy/core/parser/TrojanUriParser.kt`, `app/src/test/kotlin/com/gapp/proxy/core/parser/VlessTrojanParserTest.kt`
  - `Spec:`
    - Define `ProtocolUriParser` contract (`canParse`, `parse`) and implement `VlessUriParser` and `TrojanUriParser` per `ARCH.md §6–§7`.
    - Enforce all edge cases in `RULES.md`: `[IPv6]:port`, URL-decoded `#remark`/password/`path`/`serviceName`/`spx`/`extra`, `splithttp` -> `XHTTP`, default `fingerprint = "chrome"` and `spiderX = "/"` on REALITY, even-length hex `shortId` (`0..16`), `pcs`/`vcn` mapping (ignoring `allowInsecure`), REALITY restricted to `RAW`/`GRPC`/`XHTTP`, and `xtls-rprx-vision` restricted to `VLESS` + `RAW` + `TLS`/`REALITY`.
    - Write comprehensive JUnit tests in `VlessTrojanParserTest.kt` covering valid VLESS (Vision+REALITY, WS+TLS, gRPC+REALITY, XHTTP+extra JSON, IPv6) and Trojan URIs plus rejection of malformed `shortId`, invalid `flow`, and REALITY+WS.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.core.parser.VlessTrojanParserTest"`
  - `Depends:` `T03`

- [x] T05: Implement VMess, Shadowsocks, Subscription Header/Payload Parsers & Unified ShareUriParser
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/core/parser/VmessUriParser.kt`, `app/src/main/kotlin/com/gapp/proxy/core/parser/ShadowsocksUriParser.kt`, `app/src/main/kotlin/com/gapp/proxy/core/parser/SubscriptionHeaderParser.kt`, `app/src/main/kotlin/com/gapp/proxy/core/parser/UriParser.kt`, `app/src/main/kotlin/com/gapp/proxy/di/XrayModule.kt`, `app/src/test/kotlin/com/gapp/proxy/core/parser/VmessSsSubscriptionParserTest.kt`
  - `Spec:`
    - Implement `VmessUriParser` (v2rayN Base64 JSON with String/Int `port`, plus URL-format fallback) and `ShadowsocksUriParser` (SIP002 Base64 userinfo, plain/URL-encoded `2022-blake3-*` userinfo splitting only on the first `:`, and legacy full Base64) per `ARCH.md §7`.
    - Implement `SubscriptionHeaderParser.parse` (`subscription-userinfo`, `profile-title` incl. `base64:`, `profile-update-interval` clamped `1..168`) and `ShareUriParser : UriParser` (auto-decoding padded, unpadded, line-wrapped, and URL-safe Base64 subscription bodies into `List<ParsedShareNode>`), binding `UriParser` in `XrayModule`.
    - Write JUnit tests in `VmessSsSubscriptionParserTest.kt` covering VMess JSON/URL variants, all 3 Shadowsocks formats incl. `2022-blake3-aes-256-gcm` colon-separated keys, mixed Base64 subscription payloads, and HTTP header parsing.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.core.parser.*"`
  - `Depends:` `T02`, `T04`

- [x] T06: Implement Xray-core v26 JSON Config Builder & Schema Unit Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/core/xray/XrayConfigBuilder.kt`, `app/src/test/kotlin/com/gapp/proxy/core/xray/XrayConfigBuilderTest.kt`
  - `Spec:`
    - Implement `XrayConfigBuilder` (`buildVpnConfig`, `buildPingConfig`, `allocateFreeLoopbackPort`) generating valid Xray-core v26 JSON strictly matching `ARCH.md §7`.
    - Emit flat outbound `"settings"` for `vless`/`vmess`/`trojan`/`shadowsocks` (never `vnext`/`servers`), omit `"allowInsecure"`, omit `autoOutboundsInterface`/`autoSystemRoutingTable` on `"tun-in"`, inject root `"env"` (`xray.tun.fd`, `xray.location.asset`, `libxray.conntrack`), configure `"metrics"`, `"dns"`/`"fakedns"` (with proxy-domain direct DNS bootstrap rule), `"finalmask.tcp"` fragment, and ordered `"routing.rules"` for all 3 `RoutingPreset` modes + `CustomRule` priorities.
    - Write unit tests in `XrayConfigBuilderTest.kt` parsing generated JSON with `kotlinx.serialization.json.Json.parseToJsonElement` to assert flat outbound settings, DNS/FakeDNS/IPv6 flags, fragment `finalmask`, custom rule ordering, and absence of forbidden keys (`vnext`, `servers`, `allowInsecure`, `autoOutboundsInterface`).
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.core.xray.XrayConfigBuilderTest"`
  - `Depends:` `T02`, `T03`

## Phase 4: Room Database, DataStore & Subscription Repository
- [x] T07: Implement Room Database, Entities, TypeConverters, DAOs & Robolectric DAO Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/data/local/db/Entities.kt`, `app/src/main/kotlin/com/gapp/proxy/data/local/db/Converters.kt`, `app/src/main/kotlin/com/gapp/proxy/data/local/db/Daos.kt`, `app/src/main/kotlin/com/gapp/proxy/data/local/db/GappDatabase.kt`, `app/src/main/kotlin/com/gapp/proxy/di/DatabaseModule.kt`, `app/src/test/kotlin/com/gapp/proxy/data/local/db/GappDatabaseTest.kt`
  - `Spec:`
    - Implement `SubscriptionEntity`, `NodeEntity` (FK `CASCADE` on `subscriptionId`), `CustomRuleEntity`, enum `RoomTypeConverters`, `SubscriptionDao`, `NodeDao` (with `@Transaction` default body on `replaceSubscriptionNodes` calling `deleteBySubscription` then `insertAll`), `CustomRuleDao`, and `GappDatabase` per `ARCH.md §4`.
    - Provide singleton `GappDatabase` and all 3 DAOs in `DatabaseModule.kt`.
    - Write Robolectric in-memory Room tests in `GappDatabaseTest.kt` verifying FK cascade deletion of nodes on subscription delete, transactional `replaceSubscriptionNodes`, latency updates, and custom rule priority ordering.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.data.local.db.GappDatabaseTest"`
  - `Depends:` `T03`

- [x] T08: Implement SettingsDataStore, NodeRepository & RoutingRepository
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/data/local/prefs/SettingsDataStore.kt`, `app/src/main/kotlin/com/gapp/proxy/data/repository/NodeRepository.kt`, `app/src/main/kotlin/com/gapp/proxy/data/repository/RoutingRepository.kt`, `app/src/main/kotlin/com/gapp/proxy/di/RepositoryModule.kt`, `app/src/test/kotlin/com/gapp/proxy/data/local/prefs/SettingsDataStoreTest.kt`
  - `Spec:`
    - Implement `PrefKeys` and `SettingsDataStore : SettingsStore` backed by `PreferenceDataStoreFactory` (`"gapp_settings"`) with all 18 keys and defaults from `ARCH.md §5`.
    - Implement `NodeRepositoryImpl` (URI batch import via `UriParser`, JSON config serialization, deletion, and `sortNodesByLatency` placing positive latencies ascending before untested `null` and failed `-1` nodes) and `RoutingRepositoryImpl` (custom rule CRUD + `PackageManager` installed app query excluding self package).
    - Bind `SettingsStore`, `NodeRepository`, and `RoutingRepository` in `RepositoryModule.kt`, and test default emissions, atomic updates, and `replaceAll` in `SettingsDataStoreTest.kt`.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.data.local.prefs.SettingsDataStoreTest"`
  - `Depends:` `T05`, `T07`

- [x] T09: Implement OkHttp SubscriptionRepository with Header Metadata & MockWebServer Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/data/repository/SubscriptionRepository.kt`, `app/src/main/kotlin/com/gapp/proxy/di/RepositoryModule.kt`, `app/src/test/kotlin/com/gapp/proxy/data/repository/SubscriptionRepositoryTest.kt`
  - `Spec:`
    - Implement `SubscriptionRepositoryImpl : SubscriptionRepository` per `ARCH.md §6`, sending `User-Agent` from `SubscriptionEntity`, parsing `SubscriptionHeaderParser` headers (`subscription-userinfo`, `profile-title`, `profile-update-interval`), decoding nodes with `UriParser.parseBatchOrSubscription`, and atomically updating `SubscriptionEntity` + `NodeDao.replaceSubscriptionNodes`.
    - Preserve selected node continuity when refreshing a subscription by matching `rawUri` (or `(protocol, address, port, remark)`) and updating `SettingsStore.setSelectedNodeId` if the active node's ID was regenerated.
    - Bind `SubscriptionRepository` in `RepositoryModule.kt` and write `SubscriptionRepositoryTest.kt` using `MockWebServer` + Robolectric Room verifying Base64 body import, HTTP header quota/title extraction, refresh node replacement, and HTTP failure handling.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.data.repository.SubscriptionRepositoryTest"`
  - `Depends:` `T08`

## Phase 5: VpnService Lifecycle, Split Tunneling, Handover & Real-Delay Ping
- [x] T10: Implement VpnNotificationHelper, NetworkHandoverMonitor & VpnController State Machine
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/service/VpnNotificationHelper.kt`, `app/src/main/kotlin/com/gapp/proxy/service/NetworkHandoverMonitor.kt`, `app/src/main/kotlin/com/gapp/proxy/service/VpnController.kt`, `app/src/main/kotlin/com/gapp/proxy/di/XrayModule.kt`
  - `Spec:`
    - Implement `VpnNotificationHelper` creating low-importance `IMPORTANCE_LOW` notification channel `"vpn_status"` (no sound/vibration) and persistent notification displaying active node remark, formatted `↑ uplink / ↓ downlink` speed, tap-to-open `MainActivity` `PendingIntent`, and `ACTION_STOP` Disconnect action button.
    - Implement `NetworkHandoverMonitor` using `ConnectivityManager.registerDefaultNetworkCallback` to detect active underlying network handle changes (Wi-Fi ↔ Cellular) and invoke a debounced callback.
    - Implement singleton `VpnControllerImpl : VpnController` per `ARCH.md §6` guarding all core lifecycle calls with a single `Mutex` on `Dispatchers.IO`: builds Xray JSON via `XrayConfigBuilder`, runs `XrayNativeBridge.startCore`/`stopCore`, handles `onDefaultNetworkChanged()` via `XrayNativeBridge.resetConnections()`, and executes `runProtectedBatchPing` (pausing/resuming `runXray` on the open `tunFd` when connected); bind `VpnController` in `XrayModule`.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T06`, `T08`

- [x] T11: Implement Foreground GappVpnService, Boot/Always-On Receiver & Split-Tunnel Unit Tests
  - `Files:` `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/com/gapp/proxy/service/GappVpnService.kt`, `app/src/main/kotlin/com/gapp/proxy/service/BootAlwaysOnReceiver.kt`, `app/src/test/kotlin/com/gapp/proxy/service/VpnSplitTunnelConfigTest.kt`
  - `Spec:`
    - Register `GappVpnService` (`BIND_VPN_SERVICE`, `foregroundServiceType="specialUse"`, subtype `"vpn"`) and `BootAlwaysOnReceiver` in `AndroidManifest.xml` per `ARCH.md §2` and `RULES.md`.
    - Implement `GappVpnService : VpnService()` calling `ServiceCompat.startForeground(..., ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)` immediately in `onStartCommand`, configuring `VpnService.Builder` (`setMtu`, IPv4 `10.10.14.1/24` + `0.0.0.0/0` + DNS `10.10.14.2`, optional IPv6 `fd00::1/64` + `::/0` when `ipv6Enabled`, `setMetered(false)`, and extracted testable helper applying `SplitTunnelMode` self-exclusion rules from `RULES.md`), passing `tunPfd.fd` + `{ fd -> protect(fd) }` to `VpnController.startCoreSession`, and closing `tunPfd` only *after* `stopCoreSession()` completes (including `onRevoke()` and Always-on starts where `intent?.action == null`).
    - Run 1 Hz coroutine loop inside `GappVpnService` polling `http://127.0.0.1:$metricsPort/debug/vars` to compute `TrafficSnapshot` (`stats.outbound.proxy` uplink/downlink byte deltas) and update the foreground notification, plus an IO coroutine tailing `<cacheDir>/xray.log` into `LogRingBuffer` and registering `NetworkHandoverMonitor`.
    - Write unit tests in `VpnSplitTunnelConfigTest.kt` verifying `ALL`, `DENYLIST`, and `ALLOWLIST` package application rules (confirming self-package exclusion and zero mixing of allowed/disallowed calls) and `/debug/vars` metrics JSON byte-delta parsing.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.service.VpnSplitTunnelConfigTest" && ./gradlew assembleDebug`
  - `Depends:` `T10`

- [x] T12: Implement Real-Delay HTTP 204 & Batch PingRepository with Unit Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/data/repository/PingRepository.kt`, `app/src/main/kotlin/com/gapp/proxy/di/RepositoryModule.kt`, `app/src/test/kotlin/com/gapp/proxy/data/repository/PingRepositoryTest.kt`
  - `Spec:`
    - Implement `PingRepositoryImpl : PingRepository` per `ARCH.md §6`: `pingActiveTunnel` uses an `OkHttpClient` configured with `java.net.Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", mixedPort))` to time an HTTP `GET` expecting `200..204` against `pingUrl`; `pingSingleNode` routes via `pingActiveTunnel` if the node is currently connected, else runs `VpnController.runProtectedBatchPing` for that single node and persists latency via `NodeDao.updateLatency` (`-1` on failure).
    - Implement `pingAllNodes(subscriptionId)` building minimal `XrayConfigBuilder.buildPingConfig` payloads for target nodes, executing `VpnController.runProtectedBatchPing`, persisting all `latencyMs` results to `NodeDao`, and binding `PingRepository` in `RepositoryModule.kt`.
    - Write `PingRepositoryTest.kt` verifying HTTP 204 latency measurement against `MockWebServer`, timeout/error `-1` mapping, and `NodeDao` persistence.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.data.repository.PingRepositoryTest"`
  - `Depends:` `T11`

## Phase 6: Jetpack Compose Material 3 UI Screens
- [x] T13: Implement Material 3 Theme, Navigation Routes & Home Screen with ViewModel Tests
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/ui/theme/Color.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/theme/Type.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/theme/Theme.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/navigation/Routes.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/home/HomeViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/home/HomeScreen.kt`, `app/src/test/kotlin/com/gapp/proxy/ui/home/HomeViewModelTest.kt`
  - `Spec:`
    - Implement dynamic/dark/light Material 3 `GappTheme` and `@Serializable sealed interface Route` per `ARCH.md §6`.
    - Implement `@HiltViewModel class HomeViewModel` combining `VpnController.vpnState`, `VpnController.trafficFlow`, `NodeRepository.observeNodes`, `SubscriptionRepository.observeSubscriptions`, and `SettingsStore.settingsFlow`, exposing actions for connect/disconnect toggle, node selection (triggering `VpnController.reloadIfConnected`), clipboard URI/subscription import, active-tunnel HTTP 204 ping, batch ping all, sort by latency, and node deletion.
    - Build `HomeScreen` featuring connection status hero card (state badge, live ↑/↓ speed, total traffic, active-ping chip, large connect FAB/button), subscription filter chips, lazy node cards (protocol badge, remark, host:port, color-coded latency badge, QR share dialog using ZXing `QRCodeWriter`, delete swipe/menu), and top-bar actions (Clipboard Import, QR Scan nav callback, Batch Ping, Sort by Delay); test state flows & actions in `HomeViewModelTest.kt` with Turbine.
  - `Verify:` `./gradlew testDebugUnitTest --tests "com.gapp.proxy.ui.home.HomeViewModelTest" && ./gradlew assembleDebug`
  - `Depends:` `T09`, `T12`

- [x] T14: Implement Subscriptions Screen & CameraX + ZXing QR Scanner Screen
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/ui/subscriptions/SubscriptionsViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/subscriptions/SubscriptionsScreen.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/scanner/ZxingQrAnalyzer.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/scanner/QrScannerScreen.kt`
  - `Spec:`
    - Implement `SubscriptionsViewModel` & `SubscriptionsScreen` listing all `SubscriptionEntity` items with quota progress bar (`(uploadBytes + downloadBytes) / totalBytes`), expiry date, last-updated timestamp, manual refresh button, delete action, refresh-all button, and an "Add Subscription" dialog (name, URL, auto-update toggle, interval hours).
    - Implement `ZxingQrAnalyzer : ImageAnalysis.Analyzer` decoding `ImageProxy` YUV_420_888 plane `0` via ZXing `PlanarYUVLuminanceSource` + `HybridBinarizer` + `MultiFormatReader` (`BarcodeFormat.QR_CODE`), closing `ImageProxy` in `finally` on every frame.
    - Implement `QrScannerScreen` handling `Manifest.permission.CAMERA` runtime request, binding CameraX `Preview` + `ImageAnalysis` (`STRATEGY_KEEP_ONLY_LATEST`) to `LocalLifecycleOwner`, and routing scanned `http(s)://` URLs to `SubscriptionRepository.addAndRefresh` or proxy share URIs to `NodeRepository.importUris`.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T13`

- [x] T15: Implement Routing Presets, Custom Rules & Per-App Split-Tunnel Picker Screens
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/ui/routing/RoutingViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/routing/RoutingScreen.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/routing/AppPickerScreen.kt`
  - `Spec:`
    - Implement `RoutingViewModel` managing `RoutingPreset` (`ALL_PROXY`, `BYPASS_LAN_AND_COUNTRY`, `ADBLOCK`), `bypassCountryCode` input, `SplitTunnelMode` (`ALL`, `ALLOWLIST`, `DENYLIST`), `CustomRule` add/edit/toggle/reorder/delete, and installed-app search/selection, invoking `VpnController.reloadIfConnected()` when active routing changes.
    - Build `RoutingScreen` with preset segmented selector, bypass country code field, split-tunnel mode card linking to `AppPickerScreen`, and prioritized custom rules list + add-rule modal (`RuleMatchType`, value validation, `RuleOutbound`, priority).
    - Build `AppPickerScreen` with search bar, "Show System Apps" filter toggle, selected apps pinned at top, and per-package checkboxes persisting to `SettingsStore` (`SPLIT_TUNNEL_PACKAGES`).
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T13`

- [x] T16: Implement Network/DNS/Geo Settings Screen, Live Xray Log Viewer & Root Navigation Host
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/ui/settings/SettingsViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/settings/SettingsScreen.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/logs/LogsViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/logs/LogsScreen.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/navigation/GappNavHost.kt`, `app/src/main/kotlin/com/gapp/proxy/MainActivity.kt`
  - `Spec:`
    - Implement `SettingsViewModel` & `SettingsScreen` exposing controls for `DnsMode` (`DOH`, `UDP`, `FAKEDNS`), `remoteDns`, `directDns`, `ipv6Enabled`, `sniffingEnabled`, TLS `fragmentEnabled` (`packets`, `length`, `interval`), `vpnMtu`, `mixedInboundPort`, `pingUrl`, `autoRefreshSubs`, Xray core version display, and `GeoAssetManager.updateGeoFiles` manual update button (defaulting to official `Loyalsoldier/v2ray-rules-dat` URLs).
    - Implement `LogsViewModel` & `LogsScreen` streaming `LogRingBuffer.linesFlow` with keyword filter, auto-scroll toggle, copy-to-clipboard action, and clear button.
    - Implement `GappNavHost` with Material 3 `NavigationBar` (`Home`, `Subscriptions`, `Routing`, `Settings`) + nested `QrScanner`, `AppPicker`, and `Logs` destinations, and wire `MainActivity` with `VpnService.prepare` `ActivityResultContracts.StartActivityForResult` permission flow, Android 13+ `POST_NOTIFICATIONS` prompt, and `ACTION_VIEW` deep-link URI import.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T14`, `T15`

## Phase 7: Quick Settings Tile, WorkManager Auto-Refresh & Full Backup
- [x] T17: Implement Quick Settings GappTileService & WorkManager Subscription Auto-Refresh
  - `Files:` `app/src/main/AndroidManifest.xml`, `app/src/main/kotlin/com/gapp/proxy/service/GappTileService.kt`, `app/src/main/kotlin/com/gapp/proxy/worker/SubscriptionRefreshWorker.kt`, `app/src/main/kotlin/com/gapp/proxy/worker/SubscriptionWorkScheduler.kt`, `app/src/main/kotlin/com/gapp/proxy/GappApp.kt`
  - `Spec:`
    - Register `GappTileService` (`BIND_QUICK_SETTINGS_TILE`, `QS_TILE`) in `AndroidManifest.xml` per `ARCH.md §2` and implement `GappTileService : TileService()` observing `VpnController.vpnState` between `onStartListening`/`onStopListening` to update `Tile.STATE_ACTIVE`/`STATE_INACTIVE`/`STATE_UNAVAILABLE`, subtitle node remark, and `onClick` (launching `MainActivity` if `VpnService.prepare(this) != null` or no node is selected, else calling `VpnController.toggle()`).
    - Implement `@HiltWorker class SubscriptionRefreshWorker : CoroutineWorker` invoking `SubscriptionRepository.refreshAllAutoEnabled()` when `SettingsStore.getSnapshot().autoRefreshSubs` is enabled, returning `Result.retry()` on transient IO errors and `Result.success()` otherwise.
    - Implement `SubscriptionWorkScheduler` scheduling `ExistingPeriodicWorkPolicy.UPDATE` with `NetworkType.CONNECTED` constraint using the minimum `updateIntervalHours` across auto-enabled subscriptions (minimum 1 hour), and invoke scheduling on startup in `GappApp` and when auto-refresh settings change.
  - `Verify:` `./gradlew assembleDebug --stacktrace`
  - `Depends:` `T16`

- [x] T18: Implement Full JSON BackupRepository, SAF Export/Import Wiring & Final Quality Gate
  - `Files:` `app/src/main/kotlin/com/gapp/proxy/data/repository/BackupRepository.kt`, `app/src/main/kotlin/com/gapp/proxy/di/RepositoryModule.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/settings/SettingsViewModel.kt`, `app/src/main/kotlin/com/gapp/proxy/ui/settings/SettingsScreen.kt`, `app/src/test/kotlin/com/gapp/proxy/data/repository/BackupRepositoryTest.kt`
  - `Spec:`
    - Implement `BackupRepositoryImpl : BackupRepository` per `ARCH.md §3 & §6` exporting pretty-printed `BackupPayload` JSON (`AppSettings`, `SubscriptionEntity` list, standalone `NodeEntity` list, `CustomRuleEntity` list) and restoring atomically inside `GappDatabase.withTransaction` + `SettingsStore.replaceAll` (disconnecting active VPN prior to restore and re-scheduling WorkManager afterward), bound in `RepositoryModule.kt`.
    - Wire Storage Access Framework (`ActivityResultContracts.CreateDocument("application/json")` and `ActivityResultContracts.OpenDocument()`) in `SettingsScreen` + `SettingsViewModel` with snackbar success/error feedback.
    - Write round-trip serialization & database restoration tests in `BackupRepositoryTest.kt`, then run the full unit test suite, debug APK build, and Android Lint check.
  - `Verify:` `./gradlew testDebugUnitTest assembleDebug lintDebug --stacktrace`
  - `Depends:` `T17`
