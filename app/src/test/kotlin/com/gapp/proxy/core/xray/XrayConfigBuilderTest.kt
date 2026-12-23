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
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class XrayConfigBuilderTest {

    private val builder = XrayConfigBuilder()
    private val runtime = XrayRuntimeParams(
        tunFd = 42,
        geoDirPath = "/data/user/0/com.gapp.proxy/files/geo",
        logFilePath = "/data/user/0/com.gapp.proxy/cache/xray.log",
        metricsPort = 49152,
    )

    @Test
    fun vlessRealityConfig_matchesCanonicalSchemaAndForbiddenKeys() {
        val json = builder.buildVpnConfig(vlessRealityNode(), AppSettings(), emptyList(), runtime)
        val root = parse(json)

        assertEquals("42", root.obj("env").str("xray.tun.fd"))
        assertEquals("/data/user/0/com.gapp.proxy/files/geo", root.obj("env").str("xray.location.asset"))
        assertEquals("true", root.obj("env").str("libxray.conntrack"))
        assertEquals("warning", root.obj("log").str("loglevel"))
        assertEquals(runtime.logFilePath, root.obj("log").str("access"))
        assertEquals(runtime.logFilePath, root.obj("log").str("error"))
        assertTrue(root.obj("stats").isEmpty())
        assertEquals("127.0.0.1:49152", root.obj("metrics").str("listen"))
        assertTrue(root.obj("policy").obj("system").boolVal("statsOutboundUplink"))
        assertTrue(root.obj("policy").obj("system").boolVal("statsOutboundDownlink"))
        assertFalse(root.containsKey("fakedns"))

        val dns = root.obj("dns")
        assertEquals("UseIPv4", dns.str("queryStrategy"))
        val dnsServers = dns.arr("servers")
        assertEquals(2, dnsServers.size)
        assertEquals("https://1.1.1.1/dns-query", dnsServers[0].jsonObject.str("address"))
        assertEquals("dns-remote", dnsServers[0].jsonObject.str("tag"))
        val directDns = dnsServers[1].jsonObject
        assertEquals("8.8.8.8", directDns.str("address"))
        assertEquals(53, directDns.intVal("port"))
        assertEquals(
            listOf("geosite:private", "geosite:cn", "full:proxy.example.com"),
            directDns.arr("domains").map { it.jsonPrimitive.content },
        )
        assertEquals("dns-direct", directDns.str("tag"))

        val inbounds = root.arr("inbounds")
        assertEquals(2, inbounds.size)
        val tun = inbounds[0].jsonObject
        assertEquals("tun-in", tun.str("tag"))
        assertEquals(0, tun.intVal("port"))
        assertEquals("tun", tun.str("protocol"))
        val tunSettings = tun.obj("settings")
        assertEquals("xray0", tunSettings.str("name"))
        assertEquals(1500, tunSettings.intVal("mtu"))
        assertFalse(tunSettings.containsKey("autoOutboundsInterface"))
        assertFalse(tunSettings.containsKey("autoSystemRoutingTable"))
        val tunSniffing = tun.obj("sniffing")
        assertTrue(tunSniffing.boolVal("enabled"))
        assertEquals(
            listOf("http", "tls", "quic"),
            tunSniffing.arr("destOverride").map { it.jsonPrimitive.content },
        )
        assertTrue(tunSniffing.boolVal("routeOnly"))

        val mixed = inbounds[1].jsonObject
        assertEquals("mixed-in", mixed.str("tag"))
        assertEquals("127.0.0.1", mixed.str("listen"))
        assertEquals(10808, mixed.intVal("port"))
        assertEquals("socks", mixed.str("protocol"))
        assertTrue(mixed.obj("settings").boolVal("udp"))

        val outbounds = root.arr("outbounds")
        assertEquals(4, outbounds.size)
        val proxy = outbounds[0].jsonObject
        assertEquals("proxy", proxy.str("tag"))
        assertEquals("vless", proxy.str("protocol"))
        val proxySettings = proxy.obj("settings")
        assertEquals("proxy.example.com", proxySettings.str("address"))
        assertEquals(443, proxySettings.intVal("port"))
        assertEquals("00000000-0000-0000-0000-000000000000", proxySettings.str("id"))
        assertEquals("none", proxySettings.str("encryption"))
        assertEquals("xtls-rprx-vision", proxySettings.str("flow"))
        assertFalse(proxySettings.containsKey("vnext"))
        assertFalse(proxySettings.containsKey("servers"))
        val stream = proxy.obj("streamSettings")
        assertEquals("raw", stream.str("network"))
        assertEquals("reality", stream.str("security"))
        val reality = stream.obj("realitySettings")
        assertEquals("www.microsoft.com", reality.str("serverName"))
        assertEquals("chrome", reality.str("fingerprint"))
        assertEquals("pubKey", reality.str("publicKey"))
        assertEquals("01ab", reality.str("shortId"))
        assertEquals("/", reality.str("spiderX"))
        assertEquals("mldsa", reality.str("mldsa65Verify"))
        assertEquals("UseIPv4", stream.obj("sockopt").str("domainStrategy"))
        assertFalse(stream.containsKey("finalmask"))

        assertEquals("direct", outbounds[1].jsonObject.str("tag"))
        assertEquals("freedom", outbounds[1].jsonObject.str("protocol"))
        assertEquals("UseIPv4", outbounds[1].jsonObject.obj("settings").str("domainStrategy"))
        assertEquals("block", outbounds[2].jsonObject.str("tag"))
        assertEquals("blackhole", outbounds[2].jsonObject.str("protocol"))
        assertEquals("dns-out", outbounds[3].jsonObject.str("tag"))
        assertEquals("dns", outbounds[3].jsonObject.str("protocol"))
        assertEquals("skip", outbounds[3].jsonObject.obj("settings").str("nonIPQuery"))

        val routing = root.obj("routing")
        assertEquals("IPIfNonMatch", routing.str("domainStrategy"))
        val rules = routing.arr("rules")
        assertEquals(6, rules.size)
        assertEquals(listOf("tun-in"), rules[0].jsonObject.arr("inboundTag").strings())
        assertEquals(53, rules[0].jsonObject.intVal("port"))
        assertEquals("dns-out", rules[0].jsonObject.str("outboundTag"))
        assertEquals(listOf("dns-remote"), rules[1].jsonObject.arr("inboundTag").strings())
        assertEquals("proxy", rules[1].jsonObject.str("outboundTag"))
        assertEquals(listOf("dns-direct"), rules[2].jsonObject.arr("inboundTag").strings())
        assertEquals("direct", rules[2].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("geosite:private", "geosite:cn"),
            rules[3].jsonObject.arr("domain").strings(),
        )
        assertEquals("direct", rules[3].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("geoip:private", "geoip:cn"),
            rules[4].jsonObject.arr("ip").strings(),
        )
        assertEquals("direct", rules[4].jsonObject.str("outboundTag"))
        assertEquals("tcp,udp", rules[5].jsonObject.str("network"))
        assertEquals("proxy", rules[5].jsonObject.str("outboundTag"))

        assertFalse(json.contains("allowInsecure"))
        assertFalse(json.contains("autoOutboundsInterface"))
        assertFalse(json.contains("autoSystemRoutingTable"))
        assertFalse(json.contains("vnext"))
        outbounds.forEach { outbound ->
            val settings = outbound.jsonObject.obj("settings")
            assertFalse(settings.containsKey("servers"))
        }
    }

    @Test
    fun allProtocolOutboundSettingsAreFlatAndTransportsMapCorrectly() {
        val vmess = NodeConfig(
            protocol = Protocol.VMESS,
            remark = "vmess",
            address = "vmess.example.com",
            port = 443,
            uuid = "vmess-uuid",
            vmessSecurity = "aes-128-gcm",
            transport = TransportType.WS,
            security = SecurityType.TLS,
            sni = "sni.example.com",
            fingerprint = "firefox",
            alpn = listOf("h2", "http/1.1"),
            pinnedPeerCertSha256 = "pin",
            verifyPeerCertByName = "verify.example.com",
            host = "cdn.example.com",
            path = "/vmess",
        )
        val vmessRoot = parse(builder.buildVpnConfig(vmess, AppSettings(), emptyList(), runtime))
        val vmessProxy = vmessRoot.arr("outbounds")[0].jsonObject
        assertEquals("vmess", vmessProxy.str("protocol"))
        val vmessSettings = vmessProxy.obj("settings")
        assertEquals("vmess.example.com", vmessSettings.str("address"))
        assertEquals(443, vmessSettings.intVal("port"))
        assertEquals("vmess-uuid", vmessSettings.str("id"))
        assertEquals("aes-128-gcm", vmessSettings.str("security"))
        val vmessStream = vmessProxy.obj("streamSettings")
        assertEquals("ws", vmessStream.str("network"))
        assertEquals("/vmess", vmessStream.obj("wsSettings").str("path"))
        assertEquals("cdn.example.com", vmessStream.obj("wsSettings").str("host"))
        assertEquals("tls", vmessStream.str("security"))
        val tls = vmessStream.obj("tlsSettings")
        assertEquals("sni.example.com", tls.str("serverName"))
        assertEquals("firefox", tls.str("fingerprint"))
        assertEquals(listOf("h2", "http/1.1"), tls.arr("alpn").strings())
        assertEquals("pin", tls.str("pinnedPeerCertSha256"))
        assertEquals("verify.example.com", tls.str("verifyPeerCertByName"))
        assertFalse(tls.containsKey("allowInsecure"))

        val trojan = NodeConfig(
            protocol = Protocol.TROJAN,
            remark = "trojan",
            address = "trojan.example.com",
            port = 443,
            password = "secret",
            transport = TransportType.GRPC,
            security = SecurityType.TLS,
            serviceName = "svc",
            grpcMultiMode = true,
            grpcAuthority = "auth.example.com",
        )
        val trojanRoot = parse(builder.buildVpnConfig(trojan, AppSettings(), emptyList(), runtime))
        val trojanProxy = trojanRoot.arr("outbounds")[0].jsonObject
        assertEquals("trojan", trojanProxy.str("protocol"))
        val trojanSettings = trojanProxy.obj("settings")
        assertEquals("trojan.example.com", trojanSettings.str("address"))
        assertEquals(443, trojanSettings.intVal("port"))
        assertEquals("secret", trojanSettings.str("password"))
        val grpcStream = trojanProxy.obj("streamSettings")
        assertEquals("grpc", grpcStream.str("network"))
        val grpc = grpcStream.obj("grpcSettings")
        assertEquals("svc", grpc.str("serviceName"))
        assertTrue(grpc.boolVal("multiMode"))
        assertEquals("auth.example.com", grpc.str("authority"))
        assertEquals("trojan.example.com", grpcStream.obj("tlsSettings").str("serverName"))

        val ss = NodeConfig(
            protocol = Protocol.SHADOWSOCKS,
            remark = "ss",
            address = "ss.example.com",
            port = 8388,
            method = "2022-blake3-aes-256-gcm",
            password = "key1:key2",
        )
        val ssRoot = parse(builder.buildVpnConfig(ss, AppSettings(), emptyList(), runtime))
        val ssProxy = ssRoot.arr("outbounds")[0].jsonObject
        assertEquals("shadowsocks", ssProxy.str("protocol"))
        val ssSettings = ssProxy.obj("settings")
        assertEquals("ss.example.com", ssSettings.str("address"))
        assertEquals(8388, ssSettings.intVal("port"))
        assertEquals("2022-blake3-aes-256-gcm", ssSettings.str("method"))
        assertEquals("key1:key2", ssSettings.str("password"))
        val ssStream = ssProxy.obj("streamSettings")
        assertEquals("raw", ssStream.str("network"))
        assertEquals("none", ssStream.str("security"))
        assertFalse(ssStream.containsKey("tlsSettings"))

        listOf(vmessRoot, trojanRoot, ssRoot).forEach { root ->
            root.arr("outbounds").forEach { outbound ->
                val settings = outbound.jsonObject.obj("settings")
                assertFalse(settings.containsKey("vnext"))
                assertFalse(settings.containsKey("servers"))
            }
        }
    }

    @Test
    fun xhttpSettingsMergeExtraJson() {
        val node = NodeConfig(
            protocol = Protocol.VLESS,
            remark = "xhttp",
            address = "proxy.example.com",
            port = 443,
            uuid = "uuid-xhttp",
            transport = TransportType.XHTTP,
            security = SecurityType.TLS,
            sni = "proxy.example.com",
            host = "cdn.example.com",
            path = "/xhttp",
            xhttpMode = "packet-up",
            xhttpExtraJson = """{"xmux":{"maxConcurrency":16},"headers":{"X-Test":"yes"}}""",
        )
        val root = parse(builder.buildVpnConfig(node, AppSettings(), emptyList(), runtime))
        val stream = root.arr("outbounds")[0].jsonObject.obj("streamSettings")
        assertEquals("xhttp", stream.str("network"))
        val xhttp = stream.obj("xhttpSettings")
        assertEquals("/xhttp", xhttp.str("path"))
        assertEquals("cdn.example.com", xhttp.str("host"))
        assertEquals("packet-up", xhttp.str("mode"))
        assertEquals(16, xhttp.obj("xmux").intVal("maxConcurrency"))
        assertEquals("yes", xhttp.obj("headers").str("X-Test"))
        assertFalse(root.arr("outbounds")[0].jsonObject.obj("settings").containsKey("servers"))
    }

    @Test
    fun fakednsIpv6AndSniffingFlags() {
        val node = vlessRealityNode()
        val forcedFakeDns = AppSettings(
            dnsMode = DnsMode.FAKEDNS,
            ipv6Enabled = true,
            sniffingEnabled = false,
        )
        val root = parse(builder.buildVpnConfig(node, forcedFakeDns, emptyList(), runtime))

        val fakeDns = root.arr("fakedns")
        assertEquals(2, fakeDns.size)
        assertEquals("198.18.0.0/15", fakeDns[0].jsonObject.str("ipPool"))
        assertEquals(32768, fakeDns[0].jsonObject.intVal("poolSize"))
        assertEquals("fc00::/18", fakeDns[1].jsonObject.str("ipPool"))
        assertEquals(32768, fakeDns[1].jsonObject.intVal("poolSize"))

        val dns = root.obj("dns")
        assertEquals("UseIP", dns.str("queryStrategy"))
        val servers = dns.arr("servers")
        assertEquals("fakedns", servers[0].jsonPrimitive.content)
        assertEquals(3, servers.size)

        val outbounds = root.arr("outbounds")
        val proxyStream = outbounds[0].jsonObject.obj("streamSettings")
        assertEquals("UseIP", proxyStream.obj("sockopt").str("domainStrategy"))
        assertEquals("UseIP", outbounds[1].jsonObject.obj("settings").str("domainStrategy"))

        val tunSniffing = root.arr("inbounds")[0].jsonObject.obj("sniffing")
        assertTrue(tunSniffing.boolVal("enabled"))
        assertEquals(listOf("fakedns"), tunSniffing.arr("destOverride").strings())
        assertTrue(root.arr("inbounds")[1].jsonObject.obj("sniffing").boolVal("enabled"))

        val sniffingFakeDns = AppSettings(
            dnsMode = DnsMode.FAKEDNS,
            ipv6Enabled = false,
            sniffingEnabled = true,
        )
        val secondRoot = parse(builder.buildVpnConfig(node, sniffingFakeDns, emptyList(), runtime))
        assertEquals(1, secondRoot.arr("fakedns").size)
        assertEquals(
            listOf("http", "tls", "quic", "fakedns"),
            secondRoot.arr("inbounds")[0].jsonObject.obj("sniffing").arr("destOverride").strings(),
        )

        val disabledSniffing = AppSettings(dnsMode = DnsMode.DOH, sniffingEnabled = false)
        val thirdRoot = parse(builder.buildVpnConfig(node, disabledSniffing, emptyList(), runtime))
        assertFalse(thirdRoot.containsKey("fakedns"))
        val thirdSniffing = thirdRoot.arr("inbounds")[0].jsonObject.obj("sniffing")
        assertFalse(thirdSniffing.boolVal("enabled"))
        assertEquals(listOf("http", "tls", "quic"), thirdSniffing.arr("destOverride").strings())
    }

    @Test
    fun fragmentFinalmaskEmittedOnlyWhenEnabled() {
        val enabled = AppSettings(
            fragmentEnabled = true,
            fragmentPackets = "tlshello",
            fragmentLength = "10-20",
            fragmentInterval = "20-40",
        )
        val root = parse(builder.buildVpnConfig(vlessRealityNode(), enabled, emptyList(), runtime))
        val stream = root.arr("outbounds")[0].jsonObject.obj("streamSettings")
        val tcp = stream.obj("finalmask").arr("tcp")
        assertEquals(1, tcp.size)
        assertEquals("fragment", tcp[0].jsonObject.str("type"))
        val fragment = tcp[0].jsonObject.obj("settings")
        assertEquals("tlshello", fragment.str("packets"))
        assertEquals(listOf("10-20"), fragment.arr("lengths").strings())
        assertEquals(listOf("20-40"), fragment.arr("delays").strings())

        val disabledRoot = parse(builder.buildVpnConfig(vlessRealityNode(), AppSettings(), emptyList(), runtime))
        assertFalse(disabledRoot.arr("outbounds")[0].jsonObject.obj("streamSettings").containsKey("finalmask"))
    }

    @Test
    fun routingPresetsAndCustomRulePriorityOrdering() {
        val rules = listOf(
            CustomRule(
                id = 5,
                name = "suffix",
                matchType = RuleMatchType.DOMAIN_SUFFIX,
                value = "example.com",
                outbound = RuleOutbound.PROXY,
                priority = 20,
            ),
            CustomRule(
                id = 1,
                name = "cidr",
                matchType = RuleMatchType.IP_CIDR,
                value = "10.0.0.0/8",
                outbound = RuleOutbound.BLOCK,
                priority = 5,
            ),
            CustomRule(
                id = 2,
                name = "full",
                matchType = RuleMatchType.DOMAIN_FULL,
                value = "full.example.com",
                outbound = RuleOutbound.DIRECT,
                priority = 5,
            ),
            CustomRule(
                id = 3,
                name = "disabled",
                matchType = RuleMatchType.GEOIP,
                value = "cn",
                outbound = RuleOutbound.DIRECT,
                priority = 1,
                enabled = false,
            ),
            CustomRule(
                id = 4,
                name = "geosite",
                matchType = RuleMatchType.GEOSITE,
                value = "category-ads-all",
                outbound = RuleOutbound.BLOCK,
                priority = 1,
            ),
            CustomRule(
                id = 6,
                name = "keyword",
                matchType = RuleMatchType.DOMAIN_KEYWORD,
                value = "ads",
                outbound = RuleOutbound.BLOCK,
                priority = 7,
            ),
        )

        val allProxy = parse(
            builder.buildVpnConfig(
                vlessRealityNode(),
                AppSettings(routingPreset = RoutingPreset.ALL_PROXY),
                rules,
                runtime,
            ),
        )
        val allRules = allProxy.obj("routing").arr("rules")
        assertEquals(9, allRules.size)
        assertEquals(
            listOf("geosite:category-ads-all"),
            allRules[3].jsonObject.arr("domain").strings(),
        )
        assertEquals("block", allRules[3].jsonObject.str("outboundTag"))
        assertEquals(listOf("10.0.0.0/8"), allRules[4].jsonObject.arr("ip").strings())
        assertEquals("block", allRules[4].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("full:full.example.com"),
            allRules[5].jsonObject.arr("domain").strings(),
        )
        assertEquals("direct", allRules[5].jsonObject.str("outboundTag"))
        assertEquals(listOf("keyword:ads"), allRules[6].jsonObject.arr("domain").strings())
        assertEquals("block", allRules[6].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("domain:example.com"),
            allRules[7].jsonObject.arr("domain").strings(),
        )
        assertEquals("proxy", allRules[7].jsonObject.str("outboundTag"))
        assertEquals("tcp,udp", allRules[8].jsonObject.str("network"))
        assertTrue(allRules.none { it.jsonObject.containsKey("domain") && it.jsonObject.arr("domain").strings().contains("geosite:private") })

        val bypass = parse(
            builder.buildVpnConfig(
                vlessRealityNode(),
                AppSettings(
                    routingPreset = RoutingPreset.BYPASS_LAN_AND_COUNTRY,
                    bypassCountryCode = "ir",
                ),
                emptyList(),
                runtime,
            ),
        )
        val bypassRules = bypass.obj("routing").arr("rules")
        assertEquals(6, bypassRules.size)
        assertEquals(
            listOf("geosite:private", "geosite:ir"),
            bypassRules[3].jsonObject.arr("domain").strings(),
        )
        assertEquals("direct", bypassRules[3].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("geoip:private", "geoip:ir"),
            bypassRules[4].jsonObject.arr("ip").strings(),
        )
        assertEquals("direct", bypassRules[4].jsonObject.str("outboundTag"))
        assertEquals("tcp,udp", bypassRules[5].jsonObject.str("network"))
        assertTrue(bypassRules.none { it.jsonObject.containsKey("domain") && it.jsonObject.arr("domain").strings().contains("geosite:category-ads-all") })

        val adblock = parse(
            builder.buildVpnConfig(
                vlessRealityNode(),
                AppSettings(routingPreset = RoutingPreset.ADBLOCK),
                listOf(
                    CustomRule(
                        id = 10,
                        name = "custom",
                        matchType = RuleMatchType.DOMAIN_SUFFIX,
                        value = "custom.example.com",
                        outbound = RuleOutbound.PROXY,
                        priority = 0,
                    ),
                ),
                runtime,
            ),
        )
        val adblockRules = adblock.obj("routing").arr("rules")
        assertEquals(8, adblockRules.size)
        assertEquals(
            listOf("geosite:category-ads-all"),
            adblockRules[3].jsonObject.arr("domain").strings(),
        )
        assertEquals("block", adblockRules[3].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("domain:custom.example.com"),
            adblockRules[4].jsonObject.arr("domain").strings(),
        )
        assertEquals("proxy", adblockRules[4].jsonObject.str("outboundTag"))
        assertEquals(
            listOf("geosite:private", "geosite:cn"),
            adblockRules[5].jsonObject.arr("domain").strings(),
        )
        assertEquals("tcp,udp", adblockRules[7].jsonObject.str("network"))
    }

    @Test
    fun pingConfigIsMinimalWithFlatOutbound() {
        val settings = AppSettings(
            dnsMode = DnsMode.FAKEDNS,
            ipv6Enabled = true,
            fragmentEnabled = true,
        )
        val json = builder.buildPingConfig(vlessRealityNode(), settings, "/geo/path")
        val root = parse(json)

        assertEquals("/geo/path", root.obj("env").str("xray.location.asset"))
        assertEquals("warning", root.obj("log").str("loglevel"))
        assertFalse(root.containsKey("inbounds"))
        assertFalse(root.containsKey("metrics"))
        assertFalse(root.containsKey("fakedns"))
        assertEquals("UseIP", root.obj("dns").str("queryStrategy"))
        assertEquals(2, root.obj("dns").arr("servers").size)
        assertEquals(
            listOf("geosite:private", "geosite:cn", "full:proxy.example.com"),
            root.obj("dns").arr("servers")[1].jsonObject.arr("domains").strings(),
        )

        val outbounds = root.arr("outbounds")
        assertEquals(2, outbounds.size)
        val proxy = outbounds[0].jsonObject
        assertEquals("proxy", proxy.str("tag"))
        val proxySettings = proxy.obj("settings")
        assertEquals("proxy.example.com", proxySettings.str("address"))
        assertEquals(443, proxySettings.intVal("port"))
        assertEquals("00000000-0000-0000-0000-000000000000", proxySettings.str("id"))
        assertFalse(proxySettings.containsKey("vnext"))
        assertFalse(proxySettings.containsKey("servers"))
        val stream = proxy.obj("streamSettings")
        assertEquals("UseIP", stream.obj("sockopt").str("domainStrategy"))
        assertEquals("fragment", stream.obj("finalmask").arr("tcp")[0].jsonObject.str("type"))
        assertEquals("direct", outbounds[1].jsonObject.str("tag"))
        assertEquals("UseIP", outbounds[1].jsonObject.obj("settings").str("domainStrategy"))

        val rules = root.obj("routing").arr("rules")
        assertEquals(3, rules.size)
        assertEquals(listOf("dns-remote"), rules[0].jsonObject.arr("inboundTag").strings())
        assertEquals("proxy", rules[0].jsonObject.str("outboundTag"))
        assertEquals(listOf("dns-direct"), rules[1].jsonObject.arr("inboundTag").strings())
        assertEquals("direct", rules[1].jsonObject.str("outboundTag"))
        assertEquals("tcp,udp", rules[2].jsonObject.str("network"))
        assertEquals("proxy", rules[2].jsonObject.str("outboundTag"))
        assertFalse(json.contains("allowInsecure"))
        assertFalse(json.contains("autoOutboundsInterface"))
        assertFalse(json.contains("autoSystemRoutingTable"))
    }

    @Test
    fun allocateFreeLoopbackPortReturnsBindableLoopbackPort() {
        val port = builder.allocateFreeLoopbackPort()
        assertTrue(port in 1..65535)
        ServerSocket(port, 0, InetAddress.getByName("127.0.0.1")).use {
            assertTrue(it.isBound)
        }
    }

    private fun vlessRealityNode() = NodeConfig(
        protocol = Protocol.VLESS,
        remark = "Reality Node",
        address = "proxy.example.com",
        port = 443,
        uuid = "00000000-0000-0000-0000-000000000000",
        flow = "xtls-rprx-vision",
        transport = TransportType.RAW,
        security = SecurityType.REALITY,
        sni = "www.microsoft.com",
        fingerprint = "chrome",
        publicKey = "pubKey",
        shortId = "01ab",
        spiderX = "/",
        mldsa65Verify = "mldsa",
    )

    private fun parse(json: String): JsonObject = Json.parseToJsonElement(json).jsonObject

    private fun JsonObject.obj(key: String): JsonObject = getValue(key).jsonObject

    private fun JsonObject.arr(key: String): JsonArray = getValue(key).jsonArray

    private fun JsonObject.str(key: String): String = getValue(key).jsonPrimitive.content

    private fun JsonObject.intVal(key: String): Int = getValue(key).jsonPrimitive.int

    private fun JsonObject.boolVal(key: String): Boolean = getValue(key).jsonPrimitive.boolean

    private fun JsonArray.strings(): List<String> = map { it.jsonPrimitive.content }
}
