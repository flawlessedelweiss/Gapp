# Gapp — System Architecture & Exact Contracts

## 1. Exact File & Package Tree
- Root & Build:
  - `settings.gradle.kts`, `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`
  - `app/build.gradle.kts`, `app/proguard-rules.pro`, `scripts/fetch-or-build-libxray.sh`
  - `app/src/main/AndroidManifest.xml`, `app/src/main/assets/geo/{geoip.dat,geosite.dat}`
- Native Compile Shim (`app/src/xrayStub/kotlin/libXray/` — included by `app/build.gradle.kts` ONLY when `app/libs/libXray.aar` is absent):
  - `LibXrayStub.kt`
- Application Source (`app/src/main/kotlin/com/gapp/proxy/`):
  - `GappApp.kt`
  - `MainActivity.kt`
  - `core/model/`: `Protocol.kt`, `NodeConfig.kt`, `SubscriptionInfo.kt`, `RoutingModels.kt`, `NetworkSettings.kt`, `VpnState.kt`, `BackupPayload.kt`
  - `core/parser/`: `UriParser.kt`, `VlessUriParser.kt`, `VmessUriParser.kt`, `TrojanUriParser.kt`, `ShadowsocksUriParser.kt`, `SubscriptionHeaderParser.kt`
  - `core/xray/`: `LibXrayBridge.kt`, `XrayConfigBuilder.kt`, `GeoAssetManager.kt`, `LogRingBuffer.kt`
  - `data/local/db/`: `Entities.kt`, `Converters.kt`, `Daos.kt`, `GappDatabase.kt`
  - `data/local/prefs/`: `SettingsDataStore.kt`
  - `data/repository/`: `NodeRepository.kt`, `SubscriptionRepository.kt`, `RoutingRepository.kt`, `PingRepository.kt`, `BackupRepository.kt`
  - `di/`: `DatabaseModule.kt`, `NetworkModule.kt`, `RepositoryModule.kt`, `XrayModule.kt`
  - `service/`: `GappVpnService.kt`, `VpnController.kt`, `VpnNotificationHelper.kt`, `NetworkHandoverMonitor.kt`, `GappTileService.kt`, `BootAlwaysOnReceiver.kt`
  - `worker/`: `SubscriptionRefreshWorker.kt`, `SubscriptionWorkScheduler.kt`
  - `ui/theme/`: `Color.kt`, `Type.kt`, `Theme.kt`
  - `ui/navigation/`: `Routes.kt`, `GappNavHost.kt`
  - `ui/home/`: `HomeViewModel.kt`, `HomeScreen.kt`
  - `ui/subscriptions/`: `SubscriptionsViewModel.kt`, `SubscriptionsScreen.kt`
  - `ui/scanner/`: `ZxingQrAnalyzer.kt`, `QrScannerScreen.kt`
  - `ui/routing/`: `RoutingViewModel.kt`, `RoutingScreen.kt`, `AppPickerScreen.kt`
  - `ui/settings/`: `SettingsViewModel.kt`, `SettingsScreen.kt`
  - `ui/logs/`: `LogsViewModel.kt`, `LogsScreen.kt`
- Unit Tests (`app/src/test/kotlin/com/gapp/proxy/`):
  - `core/xray/LibXrayBridgeTest.kt`, `core/xray/XrayConfigBuilderTest.kt`
  - `core/parser/VlessTrojanParserTest.kt`, `core/parser/VmessSsSubscriptionParserTest.kt`
  - `data/local/db/GappDatabaseTest.kt`, `data/local/prefs/SettingsDataStoreTest.kt`
  - `data/repository/SubscriptionRepositoryTest.kt`, `data/repository/PingRepositoryTest.kt`, `data/repository/BackupRepositoryTest.kt`
  - `service/VpnSplitTunnelConfigTest.kt`, `ui/home/HomeViewModelTest.kt`

