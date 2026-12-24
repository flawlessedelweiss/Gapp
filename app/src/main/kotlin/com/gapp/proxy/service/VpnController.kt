package com.gapp.proxy.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.BatchPingItem
import com.gapp.proxy.core.xray.BatchPingResult
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.core.xray.XrayConfigBuilder
import com.gapp.proxy.core.xray.XrayNativeBridge
import com.gapp.proxy.core.xray.XrayRuntimeParams
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.data.repository.RoutingRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

interface VpnController {
    val vpnState: StateFlow<VpnState>
    val trafficFlow: StateFlow<TrafficSnapshot>
    fun connectSelected()
    fun disconnect()
    fun toggle()
    suspend fun reloadIfConnected()
    suspend fun startCoreSession(
        tunFd: Int,
        metricsPort: Int,
        logFilePath: String,
        protector: (Int) -> Boolean,
    ): Result<NodeConfig>

    suspend fun stopCoreSession()
    suspend fun onDefaultNetworkChanged()
    fun updateTrafficSnapshot(snapshot: TrafficSnapshot)
    suspend fun runProtectedBatchPing(
        items: List<BatchPingItem>,
        url: String,
    ): Result<List<BatchPingResult>>

    suspend fun runProtectedBatchPingWithProgress(
        items: List<BatchPingItem>,
        url: String,
        timeoutSec: Int,
        onBatchResults: suspend (List<BatchPingResult>) -> Unit,
    ): Result<List<BatchPingResult>> {
        val result = runProtectedBatchPing(items, url)
        result.getOrNull()?.let { onBatchResults(it) }
        return result
    }

    companion object {
        const val ACTION_START = "com.gapp.proxy.action.START_VPN"
        const val ACTION_STOP = "com.gapp.proxy.action.STOP_VPN"
        const val ACTION_RELOAD = "com.gapp.proxy.action.RELOAD_VPN"
    }
}

