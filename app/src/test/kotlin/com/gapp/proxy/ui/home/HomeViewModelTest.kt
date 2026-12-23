package com.gapp.proxy.ui.home

import app.cash.turbine.ReceiveTurbine
import app.cash.turbine.test
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.BatchPingItem
import com.gapp.proxy.core.xray.BatchPingResult
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.data.repository.PingRepository
import com.gapp.proxy.data.repository.SubscriptionRepository
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.ui.navigation.Route
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeViewModelTest {
    private val testDispatcher = UnconfinedTestDispatcher()
    private lateinit var vpnController: FakeVpnController
    private lateinit var nodeRepository: FakeNodeRepository
    private lateinit var subscriptionRepository: FakeSubscriptionRepository
    private lateinit var pingRepository: FakePingRepository
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var viewModel: HomeViewModel

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        vpnController = FakeVpnController()
        nodeRepository = FakeNodeRepository()
        subscriptionRepository = FakeSubscriptionRepository()
        pingRepository = FakePingRepository()
        settingsStore = FakeSettingsStore()
        viewModel = HomeViewModel(
            vpnController = vpnController,
            nodeRepository = nodeRepository,
            subscriptionRepository = subscriptionRepository,
            pingRepository = pingRepository,
            settingsStore = settingsStore,
        )
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun uiState_combinesDataAndFiltersNodesBySubscription() = runTest {
        val subA = subscription(1L, "Provider A")
        val subB = subscription(2L, "Provider B")
        val nodeA = node(10L, subscriptionId = subA.id, remark = "Node A", latencyMs = 40)
        val nodeB = node(11L, subscriptionId = subB.id, remark = "Node B")
        val standalone = node(12L, subscriptionId = null, remark = "Standalone")
        subscriptionRepository.subscriptionsFlow.value = listOf(subA, subB)
        nodeRepository.nodesFlow.value = listOf(nodeA, nodeB, standalone)
        vpnController.vpnState.value = VpnState.Connected(nodeA.id, nodeA.remark, 123L)
        vpnController.trafficFlow.value = TrafficSnapshot(
            uplinkBps = 1_000L,
            downlinkBps = 2_000L,
            totalUplinkBytes = 10_000L,
            totalDownlinkBytes = 20_000L,
        )
        settingsStore.replaceAll(
            AppSettings(
                selectedNodeId = nodeA.id,
                pingUrl = "https://example.com/generate_204",
                mixedInboundPort = 11223,
            ),
        )

        viewModel.uiState.test {
            val all = awaitMatching {
                it.vpnState is VpnState.Connected && it.nodes.size == 3
            }
            assertTrue(all.isConnected)
            assertEquals(nodeA.id, all.selectedNodeId)
            assertEquals(listOf(subA, subB), all.subscriptions)
            assertEquals("https://example.com/generate_204", all.settings.pingUrl)
            assertEquals(11223, all.settings.mixedInboundPort)
            assertEquals(1_000L, all.traffic.uplinkBps)
            assertEquals(2_000L, all.traffic.downlinkBps)

            viewModel.selectSubscriptionFilter(subA.id)
            val filtered = awaitMatching {
                it.selectedSubscriptionId == subA.id && it.nodes.map { node -> node.id } == listOf(nodeA.id)
            }
            assertEquals(listOf(nodeA.id), filtered.nodes.map { it.id })

            viewModel.selectSubscriptionFilter(null)
            val unfiltered = awaitMatching {
                it.selectedSubscriptionId == null && it.nodes.size == 3
            }
            assertEquals(listOf(nodeA.id, nodeB.id, standalone.id), unfiltered.nodes.map { it.id })
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun selectNode_persistsSelectionAndReloadsActiveTunnel() = runTest {
        val node = node(1L, remark = "Selected")
        nodeRepository.nodesFlow.value = listOf(node)
        vpnController.vpnState.value = VpnState.Connected(node.id, node.remark, 1L)

        viewModel.uiState.test {
            awaitMatching { it.vpnState is VpnState.Connected && it.selectedNodeId == null }

            viewModel.selectNode(node.id)

            val state = awaitMatching { it.selectedNodeId == node.id }
            assertEquals(node.id, state.selectedNodeId)
            assertEquals(node.id, settingsStore.getSnapshot().selectedNodeId)
            assertEquals(1, vpnController.reloadCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun toggleConnection_delegatesToVpnController() = runTest {
        viewModel.uiState.test {
            awaitMatching { it.vpnState is VpnState.Disconnected }

            viewModel.toggleConnection()

            awaitMatching { it.vpnState is VpnState.Connected }
            assertEquals(1, vpnController.toggleCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun importClipboard_subscriptionUrlCallsSubscriptionRepository() = runTest {
        viewModel.uiState.test {
            awaitMatching { it.subscriptions.isEmpty() }

            viewModel.importClipboard("  https://sub.example.com/path?token=1  ")

            val state = awaitMatching { it.message?.startsWith("Imported subscription") == true }
            val call = subscriptionRepository.addCalls.single()
            assertEquals("sub.example.com", call.name)
            assertEquals("https://sub.example.com/path?token=1", call.url)
            assertTrue(call.autoUpdate)
            assertEquals(24, call.intervalHours)
            assertEquals("Imported subscription: sub.example.com", state.message)
            assertEquals(listOf("https://sub.example.com/path?token=1"), state.subscriptions.map { it.url })
            assertTrue(nodeRepository.importCalls.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun importClipboard_proxyUriCallsNodeRepository() = runTest {
        nodeRepository.importResult = Result.success(3)
        val rawText = "vless://11111111-1111-4111-8111-111111111111@host.example.com:443#Node"

        viewModel.uiState.test {
            awaitMatching { it.nodes.isEmpty() }

            viewModel.importClipboard("  $rawText  ")

            val state = awaitMatching { it.message == "Imported 3 nodes" }
            assertEquals("Imported 3 nodes", state.message)
            assertEquals(listOf(rawText), nodeRepository.importCalls)
            assertTrue(subscriptionRepository.addCalls.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun importClipboard_emptyClipboardShowsMessageWithoutImport() = runTest {
        viewModel.uiState.test {
            awaitMatching { it.message == null }

            viewModel.importClipboard("   ")

            val state = awaitMatching { it.message == "Clipboard is empty" }
            assertEquals("Clipboard is empty", state.message)
            assertTrue(nodeRepository.importCalls.isEmpty())
            assertTrue(subscriptionRepository.addCalls.isEmpty())
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun importClipboard_failurePublishesRepositoryError() = runTest {
        nodeRepository.importResult = Result.failure(IllegalArgumentException("No valid nodes found"))

        viewModel.uiState.test {
            awaitMatching { it.message == null }

            viewModel.importClipboard("not-a-proxy-uri")

            val state = awaitMatching { it.message == "No valid nodes found" }
            assertEquals("No valid nodes found", state.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pingActiveTunnel_usesSettingsAndPublishesLatency() = runTest {
        vpnController.vpnState.value = VpnState.Connected(1L, "Connected", 1L)
        settingsStore.replaceAll(
            AppSettings(
                mixedInboundPort = 10809,
                pingUrl = "https://example.com/generate_204",
            ),
        )
        val gate = CompletableDeferred<Unit>()
        pingRepository.activeGate = gate
        pingRepository.activeResult = Result.success(87)

        viewModel.uiState.test {
            awaitMatching { it.vpnState is VpnState.Connected && it.settings.mixedInboundPort == 10809 }

            viewModel.pingActiveTunnel()

            val running = awaitMatching { it.isActivePingRunning }
            assertNull(running.activePingLatencyMs)
            val call = pingRepository.activeCalls.single()
            assertEquals(10809, call.mixedPort)
            assertEquals("https://example.com/generate_204", call.pingUrl)
            assertEquals(5_000, call.timeoutMs)

            gate.complete(Unit)

            val done = awaitMatching { !it.isActivePingRunning && it.activePingLatencyMs == 87 }
            assertEquals(87, done.activePingLatencyMs)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pingActiveTunnel_failurePublishesMinusOneAndMessage() = runTest {
        pingRepository.activeResult = Result.failure(IllegalStateException("timeout"))

        viewModel.uiState.test {
            awaitMatching { !it.isActivePingRunning }

            viewModel.pingActiveTunnel()

            val state = awaitMatching {
                !it.isActivePingRunning && it.activePingLatencyMs == -1
            }
            assertEquals(-1, state.activePingLatencyMs)
            assertEquals("timeout", state.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pingAllNodes_usesSelectedSubscriptionAndPublishesResult() = runTest {
        viewModel.selectSubscriptionFilter(7L)
        val gate = CompletableDeferred<Unit>()
        pingRepository.allGate = gate
        pingRepository.allResult = Result.success(mapOf(1L to 25, 2L to -1))

        viewModel.uiState.test {
            awaitMatching { it.selectedSubscriptionId == 7L }

            viewModel.pingAllNodes()

            val running = awaitMatching { it.isBatchPinging }
            assertTrue(running.isBatchPinging)
            assertEquals(listOf<Long?>(7L), pingRepository.allCalls)

            gate.complete(Unit)

            val done = awaitMatching {
                !it.isBatchPinging && it.message == "Pinged 2 nodes, 1 failed"
            }
            assertEquals("Pinged 2 nodes, 1 failed", done.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun pingAllNodes_successMessageWithoutFailures() = runTest {
        pingRepository.allResult = Result.success(mapOf(1L to 25, 2L to 35))

        viewModel.uiState.test {
            awaitMatching { it.message == null }

            viewModel.pingAllNodes()

            val done = awaitMatching { it.message == "Pinged 2 nodes" }
            assertEquals(listOf<Long?>(null), pingRepository.allCalls)
            assertEquals("Pinged 2 nodes", done.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun sortNodesByLatency_delegatesAndUpdatesVisibleOrder() = runTest {
        val slow = node(1L, remark = "Slow", latencyMs = 300, sortOrder = 0)
        val fast = node(2L, remark = "Fast", latencyMs = 20, sortOrder = 1)
        val untested = node(3L, remark = "Untested", latencyMs = null, sortOrder = 0)
        val failed = node(4L, remark = "Failed", latencyMs = -1, sortOrder = 0)
        nodeRepository.nodesFlow.value = listOf(slow, fast, untested, failed)

        viewModel.uiState.test {
            awaitMatching { it.nodes.map { node -> node.id } == listOf(1L, 2L, 3L, 4L) }

            viewModel.sortNodesByLatency()

            val sorted = awaitMatching {
                it.nodes.map { node -> node.id } == listOf(fast.id, slow.id, untested.id, failed.id)
            }
            assertEquals(listOf(fast.id, slow.id, untested.id, failed.id), sorted.nodes.map { it.id })
            assertEquals(1, nodeRepository.sortCalls)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun deleteNode_deletesNodeAndClearsSelectionWhenSelected() = runTest {
        val nodeA = node(1L, remark = "A")
        val nodeB = node(2L, remark = "B")
        nodeRepository.nodesFlow.value = listOf(nodeA, nodeB)
        settingsStore.replaceAll(AppSettings(selectedNodeId = nodeA.id))

        viewModel.uiState.test {
            awaitMatching { it.nodes.size == 2 && it.selectedNodeId == nodeA.id }

            viewModel.deleteNode(nodeA.id)

            val state = awaitMatching {
                it.nodes.map { node -> node.id } == listOf(nodeB.id) && it.selectedNodeId == null
            }
            assertFalse(state.nodes.any { it.id == nodeA.id })
            assertNull(state.selectedNodeId)
            assertEquals(listOf(nodeA.id), nodeRepository.deleteCalls)
            assertNull(settingsStore.getSnapshot().selectedNodeId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun deleteNode_keepsSelectionWhenDeletingDifferentNode() = runTest {
        val nodeA = node(1L, remark = "A")
        val nodeB = node(2L, remark = "B")
        nodeRepository.nodesFlow.value = listOf(nodeA, nodeB)
        settingsStore.replaceAll(AppSettings(selectedNodeId = nodeA.id))

        viewModel.uiState.test {
            awaitMatching { it.nodes.size == 2 && it.selectedNodeId == nodeA.id }

            viewModel.deleteNode(nodeB.id)

            val state = awaitMatching { it.nodes.map { node -> node.id } == listOf(nodeA.id) }
            assertEquals(nodeA.id, state.selectedNodeId)
            assertEquals(listOf(nodeB.id), nodeRepository.deleteCalls)
            assertEquals(nodeA.id, settingsStore.getSnapshot().selectedNodeId)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun consumeMessage_clearsPendingMessage() = runTest {
        viewModel.importClipboard("")

        viewModel.uiState.test {
            val withMessage = awaitMatching { it.message == "Clipboard is empty" }
            assertEquals("Clipboard is empty", withMessage.message)

            viewModel.consumeMessage()

            val cleared = awaitMatching { it.message == null }
            assertNull(cleared.message)
            cancelAndIgnoreRemainingEvents()
        }
    }

    @Test
    fun routes_roundTripSerialization() {
        val json = Json
        val routes: List<Route> = listOf(
            Route.Home,
            Route.Subscriptions,
            Route.QrScanner,
            Route.Routing,
            Route.AppPicker,
            Route.Settings,
            Route.Logs,
        )

        routes.forEach { route ->
            val encoded = json.encodeToString<Route>(route)
            assertEquals(route, json.decodeFromString<Route>(encoded))
        }
    }

    private suspend fun ReceiveTurbine<HomeUiState>.awaitMatching(
        predicate: (HomeUiState) -> Boolean,
    ): HomeUiState {
        while (true) {
            val item = awaitItem()
            if (predicate(item)) return item
        }
    }

    private fun subscription(id: Long, name: String): SubscriptionEntity =
        SubscriptionEntity(
            id = id,
            name = name,
            url = "https://example.com/$name",
        )

    private fun node(
        id: Long,
        subscriptionId: Long? = null,
        remark: String = "Node $id",
        address: String = "node$id.example.com",
        port: Int = 443,
        latencyMs: Int? = null,
        sortOrder: Int = 0,
    ): NodeEntity {
        val config = NodeConfig(
            protocol = Protocol.VLESS,
            remark = remark,
            address = address,
            port = port,
            uuid = "00000000-0000-0000-0000-${id.toString().padStart(12, '0')}",
        )
        return NodeEntity(
            id = id,
            subscriptionId = subscriptionId,
            remark = remark,
            protocol = Protocol.VLESS,
            address = address,
            port = port,
            rawUri = "vless://${config.uuid}@$address:$port#${remark.replace(' ', '_')}",
            configJson = TEST_JSON.encodeToString(config),
            latencyMs = latencyMs,
            sortOrder = sortOrder,
        )
    }

    private data class AddCall(
        val name: String,
        val url: String,
        val autoUpdate: Boolean,
        val intervalHours: Int,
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

    private class FakeVpnController(
        initial: VpnState = VpnState.Disconnected,
    ) : VpnController {
        override val vpnState: MutableStateFlow<VpnState> = MutableStateFlow(initial)
        override val trafficFlow: MutableStateFlow<TrafficSnapshot> = MutableStateFlow(TrafficSnapshot())

        var toggleCalls: Int = 0
        var reloadCalls: Int = 0
        var stopCalls: Int = 0
        var networkChangeCalls: Int = 0
        val batchCalls = mutableListOf<Pair<List<BatchPingItem>, String>>()

        override fun connectSelected() {
            vpnState.value = VpnState.Connecting(FAKE_NODE_ID, FAKE_NODE_REMARK)
        }

        override fun disconnect() {
            vpnState.value = VpnState.Disconnected
        }

        override fun toggle() {
            toggleCalls += 1
            vpnState.value = when (vpnState.value) {
                is VpnState.Connected, is VpnState.Connecting -> VpnState.Disconnected
                is VpnState.Disconnected, is VpnState.Error ->
                    VpnState.Connected(FAKE_NODE_ID, FAKE_NODE_REMARK, 1L)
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
            batchCalls += items.toList() to url
            return Result.success(items.map { BatchPingResult(it.nodeId, 1) })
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

    private class FakeNodeRepository(
        initial: List<NodeEntity> = emptyList(),
    ) : NodeRepository {
        val nodesFlow = MutableStateFlow(initial)
        val importCalls = mutableListOf<String>()
        val deleteCalls = mutableListOf<Long>()
        var sortCalls: Int = 0
        var importResult: Result<Int> = Result.success(0)

        override fun observeNodes(): Flow<List<NodeEntity>> = nodesFlow

        override suspend fun getNode(id: Long): NodeEntity? =
            nodesFlow.value.firstOrNull { it.id == id }

        override suspend fun getNodeConfig(id: Long): NodeConfig? =
            getNode(id)?.let { node ->
                runCatching { TEST_JSON.decodeFromString<NodeConfig>(node.configJson) }.getOrNull()
            }

        override suspend fun importUris(rawText: String, subscriptionId: Long?): Result<Int> {
            importCalls += rawText
            return importResult
        }

        override suspend fun deleteNode(id: Long) {
            deleteCalls += id
            nodesFlow.update { nodes -> nodes.filterNot { it.id == id } }
        }

        override suspend fun sortNodesByLatency() {
            sortCalls += 1
            nodesFlow.update { nodes ->
                nodes.sortedWith(
                    compareBy<NodeEntity> { latencyRank(it.latencyMs) }
                        .thenBy { positiveLatency(it.latencyMs) }
                        .thenBy { it.sortOrder }
                        .thenBy { it.id },
                )
            }
        }

        private fun latencyRank(latencyMs: Int?): Int = when {
            latencyMs == null -> 1
            latencyMs > 0 -> 0
            else -> 2
        }

        private fun positiveLatency(latencyMs: Int?): Int =
            if (latencyMs != null && latencyMs > 0) latencyMs else Int.MAX_VALUE
    }

    private class FakeSubscriptionRepository(
        initial: List<SubscriptionEntity> = emptyList(),
    ) : SubscriptionRepository {
        val subscriptionsFlow = MutableStateFlow(initial)
        val addCalls = mutableListOf<AddCall>()
        var nextId: Long = (initial.maxOfOrNull { it.id } ?: 0L) + 1L

        override fun observeSubscriptions(): Flow<List<SubscriptionEntity>> = subscriptionsFlow

        override suspend fun addAndRefresh(
            name: String,
            url: String,
            autoUpdate: Boolean,
            intervalHours: Int,
        ): Result<SubscriptionEntity> {
            addCalls += AddCall(name, url, autoUpdate, intervalHours)
            val entity = SubscriptionEntity(
                id = nextId++,
                name = name,
                url = url,
                autoUpdateEnabled = autoUpdate,
                updateIntervalHours = intervalHours,
            )
            subscriptionsFlow.update { subscriptions -> subscriptions + entity }
            return Result.success(entity)
        }

        override suspend fun refreshSubscription(subscriptionId: Long): Result<Int> {
            val exists = subscriptionsFlow.value.any { it.id == subscriptionId }
            return if (exists) {
                Result.success(0)
            } else {
                Result.failure(NoSuchElementException("Subscription $subscriptionId not found"))
            }
        }

        override suspend fun refreshAllAutoEnabled(): Result<Int> =
            Result.success(subscriptionsFlow.value.count { it.autoUpdateEnabled })

        override suspend fun deleteSubscription(entity: SubscriptionEntity) {
            subscriptionsFlow.update { subscriptions -> subscriptions.filterNot { it.id == entity.id } }
        }
    }

    private class FakePingRepository : PingRepository {
        data class ActiveCall(
            val mixedPort: Int,
            val pingUrl: String,
            val timeoutMs: Int,
        )

        val activeCalls = mutableListOf<ActiveCall>()
        val singleCalls = mutableListOf<Long>()
        val allCalls = mutableListOf<Long?>()
        var activeResult: Result<Int> = Result.success(50)
        var singleResult: Result<Int> = Result.success(50)
        var allResult: Result<Map<Long, Int>> = Result.success(emptyMap())
        var activeGate: CompletableDeferred<Unit>? = null
        var singleGate: CompletableDeferred<Unit>? = null
        var allGate: CompletableDeferred<Unit>? = null

        override suspend fun pingActiveTunnel(
            mixedPort: Int,
            pingUrl: String,
            timeoutMs: Int,
        ): Result<Int> {
            activeCalls += ActiveCall(mixedPort, pingUrl, timeoutMs)
            activeGate?.await()
            return activeResult
        }

        override suspend fun pingSingleNode(nodeId: Long): Result<Int> {
            singleCalls += nodeId
            singleGate?.await()
            return singleResult
        }

        override suspend fun pingAllNodes(subscriptionId: Long?): Result<Map<Long, Int>> {
            allCalls += subscriptionId
            allGate?.await()
            return allResult
        }
    }

    private companion object {
        val TEST_JSON = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}
