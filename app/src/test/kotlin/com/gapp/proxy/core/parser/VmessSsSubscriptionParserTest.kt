package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import com.gapp.proxy.di.XrayModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder
import java.util.Base64

class VmessSsSubscriptionParserTest {

    private val sampleVless = "vless://vless-uuid@example.com:443?type=tcp&security=reality" +
        "&flow=xtls-rprx-vision&sni=www.microsoft.com&pbk=pubKey&sid=01ab#VLESS"
    private val sampleTrojan = "trojan://secret@example.com:443?type=ws&path=%2Ft" +
        "&host=cdn.example.com#Trojan"
    private val sampleVmess = vmessUri(
        vmessJson(ps = "VMess Node", portJson = "\"443\""),
    )
    private val sampleSs = "ss://" +
        Base64.getEncoder().encodeToString("aes-256-gcm:ss-pass".toByteArray(Charsets.UTF_8)) +
        "@example.com:8388#SS"

    @Test
    fun canParse_matchesOwnSchemes() {
        assertTrue(VmessUriParser().canParse("vmess://abc"))
        assertFalse(VmessUriParser().canParse("vless://uuid@example.com:443"))
        assertTrue(ShadowsocksUriParser().canParse("ss://abc"))
        assertFalse(ShadowsocksUriParser().canParse("vmess://abc"))
    }

    @Test
    fun vmess_jsonWithStringPort_parsesAllCoreFields() {
        val json = vmessJson(
            ps = "WS Node",
            portJson = "\"8443\"",
            id = "vmess-uuid-1",
            scy = "aes-128-gcm",
            net = "ws",
            type = "none",
            host = "cdn.example.com",
            path = "/ws",
            tls = "tls",
            sni = "cdn.example.com",
            alpnJson = "\"h2,http/1.1\"",
            fp = "chrome",
        )

        val config = VmessUriParser().parse(vmessUri(json)).getOrThrow()

        assertEquals(Protocol.VMESS, config.protocol)
        assertEquals("WS Node", config.remark)
        assertEquals("example.com", config.address)
        assertEquals(8443, config.port)
        assertEquals("vmess-uuid-1", config.uuid)
        assertEquals("aes-128-gcm", config.vmessSecurity)
        assertEquals(TransportType.WS, config.transport)
        assertEquals("none", config.headerType)
        assertEquals("cdn.example.com", config.host)
        assertEquals("/ws", config.path)
        assertEquals(SecurityType.TLS, config.security)
        assertEquals("cdn.example.com", config.sni)
        assertEquals(listOf("h2", "http/1.1"), config.alpn)
        assertEquals("chrome", config.fingerprint)
        assertEquals("", config.serviceName)
    }

    @Test
    fun vmess_jsonWithIntPortAndGrpc_mapsPathToServiceName() {
        val json = vmessJson(
            ps = "GRPC Node",
            portJson = "443",
            net = "grpc",
            path = "grpc.Service",
            tls = "",
            alpnJson = "\"\"",
            fp = "",
            host = "",
            sni = "",
        )

        val config = VmessUriParser().parse(vmessUri(json)).getOrThrow()

        assertEquals(443, config.port)
        assertEquals(TransportType.GRPC, config.transport)
        assertEquals("grpc.Service", config.serviceName)
        assertEquals("/", config.path)
        assertEquals(SecurityType.NONE, config.security)
        assertEquals(emptyList<String>(), config.alpn)
        assertEquals("", config.fingerprint)
        assertEquals("GRPC Node", config.remark)
        assertEquals("auto", config.vmessSecurity)
    }

    @Test
    fun vmess_jsonAliasesDefaultsAndAlpnArray() {
        val minimalJson = """{"add":"example.com","port":443,"id":"uuid-min"}"""
        val minimal = VmessUriParser().parse("vmess://" + b64(minimalJson)).getOrThrow()
        assertEquals("example.com:443", minimal.remark)
        assertEquals("auto", minimal.vmessSecurity)
        assertEquals(TransportType.RAW, minimal.transport)
        assertEquals(SecurityType.NONE, minimal.security)
        assertEquals("/", minimal.path)
        assertEquals("", minimal.host)
        assertEquals("none", minimal.headerType)
        assertEquals(emptyList<String>(), minimal.alpn)

        val tcp = VmessUriParser().parse(
            vmessUri(vmessJson(net = "tcp", tls = "", alpnJson = "[]")),
        ).getOrThrow()
        assertEquals(TransportType.RAW, tcp.transport)
        assertEquals(emptyList<String>(), tcp.alpn)

        val xhttp = VmessUriParser().parse(
            vmessUri(vmessJson(net = "splithttp", tls = "tls")),
        ).getOrThrow()
        assertEquals(TransportType.XHTTP, xhttp.transport)

        val arrayAlpn = VmessUriParser().parse(
            vmessUri("""{"add":"example.com","port":"443","id":"u","net":"ws","alpn":["h2","http/1.1"]}"""),
        ).getOrThrow()
        assertEquals(listOf("h2", "http/1.1"), arrayAlpn.alpn)
    }

