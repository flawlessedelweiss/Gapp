package com.gapp.proxy.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.BackupPayload
import com.gapp.proxy.core.model.DnsMode
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.BatchPingItem
import com.gapp.proxy.core.xray.BatchPingResult
import com.gapp.proxy.data.local.db.CustomRuleDao
import com.gapp.proxy.data.local.db.CustomRuleEntity
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.worker.SubscriptionWorkScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BackupRepositoryTest {
    private lateinit var database: GappDatabase
    private lateinit var subscriptionDao: SubscriptionDao
    private lateinit var nodeDao: NodeDao
    private lateinit var customRuleDao: CustomRuleDao
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var vpnController: FakeVpnController
    private lateinit var subscriptionRepository: SubscriptionRepositoryImpl
    private lateinit var scheduler: SubscriptionWorkScheduler
    private lateinit var repository: BackupRepositoryImpl

    private val configJson = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val payloadJson = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GappDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        subscriptionDao = database.subscriptionDao()
        nodeDao = database.nodeDao()
        customRuleDao = database.customRuleDao()
        settingsStore = FakeSettingsStore(
            AppSettings(
                dnsMode = DnsMode.UDP,
                directDns = "1.0.0.1",
                ipv6Enabled = true,
            ),
        )
        vpnController = FakeVpnController()
        subscriptionRepository = SubscriptionRepositoryImpl(
            database = database,
            subscriptionDao = subscriptionDao,
            nodeDao = nodeDao,
            settingsStore = settingsStore,
            uriParser = com.gapp.proxy.core.parser.ShareUriParser(),
            httpClient = OkHttpClient.Builder().build(),
        )
        scheduler = SubscriptionWorkScheduler(context, subscriptionRepository)
        repository = BackupRepositoryImpl(
            database = database,
            subscriptionDao = subscriptionDao,
            nodeDao = nodeDao,
            customRuleDao = customRuleDao,
            settingsStore = settingsStore,
            vpnController = vpnController,
            subscriptionWorkScheduler = scheduler,
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun exportBackupJson_serializesSettingsSubscriptionsNodesAndRules() = runBlocking {
        seed()

        val exported = repository.exportBackupJson().getOrThrow()

        assertTrue(exported.contains("\n"))
        val payload = payloadJson.decodeFromString<BackupPayload>(exported)
        assertEquals(1, payload.schemaVersion)
        assertTrue(payload.exportedAtEpochMs > 0L)
        assertEquals(DnsMode.UDP, payload.settings.dnsMode)
        assertEquals("1.0.0.1", payload.settings.directDns)
        assertTrue(payload.settings.ipv6Enabled)
        assertEquals(1, payload.subscriptions.size)
        assertEquals("Sub 1", payload.subscriptions[0].name)
        assertEquals(SUB_URL, payload.subscriptions[0].url)
        assertEquals(12, payload.subscriptions[0].updateIntervalHours)
        assertEquals(false, payload.subscriptions[0].autoUpdateEnabled)
        assertEquals("CustomUA/2", payload.subscriptions[0].userAgent)
        assertEquals(2, payload.standaloneNodes.size)
        val subNode = payload.standaloneNodes.first { it.config.remark == "Node A" }
        assertEquals(SUB_URL, subNode.subscriptionUrl)
        assertEquals(NODE_A, subNode.rawUri)
        assertEquals(0, subNode.sortOrder)
        assertEquals("a.example.com", subNode.config.address)
        val standalone = payload.standaloneNodes.first { it.config.remark == "Standalone" }
        assertNull(standalone.subscriptionUrl)
        assertEquals(1, payload.customRules.size)
        assertEquals("Direct CN", payload.customRules[0].name)
        assertEquals(RuleMatchType.GEOSITE, payload.customRules[0].matchType)
        assertEquals(RuleOutbound.DIRECT, payload.customRules[0].outbound)
        assertEquals(3, payload.customRules[0].priority)
    }

    @Test
    fun importBackupJson_restoresDatabaseSettingsAndDisconnectsVpn() = runBlocking {
        seed()
        val exported = repository.exportBackupJson().getOrThrow()
        vpnController.vpnState.value = VpnState.Connected(1L, "Node A", 123L)

        subscriptionDao.deleteAll()
        nodeDao.deleteStandaloneNodes()
        customRuleDao.deleteAll()
        settingsStore.replaceAll(AppSettings())
        assertTrue(subscriptionDao.getAll().isEmpty())

        repository.importBackupJson(exported).getOrThrow()

        assertEquals(1, vpnController.disconnectCount)
        val restoredSub = subscriptionDao.getAll().single()
        assertEquals("Sub 1", restoredSub.name)
        assertEquals(SUB_URL, restoredSub.url)
        assertEquals(12, restoredSub.updateIntervalHours)
        assertEquals("CustomUA/2", restoredSub.userAgent)
        val nodes = nodeDao.getAll().sortedBy { it.sortOrder }
        assertEquals(listOf("Node A", "Standalone"), nodes.map { it.remark })
        assertEquals(restoredSub.id, nodes[0].subscriptionId)
        assertNull(nodes[1].subscriptionId)
        assertEquals(NODE_A, nodes[0].rawUri)
        val restoredConfig = configJson.decodeFromString<NodeConfig>(nodes[0].configJson)
        assertEquals(Protocol.VLESS, restoredConfig.protocol)
        assertEquals("a.example.com", restoredConfig.address)
        val rule = customRuleDao.getAll().single()
        assertEquals("Direct CN", rule.name)
        assertEquals(3, rule.priority)
        assertEquals(DnsMode.UDP, settingsStore.getSnapshot().dnsMode)
        assertTrue(settingsStore.getSnapshot().ipv6Enabled)
    }

    @Test
    fun importBackupJson_invalidJsonFailsAndLeavesExistingDataUntouched() = runBlocking {
        seed()

        val result = repository.importBackupJson("not-a-backup")

        assertTrue(result.isFailure)
        assertEquals(1, subscriptionDao.getAll().size)
        assertEquals(2, nodeDao.getAll().size)
    }

    @Test
    fun importBackupJson_unsupportedSchemaVersionFailsAndLeavesExistingDataUntouched() = runBlocking {
        seed()
        val exported = repository.exportBackupJson().getOrThrow()
        val payload = payloadJson.decodeFromString<BackupPayload>(exported)
        val futureJson = payloadJson.encodeToString(
            payload.copy(schemaVersion = BackupRepositoryImpl.BACKUP_SCHEMA_VERSION + 1),
        )

        val result = repository.importBackupJson(futureJson)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("schema version"))
        assertEquals(1, subscriptionDao.getAll().size)
        assertEquals(2, nodeDao.getAll().size)
        assertEquals(DnsMode.UDP, settingsStore.getSnapshot().dnsMode)
    }

    private suspend fun seed() {
        val subId = subscriptionDao.upsert(
            SubscriptionEntity(
                name = "Sub 1",
                url = SUB_URL,
                updateIntervalHours = 12,
                autoUpdateEnabled = false,
                userAgent = "CustomUA/2",
            ),
        )
        nodeDao.upsert(
            NodeEntity(
                subscriptionId = subId,
                remark = "Node A",
                protocol = Protocol.VLESS,
                address = "a.example.com",
                port = 443,
                rawUri = NODE_A,
                configJson = configJson.encodeToString(
                    NodeConfig(
                        protocol = Protocol.VLESS,
                        remark = "Node A",
                        address = "a.example.com",
                        port = 443,
                    ),
                ),
                sortOrder = 0,
            ),
        )
        nodeDao.upsert(
            NodeEntity(
                subscriptionId = null,
                remark = "Standalone",
                protocol = Protocol.VLESS,
                address = "s.example.com",
                port = 8443,
                rawUri = "vless://standalone",
                configJson = configJson.encodeToString(
                    NodeConfig(
                        protocol = Protocol.VLESS,
                        remark = "Standalone",
                        address = "s.example.com",
                        port = 8443,
                    ),
                ),
                sortOrder = 1,
            ),
        )
        customRuleDao.upsert(
            CustomRuleEntity(
                name = "Direct CN",
                matchType = RuleMatchType.GEOSITE,
                value = "geosite:cn",
                outbound = RuleOutbound.DIRECT,
                enabled = true,
                priority = 3,
            ),
        )
    }

    private class FakeSettingsStore(initial: AppSettings = AppSettings()) : SettingsStore {
        private val state = MutableStateFlow(initial)

        override val settingsFlow: Flow<AppSettings> = state

        override suspend fun getSnapshot(): AppSettings = state.value

        override suspend fun setSelectedNodeId(nodeId: Long?) {
            state.value = state.value.copy(selectedNodeId = nodeId)
        }

        override suspend fun update(transform: (AppSettings) -> AppSettings) {
            state.value = transform(state.value)
        }

        override suspend fun replaceAll(settings: AppSettings) {
            state.value = settings
        }
    }

    private class FakeVpnController : VpnController {
        override val vpnState = MutableStateFlow<VpnState>(VpnState.Disconnected)
        override val trafficFlow = MutableStateFlow(TrafficSnapshot())
        var disconnectCount = 0

        override fun connectSelected() = Unit

        override fun disconnect() {
            disconnectCount++
        }

        override fun toggle() = Unit

        override suspend fun reloadIfConnected() = Unit

        override suspend fun startCoreSession(
            tunFd: Int,
            metricsPort: Int,
            logFilePath: String,
            protector: (Int) -> Boolean,
        ): Result<NodeConfig> = error("not supported in tests")

        override suspend fun stopCoreSession() = Unit

        override suspend fun onDefaultNetworkChanged() = Unit

        override fun updateTrafficSnapshot(snapshot: TrafficSnapshot) = Unit

        override suspend fun runProtectedBatchPing(
            items: List<BatchPingItem>,
            url: String,
        ): Result<List<BatchPingResult>> = error("not supported in tests")
    }

    companion object {
        private const val SUB_URL = "https://example.com/sub"
        private const val NODE_A =
            "vless://11111111-1111-1111-1111-111111111111@a.example.com:443" +
                "?security=tls&type=ws&path=%2Fws#Node%20A"
    }
}