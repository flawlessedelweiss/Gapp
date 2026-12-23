package com.gapp.proxy.ui.settings

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.DnsMode
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.core.xray.XrayNativeBridge
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.BackupRepository
import com.gapp.proxy.service.VpnController
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import javax.inject.Inject

data class SettingsUiState(
    val settings: AppSettings = AppSettings(),
    val coreVersion: String = "",
    val isUpdatingGeo: Boolean = false,
    val message: String? = null,
)

private data class SettingsExtras(
    val coreVersion: String = "",
    val isUpdatingGeo: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val settingsStore: SettingsStore,
    private val nativeBridge: XrayNativeBridge,
    private val geoAssetManager: GeoAssetManager,
    private val vpnController: VpnController,
    private val backupRepository: BackupRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val extras = MutableStateFlow(SettingsExtras())

    val uiState: StateFlow<SettingsUiState> = combine(
        settingsStore.settingsFlow,
        extras,
    ) { settings, extra ->
        SettingsUiState(
            settings = settings,
            coreVersion = extra.coreVersion,
            isUpdatingGeo = extra.isUpdatingGeo,
            message = extra.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.Eagerly,
        initialValue = SettingsUiState(),
    )

    init {
        viewModelScope.launch {
            val version = withContext(Dispatchers.IO) {
                runCatching { nativeBridge.coreVersion() }.getOrNull().orEmpty()
            }
            extras.update { it.copy(coreVersion = version) }
        }
    }

    fun setDnsMode(mode: DnsMode) = updateSettings { it.copy(dnsMode = mode) }

    fun setRemoteDns(value: String) {
        val normalized = value.trim()
        if (normalized.isEmpty()) {
            postMessage("Remote DNS must not be empty")
            return
        }
        val isDoH = normalized.startsWith("https://", ignoreCase = true)
        if (isDoH && normalized.toHttpUrlOrNull() == null) {
            postMessage("Enter a valid DoH URL like https://1.1.1.1/dns-query")
            return
        }
        updateSettings { it.copy(remoteDns = normalized) }
    }

    fun setDirectDns(value: String) {
        val normalized = value.trim()
        if (!IP_V4_REGEX.matches(normalized)) {
            postMessage("Enter a valid direct DNS IPv4 address like 8.8.8.8")
            return
        }
        updateSettings { it.copy(directDns = normalized) }
    }

    fun setIpv6Enabled(enabled: Boolean) = updateSettings { it.copy(ipv6Enabled = enabled) }

    fun setSniffingEnabled(enabled: Boolean) = updateSettings { it.copy(sniffingEnabled = enabled) }

    fun setFragmentEnabled(enabled: Boolean) = updateSettings { it.copy(fragmentEnabled = enabled) }

    fun setFragmentPackets(value: String) {
        val normalized = value.trim()
        if (normalized.isEmpty() || normalized.length > MAX_FRAGMENT_TOKEN_LENGTH) {
            postMessage("Fragment packets must be 1-$MAX_FRAGMENT_TOKEN_LENGTH characters")
            return
        }
        if (!FRAGMENT_PACKET_REGEX.matches(normalized)) {
            postMessage("Use tlshello or a comma-separated list like 1-3")
            return
        }
        updateSettings { it.copy(fragmentPackets = normalized) }
    }

    fun setFragmentLength(value: String) {
        val normalized = value.trim()
        if (!RANGE_REGEX.matches(normalized)) {
            postMessage("Enter a range like 10-20")
            return
        }
        updateSettings { it.copy(fragmentLength = normalized) }
    }

    fun setFragmentInterval(value: String) {
        val normalized = value.trim()
        if (!RANGE_REGEX.matches(normalized)) {
            postMessage("Enter a range like 10-20")
            return
        }
        updateSettings { it.copy(fragmentInterval = normalized) }
    }

    fun setVpnMtu(value: String) {
        val mtu = value.trim().toIntOrNull()
            ?: return postMessage("MTU must be a number")
        if (mtu !in MIN_MTU..MAX_MTU) {
            postMessage("MTU must be between $MIN_MTU and $MAX_MTU")
            return
        }
        updateSettings { it.copy(vpnMtu = mtu) }
    }

    fun setMixedInboundPort(value: String) {
        val port = value.trim().toIntOrNull()
            ?: return postMessage("Port must be a number")
        if (port !in MIN_PORT..MAX_PORT) {
            postMessage("Port must be between $MIN_PORT and $MAX_PORT")
            return
        }
        updateSettings { it.copy(mixedInboundPort = port) }
    }

    fun setPingUrl(value: String) {
        val normalized = value.trim()
        val url = normalized.toHttpUrlOrNull()
        if (url == null || (url.scheme != "http" && url.scheme != "https")) {
            postMessage("Enter a valid http(s) ping URL")
            return
        }
        updateSettings { it.copy(pingUrl = normalized) }
    }

    fun setAutoRefreshSubs(enabled: Boolean) = updateSettings { it.copy(autoRefreshSubs = enabled) }

    fun updateGeoFiles() {
        if (extras.value.isUpdatingGeo) return
        extras.update { it.copy(isUpdatingGeo = true) }
        viewModelScope.launch {
            val outcome = runCatching {
                geoAssetManager.updateGeoFiles(DEFAULT_GEOIP_URL, DEFAULT_GEOSITE_URL)
            }
            extras.update { it.copy(isUpdatingGeo = false) }
            outcome.onSuccess { postMessage("Geo files updated") }
                .onFailure { error ->
                    postMessage(error.message ?: "Failed to update geo files")
                }
        }
    }

    fun consumeMessage() {
        extras.update { it.copy(message = null) }
    }

    fun exportBackupTo(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val outcome = backupRepository.exportBackupJson().mapCatching { json ->
                context.contentResolver.openOutputStream(uri)?.use { output ->
                    output.write(json.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot open the selected document for writing")
            }
            outcome.onSuccess { postMessage("Backup exported") }
                .onFailure { error ->
                    postMessage(error.message ?: "Failed to export backup")
                }
        }
    }

    fun importBackupFrom(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val outcome = runCatching {
                val json = context.contentResolver.openInputStream(uri)?.use { input ->
                    input.readBytes().toString(Charsets.UTF_8)
                } ?: error("Cannot open the selected backup file")
                backupRepository.importBackupJson(json).getOrThrow()
            }
            outcome.onSuccess {
                postMessage("Backup imported")
                vpnController.reloadIfConnected()
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to import backup")
            }
        }
    }

    private fun updateSettings(transform: (AppSettings) -> AppSettings) {
        viewModelScope.launch {
            val outcome = runCatching {
                var changed = false
                settingsStore.update { current ->
                    val updated = transform(current)
                    changed = updated != current
                    updated
                }
                if (changed) {
                    vpnController.reloadIfConnected()
                }
            }
            outcome.onFailure { error ->
                postMessage(error.message ?: "Failed to save settings")
            }
        }
    }

    private fun postMessage(message: String) {
        extras.update { it.copy(message = message) }
    }

    companion object {
        const val DEFAULT_GEOIP_URL =
            "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geoip.dat"
        const val DEFAULT_GEOSITE_URL =
            "https://github.com/Loyalsoldier/v2ray-rules-dat/releases/latest/download/geosite.dat"
    }
}

private const val MIN_MTU = 1280
private const val MAX_MTU = 9000
private const val MIN_PORT = 1024
private const val MAX_PORT = 65535
private const val MAX_FRAGMENT_TOKEN_LENGTH = 64
private val IP_V4_REGEX = Regex(
    "^((25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)\\.){3}(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)$",
)
private val RANGE_REGEX = Regex("^\\d{1,5}-\\d{1,5}$")
private val FRAGMENT_PACKET_REGEX = Regex("^[A-Za-z0-9-]+(,[A-Za-z0-9-]+)*$")