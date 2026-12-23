package com.gapp.proxy.core.xray

import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.CustomRule
import com.gapp.proxy.core.model.DnsMode
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.RoutingPreset
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.InetAddress
import java.net.ServerSocket

data class XrayRuntimeParams(
    val tunFd: Int,
    val geoDirPath: String,
    val logFilePath: String,
    val metricsPort: Int,
)

class XrayConfigBuilder {
    fun buildVpnConfig(
        node: NodeConfig,
        settings: AppSettings,
        customRules: List<CustomRule>,
        runtime: XrayRuntimeParams,
    ): String = buildJsonObject {
        putJsonObject("env") {
            put("xray.tun.fd", runtime.tunFd.toString())
            put("xray.location.asset", runtime.geoDirPath)
            put("libxray.conntrack", "true")
        }
        putJsonObject("log") {
            put("loglevel", "warning")
            put("access", runtime.logFilePath)
            put("error", runtime.logFilePath)
        }
        putJsonObject("stats") {}
        putJsonObject("metrics") {
            put("listen", "127.0.0.1:${runtime.metricsPort}")
        }
        putJsonObject("policy") {
            putJsonObject("system") {
                put("statsOutboundUplink", true)
                put("statsOutboundDownlink", true)
            }
        }
        if (settings.dnsMode == DnsMode.FAKEDNS) {
            put("fakedns", buildFakeDns(settings))
        }
        put("dns", buildDnsSettings(settings, node, includeFakeDnsServer = settings.dnsMode == DnsMode.FAKEDNS))
        putJsonArray("inbounds") {
            addJsonObject {
                put("tag", "tun-in")
                put("port", 0)
                put("protocol", "tun")
                putJsonObject("settings") {
                    put("name", "xray0")
                    put("mtu", settings.vpnMtu)
                }
                put("sniffing", buildSniffing(settings))
            }
            addJsonObject {
                put("tag", "mixed-in")
                put("listen", "127.0.0.1")
                put("port", settings.mixedInboundPort)
                put("protocol", "socks")
                putJsonObject("settings") {
                    put("udp", true)
                }
                put("sniffing", buildSniffing(settings))
            }
        }
        putJsonArray("outbounds") {
            add(buildProxyOutbound(node, settings))
            add(buildDirectOutbound(settings))
            add(buildBlockOutbound())
            add(buildDnsOutbound())
        }
        putJsonObject("routing") {
            put("domainStrategy", "IPIfNonMatch")
            put("rules", buildRoutingRules(settings, customRules))
        }
    }.toString()

    fun buildPingConfig(node: NodeConfig, settings: AppSettings, geoDirPath: String): String =
        buildJsonObject {
            putJsonObject("env") {
                put("xray.location.asset", geoDirPath)
            }
            putJsonObject("log") {
                put("loglevel", "warning")
            }
            put("dns", buildDnsSettings(settings, node, includeFakeDnsServer = false))
            putJsonArray("outbounds") {
                add(buildProxyOutbound(node, settings))
                add(buildDirectOutbound(settings))
            }
            putJsonObject("routing") {
                put("domainStrategy", "IPIfNonMatch")
                putJsonArray("rules") {
                    addJsonObject {
                        putJsonArray("inboundTag") { add("dns-remote") }
                        put("outboundTag", "proxy")
                    }
                    addJsonObject {
                        putJsonArray("inboundTag") { add("dns-direct") }
                        put("outboundTag", "direct")
                    }
                    addJsonObject {
                        put("network", "tcp,udp")
                        put("outboundTag", "proxy")
                    }
                }
            }
        }.toString()

