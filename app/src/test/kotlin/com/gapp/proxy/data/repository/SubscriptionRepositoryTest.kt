package com.gapp.proxy.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.parser.ShareUriParser
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
class SubscriptionRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var database: GappDatabase
    private lateinit var subscriptionDao: SubscriptionDao
    private lateinit var nodeDao: NodeDao
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var httpClient: OkHttpClient
    private lateinit var repository: SubscriptionRepositoryImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GappDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        subscriptionDao = database.subscriptionDao()
        nodeDao = database.nodeDao()
        settingsStore = FakeSettingsStore()
        httpClient = OkHttpClient.Builder().build()
        repository = SubscriptionRepositoryImpl(
            database = database,
            subscriptionDao = subscriptionDao,
            nodeDao = nodeDao,
            settingsStore = settingsStore,
            uriParser = ShareUriParser(),
            httpClient = httpClient,
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
        database.close()
        httpClient.connectionPool.evictAll()
    }

    @Test
    fun addAndRefresh_importsBase64BodyAndSendsDefaultUserAgent() = runBlocking {
        val encodedBody = Base64.getEncoder().encodeToString(
            "$NODE_A\n$NODE_B".toByteArray(Charsets.UTF_8),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(encodedBody))
        val url = server.url("/sub").toString()

        val result = repository.addAndRefresh(name = "My Sub", url = url)

        assertTrue(result.isSuccess)
        val subscription = result.getOrThrow()
        assertTrue(subscription.id > 0L)
        assertEquals("My Sub", subscription.name)

        val recorded = server.takeRequest()
        assertEquals("/sub", recorded.path)
        assertEquals("Gapp/1.0 (Xray-core)", recorded.getHeader("User-Agent"))

        val nodes = nodeDao.getAll()
        assertEquals(2, nodes.size)
        assertEquals(listOf("Node A", "Node B"), nodes.sortedBy { it.sortOrder }.map { it.remark })
        assertEquals(listOf(subscription.id, subscription.id), nodes.map { it.subscriptionId })
        assertEquals(NODE_A, nodes.first { it.remark == "Node A" }.rawUri)
        val config = Json.decodeFromString<NodeConfig>(nodes.first { it.remark == "Node A" }.configJson)
        assertEquals(Protocol.VLESS, config.protocol)
        assertEquals("a.example.com", config.address)
        assertEquals(443, config.port)
        assertEquals(listOf(subscription), repository.observeSubscriptions().first())
    }

    @Test
    fun addAndRefresh_importsXrayJsonConfigArray() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader("Content-Type", "application/json")
                .setBody(XRAY_JSON_SUBSCRIPTION),
        )

        val result = repository.addAndRefresh(
            name = "JSON Subscription",
            url = server.url("/json-subscription").toString(),
        )

        assertTrue(result.isSuccess)
        assertEquals("JSON Subscription", result.getOrThrow().name)
        val imported = nodeDao.getAll()
        assertEquals(1, imported.size)
        assertEquals("JSON Profile", imported.single().remark)
        assertEquals(Protocol.VLESS, imported.single().protocol)
        assertEquals("edge.example.test", imported.single().address)
    }

    @Test
    fun addAndRefresh_extractsQuotaTitleAndClampedIntervalHeaders() = runBlocking {
        val title = Base64.getEncoder().encodeToString("Provider Title".toByteArray(Charsets.UTF_8))
        server.enqueue(
            MockResponse()
                .setResponseCode(200)
                .addHeader(
                    "Subscription-Userinfo",
                    "upload=100; download=200; total=1000; expire=1893456000",
                )
                .addHeader("Profile-Title", "base64:$title")
                .addHeader("Profile-Update-Interval", "999")
                .setBody(NODE_A),
        )

        val subscription = repository.addAndRefresh(
            name = "Initial",
            url = server.url("/meta").toString(),
            autoUpdate = true,
            intervalHours = 12,
        ).getOrThrow()

        assertEquals("Provider Title", subscription.name)
        assertEquals(100L, subscription.uploadBytes)
        assertEquals(200L, subscription.downloadBytes)
        assertEquals(1000L, subscription.totalBytes)
        assertEquals(1893456000L, subscription.expireEpochSec)
        assertEquals(168, subscription.updateIntervalHours)
        assertTrue(subscription.autoUpdateEnabled)
        assertTrue(subscription.lastUpdatedEpochMs > 0L)
        assertEquals(1, nodeDao.getAll().size)
    }

    @Test
    fun refreshSubscription_sendsStoredUserAgentReplacesNodesAndPreservesSelection() = runBlocking {
        val subId = subscriptionDao.upsert(
            SubscriptionEntity(
                name = "Custom",
                url = server.url("/refresh").toString(),
                userAgent = "CustomUA/9",
            ),
        )
        val oldSelectedId = nodeDao.upsert(
            NodeEntity(
                subscriptionId = subId,
                remark = "Node A",
                protocol = Protocol.VLESS,
                address = "a.example.com",
                port = 443,
                rawUri = NODE_A,
                configJson = "{}",
                sortOrder = 0,
            ),
        )
        val staleId = nodeDao.upsert(
            NodeEntity(
                subscriptionId = subId,
                remark = "Stale Node",
                protocol = Protocol.VLESS,
                address = "stale.example.com",
                port = 443,
                rawUri = "vless://stale",
                configJson = "{}",
                sortOrder = 1,
            ),
        )
        settingsStore.setSelectedNodeId(oldSelectedId)
        server.enqueue(MockResponse().setResponseCode(200).setBody("$NODE_B\n$NODE_A"))

        val count = repository.refreshSubscription(subId).getOrThrow()

        assertEquals(2, count)
        val recorded = server.takeRequest()
        assertEquals("CustomUA/9", recorded.getHeader("User-Agent"))
        assertNull(nodeDao.getById(staleId))
        val refreshed = nodeDao.getAll().sortedBy { it.sortOrder }
        assertEquals(listOf("Node B", "Node A"), refreshed.map { it.remark })
        val newSelected = refreshed.first { it.remark == "Node A" }
        assertTrue(newSelected.id != oldSelectedId)
        assertEquals(newSelected.id, settingsStore.getSnapshot().selectedNodeId)
    }

    @Test
    fun refreshSubscription_matchesSelectedNodeByTupleWhenRawUriChanges() = runBlocking {
        val subId = subscriptionDao.upsert(
            SubscriptionEntity(name = "Tuple", url = server.url("/tuple").toString()),
        )
        val oldSelectedId = nodeDao.upsert(
            NodeEntity(
                subscriptionId = subId,
                remark = "Node A",
                protocol = Protocol.VLESS,
                address = "a.example.com",
                port = 443,
                rawUri = "vless://legacy-format",
                configJson = "{}",
                sortOrder = 0,
            ),
        )
        settingsStore.setSelectedNodeId(oldSelectedId)
        server.enqueue(MockResponse().setResponseCode(200).setBody("$NODE_A\n$NODE_B"))

        repository.refreshSubscription(subId).getOrThrow()

        val newSelected = nodeDao.getAll().first { it.remark == "Node A" }
        assertEquals(newSelected.id, settingsStore.getSnapshot().selectedNodeId)
    }

    @Test
    fun refreshSubscription_httpFailureLeavesExistingNodesAndMetadataUntouched() = runBlocking {
        val subId = subscriptionDao.upsert(
            SubscriptionEntity(
                name = "Keep",
                url = server.url("/fail").toString(),
                uploadBytes = 11L,
                totalBytes = 22L,
                updateIntervalHours = 48,
            ),
        )
        val oldNodeId = nodeDao.upsert(
            NodeEntity(
                subscriptionId = subId,
                remark = "Old",
                protocol = Protocol.VLESS,
                address = "old.example.com",
                port = 443,
                rawUri = "vless://old",
                configJson = "{}",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(500).setBody("server error"))

        val result = repository.refreshSubscription(subId)

        assertTrue(result.isFailure)
        assertNotNull(nodeDao.getById(oldNodeId))
        val entity = subscriptionDao.getById(subId)
        assertNotNull(entity)
        assertEquals("Keep", entity!!.name)
        assertEquals(11L, entity.uploadBytes)
        assertEquals(22L, entity.totalBytes)
        assertEquals(48, entity.updateIntervalHours)
        assertEquals(0L, entity.lastUpdatedEpochMs)
    }

    @Test
    fun addAndRefresh_failureRemovesNewlyInsertedSubscription() = runBlocking {
        val url = server.url("/bad").toString()
        server.enqueue(MockResponse().setResponseCode(503).setBody("unavailable"))

        val result = repository.addAndRefresh("Broken", url)

        assertTrue(result.isFailure)
        assertTrue(subscriptionDao.getAll().isEmpty())
        assertTrue(nodeDao.getAll().isEmpty())
    }

    @Test
    fun refreshAllAutoEnabled_refreshesOnlyAutoEnabledSubscriptions() = runBlocking {
        val autoId = subscriptionDao.upsert(
            SubscriptionEntity(
                name = "Auto",
                url = server.url("/auto").toString(),
                autoUpdateEnabled = true,
            ),
        )
        val manualId = subscriptionDao.upsert(
            SubscriptionEntity(
                name = "Manual",
                url = server.url("/manual").toString(),
                autoUpdateEnabled = false,
            ),
        )
        val manualNodeId = nodeDao.upsert(
            NodeEntity(
                subscriptionId = manualId,
                remark = "Manual Node",
                protocol = Protocol.VLESS,
                address = "manual.example.com",
                port = 443,
                rawUri = "vless://manual",
                configJson = "{}",
            ),
        )
        server.enqueue(MockResponse().setResponseCode(200).setBody(NODE_A))

        val total = repository.refreshAllAutoEnabled().getOrThrow()

        assertEquals(1, total)
        assertEquals(1, server.requestCount)
        assertEquals("/auto", server.takeRequest().path)
        assertEquals(listOf("Node A"), nodeDao.getAll().filter { it.subscriptionId == autoId }.map { it.remark })
        assertNotNull(nodeDao.getById(manualNodeId))
        assertFalse(nodeDao.getAll().any { it.subscriptionId == manualId && it.id != manualNodeId })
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

    companion object {
        private const val XRAY_JSON_SUBSCRIPTION = """
            [
              {
                "remarks": "JSON Profile",
                "outbounds": [{
                  "tag": "proxy",
                  "protocol": "vless",
                  "settings": {
                    "vnext": [{
                      "address": "edge.example.test",
                      "port": 443,
                      "users": [{"id": "11111111-1111-1111-1111-111111111111", "encryption": "none"}]
                    }]
                  },
                  "streamSettings": {
                    "network": "tcp",
                    "security": "reality",
                    "realitySettings": {
                      "serverName": "cdn.example.test",
                      "publicKey": "public-key",
                      "shortId": "a1b2",
                      "fingerprint": "chrome"
                    }
                  }
                }]
              }
            ]
        """
        private const val NODE_A =
            "vless://11111111-1111-1111-1111-111111111111@a.example.com:443" +
                "?security=tls&type=ws&path=%2Fws#Node%20A"
        private const val NODE_B =
            "vless://22222222-2222-2222-2222-222222222222@b.example.com:8443" +
                "?security=tls&type=ws&path=%2Fws#Node%20B"
    }
}