    @Test
    fun vmess_urlFormatFallback_parsesQueryAndAliases() {
        val uri = "vmess://vmess-uuid-2@example.com:443?type=ws&security=tls" +
            "&path=%2Fvmess&host=cdn.example.com&sni=cdn.example.com" +
            "&alpn=h2%2Chttp%2F1.1&fp=chrome&scy=aes-128-gcm#VMess%20URL"

        val config = VmessUriParser().parse(uri).getOrThrow()

        assertEquals(Protocol.VMESS, config.protocol)
        assertEquals("vmess-uuid-2", config.uuid)
        assertEquals("VMess URL", config.remark)
        assertEquals("example.com", config.address)
        assertEquals(443, config.port)
        assertEquals(TransportType.WS, config.transport)
        assertEquals(SecurityType.TLS, config.security)
        assertEquals("/vmess", config.path)
        assertEquals("cdn.example.com", config.host)
        assertEquals("cdn.example.com", config.sni)
        assertEquals(listOf("h2", "http/1.1"), config.alpn)
        assertEquals("chrome", config.fingerprint)
        assertEquals("aes-128-gcm", config.vmessSecurity)

        val alias = VmessUriParser().parse(
            "vmess://uuid-3@example.com:443?net=grpc&tls=tls&serviceName=svc&mode=multi#grpc",
        ).getOrThrow()
        assertEquals(TransportType.GRPC, alias.transport)
        assertEquals(SecurityType.TLS, alias.security)
        assertEquals("svc", alias.serviceName)
        assertTrue(alias.grpcMultiMode)
    }

    @Test
    fun shadowsocks_formatA_sip002Base64Userinfo() {
        val urlSafeUnpadded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("aes-256-gcm:secret".toByteArray(Charsets.UTF_8))
        val config = ShadowsocksUriParser()
            .parse("ss://$urlSafeUnpadded@example.com:8388#SIP002%20Node")
            .getOrThrow()

        assertEquals(Protocol.SHADOWSOCKS, config.protocol)
        assertEquals("aes-256-gcm", config.method)
        assertEquals("secret", config.password)
        assertEquals("example.com", config.address)
        assertEquals(8388, config.port)
        assertEquals("SIP002 Node", config.remark)
        assertEquals(TransportType.RAW, config.transport)
        assertEquals(SecurityType.NONE, config.security)

        val paddedStandard = b64("chacha20-ietf-poly1305:pa:ss")
        val second = ShadowsocksUriParser()
            .parse("ss://$paddedStandard@example.org:443#Padded")
            .getOrThrow()
        assertEquals("chacha20-ietf-poly1305", second.method)
        assertEquals("pa:ss", second.password)
        assertEquals(443, second.port)
        assertEquals("Padded", second.remark)
    }

    @Test
    fun shadowsocks_formatB_plain2022MultiKeySplitsOnFirstColon() {
        val method = "2022-blake3-aes-256-gcm"
        val serverKey = "abc+def/ghi="
        val clientKey = "xyz+uvw/123="
        val encodedServer = URLEncoder.encode(serverKey, "UTF-8")
        val encodedClient = URLEncoder.encode(clientKey, "UTF-8")
        val uri = "ss://$method:$encodedServer:$encodedClient@[2001:db8::9]:443#SS%202022"

        val config = ShadowsocksUriParser().parse(uri).getOrThrow()

        assertEquals(method, config.method)
        assertEquals("$serverKey:$clientKey", config.password)
        assertEquals("2001:db8::9", config.address)
        assertEquals(443, config.port)
        assertEquals("SS 2022", config.remark)

        val encodedUserInfo = "$method%3A" + URLEncoder.encode("serverKey:clientKey", "UTF-8")
        val encoded = ShadowsocksUriParser()
            .parse("ss://$encodedUserInfo@example.com:8388#Encoded")
            .getOrThrow()
        assertEquals(method, encoded.method)
        assertEquals("serverKey:clientKey", encoded.password)
    }

