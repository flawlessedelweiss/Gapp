package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.URLEncoder

class VlessTrojanParserTest {

    private val vless = VlessUriParser()
    private val trojan = TrojanUriParser()

    @Test
    fun canParse_matchesOwnSchemeOnly() {
        assertTrue(vless.canParse("vless://uuid@example.com:443?type=tcp#x"))
        assertTrue(vless.canParse("  VLESS://uuid@example.com:443#x  "))
        assertFalse(vless.canParse("trojan://pass@example.com:443#x"))
        assertFalse(vless.canParse("vless://"))
        assertFalse(vless.canParse("   "))

        assertTrue(trojan.canParse("trojan://pass@example.com:443#x"))
        assertFalse(trojan.canParse("vless://uuid@example.com:443#x"))
        assertFalse(trojan.canParse("trojan://"))
    }

    @Test
    fun vless_visionReality_parsesAllFields() {
        val uri = "vless://11111111-2222-3333-4444-555555555555@example.com:443" +
            "?type=tcp&security=reality&flow=xtls-rprx-vision&sni=www.microsoft.com" +
            "&fp=chrome&pbk=pubKey123&sid=01ab&spx=%2F&pqv=mldsa&encryption=none#My%20Node"

        val config = vless.parse(uri).getOrThrow()

        assertEquals(Protocol.VLESS, config.protocol)
        assertEquals("11111111-2222-3333-4444-555555555555", config.uuid)
        assertEquals("example.com", config.address)
        assertEquals(443, config.port)
        assertEquals("My Node", config.remark)
        assertEquals("xtls-rprx-vision", config.flow)
        assertEquals("none", config.vlessEncryption)
        assertEquals(TransportType.RAW, config.transport)
        assertEquals(SecurityType.REALITY, config.security)
        assertEquals("www.microsoft.com", config.sni)
        assertEquals("chrome", config.fingerprint)
        assertEquals("pubKey123", config.publicKey)
        assertEquals("01ab", config.shortId)
        assertEquals("/", config.spiderX)
        assertEquals("mldsa", config.mldsa65Verify)
        assertEquals("/", config.path)
        assertEquals("none", config.headerType)
        assertEquals("auto", config.xhttpMode)
        assertFalse(config.grpcMultiMode)
    }

    @Test
    fun vless_reality_defaultsFingerprintAndSpiderX() {
        val uri = "vless://uuid-1@example.com:443?type=raw&security=reality&pbk=key&sid=#Reality%20Default"

        val config = vless.parse(uri).getOrThrow()

        assertEquals(TransportType.RAW, config.transport)
        assertEquals(SecurityType.REALITY, config.security)
        assertEquals("chrome", config.fingerprint)
        assertEquals("/", config.spiderX)
        assertEquals("", config.shortId)
        assertEquals("Reality Default", config.remark)
    }

    @Test
    fun vless_fallbackRemarkAndDefaults() {
        val config = vless.parse("vless://uuid@example.com:8443?type=tcp&security=none").getOrThrow()

        assertEquals("example.com:8443", config.remark)
        assertEquals(TransportType.RAW, config.transport)
        assertEquals(SecurityType.NONE, config.security)
        assertEquals("none", config.vlessEncryption)
        assertEquals("", config.fingerprint)
        assertEquals("/", config.path)
        assertEquals("none", config.headerType)
        assertEquals("auto", config.xhttpMode)
        assertEquals("", config.xhttpExtraJson)
    }

    @Test
    fun vless_wsTls_parsesDecodedHostPathAlpnAndCertPins() {
        val uri = "vless://uuid-2@example.com:443?type=ws&security=tls" +
            "&host=cdn.example.com&path=%2Fws%3Fed%3D2048&sni=cdn.example.com" +
            "&alpn=h2%2Chttp%2F1.1&pcs=pin123&vcn=verify.example.com&allowInsecure=1#WS%2BTLS"

        val config = vless.parse(uri).getOrThrow()

        assertEquals(TransportType.WS, config.transport)
        assertEquals(SecurityType.TLS, config.security)
        assertEquals("cdn.example.com", config.host)
        assertEquals("/ws?ed=2048", config.path)
        assertEquals("cdn.example.com", config.sni)
        assertEquals(listOf("h2", "http/1.1"), config.alpn)
        assertEquals("pin123", config.pinnedPeerCertSha256)
        assertEquals("verify.example.com", config.verifyPeerCertByName)
        assertEquals("", config.fingerprint)
        assertEquals("WS+TLS", config.remark)
        assertEquals("", config.flow)
    }

