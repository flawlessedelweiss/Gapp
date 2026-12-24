package com.gapp.proxy.data.repository

import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.BatchPingItem
import com.gapp.proxy.core.xray.BatchPingResult
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.core.xray.XrayConfigBuilder
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.service.VpnController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Proxy
import java.util.concurrent.TimeUnit

interface PingRepository {
    suspend fun pingActiveTunnel(
        mixedPort: Int,
        pingUrl: String,
        timeoutMs: Int = 5000,
    ): Result<Int>

    suspend fun pingSingleNode(nodeId: Long): Result<Int>
    suspend fun pingAllNodes(subscriptionId: Long? = null): Result<Map<Long, Int>>
}

class PingRepositoryImpl(
    private val nodeDao: NodeDao,
    private val settingsStore: SettingsStore,
    private val vpnController: VpnController,
    private val geoAssetManager: GeoAssetManager,
    private val httpClient: OkHttpClient,
    private val configBuilder: XrayConfigBuilder = XrayConfigBuilder(),
    private val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true },
    private val nanoTime: () -> Long = System::nanoTime,
) : PingRepository {

    override suspend fun pingActiveTunnel(
        mixedPort: Int,
        pingUrl: String,
        timeoutMs: Int,
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            if (mixedPort !in 1..65535) {
                throw IllegalArgumentException("Invalid mixed port: $mixedPort")
            }
            val timeout = timeoutMs.coerceAtLeast(1).toLong()
            val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", mixedPort))
            val client = httpClient.newBuilder()
                .proxy(proxy)
                .connectTimeout(timeout, TimeUnit.MILLISECONDS)
                .readTimeout(timeout, TimeUnit.MILLISECONDS)
                .writeTimeout(timeout, TimeUnit.MILLISECONDS)
                .callTimeout(timeout, TimeUnit.MILLISECONDS)
                .build()
            val request = Request.Builder()
                .url(pingUrl)
                .get()
                .build()
            val startedNs = nanoTime()
            client.newCall(request).execute().use { response ->
                if (response.code !in 200..204) {
                    throw IOException("Unexpected HTTP status ${response.code}")
                }
                val elapsedMs = (nanoTime() - startedNs) / 1_000_000L
                elapsedMs.coerceIn(1L, Int.MAX_VALUE.toLong()).toInt()
            }
        }
    }

    override suspend fun pingSingleNode(nodeId: Long): Result<Int> = runCatching {
        val node = nodeDao.getById(nodeId)
            ?: throw NoSuchElementException("Node $nodeId not found")
        val settings = settingsStore.getSnapshot()
        val rawLatency = if (isNodeConnected(nodeId)) {
            pingActiveTunnel(settings.mixedInboundPort, settings.pingUrl).getOrElse { -1 }
        } else {
            pingSingleViaBatch(node, settings).getOrElse { -1 }
        }
        val latency = normalizeLatency(rawLatency)
        nodeDao.updateLatency(nodeId, latency)
        latency
    }

    override suspend fun pingAllNodes(subscriptionId: Long?): Result<Map<Long, Int>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val allNodes = nodeDao.getAll()
                val targets = if (subscriptionId == null) {
                    allNodes
                } else {
                    allNodes.filter { it.subscriptionId == subscriptionId }
                }
                if (targets.isEmpty()) return@runCatching emptyMap()
                val settings = settingsStore.getSnapshot()
                val geoDirPath = geoAssetManager.geoDir.absolutePath
                val items = ArrayList<BatchPingItem>(targets.size)
                targets.forEach { node ->
                    val config = decodeNodeConfig(node) ?: return@forEach
                    if (config.validationError() != null) return@forEach
                    val xrayJson = try {
                        configBuilder.buildPingConfig(config, settings, geoDirPath)
                    } catch (_: Throwable) {
                        null
                    } ?: return@forEach
                    items += BatchPingItem(nodeId = node.id, xrayJson = xrayJson)
                }

                val latencies = LinkedHashMap<Long, Int>(targets.size)
                if (items.isNotEmpty()) {
                    runCatching {
                        vpnController.runProtectedBatchPingWithProgress(
                            items = items,
                            url = settings.pingUrl,
                            timeoutSec = ALL_NODES_PING_TIMEOUT_SEC,
                        ) { batchResults ->
                            batchResults.forEach { result ->
                                val latency = normalizeLatency(result.latencyMs)
                                latencies[result.nodeId] = latency
                                nodeDao.updateLatency(result.nodeId, latency)
                            }
                        }
                    }
                    items.forEach { item ->
                        if (!latencies.containsKey(item.nodeId)) {
                            latencies[item.nodeId] = -1
                            nodeDao.updateLatency(item.nodeId, -1)
                        }
                    }
                }
                targets.forEach { node ->
                    if (!latencies.containsKey(node.id)) {
                        latencies[node.id] = -1
                        nodeDao.updateLatency(node.id, -1)
                    }
                }
                latencies
            }
        }

    private fun isNodeConnected(nodeId: Long): Boolean =
        (vpnController.vpnState.value as? VpnState.Connected)?.nodeId == nodeId

    private suspend fun pingSingleViaBatch(
        node: NodeEntity,
        settings: AppSettings,
    ): Result<Int> {
        val config = decodeNodeConfig(node)
            ?: return Result.failure(IllegalArgumentException("Invalid node configuration"))
        val validationError = config.validationError()
        if (validationError != null) return Result.failure(IllegalArgumentException(validationError))
        val xrayJson = try {
            configBuilder.buildPingConfig(
                config,
                settings,
                geoAssetManager.geoDir.absolutePath,
            )
        } catch (error: Throwable) {
            return Result.failure(error)
        }
        val item = BatchPingItem(nodeId = node.id, xrayJson = xrayJson, outboundTag = "proxy")
        val batchResult = try {
            vpnController.runProtectedBatchPing(listOf(item), settings.pingUrl)
        } catch (error: Throwable) {
            Result.failure(error)
        }
        return batchResult.map { results ->
            val matched: BatchPingResult? = results.firstOrNull { it.nodeId == node.id }
                ?: results.firstOrNull()
            normalizeLatency(matched?.latencyMs ?: -1)
        }
    }

    private fun decodeNodeConfig(node: NodeEntity): NodeConfig? =
        runCatching { json.decodeFromString<NodeConfig>(node.configJson) }.getOrNull()

    private fun normalizeLatency(latencyMs: Int): Int = when {
        latencyMs < 0 || latencyMs >= NATIVE_PING_FAILURE_THRESHOLD_MS -> -1
        latencyMs == 0 -> 1
        else -> latencyMs
    }

    private companion object {
        const val ALL_NODES_PING_TIMEOUT_SEC = 5
        const val NATIVE_PING_FAILURE_THRESHOLD_MS = 10_000
    }
}
