package com.gapp.proxy

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.ui.navigation.GappNavHost
import com.gapp.proxy.ui.theme.GappTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var nodeRepository: NodeRepository

    @Inject
    lateinit var vpnController: VpnController

    private val vpnPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            onVpnPermissionGranted()
        }
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotificationPermissionIfNeeded()
        setContent {
            GappTheme {
                GappNavHost(onToggleConnection = ::toggleVpnConnection)
            }
        }
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    private fun handleLaunchIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == Intent.ACTION_VIEW) {
            val uri = intent.data?.toString() ?: return
            importSharedUri(uri)
        }
        if (intent.getBooleanExtra(EXTRA_START_VPN, false)) {
            requestVpnPermissionAndConnect()
        }
    }

    private fun importSharedUri(uri: String) {
        lifecycleScope.launch {
            val result = nodeRepository.importUris(uri)
            val message = result.fold(
                onSuccess = { count ->
                    if (count > 0) {
                        "Imported $count node(s)"
                    } else {
                        "No valid nodes found in shared link"
                    }
                },
                onFailure = { error ->
                    "Import failed: ${error.message ?: "unknown error"}"
                },
            )
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_SHORT).show()
        }
    }

    fun requestVpnPermissionAndConnect() {
        val prepareIntent = VpnService.prepare(this)
        if (prepareIntent != null) {
            vpnPermissionLauncher.launch(prepareIntent)
        } else {
            connectIfIdle()
        }
    }

    private fun onVpnPermissionGranted() {
        connectIfIdle()
    }

    private fun connectIfIdle() {
        val state = vpnController.vpnState.value
        if (state is VpnState.Disconnected || state is VpnState.Error) {
            vpnController.connectSelected()
        }
    }

    private fun toggleVpnConnection() {
        when (vpnController.vpnState.value) {
            is VpnState.Connected, is VpnState.Connecting -> vpnController.toggle()
            is VpnState.Disconnected, is VpnState.Error -> requestVpnPermissionAndConnect()
            is VpnState.Stopping -> Unit
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    companion object {
        const val EXTRA_START_VPN = "com.gapp.proxy.extra.START_VPN"
    }
}
