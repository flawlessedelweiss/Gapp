package com.gapp.proxy.ui.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.data.repository.PingRepository
import com.gapp.proxy.data.repository.SubscriptionRepository
import com.gapp.proxy.service.VpnController
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

data class HomeUiState(
    val vpnState: VpnState = VpnState.Disconnected,
    val traffic: TrafficSnapshot = TrafficSnapshot(),
    val nodes: List<NodeEntity> = emptyList(),
    val subscriptions: List<SubscriptionEntity> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val selectedSubscriptionId: Long? = null,
    val isActivePingRunning: Boolean = false,
    val activePingLatencyMs: Int? = null,
    val isBatchPinging: Boolean = false,
    val message: String? = null,
) {
    val isConnected: Boolean
        get() = vpnState is VpnState.Connected

    val selectedNodeId: Long?
        get() = settings.selectedNodeId
}

private data class HomeSources(
    val vpnState: VpnState,
    val traffic: TrafficSnapshot,
    val nodes: List<NodeEntity>,
    val subscriptions: List<SubscriptionEntity>,
    val settings: AppSettings,
)

private data class HomeExtras(
    val selectedSubscriptionId: Long? = null,
    val isActivePingRunning: Boolean = false,
    val activePingLatencyMs: Int? = null,
    val isBatchPinging: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val vpnController: VpnController,
    private val nodeRepository: NodeRepository,
    private val subscriptionRepository: SubscriptionRepository,
    private val pingRepository: PingRepository,
    private val settingsStore: SettingsStore,
) : ViewModel() {

    private val extras = MutableStateFlow(HomeExtras())

    private val sources = combine(
        vpnController.vpnState,
        vpnController.trafficFlow,
        nodeRepository.observeNodes(),
        subscriptionRepository.observeSubscriptions(),
        settingsStore.settingsFlow,
    ) { vpnState, traffic, nodes, subscriptions, settings ->
        HomeSources(
            vpnState = vpnState,
            traffic = traffic,
            nodes = nodes,
            subscriptions = subscriptions,
            settings = settings,
        )
    }

    val uiState: StateFlow<HomeUiState> = combine(sources, extras) { source, extra ->
        val visibleNodes = if (extra.selectedSubscriptionId == null) {
            source.nodes
        } else {
            source.nodes.filter { it.subscriptionId == extra.selectedSubscriptionId }
        }
        HomeUiState(
            vpnState = source.vpnState,
            traffic = source.traffic,
            nodes = visibleNodes,
            subscriptions = source.subscriptions,
            settings = source.settings,
            selectedSubscriptionId = extra.selectedSubscriptionId,
            isActivePingRunning = extra.isActivePingRunning,
            activePingLatencyMs = extra.activePingLatencyMs,
            isBatchPinging = extra.isBatchPinging,
            message = extra.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = HomeUiState(),
    )

    fun toggleConnection() {
        vpnController.toggle()
    }

    fun selectNode(nodeId: Long) {
        viewModelScope.launch {
            runCatching {
                settingsStore.setSelectedNodeId(nodeId)
                vpnController.reloadIfConnected()
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to select node")
            }
        }
    }

    fun selectSubscriptionFilter(subscriptionId: Long?) {
        extras.update { it.copy(selectedSubscriptionId = subscriptionId) }
    }

    fun importClipboard(rawText: String) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) {
            postMessage("Clipboard is empty")
            return
        }
        viewModelScope.launch {
            val httpUrl = trimmed.toHttpUrlOrNull()
            val result = if (httpUrl != null) {
                val name = httpUrl.host.ifBlank { "Imported Subscription" }
                subscriptionRepository.addAndRefresh(name = name, url = trimmed)
                    .map { "Imported subscription: ${it.name}" }
            } else {
                nodeRepository.importUris(trimmed)
                    .map { count -> "Imported $count node${if (count == 1) "" else "s"}" }
            }
            result.onSuccess(::postMessage).onFailure { error ->
                postMessage(error.message ?: "Import failed")
            }
        }
    }

    fun pingActiveTunnel() {
        if (extras.value.isActivePingRunning) return
        extras.update { it.copy(isActivePingRunning = true, activePingLatencyMs = null) }
        viewModelScope.launch {
            val outcome = runCatching {
                val settings = settingsStore.getSnapshot()
                pingRepository.pingActiveTunnel(
                    mixedPort = settings.mixedInboundPort,
                    pingUrl = settings.pingUrl,
                ).getOrThrow()
            }
            outcome.onSuccess { latencyMs ->
                extras.update {
                    it.copy(
                        isActivePingRunning = false,
                        activePingLatencyMs = latencyMs,
                    )
                }
            }.onFailure { error ->
                extras.update {
                    it.copy(
                        isActivePingRunning = false,
                        activePingLatencyMs = -1,
                        message = error.message ?: "Active tunnel ping failed",
                    )
                }
            }
        }
    }

    fun pingAllNodes() {
        if (extras.value.isBatchPinging) return
        val subscriptionId = extras.value.selectedSubscriptionId
        extras.update { it.copy(isBatchPinging = true) }
        viewModelScope.launch {
            val outcome = runCatching {
                pingRepository.pingAllNodes(subscriptionId).getOrThrow()
            }
            outcome.onSuccess { results ->
                val failed = results.values.count { it < 0 }
                val text = when {
                    results.isEmpty() -> "No nodes to ping"
                    failed > 0 -> "Pinged ${results.size} nodes, $failed failed"
                    else -> "Pinged ${results.size} nodes"
                }
                extras.update { it.copy(isBatchPinging = false, message = text) }
            }.onFailure { error ->
                extras.update {
                    it.copy(
                        isBatchPinging = false,
                        message = error.message ?: "Batch ping failed",
                    )
                }
            }
        }
    }

    fun sortNodesByLatency() {
        viewModelScope.launch {
            runCatching { nodeRepository.sortNodesByLatency() }
                .onFailure { error -> postMessage(error.message ?: "Failed to sort nodes") }
        }
    }

    fun deleteNode(nodeId: Long) {
        viewModelScope.launch {
            runCatching {
                nodeRepository.deleteNode(nodeId)
                if (settingsStore.getSnapshot().selectedNodeId == nodeId) {
                    settingsStore.setSelectedNodeId(null)
                }
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to delete node")
            }
        }
    }

    fun consumeMessage() {
        extras.update { it.copy(message = null) }
    }

    private fun postMessage(message: String) {
        extras.update { it.copy(message = message) }
    }
}