    fun allocateFreeLoopbackPort(): Int =
        ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }

    private fun buildProxyOutbound(node: NodeConfig, settings: AppSettings): JsonObject =
        buildJsonObject {
            put("tag", "proxy")
            put("protocol", protocolName(node.protocol))
            put("settings", buildOutboundSettings(node))
            put("streamSettings", buildStreamSettings(node, settings))
        }

    private fun buildOutboundSettings(node: NodeConfig): JsonObject =
        when (node.protocol) {
            Protocol.VLESS -> buildJsonObject {
                put("address", node.address)
                put("port", node.port)
                put("id", node.uuid)
                put("encryption", node.vlessEncryption.ifBlank { "none" })
                if (node.flow.isNotBlank()) put("flow", node.flow)
            }
            Protocol.VMESS -> buildJsonObject {
                put("address", node.address)
                put("port", node.port)
                put("id", node.uuid)
                put("security", node.vmessSecurity.ifBlank { "auto" })
            }
            Protocol.TROJAN -> buildJsonObject {
                put("address", node.address)
                put("port", node.port)
                put("password", node.password)
            }
            Protocol.SHADOWSOCKS -> buildJsonObject {
                put("address", node.address)
                put("port", node.port)
                put("method", node.method)
                put("password", node.password)
            }
        }

    private fun buildStreamSettings(node: NodeConfig, settings: AppSettings): JsonObject =
        buildJsonObject {
            put("network", networkName(node.transport))
            put("security", securityName(node.security))
            when (node.transport) {
                TransportType.WS -> putJsonObject("wsSettings") {
                    put("path", node.path)
                    put("host", node.host)
                }
                TransportType.GRPC -> putJsonObject("grpcSettings") {
                    put("serviceName", node.serviceName)
                    put("multiMode", node.grpcMultiMode)
                    put("authority", node.grpcAuthority)
                }
                TransportType.XHTTP -> put("xhttpSettings", buildXhttpSettings(node))
                TransportType.RAW -> Unit
            }
            when (node.security) {
                SecurityType.TLS -> put("tlsSettings", buildTlsSettings(node))
                SecurityType.REALITY -> put("realitySettings", buildRealitySettings(node))
                SecurityType.NONE -> Unit
            }
            if (settings.fragmentEnabled) {
                put("finalmask", buildFinalmask(settings))
            }
            putJsonObject("sockopt") {
                put("domainStrategy", domainStrategy(settings))
            }
        }

    private fun buildXhttpSettings(node: NodeConfig): JsonObject {
        val base = buildJsonObject {
            put("path", node.path.ifBlank { "/" })
            put("host", node.host)
            put("mode", node.xhttpMode.ifBlank { "auto" })
        }
        val extra = parseXhttpExtra(node.xhttpExtraJson)
        if (extra.isEmpty()) return base
        return JsonObject(base + extra)
    }

    private fun parseXhttpExtra(raw: String): JsonObject {
        if (raw.isBlank()) return JsonObject(emptyMap())
        val parsed = Json.parseToJsonElement(raw)
        require(parsed is JsonObject) { "xhttpExtraJson must be a JSON object" }
        return parsed
    }

    private fun buildTlsSettings(node: NodeConfig): JsonObject =
        buildJsonObject {
            put("serverName", node.sni.ifEmpty { node.address })
            if (node.fingerprint.isNotBlank()) put("fingerprint", node.fingerprint)
            if (node.alpn.isNotEmpty()) {
                putJsonArray("alpn") { node.alpn.forEach { add(it) } }
            }
            if (node.pinnedPeerCertSha256.isNotBlank()) {
                put("pinnedPeerCertSha256", node.pinnedPeerCertSha256)
            }
            if (node.verifyPeerCertByName.isNotBlank()) {
                put("verifyPeerCertByName", node.verifyPeerCertByName)
            }
        }

    private fun buildRealitySettings(node: NodeConfig): JsonObject =
        buildJsonObject {
            put("serverName", node.sni.ifEmpty { node.address })
            put("fingerprint", node.fingerprint.ifBlank { "chrome" })
            put("publicKey", node.publicKey)
            put("shortId", node.shortId)
            put("spiderX", node.spiderX.ifEmpty { "/" })
            if (node.mldsa65Verify.isNotBlank()) {
                put("mldsa65Verify", node.mldsa65Verify)
            }
        }

    private fun buildFinalmask(settings: AppSettings): JsonObject =
        buildJsonObject {
            putJsonArray("tcp") {
                addJsonObject {
                    put("type", "fragment")
                    putJsonObject("settings") {
                        put("packets", settings.fragmentPackets)
                        putJsonArray("lengths") { add(settings.fragmentLength) }
                        putJsonArray("delays") { add(settings.fragmentInterval) }
                    }
                }
            }
        }

    private fun buildDirectOutbound(settings: AppSettings): JsonObject =
        buildJsonObject {
            put("tag", "direct")
            put("protocol", "freedom")
            putJsonObject("settings") {
                put("domainStrategy", domainStrategy(settings))
            }
        }

    private fun buildBlockOutbound(): JsonObject =
        buildJsonObject {
            put("tag", "block")
            put("protocol", "blackhole")
            putJsonObject("settings") {}
        }

    private fun buildDnsOutbound(): JsonObject =
        buildJsonObject {
            put("tag", "dns-out")
            put("protocol", "dns")
            putJsonObject("settings") {
                put("nonIPQuery", "skip")
            }
        }

    private fun buildFakeDns(settings: AppSettings): JsonArray =
        buildJsonArray {
            addJsonObject {
                put("ipPool", "198.18.0.0/15")
                put("poolSize", 32768)
            }
            if (settings.ipv6Enabled) {
                addJsonObject {
                    put("ipPool", "fc00::/18")
                    put("poolSize", 32768)
                }
            }
        }

    private fun buildDnsSettings(
        settings: AppSettings,
        node: NodeConfig,
        includeFakeDnsServer: Boolean,
    ): JsonObject =
        buildJsonObject {
            put("queryStrategy", domainStrategy(settings))
            putJsonArray("servers") {
                if (includeFakeDnsServer) add("fakedns")
                addJsonObject {
                    put("address", settings.remoteDns)
                    put("tag", "dns-remote")
                }
                addJsonObject {
                    put("address", settings.directDns)
                    put("port", 53)
                    putJsonArray("domains") {
                        add("geosite:private")
                        val country = settings.bypassCountryCode.trim()
                        if (country.isNotEmpty()) add("geosite:$country")
                        if (node.address.isNotBlank() && !isIpLiteral(node.address)) {
                            add("full:${node.address.trim()}")
                        }
                    }
                    put("tag", "dns-direct")
                }
            }
        }

    private fun buildSniffing(settings: AppSettings): JsonObject =
        buildJsonObject {
            val fakeDns = settings.dnsMode == DnsMode.FAKEDNS
            put("enabled", if (fakeDns) true else settings.sniffingEnabled)
            putJsonArray("destOverride") {
                if (!fakeDns || settings.sniffingEnabled) {
                    add("http")
                    add("tls")
                    add("quic")
                }
                if (fakeDns) add("fakedns")
            }
            put("routeOnly", true)
        }

    private fun buildRoutingRules(
        settings: AppSettings,
        customRules: List<CustomRule>,
    ): JsonArray =
        buildJsonArray {
            addJsonObject {
                putJsonArray("inboundTag") { add("tun-in") }
                put("port", 53)
                put("outboundTag", "dns-out")
            }
            addJsonObject {
                putJsonArray("inboundTag") { add("dns-remote") }
                put("outboundTag", "proxy")
            }
            addJsonObject {
                putJsonArray("inboundTag") { add("dns-direct") }
                put("outboundTag", "direct")
            }
            if (settings.routingPreset == RoutingPreset.ADBLOCK) {
                addJsonObject {
                    putJsonArray("domain") { add("geosite:category-ads-all") }
                    put("outboundTag", "block")
                }
            }
            customRules
                .filter { it.enabled }
                .sortedWith(compareBy<CustomRule> { it.priority }.thenBy { it.id })
                .forEach { rule -> add(customRuleToJson(rule)) }
            if (settings.routingPreset != RoutingPreset.ALL_PROXY) {
                val country = settings.bypassCountryCode.trim()
                addJsonObject {
                    putJsonArray("domain") {
                        add("geosite:private")
                        if (country.isNotEmpty()) add("geosite:$country")
                    }
                    put("outboundTag", "direct")
                }
                addJsonObject {
                    putJsonArray("ip") {
                        add("geoip:private")
                        if (country.isNotEmpty()) add("geoip:$country")
                    }
                    put("outboundTag", "direct")
                }
            }
            addJsonObject {
                put("network", "tcp,udp")
                put("outboundTag", "proxy")
            }
        }

    private fun customRuleToJson(rule: CustomRule): JsonObject =
        buildJsonObject {
            val value = rule.value.trim()
            when (rule.matchType) {
                RuleMatchType.DOMAIN_SUFFIX -> putJsonArray("domain") { add("domain:$value") }
                RuleMatchType.DOMAIN_FULL -> putJsonArray("domain") { add("full:$value") }
                RuleMatchType.DOMAIN_KEYWORD -> putJsonArray("domain") { add("keyword:$value") }
                RuleMatchType.GEOSITE -> putJsonArray("domain") { add("geosite:$value") }
                RuleMatchType.IP_CIDR -> putJsonArray("ip") { add(value) }
                RuleMatchType.GEOIP -> putJsonArray("ip") { add("geoip:$value") }
            }
            put(
                "outboundTag",
                when (rule.outbound) {
                    RuleOutbound.PROXY -> "proxy"
                    RuleOutbound.DIRECT -> "direct"
                    RuleOutbound.BLOCK -> "block"
                },
            )
        }

    private fun protocolName(protocol: Protocol): String =
        when (protocol) {
            Protocol.VLESS -> "vless"
            Protocol.VMESS -> "vmess"
            Protocol.TROJAN -> "trojan"
            Protocol.SHADOWSOCKS -> "shadowsocks"
        }

    private fun networkName(transport: TransportType): String =
        when (transport) {
            TransportType.RAW -> "raw"
            TransportType.WS -> "ws"
            TransportType.GRPC -> "grpc"
            TransportType.XHTTP -> "xhttp"
        }

    private fun securityName(security: SecurityType): String =
        when (security) {
            SecurityType.NONE -> "none"
            SecurityType.TLS -> "tls"
            SecurityType.REALITY -> "reality"
        }

    private fun domainStrategy(settings: AppSettings): String =
        if (settings.ipv6Enabled) "UseIP" else "UseIPv4"

    private fun isIpLiteral(address: String): Boolean {
        val value = address.trim()
        if (value.isEmpty()) return false
        if (value.startsWith("[") && value.endsWith("]")) return true
        if (value.contains(':')) return true
        val parts = value.split('.')
        if (parts.size != 4) return false
        return parts.all { part ->
            part.isNotEmpty() && part.all { it.isDigit() } && part.toIntOrNull()?.let { it in 0..255 } == true
        }
    }
}
