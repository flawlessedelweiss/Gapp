package com.gapp.proxy.data.local.prefs

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.DnsMode
import com.gapp.proxy.core.model.RoutingPreset
import com.gapp.proxy.core.model.SplitTunnelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import java.io.IOException

object PrefKeys {
    val SELECTED_NODE_ID = longPreferencesKey("selected_node_id")
    val ROUTING_PRESET = stringPreferencesKey("routing_preset")
    val BYPASS_COUNTRY_CODE = stringPreferencesKey("bypass_country_code")
    val SPLIT_TUNNEL_MODE = stringPreferencesKey("split_tunnel_mode")
    val SPLIT_TUNNEL_PACKAGES = stringSetPreferencesKey("split_tunnel_packages")
    val DNS_MODE = stringPreferencesKey("dns_mode")
    val REMOTE_DNS = stringPreferencesKey("remote_dns")
    val DIRECT_DNS = stringPreferencesKey("direct_dns")
    val IPV6_ENABLED = booleanPreferencesKey("ipv6_enabled")
    val SNIFFING_ENABLED = booleanPreferencesKey("sniffing_enabled")
    val FRAGMENT_ENABLED = booleanPreferencesKey("fragment_enabled")
    val FRAGMENT_PACKETS = stringPreferencesKey("fragment_packets")
    val FRAGMENT_LENGTH = stringPreferencesKey("fragment_length")
    val FRAGMENT_INTERVAL = stringPreferencesKey("fragment_interval")
    val PING_URL = stringPreferencesKey("ping_url")
    val AUTO_REFRESH_SUBS = booleanPreferencesKey("auto_refresh_subs")
    val VPN_MTU = intPreferencesKey("vpn_mtu")
    val MIXED_INBOUND_PORT = intPreferencesKey("mixed_inbound_port")
}

interface SettingsStore {
    val settingsFlow: Flow<AppSettings>
    suspend fun getSnapshot(): AppSettings
    suspend fun setSelectedNodeId(nodeId: Long?)
    suspend fun update(transform: (AppSettings) -> AppSettings)
    suspend fun replaceAll(settings: AppSettings)
}

class SettingsDataStore(
    private val dataStore: DataStore<Preferences>,
) : SettingsStore {
    constructor(
        context: Context,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
        produceFile: () -> File = { context.preferencesDataStoreFile("gapp_settings") },
    ) : this(
        PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = produceFile,
        ),
    )

    override val settingsFlow: Flow<AppSettings>
        get() = dataStore.data
            .catch { error ->
                if (error is IOException) emit(emptyPreferences()) else throw error
            }
            .map { preferences -> preferences.toAppSettings() }

    override suspend fun getSnapshot(): AppSettings = settingsFlow.first()

    override suspend fun setSelectedNodeId(nodeId: Long?) {
        dataStore.edit { preferences ->
            preferences[PrefKeys.SELECTED_NODE_ID] = nodeId ?: -1L
        }
    }

    override suspend fun update(transform: (AppSettings) -> AppSettings) {
        dataStore.edit { preferences ->
            val updated = transform(preferences.toAppSettings())
            preferences.writeSettings(updated)
        }
    }

    override suspend fun replaceAll(settings: AppSettings) {
        dataStore.edit { preferences ->
            preferences.clear()
            preferences.writeSettings(settings)
        }
    }
}

private fun Preferences.toAppSettings(): AppSettings = AppSettings(
    selectedNodeId = this[PrefKeys.SELECTED_NODE_ID]?.takeIf { it != -1L },
    routingPreset = enumOrDefault(this[PrefKeys.ROUTING_PRESET], RoutingPreset.BYPASS_LAN_AND_COUNTRY),
    bypassCountryCode = this[PrefKeys.BYPASS_COUNTRY_CODE] ?: "cn",
    splitTunnelMode = enumOrDefault(this[PrefKeys.SPLIT_TUNNEL_MODE], SplitTunnelMode.ALL),
    splitTunnelPackages = this[PrefKeys.SPLIT_TUNNEL_PACKAGES] ?: emptySet(),
    dnsMode = enumOrDefault(this[PrefKeys.DNS_MODE], DnsMode.DOH),
    remoteDns = this[PrefKeys.REMOTE_DNS] ?: "https://1.1.1.1/dns-query",
    directDns = this[PrefKeys.DIRECT_DNS] ?: "8.8.8.8",
    ipv6Enabled = this[PrefKeys.IPV6_ENABLED] ?: false,
    sniffingEnabled = this[PrefKeys.SNIFFING_ENABLED] ?: true,
    fragmentEnabled = this[PrefKeys.FRAGMENT_ENABLED] ?: false,
    fragmentPackets = this[PrefKeys.FRAGMENT_PACKETS] ?: "tlshello",
    fragmentLength = this[PrefKeys.FRAGMENT_LENGTH] ?: "10-20",
    fragmentInterval = this[PrefKeys.FRAGMENT_INTERVAL] ?: "10-20",
    pingUrl = this[PrefKeys.PING_URL] ?: "https://cp.cloudflare.com/generate_204",
    autoRefreshSubs = this[PrefKeys.AUTO_REFRESH_SUBS] ?: true,
    vpnMtu = this[PrefKeys.VPN_MTU] ?: 1500,
    mixedInboundPort = this[PrefKeys.MIXED_INBOUND_PORT] ?: 10808,
)

private fun MutablePreferences.writeSettings(settings: AppSettings) {
    this[PrefKeys.SELECTED_NODE_ID] = settings.selectedNodeId ?: -1L
    this[PrefKeys.ROUTING_PRESET] = settings.routingPreset.name
    this[PrefKeys.BYPASS_COUNTRY_CODE] = settings.bypassCountryCode
    this[PrefKeys.SPLIT_TUNNEL_MODE] = settings.splitTunnelMode.name
    this[PrefKeys.SPLIT_TUNNEL_PACKAGES] = settings.splitTunnelPackages
    this[PrefKeys.DNS_MODE] = settings.dnsMode.name
    this[PrefKeys.REMOTE_DNS] = settings.remoteDns
    this[PrefKeys.DIRECT_DNS] = settings.directDns
    this[PrefKeys.IPV6_ENABLED] = settings.ipv6Enabled
    this[PrefKeys.SNIFFING_ENABLED] = settings.sniffingEnabled
    this[PrefKeys.FRAGMENT_ENABLED] = settings.fragmentEnabled
    this[PrefKeys.FRAGMENT_PACKETS] = settings.fragmentPackets
    this[PrefKeys.FRAGMENT_LENGTH] = settings.fragmentLength
    this[PrefKeys.FRAGMENT_INTERVAL] = settings.fragmentInterval
    this[PrefKeys.PING_URL] = settings.pingUrl
    this[PrefKeys.AUTO_REFRESH_SUBS] = settings.autoRefreshSubs
    this[PrefKeys.VPN_MTU] = settings.vpnMtu
    this[PrefKeys.MIXED_INBOUND_PORT] = settings.mixedInboundPort
}

private inline fun <reified T : Enum<T>> enumOrDefault(value: String?, default: T): T =
    value?.let { runCatching { enumValueOf<T>(it) }.getOrNull() } ?: default
