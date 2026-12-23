package com.gapp.proxy.service

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.VpnService
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.gapp.proxy.MainActivity
import com.gapp.proxy.R
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.NodeRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class GappTileService : TileService() {

    @Inject
    lateinit var vpnController: VpnController

    @Inject
    lateinit var settingsStore: SettingsStore

    @Inject
    lateinit var nodeRepository: NodeRepository

    private val tileScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observeJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        qsTile?.label = getString(R.string.app_name)
        observeJob?.cancel()
        observeJob = tileScope.launch {
            refreshTile(vpnController.vpnState.value)
            vpnController.vpnState.collect { state -> refreshTile(state) }
        }
    }

    override fun onStopListening() {
        super.onStopListening()
        observeJob?.cancel()
        observeJob = null
    }

    override fun onDestroy() {
        observeJob?.cancel()
        tileScope.cancel()
        super.onDestroy()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        super.onClick()
        tileScope.launch {
            val prepareIntent = VpnService.prepare(this@GappTileService)
            val selectedNodeId = runCatching {
                settingsStore.getSnapshot().selectedNodeId
            }.getOrNull()
            if (prepareIntent != null || selectedNodeId == null) {
                val intent = Intent(this@GappTileService, MainActivity::class.java).apply {
                    action = Intent.ACTION_MAIN
                    addCategory(Intent.CATEGORY_LAUNCHER)
                    putExtra(MainActivity.EXTRA_START_VPN, true)
                }
                startActivityAndCollapse(intent)
            } else {
                vpnController.toggle()
            }
        }
    }

    private suspend fun refreshTile(state: VpnState) {
        val tile = qsTile ?: return
        val active = state is VpnState.Connected || state is VpnState.Connecting
        tile.icon = Icon.createWithResource(
            this,
            if (active) R.drawable.ic_gapp_vpn_tile_on else R.drawable.ic_gapp_vpn_tile_off,
        )
        tile.state = if (active) {
            Tile.STATE_ACTIVE
        } else {
            Tile.STATE_INACTIVE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when (state) {
                is VpnState.Connecting -> "Connecting…"
                is VpnState.Connected -> state.nodeRemark
                is VpnState.Stopping -> "Disconnecting…"
                is VpnState.Error -> state.message
                is VpnState.Disconnected -> selectedNodeRemark() ?: "No node selected"
            }
        }
        tile.updateTile()
    }

    private suspend fun selectedNodeRemark(): String? = runCatching {
        settingsStore.getSnapshot().selectedNodeId
            ?.let { nodeId -> nodeRepository.getNode(nodeId)?.remark }
    }.getOrNull()
}