    @Test
    fun shadowsocks_formatC_legacyFullBase64() {
        val legacy = b64("chacha20-ietf-poly1305:legacy-pass@example.com:8388")
        val config = ShadowsocksUriParser().parse("ss://$legacy#Legacy%20Node").getOrThrow()

        assertEquals(Protocol.SHADOWSOCKS, config.protocol)
        assertEquals("chacha20-ietf-poly1305", config.method)
        assertEquals("legacy-pass", config.password)
        assertEquals("example.com", config.address)
        assertEquals(8388, config.port)
        assertEquals("Legacy Node", config.remark)

        val legacyV6 = b64("aes-256-gcm:pass@[2001:db8::4]:9443")
        val v6 = ShadowsocksUriParser().parse("ss://$legacyV6#v6").getOrThrow()
        assertEquals("2001:db8::4", v6.address)
        assertEquals(9443, v6.port)
        assertEquals("v6", v6.remark)
    }

    @Test
    fun shadowsocks_rejectsMalformedUris() {
        assertTrue(ShadowsocksUriParser().parse("ss://methodonly@example.com:443#x").isFailure)
        assertTrue(ShadowsocksUriParser().parse("ss://a:b@example.com:99999#x").isFailure)
        assertTrue(ShadowsocksUriParser().parse("ss://a:b@example.com#x").isFailure)
        assertTrue(ShadowsocksUriParser().parse("ss://not valid base64@@#x").isFailure)
    }

    @Test
    fun shareUriParser_parsesMixedPlaintextBatch() {
        val lines = listOf(sampleVless, "not-a-share-uri", sampleTrojan, sampleVmess, sampleSs)
        val nodes = ShareUriParser().parseBatchOrSubscription(lines.joinToString("\r\n"))

        assertEquals(4, nodes.size)
        assertEquals(
            listOf(Protocol.VLESS, Protocol.TROJAN, Protocol.VMESS, Protocol.SHADOWSOCKS),
            nodes.map { it.config.protocol },
        )
        assertEquals(
            listOf(sampleVless, sampleTrojan, sampleVmess, sampleSs),
            nodes.map { it.rawUri },
        )
    }

    @Test
    fun shareUriParser_parsesPaddedBase64Subscription() {
        val payload = listOf(sampleVless, sampleTrojan, sampleVmess, sampleSs).joinToString("\n")
        val encoded = Base64.getEncoder().encodeToString(payload.toByteArray(Charsets.UTF_8))
        val nodes = ShareUriParser().parseBatchOrSubscription(encoded)

        assertEquals(4, nodes.size)
        assertEquals(
            listOf(Protocol.VLESS, Protocol.TROJAN, Protocol.VMESS, Protocol.SHADOWSOCKS),
            nodes.map { it.config.protocol },
        )
        assertEquals(sampleVless, nodes.first().rawUri)
        assertEquals(sampleSs, nodes.last().rawUri)
    }

    @Test
    fun shareUriParser_parsesUnpaddedUrlSafeLineWrappedBase64Subscription() {
        val payload = listOf(sampleVless, sampleTrojan, sampleVmess, sampleSs).joinToString("\n")
        val encoded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString(payload.toByteArray(Charsets.UTF_8))
        val wrapped = encoded.chunked(37).joinToString("\r\n")
        val nodes = ShareUriParser().parseBatchOrSubscription(wrapped)

        assertEquals(4, nodes.size)
        assertEquals(
            listOf(Protocol.VLESS, Protocol.TROJAN, Protocol.VMESS, Protocol.SHADOWSOCKS),
            nodes.map { it.config.protocol },
        )
        assertEquals(sampleTrojan, nodes[1].rawUri)
    }

    @Test
    fun shareUriParser_parseSingleTrimsAndRejectsUnknownOrBrokenUris() {
        val parser = ShareUriParser()
        val node = parser.parseSingle("  $sampleVless  ").getOrThrow()
        assertEquals(sampleVless, node.rawUri)
        assertEquals(Protocol.VLESS, node.config.protocol)
        assertTrue(parser.parseSingle("http://example.com").isFailure)
        assertTrue(parser.parseSingle("   ").isFailure)
        assertTrue(parser.parseSingle("vless://broken").isFailure)
        assertTrue(parser.parseBatchOrSubscription("   ").isEmpty())
    }