class VpnControllerImpl(
    private val nodeRepository: NodeRepository,
    private val routingRepository: RoutingRepository,
    private val settingsStore: SettingsStore,
    private val nativeBridge: XrayNativeBridge,
    private val geoAssetManager: GeoAssetManager,
    private val configBuilder: XrayConfigBuilder = XrayConfigBuilder(),
    private val context: Context? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val clock: () -> Long = System::currentTimeMillis,
) : VpnController {

    private data class ActiveSession(
        val nodeId: Long,
        val nodeRemark: String,
        val nodeConfig: NodeConfig,
        val xrayJson: String,
        val directDnsIp: String,
        val tunFd: Int,
        val metricsPort: Int,
        val logFilePath: String,
        val protector: (Int) -> Boolean,
        val connectedAtEpochMs: Long,
    )

    private val lifecycleMutex = Mutex()
    private val _vpnState = MutableStateFlow<VpnState>(VpnState.Disconnected)
    override val vpnState: StateFlow<VpnState> = _vpnState.asStateFlow()
    private val _trafficFlow = MutableStateFlow(TrafficSnapshot())
    override val trafficFlow: StateFlow<TrafficSnapshot> = _trafficFlow.asStateFlow()
    private var activeSession: ActiveSession? = null

    override fun connectSelected() {
        scope.launch {
            lifecycleMutex.withLock {
                val current = _vpnState.value
                if (current is VpnState.Connected ||
                    current is VpnState.Connecting ||
                    current is VpnState.Stopping
                ) {
                    return@withLock
                }
                val settings = settingsStore.getSnapshot()
                val nodeId = settings.selectedNodeId
                if (nodeId == null) {
                    _vpnState.value = VpnState.Error("No node selected")
                    return@withLock
                }
                val node = nodeRepository.getNode(nodeId)
                if (node == null) {
                    _vpnState.value = VpnState.Error("Selected node not found")
                    return@withLock
                }
                val config = nodeRepository.getNodeConfig(nodeId)
                if (config == null) {
                    _vpnState.value = VpnState.Error("Selected node configuration is invalid")
                    return@withLock
                }
                val validationError = config.validationError()
                if (validationError != null) {
                    _vpnState.value = VpnState.Error(validationError)
                    return@withLock
                }
                _vpnState.value = VpnState.Connecting(node.id, node.remark)
                if (!sendServiceAction(VpnController.ACTION_START)) {
                    _vpnState.value = VpnState.Error("VPN service is unavailable")
                }
            }
        }
    }

    override fun disconnect() {
        scope.launch {
            var stopLocally = false
            lifecycleMutex.withLock {
                val current = _vpnState.value
                if (current is VpnState.Disconnected || current is VpnState.Stopping) {
                    return@withLock
                }
                _vpnState.value = VpnState.Stopping
                stopLocally = !sendServiceAction(VpnController.ACTION_STOP)
            }
            if (stopLocally) {
                stopCoreSession()
            }
        }
    }

    override fun toggle() {
        when (_vpnState.value) {
            is VpnState.Connected, is VpnState.Connecting -> disconnect()
            is VpnState.Disconnected, is VpnState.Error -> connectSelected()
            is VpnState.Stopping -> Unit
        }
    }

    override suspend fun reloadIfConnected(): Unit = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            val session = activeSession ?: return@withLock
            val settings = settingsStore.getSnapshot()
            val targetNodeId = settings.selectedNodeId ?: session.nodeId
            val entity = nodeRepository.getNode(targetNodeId) ?: return@withLock
            val config = nodeRepository.getNodeConfig(targetNodeId) ?: return@withLock
            if (config.validationError() != null) return@withLock
            val customRules = try {
                routingRepository.getEnabledRules()
            } catch (_: Throwable) {
                return@withLock
            }
            val runtime = XrayRuntimeParams(
                tunFd = session.tunFd,
                geoDirPath = geoAssetManager.geoDir.absolutePath,
                logFilePath = session.logFilePath,
                metricsPort = session.metricsPort,
            )
            val newJson = try {
                configBuilder.buildVpnConfig(config, settings, customRules, runtime)
            } catch (_: Throwable) {
                return@withLock
            }
            val directDns = effectiveDirectDns(settings.directDns)
            if (stopCoreSafe().isFailure) return@withLock
            val startResult = startCoreSafe(newJson, directDns)
            if (startResult.isSuccess) {
                activeSession = session.copy(
                    nodeId = entity.id,
                    nodeRemark = entity.remark,
                    nodeConfig = config,
                    xrayJson = newJson,
                    directDnsIp = directDns,
                )
                _vpnState.value = VpnState.Connected(
                    entity.id,
                    entity.remark,
                    session.connectedAtEpochMs,
                )
                return@withLock
            }
            if (startCoreSafe(session.xrayJson, session.directDnsIp).isSuccess) {
                return@withLock
            }
            activeSession = null
            nativeBridge.attachProtector(null)
            _trafficFlow.value = TrafficSnapshot()
            _vpnState.value = VpnState.Error(
                "Failed to reload Xray core: ${
                    startResult.exceptionOrNull()?.message ?: "unknown error"
                }",
            )
        }
    }

    override suspend fun startCoreSession(
        tunFd: Int,
        metricsPort: Int,
        logFilePath: String,
        protector: (Int) -> Boolean,
    ): Result<NodeConfig> = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            val previousSession = activeSession
            var stoppedPrevious = false
            val result = runCatching {
                val settings = settingsStore.getSnapshot()
                val nodeId = settings.selectedNodeId
                    ?: throw IllegalStateException("No node selected")
                val entity = nodeRepository.getNode(nodeId)
                    ?: throw IllegalStateException("Selected node not found")
                val config = nodeRepository.getNodeConfig(nodeId)
                    ?: throw IllegalStateException("Selected node configuration is invalid")
                config.validationError()?.let { throw IllegalArgumentException(it) }
                _vpnState.value = VpnState.Connecting(entity.id, entity.remark)
                geoAssetManager.ensureBundledAssetsCopied().getOrThrow()
                val customRules = routingRepository.getEnabledRules()
                val runtime = XrayRuntimeParams(
                    tunFd = tunFd,
                    geoDirPath = geoAssetManager.geoDir.absolutePath,
                    logFilePath = logFilePath,
                    metricsPort = metricsPort,
                )
                val xrayJson = configBuilder.buildVpnConfig(config, settings, customRules, runtime)
                val directDns = effectiveDirectDns(settings.directDns)
                if (previousSession != null || nativeBridge.isRunning()) {
                    val stopResult = stopCoreSafe()
                    if (stopResult.isFailure) {
                        throw stopResult.exceptionOrNull()
                            ?: IllegalStateException("Failed to stop previous Xray core")
                    }
                    stoppedPrevious = true
                }
                nativeBridge.ensureControllersRegistered()
                nativeBridge.attachProtector(protector)
                val startResult = startCoreSafe(xrayJson, directDns)
                if (startResult.isFailure) {
                    throw startResult.exceptionOrNull()
                        ?: IllegalStateException("Failed to start Xray core")
                }
                val connectedAt = clock()
                activeSession = ActiveSession(
                    nodeId = entity.id,
                    nodeRemark = entity.remark,
                    nodeConfig = config,
                    xrayJson = xrayJson,
                    directDnsIp = directDns,
                    tunFd = tunFd,
                    metricsPort = metricsPort,
                    logFilePath = logFilePath,
                    protector = protector,
                    connectedAtEpochMs = connectedAt,
                )
                _trafficFlow.value = TrafficSnapshot()
                _vpnState.value = VpnState.Connected(entity.id, entity.remark, connectedAt)
                config
            }
            result.onFailure { error ->
                if (previousSession != null && !stoppedPrevious) {
                    activeSession = previousSession
                    _vpnState.value = VpnState.Connected(
                        previousSession.nodeId,
                        previousSession.nodeRemark,
                        previousSession.connectedAtEpochMs,
                    )
                } else {
                    activeSession = null
                    nativeBridge.attachProtector(null)
                    _trafficFlow.value = TrafficSnapshot()
                    _vpnState.value = VpnState.Error(
                        error.message ?: "Failed to start Xray core",
                    )
                }
            }
            result
        }
    }

    override suspend fun stopCoreSession(): Unit = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            if (activeSession == null) {
                nativeBridge.attachProtector(null)
                _trafficFlow.value = TrafficSnapshot()
                if (_vpnState.value !is VpnState.Error) {
                    _vpnState.value = VpnState.Disconnected
                }
                return@withLock
            }
            _vpnState.value = VpnState.Stopping
            try {
                stopCoreSafe()
            } finally {
                activeSession = null
                nativeBridge.attachProtector(null)
                _trafficFlow.value = TrafficSnapshot()
                _vpnState.value = VpnState.Disconnected
            }
        }
    }

    override suspend fun onDefaultNetworkChanged(): Unit = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            activeSession ?: return@withLock
            if (_vpnState.value !is VpnState.Connected) return@withLock
            try {
                nativeBridge.resetConnections()
            } catch (_: Throwable) {
                Unit
            }
        }
    }

    override fun updateTrafficSnapshot(snapshot: TrafficSnapshot) {
        _trafficFlow.value = snapshot
    }

    override suspend fun runProtectedBatchPing(
        items: List<BatchPingItem>,
        url: String,
    ): Result<List<BatchPingResult>> =
        runProtectedBatchPingWithProgress(items, url, DEFAULT_PING_BATCH_TIMEOUT_SEC) { }

    override suspend fun runProtectedBatchPingWithProgress(
        items: List<BatchPingItem>,
        url: String,
        timeoutSec: Int,
        onBatchResults: suspend (List<BatchPingResult>) -> Unit,
    ): Result<List<BatchPingResult>> = withContext(Dispatchers.IO) {
        lifecycleMutex.withLock {
            if (items.isEmpty()) return@withLock Result.success(emptyList())
            val session = activeSession
            if (session != null) {
                val pauseResult = stopCoreSafe()
                if (pauseResult.isFailure) {
                    return@withLock Result.failure(
                        pauseResult.exceptionOrNull()
                            ?: IllegalStateException("Failed to pause Xray core for ping"),
                    )
                }
            }
            var resumeError: Throwable? = null
            val pingResult: Result<List<BatchPingResult>> = try {
                nativeBridge.pingBatchWithProgress(items, url, timeoutSec, onBatchResults)
            } catch (error: Throwable) {
                Result.failure(error)
            } finally {
                if (session != null) {
                    val resumeResult = startCoreSafe(session.xrayJson, session.directDnsIp)
                    if (resumeResult.isFailure) {
                        val error = resumeResult.exceptionOrNull()
                            ?: IllegalStateException("Failed to resume Xray core after ping")
                        resumeError = error
                        activeSession = null
                        nativeBridge.attachProtector(null)
                        _trafficFlow.value = TrafficSnapshot()
                        _vpnState.value = VpnState.Error(
                            "Failed to resume Xray core after ping: ${error.message ?: "unknown error"}",
                        )
                    }
                }
            }
            val error = resumeError
            if (error != null) Result.failure(error) else pingResult
        }
    }

    private fun sendServiceAction(action: String): Boolean {
        val appContext = context ?: return false
        val intent = Intent().apply {
            setClassName(appContext.packageName, VPN_SERVICE_CLASS_NAME)
            this.action = action
        }
        return try {
            ContextCompat.startForegroundService(appContext, intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun effectiveDirectDns(raw: String): String =
        raw.trim().ifBlank { DEFAULT_DIRECT_DNS }

    private suspend fun startCoreSafe(xrayJson: String, directDnsIp: String): Result<Unit> =
        try {
            nativeBridge.startCore(xrayJson, directDnsIp)
        } catch (error: Throwable) {
            Result.failure(error)
        }

    private suspend fun stopCoreSafe(): Result<Unit> =
        try {
            nativeBridge.stopCore()
        } catch (error: Throwable) {
            Result.failure(error)
        }

    companion object {
        private const val DEFAULT_DIRECT_DNS = "8.8.8.8"
        private const val DEFAULT_PING_BATCH_TIMEOUT_SEC = 5
        private const val VPN_SERVICE_CLASS_NAME = "com.gapp.proxy.service.GappVpnService"
    }
}