    @Test
    fun vless_transportAliases_mapCorrectly() {
        assertEquals(
            TransportType.RAW,
            vless.parse("vless://u@h:443?type=&security=none#x").getOrThrow().transport,
        )
        assertEquals(
            TransportType.WS,
            vless.parse("vless://u@h:443?type=websocket&security=tls#x").getOrThrow().transport,
        )
        assertEquals(
            TransportType.XHTTP,
            vless.parse("vless://u@h:443?type=xhttp&security=tls#x").getOrThrow().transport,
        )
        assertEquals(
            TransportType.RAW,
            vless.parse("vless://u@h:443?security=none#x").getOrThrow().transport,
        )
    }

    @Test
    fun vless_ipv6GrpcReality_parsesAuthorityServiceNameAndMultiMode() {
        val uri = "vless://uuid-3@[2001:db8::1]:443?type=grpc&security=reality" +
            "&serviceName=my%20service&mode=multi&authority=grpc.example.com" +
            "&sni=grpc.example.com&pbk=pubKey&sid=01ab#IPv6%20Node"

        val config = vless.parse(uri).getOrThrow()

        assertEquals("2001:db8::1", config.address)
        assertEquals(443, config.port)
        assertEquals(TransportType.GRPC, config.transport)
        assertEquals(SecurityType.REALITY, config.security)
        assertEquals("my service", config.serviceName)
        assertTrue(config.grpcMultiMode)
        assertEquals("grpc.example.com", config.grpcAuthority)
        assertEquals("chrome", config.fingerprint)
        assertEquals("/", config.spiderX)
        assertEquals("IPv6 Node", config.remark)
        assertEquals("auto", config.xhttpMode)
    }

    @Test
    fun vless_ipv6FallbackRemark_usesAddressAndPort() {
        val config = vless.parse("vless://u@[2001:db8::1]:8443?security=none#").getOrThrow()

        assertEquals("2001:db8::1", config.address)
        assertEquals(8443, config.port)
        assertEquals("2001:db8::1:8443", config.remark)
    }

    @Test
    fun vless_splithttpNormalizedWithExtraJson() {
        val extra = """{"xmux":{"maxConcurrency":16},"headers":{"X-Test":"yes"}}"""
        val encodedExtra = URLEncoder.encode(extra, "UTF-8")
        val uri = "vless://uuid-4@example.com:443?type=splithttp&security=reality" +
            "&path=%2Fxhttp&host=cdn.example.com&mode=packet-up&extra=$encodedExtra" +
            "&pbk=pubKey&sid=01ab&sni=example.com#XHTTP"

        val config = vless.parse(uri).getOrThrow()

        assertEquals(TransportType.XHTTP, config.transport)
        assertEquals(SecurityType.REALITY, config.security)
        assertEquals("packet-up", config.xhttpMode)
        assertEquals("/xhttp", config.path)
        assertEquals("cdn.example.com", config.host)
        assertEquals(extra, config.xhttpExtraJson)
    }

    @Test
    fun trojan_defaultsToTlsAndDecodesCredentials() {
        val uri = "trojan://p%40ss%3Aword@example.com:443?type=ws" +
            "&host=cdn.example.com&path=%2Ftrojan&sni=cdn.example.com#Trojan%20Node"

        val config = trojan.parse(uri).getOrThrow()

        assertEquals(Protocol.TROJAN, config.protocol)
        assertEquals("p@ss:word", config.password)
        assertEquals("example.com", config.address)
        assertEquals(443, config.port)
        assertEquals(SecurityType.TLS, config.security)
        assertEquals(TransportType.WS, config.transport)
        assertEquals("cdn.example.com", config.host)
        assertEquals("/trojan", config.path)
        assertEquals("cdn.example.com", config.sni)
        assertEquals("Trojan Node", config.remark)
        assertEquals("", config.flow)
    }