## 2. AndroidManifest & Gradle Wiring Contracts
- Manifest Permissions:
  - `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, `CAMERA`, `QUERY_ALL_PACKAGES` (required for per-app split-tunnel picker).
- Manifest Components:
  - `GappApp`: `android:name=".GappApp"`, `android:allowBackup="false"`, `android:usesCleartextTraffic="true"` (for HTTP 204 endpoints & loopback `127.0.0.1` metrics).
  - `MainActivity`: `android:exported="true"`, `android:launchMode="singleTop"`, `ACTION_VIEW` intent-filters for schemes `vless`, `vmess`, `trojan`, `ss`.
  - `GappVpnService`: `android:exported="false"`, `android:permission="android.permission.BIND_VPN_SERVICE"`, `android:foregroundServiceType="specialUse"`, intent-filter `android.net.VpnService`, `<property android:name="android.app.PROPERTY_SPECIAL_USE_FGS_SUBTYPE" android:value="vpn" />`.
  - `GappTileService`: `android:exported="true"`, `android:permission="android.permission.BIND_QUICK_SETTINGS_TILE"`, intent-filter `android.service.quicksettings.action.QS_TILE`.
  - `BootAlwaysOnReceiver`: `android:exported="true"`, intent-filters `android.intent.action.BOOT_COMPLETED` and `android.intent.action.MY_PACKAGE_REPLACED`.
  - `androidx.startup.InitializationProvider`: remove `androidx.work.WorkManagerInitializer` with `tools:node="remove"`.
- Conditional `libXray.aar` Gradle Source Set (`app/build.gradle.kts`):
  - If `file("libs/libXray.aar").exists()` -> `dependencies { implementation(files("libs/libXray.aar")) }`.
  - Else -> `android.sourceSets.getByName("main").kotlin.srcDir("src/xrayStub/kotlin")`.

## 3. Domain Models (`com.gapp.proxy.core.model`)
- Enums & Node Configuration:
  ```kotlin
  package com.gapp.proxy.core.model

  import kotlinx.serialization.Serializable

  @Serializable enum class Protocol { VLESS, VMESS, TROJAN, SHADOWSOCKS }
  @Serializable enum class TransportType { RAW, WS, GRPC, XHTTP }
  @Serializable enum class SecurityType { NONE, TLS, REALITY }

  @Serializable
  data class NodeConfig(
      val protocol: Protocol,
      val remark: String,
      val address: String,
      val port: Int,
      val uuid: String = "",
      val password: String = "",
      val method: String = "",
      val flow: String = "",
      val vlessEncryption: String = "none",
      val vmessSecurity: String = "auto",
      val transport: TransportType = TransportType.RAW,
      val security: SecurityType = SecurityType.NONE,
      val sni: String = "",
      val fingerprint: String = "",
      val alpn: List<String> = emptyList(),
      val pinnedPeerCertSha256: String = "",
      val verifyPeerCertByName: String = "",
      val publicKey: String = "",
      val shortId: String = "",
      val spiderX: String = "/",
      val mldsa65Verify: String = "",
      val host: String = "",
      val path: String = "/",
      val headerType: String = "none",
      val serviceName: String = "",
      val grpcMultiMode: Boolean = false,
      val grpcAuthority: String = "",
      val xhttpMode: String = "auto",
      val xhttpExtraJson: String = ""
  )
  ```
- Subscriptions, Routing, Settings, VPN State & Backup:
  ```kotlin
  @Serializable
  data class SubscriptionHeaders(
      val profileTitle: String? = null,
      val uploadBytes: Long = 0L,
      val downloadBytes: Long = 0L,
      val totalBytes: Long = 0L,
      val expireEpochSec: Long? = null,
      val updateIntervalHours: Int = 24
  )

  @Serializable enum class RoutingPreset { ALL_PROXY, BYPASS_LAN_AND_COUNTRY, ADBLOCK }
  @Serializable enum class SplitTunnelMode { ALL, ALLOWLIST, DENYLIST }
  @Serializable enum class RuleMatchType { DOMAIN_SUFFIX, DOMAIN_FULL, DOMAIN_KEYWORD, GEOSITE, IP_CIDR, GEOIP }
  @Serializable enum class RuleOutbound { PROXY, DIRECT, BLOCK }
  @Serializable enum class DnsMode { DOH, UDP, FAKEDNS }

  @Serializable
  data class CustomRule(
      val id: Long = 0L,
      val name: String,
      val matchType: RuleMatchType,
      val value: String,
      val outbound: RuleOutbound,
      val enabled: Boolean = true,
      val priority: Int = 0
  )

  data class InstalledAppInfo(
      val packageName: String,
      val label: String,
      val uid: Int,
      val isSystemApp: Boolean
  )

  @Serializable
  data class AppSettings(
      val selectedNodeId: Long? = null,
      val routingPreset: RoutingPreset = RoutingPreset.BYPASS_LAN_AND_COUNTRY,
      val bypassCountryCode: String = "cn",
      val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.ALL,
      val splitTunnelPackages: Set<String> = emptySet(),
      val dnsMode: DnsMode = DnsMode.DOH,
      val remoteDns: String = "https://1.1.1.1/dns-query",
      val directDns: String = "8.8.8.8",
      val ipv6Enabled: Boolean = false,
      val sniffingEnabled: Boolean = true,
      val fragmentEnabled: Boolean = false,
      val fragmentPackets: String = "tlshello",
      val fragmentLength: String = "10-20",
      val fragmentInterval: String = "10-20",
      val pingUrl: String = "https://cp.cloudflare.com/generate_204",
      val autoRefreshSubs: Boolean = true,
      val vpnMtu: Int = 1500,
      val mixedInboundPort: Int = 10808
  )

  data class TrafficSnapshot(
      val uplinkBps: Long = 0L,
      val downlinkBps: Long = 0L,
      val totalUplinkBytes: Long = 0L,
      val totalDownlinkBytes: Long = 0L
  )

  sealed interface VpnState {
      data object Disconnected : VpnState
      data class Connecting(val nodeId: Long, val nodeRemark: String) : VpnState
      data class Connected(val nodeId: Long, val nodeRemark: String, val connectedAtEpochMs: Long) : VpnState
      data object Stopping : VpnState
      data class Error(val message: String) : VpnState
  }

  @Serializable
  data class BackupSubscription(
      val name: String,
      val url: String,
      val updateIntervalHours: Int,
      val autoUpdateEnabled: Boolean,
      val userAgent: String
  )

  @Serializable
  data class BackupNode(
      val subscriptionUrl: String? = null,
      val rawUri: String,
      val config: NodeConfig,
      val sortOrder: Int = 0
  )

  @Serializable
  data class BackupPayload(
      val schemaVersion: Int = 1,
      val exportedAtEpochMs: Long,
      val settings: AppSettings,
      val subscriptions: List<BackupSubscription>,
      val standaloneNodes: List<BackupNode>,
      val customRules: List<CustomRule>
  )
  ```

## 4. Room Entities, TypeConverters & DAOs (`com.gapp.proxy.data.local.db`)
- Entities (`GappDatabase`, version `1`, `exportSchema = false`, DB file `"gapp.db"`):
  ```kotlin
  package com.gapp.proxy.data.local.db

  import androidx.room.*
  import com.gapp.proxy.core.model.*
  import kotlinx.coroutines.flow.Flow

  @Entity(tableName = "subscriptions", indices = [Index(value = ["url"], unique = true)])
  data class SubscriptionEntity(
      @PrimaryKey(autoGenerate = true) val id: Long = 0L,
      val name: String,
      val url: String,
      val uploadBytes: Long = 0L,
      val downloadBytes: Long = 0L,
      val totalBytes: Long = 0L,
      val expireEpochSec: Long? = null,
      val updateIntervalHours: Int = 24,
      val autoUpdateEnabled: Boolean = true,
      val lastUpdatedEpochMs: Long = 0L,
      val userAgent: String = "Gapp/1.0 (Xray-core)"
  )

  @Entity(
      tableName = "nodes",
      foreignKeys = [
          ForeignKey(
              entity = SubscriptionEntity::class,
              parentColumns = ["id"],
              childColumns = ["subscriptionId"],
              onDelete = ForeignKey.CASCADE
          )
      ],
      indices = [Index("subscriptionId"), Index("latencyMs")]
  )
  data class NodeEntity(
      @PrimaryKey(autoGenerate = true) val id: Long = 0L,
      val subscriptionId: Long? = null,
      val remark: String,
      val protocol: Protocol,
      val address: String,
      val port: Int,
      val rawUri: String,
      val configJson: String,
      val latencyMs: Int? = null,
      val sortOrder: Int = 0,
      val updatedAtEpochMs: Long = 0L
  )

  @Entity(tableName = "custom_rules", indices = [Index("priority")])
  data class CustomRuleEntity(
      @PrimaryKey(autoGenerate = true) val id: Long = 0L,
      val name: String,
      val matchType: RuleMatchType,
      val value: String,
      val outbound: RuleOutbound,
      val enabled: Boolean = true,
      val priority: Int = 0
  )
  ```
- DAOs:
  ```kotlin
  @Dao
  interface SubscriptionDao {
      @Query("SELECT * FROM subscriptions ORDER BY id ASC")
      fun observeAll(): Flow<List<SubscriptionEntity>>

      @Query("SELECT * FROM subscriptions ORDER BY id ASC")
      suspend fun getAll(): List<SubscriptionEntity>

      @Query("SELECT * FROM subscriptions WHERE id = :id")
      suspend fun getById(id: Long): SubscriptionEntity?

      @Insert(onConflict = OnConflictStrategy.REPLACE)
      suspend fun upsert(entity: SubscriptionEntity): Long

      @Delete
      suspend fun delete(entity: SubscriptionEntity)

      @Query("DELETE FROM subscriptions")
      suspend fun deleteAll()
  }

  @Dao
  interface NodeDao {
      @Query("SELECT * FROM nodes ORDER BY sortOrder ASC, id ASC")
      fun observeAll(): Flow<List<NodeEntity>>

      @Query("SELECT * FROM nodes WHERE subscriptionId = :subId ORDER BY sortOrder ASC, id ASC")
      fun observeBySubscription(subId: Long): Flow<List<NodeEntity>>

      @Query("SELECT * FROM nodes ORDER BY sortOrder ASC, id ASC")
      suspend fun getAll(): List<NodeEntity>

      @Query("SELECT * FROM nodes WHERE id = :id")
      suspend fun getById(id: Long): NodeEntity?

      @Insert(onConflict = OnConflictStrategy.REPLACE)
      suspend fun insertAll(nodes: List<NodeEntity>): List<Long>

      @Insert(onConflict = OnConflictStrategy.REPLACE)
      suspend fun upsert(node: NodeEntity): Long

      @Query("UPDATE nodes SET latencyMs = :latencyMs WHERE id = :nodeId")
      suspend fun updateLatency(nodeId: Long, latencyMs: Int?)

      @Query("DELETE FROM nodes WHERE subscriptionId = :subId")
      suspend fun deleteBySubscription(subId: Long)

      @Query("DELETE FROM nodes WHERE id = :nodeId")
      suspend fun deleteById(nodeId: Long)

      @Query("DELETE FROM nodes WHERE subscriptionId IS NULL")
      suspend fun deleteStandaloneNodes()

      @Transaction
      suspend fun replaceSubscriptionNodes(subId: Long, nodes: List<NodeEntity>): List<Long>
  }

  @Dao
  interface CustomRuleDao {
      @Query("SELECT * FROM custom_rules ORDER BY priority ASC, id ASC")
      fun observeAll(): Flow<List<CustomRuleEntity>>

      @Query("SELECT * FROM custom_rules WHERE enabled = 1 ORDER BY priority ASC, id ASC")
      suspend fun getEnabledOrdered(): List<CustomRuleEntity>

      @Query("SELECT * FROM custom_rules ORDER BY priority ASC, id ASC")
      suspend fun getAll(): List<CustomRuleEntity>

      @Insert(onConflict = OnConflictStrategy.REPLACE)
      suspend fun upsert(rule: CustomRuleEntity): Long

      @Insert(onConflict = OnConflictStrategy.REPLACE)
      suspend fun insertAll(rules: List<CustomRuleEntity>)

      @Query("DELETE FROM custom_rules WHERE id = :id")
      suspend fun deleteById(id: Long)

      @Query("DELETE FROM custom_rules")
      suspend fun deleteAll()
  }
  ```

## 5. DataStore Keys & Contract (`com.gapp.proxy.data.local.prefs`)
- DataStore File Name: `"gapp_settings"` (`PreferenceDataStoreFactory`).
- Exact `PrefKeys`:
  - `SELECTED_NODE_ID = longPreferencesKey("selected_node_id")` (`-1L` maps to `null`)
  - `ROUTING_PRESET = stringPreferencesKey("routing_preset")` (default `"BYPASS_LAN_AND_COUNTRY"`)
  - `BYPASS_COUNTRY_CODE = stringPreferencesKey("bypass_country_code")` (default `"cn"`)
  - `SPLIT_TUNNEL_MODE = stringPreferencesKey("split_tunnel_mode")` (default `"ALL"`)
  - `SPLIT_TUNNEL_PACKAGES = stringSetPreferencesKey("split_tunnel_packages")` (default `emptySet()`)
  - `DNS_MODE = stringPreferencesKey("dns_mode")` (default `"DOH"`)
  - `REMOTE_DNS = stringPreferencesKey("remote_dns")` (default `"https://1.1.1.1/dns-query"`)
  - `DIRECT_DNS = stringPreferencesKey("direct_dns")` (default `"8.8.8.8"`)
  - `IPV6_ENABLED = booleanPreferencesKey("ipv6_enabled")` (default `false`)
  - `SNIFFING_ENABLED = booleanPreferencesKey("sniffing_enabled")` (default `true`)
  - `FRAGMENT_ENABLED = booleanPreferencesKey("fragment_enabled")` (default `false`)
  - `FRAGMENT_PACKETS = stringPreferencesKey("fragment_packets")` (default `"tlshello"`)
  - `FRAGMENT_LENGTH = stringPreferencesKey("fragment_length")` (default `"10-20"`)
  - `FRAGMENT_INTERVAL = stringPreferencesKey("fragment_interval")` (default `"10-20"`)
  - `PING_URL = stringPreferencesKey("ping_url")` (default `"https://cp.cloudflare.com/generate_204"`)
  - `AUTO_REFRESH_SUBS = booleanPreferencesKey("auto_refresh_subs")` (default `true`)
  - `VPN_MTU = intPreferencesKey("vpn_mtu")` (default `1500`)
  - `MIXED_INBOUND_PORT = intPreferencesKey("mixed_inbound_port")` (default `10808`)
- `SettingsDataStore` Contract:
  ```kotlin
  interface SettingsStore {
      val settingsFlow: Flow<AppSettings>
      suspend fun getSnapshot(): AppSettings
      suspend fun setSelectedNodeId(nodeId: Long?)
      suspend fun update(transform: (AppSettings) -> AppSettings)
      suspend fun replaceAll(settings: AppSettings)
  }
  ```

## 6. Core Interfaces & Service Contracts (Zero Bodies)
- Gomobile Binding / Compile Shim (`package libXray`):
  ```kotlin
  package libXray

  interface DialerController {
      fun protectFd(fd: Long): Boolean
  }

  interface ProcessFinder {
      fun findProcessByConnection(network: String?, srcIP: String?, srcPort: Long, destIP: String?, destPort: Long): Long
  }

  interface TunFlowAdmission {
      fun admit(network: String?, srcIP: String?, srcPort: Long, destIP: String?, destPort: Long): Boolean
  }

  object LibXray {
      @JvmStatic fun invoke(requestJSON: String): String
      @JvmStatic fun registerDialerController(controller: DialerController?)
      @JvmStatic fun registerListenerController(controller: DialerController?)
      @JvmStatic fun setDNS(controller: DialerController?, server: String)
      @JvmStatic fun resetDNS()
      @JvmStatic fun registerProcessFinder(finder: ProcessFinder?, sdkVersion: Long)
      @JvmStatic fun setTunFlowAdmission(admission: TunFlowAdmission?)
  }
  ```
- URI Parsers & Subscription Decoders (`com.gapp.proxy.core.parser`):
  ```kotlin
  data class ParsedShareNode(val rawUri: String, val config: NodeConfig)

  interface ProtocolUriParser {
      fun canParse(uri: String): Boolean
      fun parse(uri: String): Result<NodeConfig>
  }

  interface UriParser {
      fun parseSingle(uri: String): Result<ParsedShareNode>
      fun parseBatchOrSubscription(rawPayload: String): List<ParsedShareNode>
  }

  object SubscriptionHeaderParser {
      fun parse(headers: Map<String, String>): SubscriptionHeaders
  }
  ```
- Xray Config Builder, Native Bridge, Geo & Logs (`com.gapp.proxy.core.xray`):
  ```kotlin
  data class XrayRuntimeParams(
      val tunFd: Int,
      val geoDirPath: String,
      val logFilePath: String,
      val metricsPort: Int
  )

  data class BatchPingItem(val nodeId: Long, val xrayJson: String, val outboundTag: String = "proxy")
  data class BatchPingResult(val nodeId: Long, val latencyMs: Int)

  class XrayConfigBuilder {
      fun buildVpnConfig(node: NodeConfig, settings: AppSettings, customRules: List<CustomRule>, runtime: XrayRuntimeParams): String
      fun buildPingConfig(node: NodeConfig, settings: AppSettings, geoDirPath: String): String
      fun allocateFreeLoopbackPort(): Int
  }

  class DelegatingDialerController : libXray.DialerController {
      fun attachProtector(protector: ((Int) -> Boolean)?)
      override fun protectFd(fd: Long): Boolean
  }

  interface XrayNativeBridge {
      fun ensureControllersRegistered()
      fun attachProtector(protector: ((Int) -> Boolean)?)
      suspend fun startCore(xrayJson: String, directDnsIp: String): Result<Unit>
      suspend fun stopCore(): Result<Unit>
      suspend fun testConfig(xrayJson: String): Result<Unit>
      suspend fun resetConnections(keepLocalAddrs: List<String> = emptyList()): Result<Int>
      suspend fun pingBatch(items: List<BatchPingItem>, url: String, timeoutSec: Int = 5): Result<List<BatchPingResult>>
      fun isRunning(): Boolean
      fun coreVersion(): String
  }

  class GeoAssetManager {
      val geoDir: java.io.File
      suspend fun ensureBundledAssetsCopied(): Result<Unit>
      suspend fun updateGeoFiles(geoipUrl: String, geositeUrl: String): Result<Unit>
      fun lastModifiedEpochMs(): Long
  }

  class LogRingBuffer(capacity: Int = 500) {
      val linesFlow: kotlinx.coroutines.flow.StateFlow<List<String>>
      fun append(line: String)
      fun clear()
  }
  ```
- Repositories (`com.gapp.proxy.data.repository`) & `VpnController` (`com.gapp.proxy.service`):
  ```kotlin
  interface NodeRepository {
      fun observeNodes(): Flow<List<NodeEntity>>
      suspend fun getNode(id: Long): NodeEntity?
      suspend fun getNodeConfig(id: Long): NodeConfig?
      suspend fun importUris(rawText: String, subscriptionId: Long? = null): Result<Int>
      suspend fun deleteNode(id: Long)
      suspend fun sortNodesByLatency()
  }

  interface SubscriptionRepository {
      fun observeSubscriptions(): Flow<List<SubscriptionEntity>>
      suspend fun addAndRefresh(name: String, url: String, autoUpdate: Boolean = true, intervalHours: Int = 24): Result<SubscriptionEntity>
      suspend fun refreshSubscription(subscriptionId: Long): Result<Int>
      suspend fun refreshAllAutoEnabled(): Result<Int>
      suspend fun deleteSubscription(entity: SubscriptionEntity)
  }

  interface RoutingRepository {
      fun observeCustomRules(): Flow<List<CustomRule>>
      suspend fun getEnabledRules(): List<CustomRule>
      suspend fun upsertRule(rule: CustomRule): Long
      suspend fun deleteRule(id: Long)
      suspend fun getInstalledApps(includeSystemApps: Boolean): List<InstalledAppInfo>
  }

  interface PingRepository {
      suspend fun pingActiveTunnel(mixedPort: Int, pingUrl: String, timeoutMs: Int = 5000): Result<Int>
      suspend fun pingSingleNode(nodeId: Long): Result<Int>
      suspend fun pingAllNodes(subscriptionId: Long? = null): Result<Map<Long, Int>>
  }

  interface BackupRepository {
      suspend fun exportBackupJson(): Result<String>
      suspend fun importBackupJson(rawJson: String): Result<Unit>
  }

  interface VpnController {
      val vpnState: kotlinx.coroutines.flow.StateFlow<VpnState>
      val trafficFlow: kotlinx.coroutines.flow.StateFlow<TrafficSnapshot>
      fun connectSelected()
      fun disconnect()
      fun toggle()
      suspend fun reloadIfConnected()
      suspend fun startCoreSession(tunFd: Int, metricsPort: Int, logFilePath: String, protector: (Int) -> Boolean): Result<NodeConfig>
      suspend fun stopCoreSession()
      suspend fun onDefaultNetworkChanged()
      fun updateTrafficSnapshot(snapshot: TrafficSnapshot)
      suspend fun runProtectedBatchPing(items: List<BatchPingItem>, url: String): Result<List<BatchPingResult>>

      companion object {
          const val ACTION_START = "com.gapp.proxy.action.START_VPN"
          const val ACTION_STOP = "com.gapp.proxy.action.STOP_VPN"
          const val ACTION_RELOAD = "com.gapp.proxy.action.RELOAD_VPN"
      }
  }
  ```
- Navigation Routes (`com.gapp.proxy.ui.navigation.Routes.kt`):
  ```kotlin
  @Serializable sealed interface Route {
      @Serializable data object Home : Route
      @Serializable data object Subscriptions : Route
      @Serializable data object QrScanner : Route
      @Serializable data object Routing : Route
      @Serializable data object AppPicker : Route
      @Serializable data object Settings : Route
      @Serializable data object Logs : Route
  }
  ```

## 7. Exact URI Parsing & Xray-core v26 JSON Schema Mapping
- `libXray` API v3 `Invoke` Envelope:
  - Request: `{"apiVersion": 3, "method": "<method>", "payload": <object>}` where `<method>` is `"runXray"` (`{"xrayJson": "..."}`), `"stopXray"` (`{}`), `"testXray"` (`{"xrayJson": "..."}`), `"pingBatch"` (`{"configs": [{"xrayJson": "...", "outboundTag": "proxy"}], "timeout": 5, "url": "https://cp.cloudflare.com/generate_204", "warm": false}`), `"resetConnections"` (`{"keepLocalAddrs": []}`), `"getXrayState"` (`{}`), or `"xrayVersion"` (`{}`).
  - Response: `{"success": true|false, "data": <object|null>, "error": ""}`.
- URI Parsing Rules:
  - Common: Trim whitespace; extract `#remark` prior to query parsing and `URLDecoder.decode(remark, UTF_8)` (fallback remark: `"$address:$port"`); support bracketed IPv6 `[2001:db8::1]:443`; decode Base64 subscriptions supporting RFC 4648 standard, URL-safe (`-_`), line-wrapped, and missing `=` padding.
  - `vless://<uuid>@<host>:<port>?<query>#<remark>`:
    - `encryption` -> `vlessEncryption` (default `"none"`).
    - `type` -> `RAW` (`"tcp"`/`"raw"`/`""`), `WS` (`"ws"`/`"websocket"`), `GRPC` (`"grpc"`), `XHTTP` (`"xhttp"`/`"splithttp"`).
    - `security` -> `NONE` (`"none"`/`""`), `TLS` (`"tls"`), `REALITY` (`"reality"`).
    - `flow` -> `"xtls-rprx-vision"` (strip to `""` and fail validation if non-empty on `transport != RAW` or `security == NONE`).
    - TLS/REALITY params: `sni` -> `sni`; `fp` -> `fingerprint` (default `"chrome"` when `security == REALITY`); `alpn` -> comma-split URL-decoded list; `pcs` -> `pinnedPeerCertSha256`; `vcn` -> `verifyPeerCertByName` (ignore legacy `allowInsecure`); `pbk` -> `publicKey` (required for `REALITY`); `sid` -> `shortId` (validate `^[0-9a-fA-F]{0,16}$` and even length); `spx` -> URL-decoded `spiderX` (default `"/"`, must start with `"/"`); `pqv` -> `mldsa65Verify`.
    - Transport params: `host` (or `authority` for gRPC) -> `host`/`grpcAuthority`; `path` -> URL-decoded `path` (default `"/"`); `headerType` -> `headerType`; `serviceName` -> URL-decoded `serviceName`; `mode` -> `grpcMultiMode = (mode == "multi")` for `GRPC` or `xhttpMode` (default `"auto"`) for `XHTTP`; `extra` -> URL-decoded validated JSON object string `xhttpExtraJson`.
  - `vmess://<base64Json>` (and fallback `vmess://uuid@host:port?...#remark`):
    - JSON keys: `ps` -> `remark`, `add` -> `address`, `port` (String or Int) -> `port`, `id` -> `uuid`, `scy` -> `vmessSecurity` (default `"auto"`), `net` -> `transport` (`tcp`/`raw`, `ws`, `grpc`, `xhttp`/`splithttp`), `type` -> `headerType`, `host` -> `host`, `path` -> `path` (or `serviceName` when `net == "grpc"`), `tls` (`"tls"` -> `TLS`, else `NONE`), `sni` -> `sni`, `alpn` -> `alpn`, `fp` -> `fingerprint`.
  - `trojan://<urlEncodedPassword>@<host>:<port>?<query>#<remark>`:
    - URL-decode userinfo as `password`; default `security = TLS` when `security` query param is omitted; map `type`, `sni`, `fp`, `alpn`, `pcs`, `vcn`, `pbk`, `sid`, `spx`, `host`, `path`, `serviceName`, `mode`, `extra` identically to `vless://`.
  - `ss://`:
    - Format A (SIP002 Base64 userinfo): `ss://<base64(method:password)>@<host>:<port>#<remark>`.
    - Format B (Plain/2022-blake3 userinfo): `ss://<urlEncodedMethod>:<urlEncodedPassword>@<host>:<port>#<remark>` (split on FIRST `:` only, because `2022-blake3-*` multi-keys contain `:` between server/client Base64 PSKs).
    - Format C (Legacy full Base64): `ss://<base64(method:password@host:port)>#<remark>`.
  - Subscription HTTP Headers (case-insensitive):
    - `subscription-userinfo`: semicolon-separated `upload=<bytes>; download=<bytes>; total=<bytes>; expire=<epochSec>`.
    - `profile-title`: plain UTF-8 or `"base64:<b64>"` decoded title.
    - `profile-update-interval`: integer hours (clamp `1..168`, default `24`).