    @Test
    fun subscriptionHeaders_parsesCaseInsensitiveUserinfoTitleAndInterval() {
        val parsed = SubscriptionHeaderParser.parse(
            mapOf(
                "Subscription-Userinfo" to "upload=1024; download=2048; total=4096; expire=1700000000",
                "PROFILE-TITLE" to "My Profile",
                "Profile-Update-Interval" to "12",
            ),
        )

        assertEquals("My Profile", parsed.profileTitle)
        assertEquals(1024L, parsed.uploadBytes)
        assertEquals(2048L, parsed.downloadBytes)
        assertEquals(4096L, parsed.totalBytes)
        assertEquals(1700000000L, parsed.expireEpochSec ?: -1L)
        assertEquals(12, parsed.updateIntervalHours)
    }

    @Test
    fun subscriptionHeaders_decodesBase64Titles() {
        val encoded = b64("订阅节点 Profile")
        val parsed = SubscriptionHeaderParser.parse(mapOf("profile-title" to "base64:$encoded"))
        assertEquals("订阅节点 Profile", parsed.profileTitle)

        val urlSafeUnpadded = Base64.getUrlEncoder().withoutPadding()
            .encodeToString("URL Safe Title".toByteArray(Charsets.UTF_8))
        val second = SubscriptionHeaderParser.parse(mapOf("profile-title" to "base64:$urlSafeUnpadded"))
        assertEquals("URL Safe Title", second.profileTitle)
    }

    @Test
    fun subscriptionHeaders_clampsIntervalAndHandlesDefaultsAndMalformedValues() {
        assertEquals(
            1,
            SubscriptionHeaderParser.parse(mapOf("profile-update-interval" to "0")).updateIntervalHours,
        )
        assertEquals(
            1,
            SubscriptionHeaderParser.parse(mapOf("profile-update-interval" to "-5")).updateIntervalHours,
        )
        assertEquals(
            168,
            SubscriptionHeaderParser.parse(mapOf("profile-update-interval" to "999")).updateIntervalHours,
        )
        assertEquals(
            24,
            SubscriptionHeaderParser.parse(mapOf("profile-update-interval" to "nope")).updateIntervalHours,
        )

        val defaults = SubscriptionHeaderParser.parse(emptyMap())
        assertEquals(24, defaults.updateIntervalHours)
        assertNull(defaults.profileTitle)
        assertEquals(0L, defaults.uploadBytes)
        assertEquals(0L, defaults.downloadBytes)
        assertEquals(0L, defaults.totalBytes)
        assertNull(defaults.expireEpochSec)

        val malformed = SubscriptionHeaderParser.parse(
            mapOf("subscription-userinfo" to "upload=bad; download=50; total=; expire=none"),
        )
        assertEquals(0L, malformed.uploadBytes)
        assertEquals(50L, malformed.downloadBytes)
        assertEquals(0L, malformed.totalBytes)
        assertNull(malformed.expireEpochSec)
        assertEquals(24, malformed.updateIntervalHours)
    }

    @Test
    fun xrayModule_bindsShareUriParser() {
        val parser: UriParser = XrayModule.provideUriParser()
        assertTrue(parser is ShareUriParser)
        assertEquals(Protocol.VLESS, parser.parseSingle(sampleVless).getOrThrow().config.protocol)
    }

    private fun b64(text: String): String =
        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8))

    private fun vmessUri(json: String): String = "vmess://" + b64(json)

    private fun vmessJson(
        ps: String? = "VMess Node",
        add: String = "example.com",
        portJson: String = "\"443\"",
        id: String = "vmess-uuid-1",
        scy: String = "auto",
        net: String = "ws",
        type: String = "none",
        host: String = "cdn.example.com",
        path: String = "/ws",
        tls: String = "tls",
        sni: String = "cdn.example.com",
        alpnJson: String = "\"h2,http/1.1\"",
        fp: String = "chrome",
    ): String {
        val psPart = if (ps == null) "" else "\"ps\":\"$ps\","
        return """{"v":"2",$psPart"add":"$add","port":$portJson,"id":"$id","scy":"$scy"""" +
            ""","net":"$net","type":"$type","host":"$host","path":"$path"""" +
            ""","tls":"$tls","sni":"$sni","alpn":$alpnJson,"fp":"$fp"}"""
    }
}
