package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class DnsMode { DOH, UDP, FAKEDNS }

@Serializable
data class AppSettings(
    val selectedNodeId: Long? = null,
    val routingPreset: RoutingPreset = RoutingPreset.BYPASS_LAN_AND_COUNTRY,
    val bypassCountryCode: String = "cn",
    val splitTunnelMode: SplitTunnelMode = SplitTunnelMode.ALL,
    val splitTunnelPackages: Set<String> = emptySet(),
    val dnsMode: DnsMode = DnsMode.DOH,
    val remoteDns: String = "https://1.1.1.1/dns-query",
    val directDns: String = "8.8.8.8",
    val ipv6Enabled: Boolean = false,
    val sniffingEnabled: Boolean = true,
    val fragmentEnabled: Boolean = false,
    val fragmentPackets: String = "tlshello",
    val fragmentLength: String = "10-20",
    val fragmentInterval: String = "10-20",
    val pingUrl: String = "https://cp.cloudflare.com/generate_204",
    val autoRefreshSubs: Boolean = true,
    val vpnMtu: Int = 1500,
    val mixedInboundPort: Int = 10808,
)

data class TrafficSnapshot(
    val uplinkBps: Long = 0L,
    val downlinkBps: Long = 0L,
    val totalUplinkBytes: Long = 0L,
    val totalDownlinkBytes: Long = 0L,
)