- Canonical Xray-core v26 JSON Config Mapping (`XrayConfigBuilder.buildVpnConfig`):
  ```json
  {
    "env": {
      "xray.tun.fd": "42",
      "xray.location.asset": "/data/user/0/com.gapp.proxy/files/geo",
      "libxray.conntrack": "true"
    },
    "log": {
      "loglevel": "warning",
      "access": "/data/user/0/com.gapp.proxy/cache/xray.log",
      "error": "/data/user/0/com.gapp.proxy/cache/xray.log"
    },
    "stats": {},
    "metrics": {
      "listen": "127.0.0.1:49152"
    },
    "policy": {
      "system": {
        "statsOutboundUplink": true,
        "statsOutboundDownlink": true
      }
    },
    "fakedns": [
      { "ipPool": "198.18.0.0/15", "poolSize": 32768 }
    ],
    "dns": {
      "queryStrategy": "UseIPv4",
      "servers": [
        "fakedns",
        { "address": "https://1.1.1.1/dns-query", "tag": "dns-remote" },
        { "address": "8.8.8.8", "port": 53, "domains": ["geosite:private", "geosite:cn", "full:proxy.example.com"], "tag": "dns-direct" }
      ]
    },
    "inbounds": [
      {
        "tag": "tun-in",
        "port": 0,
        "protocol": "tun",
        "settings": { "name": "xray0", "mtu": 1500 },
        "sniffing": { "enabled": true, "destOverride": ["http", "tls", "quic", "fakedns"], "routeOnly": true }
      },
      {
        "tag": "mixed-in",
        "listen": "127.0.0.1",
        "port": 10808,
        "protocol": "socks",
        "settings": { "udp": true },
        "sniffing": { "enabled": true, "destOverride": ["http", "tls", "quic", "fakedns"], "routeOnly": true }
      }
    ],
    "outbounds": [
      {
        "tag": "proxy",
        "protocol": "vless",
        "settings": {
          "address": "proxy.example.com",
          "port": 443,
          "id": "00000000-0000-0000-0000-000000000000",
          "encryption": "none",
          "flow": "xtls-rprx-vision"
        },
        "streamSettings": {
          "network": "raw",
          "security": "reality",
          "realitySettings": {
            "serverName": "www.microsoft.com",
            "fingerprint": "chrome",
            "publicKey": "<pbk>",
            "shortId": "01ab",
            "spiderX": "/"
          },
          "finalmask": {
            "tcp": [
              {
                "type": "fragment",
                "settings": { "packets": "tlshello", "lengths": ["10-20"], "delays": ["10-20"] }
              }
            ]
          },
          "sockopt": { "domainStrategy": "UseIPv4" }
        }
      },
      { "tag": "direct", "protocol": "freedom", "settings": { "domainStrategy": "UseIPv4" } },
      { "tag": "block", "protocol": "blackhole", "settings": {} },
      { "tag": "dns-out", "protocol": "dns", "settings": { "nonIPQuery": "skip" } }
    ],
    "routing": {
      "domainStrategy": "IPIfNonMatch",
      "rules": [
        { "inboundTag": ["tun-in"], "port": 53, "outboundTag": "dns-out" },
        { "inboundTag": ["dns-remote"], "outboundTag": "proxy" },
        { "inboundTag": ["dns-direct"], "outboundTag": "direct" },
        { "domain": ["geosite:category-ads-all"], "outboundTag": "block" },
        { "domain": ["geosite:private", "geosite:cn"], "outboundTag": "direct" },
        { "ip": ["geoip:private", "geoip:cn"], "outboundTag": "direct" },
        { "network": "tcp,udp", "outboundTag": "proxy" }
      ]
    }
  }
  ```
