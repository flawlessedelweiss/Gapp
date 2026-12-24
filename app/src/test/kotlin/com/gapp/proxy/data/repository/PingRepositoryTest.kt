package com.gapp.proxy.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.BatchPingItem
import com.gapp.proxy.core.xray.BatchPingResult
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.service.VpnController
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
class PingRepositoryTest {
    private lateinit var server: MockWebServer
    private lateinit var proxy: TestSocks5Proxy
    private lateinit var database: GappDatabase
    private lateinit var subscriptionDao: SubscriptionDao
    private lateinit var nodeDao: NodeDao
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var httpClient: OkHttpClient
    private lateinit var geoAssetManager: GeoAssetManager
    private lateinit var vpnController: FakeVpnController
    private lateinit var repository: PingRepositoryImpl

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        proxy = TestSocks5Proxy()
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GappDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        subscriptionDao = database.subscriptionDao()
        nodeDao = database.nodeDao()
        settingsStore = FakeSettingsStore()
        httpClient = OkHttpClient.Builder().build()
        geoAssetManager = GeoAssetManager(context, httpClient)
        vpnController = FakeVpnController()
        repository = PingRepositoryImpl(
            nodeDao = nodeDao,
            settingsStore = settingsStore,
            vpnController = vpnController,
            geoAssetManager = geoAssetManager,
            httpClient = httpClient,
        )
    }

    @After
    fun tearDown() {
        httpClient.connectionPool.evictAll()
        proxy.close()
        server.shutdown()
        database.close()
        httpClient.dispatcher.executorService.shutdown()
    }

    @Test
    fun pingActiveTunnel_measuresHttp204LatencyThroughSocksProxy() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(204)
                .setHeadersDelay(80, TimeUnit.MILLISECONDS),
        )

        val result = repository.pingActiveTunnel(
            mixedPort = proxy.port,
            pingUrl = server.url("/generate_204").toString(),
            timeoutMs = 3_000,
        )

        assertTrue(result.isSuccess)
        val latency = result.getOrThrow()
        assertTrue("Expected latency >= 50ms but was $latency", latency >= 50)
        assertTrue("Expected latency < 3000ms but was $latency", latency < 3_000)
        assertTrue(proxy.acceptedConnections > 0)
        val request = server.takeRequest(2, TimeUnit.SECONDS)
        assertNotNull(request)
        assertEquals("GET", request!!.method)
        assertEquals("/generate_204", request.path)
    }

    @Test
    fun pingActiveTunnel_returnsFailureForNonSuccessHttpStatus() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(500))

        val result = repository.pingActiveTunnel(
            mixedPort = proxy.port,
            pingUrl = server.url("/failure").toString(),
            timeoutMs = 2_000,
        )

        assertTrue(result.isFailure)
    }

    @Test
    fun pingActiveTunnel_returnsFailureWhenRequestTimesOut() = runBlocking {
        server.enqueue(
            MockResponse()
                .setResponseCode(204)
                .setHeadersDelay(500, TimeUnit.MILLISECONDS),
        )
        val startedNs = System.nanoTime()

        val result = repository.pingActiveTunnel(
            mixedPort = proxy.port,
            pingUrl = server.url("/timeout").toString(),
            timeoutMs = 100,
        )

        val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000L
        assertTrue(result.isFailure)
        assertTrue("Expected timeout to finish quickly but took ${elapsedMs}ms", elapsedMs < 1_500)
    }

    @Test
    fun pingSingleNode_usesActiveTunnelWhenConnectedAndPersistsLatency() = runBlocking {
        val nodeId = insertNode(remark = "Connected", address = "connected.example.com")
        settingsStore.replaceAll(
            AppSettings(
                selectedNodeId = nodeId,
                mixedInboundPort = proxy.port,
                pingUrl = server.url("/generate_204").toString(),
            ),
        )
        vpnController.vpnState.value = VpnState.Connected(nodeId, "Connected", 1L)
        server.enqueue(
            MockResponse()
                .setResponseCode(204)
                .setHeadersDelay(60, TimeUnit.MILLISECONDS),
        )

        val result = repository.pingSingleNode(nodeId)

        assertTrue(result.isSuccess)
        val latency = result.getOrThrow()
        assertTrue("Expected active latency >= 30ms but was $latency", latency >= 30)
        assertEquals(latency, nodeDao.getById(nodeId)!!.latencyMs)
        assertTrue(proxy.acceptedConnections > 0)
        assertTrue(vpnController.batchCalls.isEmpty())
        assertEquals("/generate_204", server.takeRequest(2, TimeUnit.SECONDS)?.path)
    }

    @Test
    fun pingSingleNode_usesBatchPingWhenDisconnectedAndPersistsLatency() = runBlocking {
        val nodeId = insertNode(remark = "Batch", address = "batch.example.com")
        vpnController.batchResult = Result.success(listOf(BatchPingResult(nodeId, 123)))

        val result = repository.pingSingleNode(nodeId)

        assertEquals(123, result.getOrThrow())
        assertEquals(123, nodeDao.getById(nodeId)!!.latencyMs)
        val call = vpnController.batchCalls.single()
        val settings = settingsStore.getSnapshot()
        assertEquals(settings.pingUrl, call.url)
        assertEquals(1, call.items.size)
        assertEquals(nodeId, call.items.single().nodeId)
        assertEquals("proxy", call.items.single().outboundTag)
        val root = TEST_JSON.parseToJsonElement(call.items.single().xrayJson).jsonObject
        assertFalse(root.containsKey("inbounds"))
        val outbound = root.getValue("outbounds").jsonArray[0].jsonObject
        assertEquals("proxy", outbound.getValue("tag").jsonPrimitive.content)
        assertEquals("batch.example.com", outbound.getValue("settings").jsonObject.getValue("address").jsonPrimitive.content)
        assertEquals(
            geoAssetManager.geoDir.absolutePath,
            root.getValue("env").jsonObject.getValue("xray.location.asset").jsonPrimitive.content,
        )
    }

    @Test
    fun pingSingleNode_mapsBatchFailureToMinusOneAndPersists() = runBlocking {
        val nodeId = insertNode(remark = "Failing", address = "fail.example.com")
        vpnController.batchResult = Result.failure<List<BatchPingResult>>(IOException("batch failed"))

        val result = repository.pingSingleNode(nodeId)

        assertEquals(-1, result.getOrThrow())
        assertEquals(-1, nodeDao.getById(nodeId)!!.latencyMs)
        assertEquals(1, vpnController.batchCalls.size)
    }

    @Test
    fun pingSingleNode_mapsNativePingFailureSentinelsToMinusOne() = runBlocking {
        val errorNodeId = insertNode(remark = "Error", address = "error.example.com")
        vpnController.batchResult = Result.success(listOf(BatchPingResult(errorNodeId, 10_000)))

        assertEquals(-1, repository.pingSingleNode(errorNodeId).getOrThrow())
        assertEquals(-1, nodeDao.getById(errorNodeId)!!.latencyMs)

        val timeoutNodeId = insertNode(remark = "Timeout", address = "timeout.example.com")
        vpnController.batchResult = Result.success(listOf(BatchPingResult(timeoutNodeId, 11_000)))

        assertEquals(-1, repository.pingSingleNode(timeoutNodeId).getOrThrow())
        assertEquals(-1, nodeDao.getById(timeoutNodeId)!!.latencyMs)
    }

    @Test
    fun pingSingleNode_returnsFailureWhenNodeDoesNotExist() = runBlocking {
        val result = repository.pingSingleNode(9_999L)

        assertTrue(result.isFailure)
        assertTrue(vpnController.batchCalls.isEmpty())
    }

    @Test
    fun pingSingleNode_mapsInvalidNodeConfigurationToMinusOneWithoutBatchCall() = runBlocking {
        val nodeId = insertNode(
            remark = "Invalid",
            address = "invalid.example.com",
            configJson = "{not-json",
        )

        val result = repository.pingSingleNode(nodeId)

        assertEquals(-1, result.getOrThrow())
        assertEquals(-1, nodeDao.getById(nodeId)!!.latencyMs)
        assertTrue(vpnController.batchCalls.isEmpty())
    }

    @Test
    fun pingAllNodes_filtersBySubscriptionPingsValidNodesAndPersistsLatencies() = runBlocking {
        val targetSubId = insertSubscription("target")
        val otherSubId = insertSubscription("other")
        val nodeA = insertNode(
            subscriptionId = targetSubId,
            remark = "A",
            address = "a.example.com",
            sortOrder = 0,
        )
        val nodeB = insertNode(
            subscriptionId = targetSubId,
            remark = "B",
            address = "b.example.com",
            sortOrder = 1,
        )
        val invalidNode = insertNode(
            subscriptionId = targetSubId,
            remark = "Broken",
            address = "broken.example.com",
            configJson = "{invalid",
            sortOrder = 2,
        )
        val otherNode = insertNode(
            subscriptionId = otherSubId,
            remark = "Other",
            address = "other.example.com",
            sortOrder = 0,
        )
        vpnController.batchResult = Result.success(
            listOf(
                BatchPingResult(nodeA, 77),
                BatchPingResult(nodeB, 21),
            ),
        )

        val result = repository.pingAllNodes(targetSubId)

        assertEquals(mapOf(nodeA to 77, nodeB to 21, invalidNode to -1), result.getOrThrow())
        assertEquals(77, nodeDao.getById(nodeA)!!.latencyMs)
        assertEquals(21, nodeDao.getById(nodeB)!!.latencyMs)
        assertEquals(-1, nodeDao.getById(invalidNode)!!.latencyMs)
        assertNull(nodeDao.getById(otherNode)!!.latencyMs)

        val call = vpnController.batchCalls.single()
        assertEquals(settingsStore.getSnapshot().pingUrl, call.url)
        assertEquals(5, call.timeoutSec)
        assertEquals(listOf(nodeA, nodeB), call.items.map { it.nodeId })
        assertTrue(call.items.all { it.outboundTag == "proxy" })
        val root = TEST_JSON.parseToJsonElement(call.items[0].xrayJson).jsonObject
        assertFalse(root.containsKey("inbounds"))
        val outbound = root.getValue("outbounds").jsonArray[0].jsonObject
        assertEquals("proxy", outbound.getValue("tag").jsonPrimitive.content)
        assertEquals("a.example.com", outbound.getValue("settings").jsonObject.getValue("address").jsonPrimitive.content)
        assertEquals(
            geoAssetManager.geoDir.absolutePath,
            root.getValue("env").jsonObject.getValue("xray.location.asset").jsonPrimitive.content,
        )
    }

    @Test
    fun pingAllNodes_mapsBatchFailureToMinusOneForAllTargets() = runBlocking {
        val subId = insertSubscription("failing")
        val nodeA = insertNode(subscriptionId = subId, remark = "A", address = "a.example.com")
        val nodeB = insertNode(subscriptionId = subId, remark = "B", address = "b.example.com")
        vpnController.batchResult = Result.failure<List<BatchPingResult>>(IOException("offline"))

        val result = repository.pingAllNodes(subId)

        assertEquals(mapOf(nodeA to -1, nodeB to -1), result.getOrThrow())
        assertEquals(-1, nodeDao.getById(nodeA)!!.latencyMs)
        assertEquals(-1, nodeDao.getById(nodeB)!!.latencyMs)
        assertEquals(1, vpnController.batchCalls.size)
    }

    @Test
    fun pingAllNodes_returnsEmptyMapWhenSubscriptionHasNoNodes() = runBlocking {
        val subId = insertSubscription("empty")
        val otherNode = insertNode(remark = "Standalone", address = "standalone.example.com")

        val result = repository.pingAllNodes(subId)

        assertEquals(emptyMap<Long, Int>(), result.getOrThrow())
        assertTrue(vpnController.batchCalls.isEmpty())
        assertNull(nodeDao.getById(otherNode)!!.latencyMs)
    }

    @Test
    fun pingAllNodes_withoutSubscriptionIncludesStandaloneAndSubscribedNodes() = runBlocking {
        val subId = insertSubscription("mixed")
        val subscribedNode = insertNode(
            subscriptionId = subId,
            remark = "Subscribed",
            address = "subscribed.example.com",
            sortOrder = 0,
        )
        val standaloneNode = insertNode(
            remark = "Standalone",
            address = "standalone.example.com",
            sortOrder = 0,
        )
        vpnController.batchResult = Result.success(
            listOf(
                BatchPingResult(subscribedNode, 31),
                BatchPingResult(standaloneNode, 44),
            ),
        )

        val result = repository.pingAllNodes()

        assertEquals(mapOf(subscribedNode to 31, standaloneNode to 44), result.getOrThrow())
        assertEquals(listOf(subscribedNode, standaloneNode), vpnController.batchCalls.single().items.map { it.nodeId })
        assertEquals(31, nodeDao.getById(subscribedNode)!!.latencyMs)
        assertEquals(44, nodeDao.getById(standaloneNode)!!.latencyMs)
    }

    private suspend fun insertSubscription(name: String): Long =
        subscriptionDao.upsert(
            SubscriptionEntity(
                name = name,
                url = "https://example.com/$name",
            ),
        )

    private suspend fun insertNode(
        subscriptionId: Long? = null,
        remark: String,
        address: String,
        configJson: String = validNodeConfigJson(address, remark),
        sortOrder: Int = 0,
    ): Long = nodeDao.upsert(
        NodeEntity(
            subscriptionId = subscriptionId,
            remark = remark,
            protocol = Protocol.VLESS,
            address = address,
            port = 443,
            rawUri = "vless://$address:443",
            configJson = configJson,
            sortOrder = sortOrder,
        ),
    )

    private fun validNodeConfigJson(address: String, remark: String): String =
        TEST_JSON.encodeToString(
            NodeConfig(
                protocol = Protocol.VLESS,
                remark = remark,
                address = address,
                port = 443,
                uuid = "11111111-1111-4111-8111-111111111111",
            ),
        )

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

    private data class BatchCall(
        val items: List<BatchPingItem>,
        val url: String,
        val timeoutSec: Int? = null,
    )

    private class FakeVpnController(
        initial: VpnState = VpnState.Disconnected,
    ) : VpnController {
        override val vpnState: MutableStateFlow<VpnState> = MutableStateFlow(initial)
        override val trafficFlow: MutableStateFlow<TrafficSnapshot> = MutableStateFlow(TrafficSnapshot())

        val batchCalls = mutableListOf<BatchCall>()
        var batchResult: Result<List<BatchPingResult>> = Result.success(emptyList())
        var reloadCalls: Int = 0
        var networkChangeCalls: Int = 0
        var stopCalls: Int = 0

        override fun connectSelected() {
            vpnState.value = VpnState.Connecting(FAKE_NODE_ID, FAKE_NODE_REMARK)
        }

        override fun disconnect() {
            vpnState.value = VpnState.Disconnected
        }

        override fun toggle() {
            vpnState.value = when (vpnState.value) {
                is VpnState.Connected, is VpnState.Connecting -> VpnState.Disconnected
                is VpnState.Disconnected, is VpnState.Error ->
                    VpnState.Connecting(FAKE_NODE_ID, FAKE_NODE_REMARK)
                is VpnState.Stopping -> VpnState.Disconnected
            }
        }

        override suspend fun reloadIfConnected() {
            reloadCalls += 1
        }

        override suspend fun startCoreSession(
            tunFd: Int,
            metricsPort: Int,
            logFilePath: String,
            protector: (Int) -> Boolean,
        ): Result<NodeConfig> {
            vpnState.value = VpnState.Connected(FAKE_NODE_ID, FAKE_NODE_REMARK, 1L)
            return Result.success(fakeNodeConfig())
        }

        override suspend fun stopCoreSession() {
            stopCalls += 1
            vpnState.value = VpnState.Disconnected
        }

        override suspend fun onDefaultNetworkChanged() {
            networkChangeCalls += 1
        }

        override fun updateTrafficSnapshot(snapshot: TrafficSnapshot) {
            trafficFlow.value = snapshot
        }

        override suspend fun runProtectedBatchPing(
            items: List<BatchPingItem>,
            url: String,
        ): Result<List<BatchPingResult>> {
            batchCalls += BatchCall(items.toList(), url)
            return batchResult
        }

        override suspend fun runProtectedBatchPingWithProgress(
            items: List<BatchPingItem>,
            url: String,
            timeoutSec: Int,
            onBatchResults: suspend (List<BatchPingResult>) -> Unit,
        ): Result<List<BatchPingResult>> {
            batchCalls += BatchCall(items.toList(), url, timeoutSec)
            batchResult.getOrNull()?.let { onBatchResults(it) }
            return batchResult
        }

        private fun fakeNodeConfig(): NodeConfig = NodeConfig(
            protocol = Protocol.VLESS,
            remark = FAKE_NODE_REMARK,
            address = "127.0.0.1",
            port = 443,
            uuid = "00000000-0000-0000-0000-000000000000",
        )

        private companion object {
            const val FAKE_NODE_ID = 1L
            const val FAKE_NODE_REMARK = "Fake"
        }
    }

    private class TestSocks5Proxy : Closeable {
        private val serverSocket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        private val clients: MutableSet<Socket> = Collections.synchronizedSet(HashSet())
        private val executor = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "test-socks5-worker").apply { isDaemon = true }
        }
        private val accepted = AtomicInteger(0)

        val port: Int get() = serverSocket.localPort
        val acceptedConnections: Int get() = accepted.get()

        private val acceptThread: Thread = Thread({
            while (!serverSocket.isClosed) {
                val client = try {
                    serverSocket.accept()
                } catch (_: IOException) {
                    break
                }
                accepted.incrementAndGet()
                clients += client
                executor.execute { handle(client) }
            }
        }, "test-socks5-accept").apply {
            isDaemon = true
            start()
        }

        override fun close() {
            closeQuietly(serverSocket)
            val openClients = synchronized(clients) { clients.toList() }
            openClients.forEach { closeQuietly(it) }
            clients.clear()
            executor.shutdownNow()
            acceptThread.interrupt()
        }

        private fun handle(client: Socket) {
            try {
                val input = BufferedInputStream(client.getInputStream())
                val output = BufferedOutputStream(client.getOutputStream())
                val greeting = ByteArray(2)
                readFully(input, greeting)
                if (greeting[0].toInt() != SOCKS_VERSION) return
                val methodCount = greeting[1].toInt() and 0xFF
                readFully(input, ByteArray(methodCount))
                output.write(byteArrayOf(SOCKS_VERSION.toByte(), 0))
                output.flush()

                val request = ByteArray(4)
                readFully(input, request)
                if (request[0].toInt() != SOCKS_VERSION || request[1].toInt() != CONNECT_COMMAND) {
                    output.write(byteArrayOf(SOCKS_VERSION.toByte(), 7, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()
                    return
                }
                val host = when (request[3].toInt() and 0xFF) {
                    ATYP_IPV4 -> {
                        val bytes = ByteArray(4)
                        readFully(input, bytes)
                        InetAddress.getByAddress(bytes).hostAddress ?: return
                    }
                    ATYP_DOMAIN -> {
                        val length = input.read()
                        if (length < 0) return
                        val bytes = ByteArray(length)
                        readFully(input, bytes)
                        String(bytes, Charsets.UTF_8)
                    }
                    ATYP_IPV6 -> {
                        val bytes = ByteArray(16)
                        readFully(input, bytes)
                        InetAddress.getByAddress(bytes).hostAddress ?: return
                    }
                    else -> return
                }
                val portBytes = ByteArray(2)
                readFully(input, portBytes)
                val targetPort = ((portBytes[0].toInt() and 0xFF) shl 8) or
                    (portBytes[1].toInt() and 0xFF)
                val upstream = Socket()
                clients += upstream
                try {
                    upstream.connect(InetSocketAddress(host, targetPort), CONNECT_TIMEOUT_MS)
                } catch (_: IOException) {
                    clients.remove(upstream)
                    closeQuietly(upstream)
                    output.write(byteArrayOf(SOCKS_VERSION.toByte(), 5, 0, 1, 0, 0, 0, 0, 0, 0))
                    output.flush()
                    return
                }
                output.write(byteArrayOf(SOCKS_VERSION.toByte(), 0, 0, 1, 0, 0, 0, 0, 0, 0))
                output.flush()

                val upstreamOutput = BufferedOutputStream(upstream.getOutputStream())
                Thread({
                    relay(upstream.getInputStream(), output, client, upstream)
                }, "test-socks5-downstream").apply {
                    isDaemon = true
                    start()
                }
                relay(input, upstreamOutput, upstream, client)
            } catch (_: IOException) {
            } finally {
                closeQuietly(client)
                clients.remove(client)
            }
        }

        private fun relay(
            source: InputStream,
            destination: OutputStream,
            sourceSocket: Socket,
            destinationSocket: Socket,
        ) {
            val buffer = ByteArray(RELAY_BUFFER_SIZE)
            try {
                while (true) {
                    val read = source.read(buffer)
                    if (read < 0) break
                    destination.write(buffer, 0, read)
                    destination.flush()
                }
            } catch (_: IOException) {
            } finally {
                closeQuietly(sourceSocket)
                closeQuietly(destinationSocket)
            }
        }

        private fun readFully(input: InputStream, target: ByteArray) {
            var offset = 0
            while (offset < target.size) {
                val read = input.read(target, offset, target.size - offset)
                if (read < 0) throw EOFException("Unexpected end of SOCKS5 stream")
                offset += read
            }
        }

        private fun closeQuietly(socket: Socket) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
        }

        private fun closeQuietly(socket: ServerSocket) {
            try {
                socket.close()
            } catch (_: IOException) {
            }
        }

        private companion object {
            const val SOCKS_VERSION = 5
            const val CONNECT_COMMAND = 1
            const val ATYP_IPV4 = 1
            const val ATYP_DOMAIN = 3
            const val ATYP_IPV6 = 4
            const val CONNECT_TIMEOUT_MS = 5_000
            const val RELAY_BUFFER_SIZE = 8_192
        }
    }

    private companion object {
        val TEST_JSON = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
