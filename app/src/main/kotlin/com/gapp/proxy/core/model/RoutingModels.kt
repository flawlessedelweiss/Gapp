package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class RoutingPreset { ALL_PROXY, BYPASS_LAN_AND_COUNTRY, ADBLOCK }

@Serializable
enum class SplitTunnelMode { ALL, ALLOWLIST, DENYLIST }

@Serializable
enum class RuleMatchType { DOMAIN_SUFFIX, DOMAIN_FULL, DOMAIN_KEYWORD, GEOSITE, IP_CIDR, GEOIP }

@Serializable
enum class RuleOutbound { PROXY, DIRECT, BLOCK }

@Serializable
data class CustomRule(
    val id: Long = 0L,
    val name: String,
    val matchType: RuleMatchType,
    val value: String,
    val outbound: RuleOutbound,
    val enabled: Boolean = true,
    val priority: Int = 0,
)

data class InstalledAppInfo(
    val packageName: String,
    val label: String,
    val uid: Int,
    val isSystemApp: Boolean,
)