- Outbound Flat `settings` & `streamSettings` Variants (Xray-core v26 mandatory flat format):
  - `vmess`: `"settings": {"address": host, "port": port, "id": uuid, "security": vmessSecurity}`.
  - `trojan`: `"settings": {"address": host, "port": port, "password": password}`.
  - `shadowsocks`: `"settings": {"address": host, "port": port, "method": method, "password": password}`.
  - `TransportType.WS`: `"network": "ws"`, `"wsSettings": {"path": path, "host": host}`.
  - `TransportType.GRPC`: `"network": "grpc"`, `"grpcSettings": {"serviceName": serviceName, "multiMode": grpcMultiMode, "authority": grpcAuthority}`.
  - `TransportType.XHTTP`: `"network": "xhttp"`, `"xhttpSettings": {"path": path, "host": host, "mode": xhttpMode}` merged with top-level keys from `xhttpExtraJson` (e.g., `xmux`, `headers`, `noGRPCHeader`, `scMaxEachPostBytes`, `downloadSettings`).
  - `SecurityType.TLS`: `"security": "tls"`, `"tlsSettings": {"serverName": sni.ifEmpty { address }, "fingerprint": fingerprint, "alpn": alpn, "pinnedPeerCertSha256": pinnedPeerCertSha256, "verifyPeerCertByName": verifyPeerCertByName}` (omit empty optional keys; NEVER include `"allowInsecure"`).
  - Conditional Blocks: Omit `"fakedns"` and `"fakedns"` DNS server when `dnsMode != FAKEDNS`; omit `"fakedns"` from `sniffing.destOverride` when `dnsMode != FAKEDNS`; set `sniffing.enabled = true` with `destOverride = ["fakedns"]` even if `sniffingEnabled == false` when `dnsMode == FAKEDNS`; use `"UseIP"` instead of `"UseIPv4"` and add `{"ipPool": "fc00::/18", "poolSize": 32768}` when `ipv6Enabled == true`; omit `"finalmask"` when `fragmentEnabled == false`; map `CustomRule` match types to `"domain"` (`"domain:<val>"`, `"full:<val>"`, `"keyword:<val>"`, `"geosite:<val>"`) or `"ip"` (`"<cidr>"`, `"geoip:<val>"`) inserted right before preset bypass rules.
