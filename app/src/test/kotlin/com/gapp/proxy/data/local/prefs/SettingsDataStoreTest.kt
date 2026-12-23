package com.gapp.proxy.data.local.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.DnsMode
import com.gapp.proxy.core.model.RoutingPreset
import com.gapp.proxy.core.model.SplitTunnelMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SettingsDataStoreTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private lateinit var scope: CoroutineScope
    private lateinit var dataStore: DataStore<Preferences>
    private lateinit var settingsStore: SettingsDataStore

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        dataStore = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { File(temporaryFolder.root, "gapp_settings.preferences_pb") },
        )
        settingsStore = SettingsDataStore(dataStore)
    }

    @After
    fun tearDown() {
        scope.cancel()
    }

    @Test
    fun defaultsMatchArchContract() = runBlocking {
        val expected = AppSettings()
        assertEquals(expected, settingsStore.getSnapshot())
        assertEquals(expected, settingsStore.settingsFlow.first())
        assertEquals("selected_node_id", PrefKeys.SELECTED_NODE_ID.name)
        assertEquals("routing_preset", PrefKeys.ROUTING_PRESET.name)
        assertEquals("bypass_country_code", PrefKeys.BYPASS_COUNTRY_CODE.name)
        assertEquals("split_tunnel_mode", PrefKeys.SPLIT_TUNNEL_MODE.name)
        assertEquals("split_tunnel_packages", PrefKeys.SPLIT_TUNNEL_PACKAGES.name)
        assertEquals("dns_mode", PrefKeys.DNS_MODE.name)
        assertEquals("remote_dns", PrefKeys.REMOTE_DNS.name)
        assertEquals("direct_dns", PrefKeys.DIRECT_DNS.name)
        assertEquals("ipv6_enabled", PrefKeys.IPV6_ENABLED.name)
        assertEquals("sniffing_enabled", PrefKeys.SNIFFING_ENABLED.name)
        assertEquals("fragment_enabled", PrefKeys.FRAGMENT_ENABLED.name)
        assertEquals("fragment_packets", PrefKeys.FRAGMENT_PACKETS.name)
        assertEquals("fragment_length", PrefKeys.FRAGMENT_LENGTH.name)
        assertEquals("fragment_interval", PrefKeys.FRAGMENT_INTERVAL.name)
        assertEquals("ping_url", PrefKeys.PING_URL.name)
        assertEquals("auto_refresh_subs", PrefKeys.AUTO_REFRESH_SUBS.name)
        assertEquals("vpn_mtu", PrefKeys.VPN_MTU.name)
        assertEquals("mixed_inbound_port", PrefKeys.MIXED_INBOUND_PORT.name)
    }

    @Test
    fun selectedNodeIdRoundTripsAndNullMapsToMinusOne() = runBlocking {
        settingsStore.setSelectedNodeId(42L)
        assertEquals(42L, settingsStore.getSnapshot().selectedNodeId)
        assertEquals(42L, dataStore.data.first()[PrefKeys.SELECTED_NODE_ID]!!)

        settingsStore.setSelectedNodeId(null)
        assertNull(settingsStore.getSnapshot().selectedNodeId)
        assertEquals(-1L, dataStore.data.first()[PrefKeys.SELECTED_NODE_ID]!!)
    }

    @Test
    fun updateTransformsCurrentSettings() = runBlocking {
        settingsStore.update {
            it.copy(
                selectedNodeId = 7L,
                routingPreset = RoutingPreset.ADBLOCK,
                bypassCountryCode = "de",
                splitTunnelMode = SplitTunnelMode.ALLOWLIST,
                splitTunnelPackages = setOf("com.example.app", "com.example.other"),
                dnsMode = DnsMode.FAKEDNS,
                remoteDns = "https://dns.example/dns-query",
                directDns = "9.9.9.9",
                ipv6Enabled = true,
                sniffingEnabled = false,
                fragmentEnabled = true,
                fragmentPackets = "tlshello",
                fragmentLength = "5-10",
                fragmentInterval = "7-9",
                pingUrl = "https://ping.example/204",
                autoRefreshSubs = false,
                vpnMtu = 1400,
                mixedInboundPort = 10809,
            )
        }

        val snapshot = settingsStore.getSnapshot()
        assertEquals(7L, snapshot.selectedNodeId)
        assertEquals(RoutingPreset.ADBLOCK, snapshot.routingPreset)
        assertEquals("de", snapshot.bypassCountryCode)
        assertEquals(SplitTunnelMode.ALLOWLIST, snapshot.splitTunnelMode)
        assertEquals(setOf("com.example.app", "com.example.other"), snapshot.splitTunnelPackages)
        assertEquals(DnsMode.FAKEDNS, snapshot.dnsMode)
        assertEquals("https://dns.example/dns-query", snapshot.remoteDns)
        assertEquals("9.9.9.9", snapshot.directDns)
        assertEquals(true, snapshot.ipv6Enabled)
        assertEquals(false, snapshot.sniffingEnabled)
        assertEquals(true, snapshot.fragmentEnabled)
        assertEquals("tlshello", snapshot.fragmentPackets)
        assertEquals("5-10", snapshot.fragmentLength)
        assertEquals("7-9", snapshot.fragmentInterval)
        assertEquals("https://ping.example/204", snapshot.pingUrl)
        assertEquals(false, snapshot.autoRefreshSubs)
        assertEquals(1400, snapshot.vpnMtu)
        assertEquals(10809, snapshot.mixedInboundPort)
        assertEquals(snapshot, settingsStore.settingsFlow.first())

        settingsStore.update { it.copy(bypassCountryCode = "fr", vpnMtu = it.vpnMtu + 1) }
        assertEquals("fr", settingsStore.getSnapshot().bypassCountryCode)
        assertEquals(1401, settingsStore.getSnapshot().vpnMtu)
    }

    @Test
    fun concurrentUpdatesAreAtomic() = runBlocking {
        settingsStore.update { it.copy(vpnMtu = 1500, mixedInboundPort = 10800) }
        coroutineScope {
            repeat(20) {
                launch { settingsStore.update { it.copy(vpnMtu = it.vpnMtu + 1) } }
                launch { settingsStore.update { it.copy(mixedInboundPort = it.mixedInboundPort + 1) } }
            }
        }
        val snapshot = settingsStore.getSnapshot()
        assertEquals(1520, snapshot.vpnMtu)
        assertEquals(10820, snapshot.mixedInboundPort)
    }

    @Test
    fun replaceAllWritesAllKeysAndClearsUnknownKeys() = runBlocking {
        settingsStore.update { it.copy(bypassCountryCode = "us", vpnMtu = 1200) }
        val staleKey = stringPreferencesKey("stale_key")
        dataStore.edit { preferences -> preferences[staleKey] = "stale" }

        val replacement = AppSettings(
            selectedNodeId = 99L,
            routingPreset = RoutingPreset.ALL_PROXY,
            bypassCountryCode = "jp",
            splitTunnelMode = SplitTunnelMode.DENYLIST,
            splitTunnelPackages = setOf("com.example.deny"),
            dnsMode = DnsMode.UDP,
            remoteDns = "1.1.1.1",
            directDns = "8.8.4.4",
            ipv6Enabled = true,
            sniffingEnabled = false,
            fragmentEnabled = true,
            fragmentPackets = "1-3",
            fragmentLength = "5-10",
            fragmentInterval = "7-9",
            pingUrl = "https://ping.example/204",
            autoRefreshSubs = false,
            vpnMtu = 1300,
            mixedInboundPort = 12345,
        )

        settingsStore.replaceAll(replacement)

        assertEquals(replacement, settingsStore.getSnapshot())
        assertEquals(replacement, settingsStore.settingsFlow.first())
        assertNull(dataStore.data.first()[staleKey])
    }

    @Test
    fun invalidEnumStringsFallBackToDefaults() = runBlocking {
        dataStore.edit { preferences ->
            preferences[PrefKeys.ROUTING_PRESET] = "UNKNOWN"
            preferences[PrefKeys.DNS_MODE] = "invalid"
            preferences[PrefKeys.SPLIT_TUNNEL_MODE] = "nope"
        }

        val snapshot = settingsStore.getSnapshot()
        assertEquals(RoutingPreset.BYPASS_LAN_AND_COUNTRY, snapshot.routingPreset)
        assertEquals(DnsMode.DOH, snapshot.dnsMode)
        assertEquals(SplitTunnelMode.ALL, snapshot.splitTunnelMode)
    }
}