    @Test
    fun trojan_ipv6GrpcReality_mapsStreamParamsLikeVless() {
        val uri = "trojan://secret@[2001:db8::2]:8443?type=grpc&security=reality" +
            "&serviceName=svc%201&mode=multi&authority=auth.example.com&sni=sni.example.com" +
            "&pbk=pubKey&sid=01ab&pqv=verify#Trojan%20Reality"

        val config = trojan.parse(uri).getOrThrow()

        assertEquals(Protocol.TROJAN, config.protocol)
        assertEquals("secret", config.password)
        assertEquals("2001:db8::2", config.address)
        assertEquals(8443, config.port)
        assertEquals(SecurityType.REALITY, config.security)
        assertEquals(TransportType.GRPC, config.transport)
        assertEquals("svc 1", config.serviceName)
        assertTrue(config.grpcMultiMode)
        assertEquals("auth.example.com", config.grpcAuthority)
        assertEquals("chrome", config.fingerprint)
        assertEquals("/", config.spiderX)
        assertEquals("verify", config.mldsa65Verify)
        assertEquals("Trojan Reality", config.remark)
    }

    @Test
    fun trojan_explicitSecurityNone_disablesTls() {
        val config = trojan.parse("trojan://secret@example.com:80?security=none&type=raw#plain").getOrThrow()

        assertEquals(SecurityType.NONE, config.security)
        assertEquals(TransportType.RAW, config.transport)
        assertEquals("plain", config.remark)
    }

    @Test
    fun rejectsMalformedShortId() {
        val base = "vless://u@example.com:443?type=raw&security=reality&pbk=key"

        assertTrue(vless.parse("$base&sid=abc#odd").isFailure)
        assertTrue(vless.parse("$base&sid=zz#nonhex").isFailure)
        assertTrue(vless.parse("$base&sid=001122334455667788#tooLong").isFailure)
        assertTrue(vless.parse(base).isSuccess)
    }

    @Test
    fun rejectsInvalidFlowCombinations() {
        val vision = "xtls-rprx-vision"

        assertTrue(vless.parse("vless://u@example.com:443?type=ws&security=tls&flow=$vision#bad").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=tcp&security=none&flow=$vision#bad").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=tcp&security=tls&flow=xtls-rprx-direct#bad").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=tcp&security=tls&flow=$vision#ok").isSuccess)
    }

    @Test
    fun rejectsRealityWithWebSocket() {
        assertTrue(
            vless.parse("vless://u@example.com:443?type=ws&security=reality&pbk=key&sid=01#bad").isFailure,
        )
        assertTrue(
            trojan.parse("trojan://pw@example.com:443?type=ws&security=reality&pbk=key&sid=01#bad").isFailure,
        )
    }

    @Test
    fun rejectsRealityMissingPublicKeyBadExtraAndUnknownTypes() {
        assertTrue(vless.parse("vless://u@example.com:443?type=tcp&security=reality&sid=01#no-pbk").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=xhttp&security=tls&extra=not-json#x").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=xhttp&security=tls&extra=%5B1%5D#x").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=kcp&security=tls#x").isFailure)
        assertTrue(vless.parse("vless://u@example.com:443?type=tcp&security=xtls#x").isFailure)
    }

    @Test
    fun rejectsMalformedAuthorityAndCredentials() {
        assertTrue(vless.parse("vless://u@example.com:99999?type=tcp#x").isFailure)
        assertTrue(vless.parse("vless://u@2001:db8::1:443?type=tcp#x").isFailure)
        assertTrue(vless.parse("vless://u@:443?type=tcp#x").isFailure)
        assertTrue(vless.parse("vless://u@example.com?type=tcp#x").isFailure)
        assertTrue(trojan.parse("trojan://@example.com:443#x").isFailure)
        assertTrue(vless.parse("not-a-uri").isFailure)
    }
}
