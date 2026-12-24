package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class XrayConfigSubscriptionParserTest {
    @Test
    fun shareUriParser_importsSupportedOutboundsFromXrayJsonArray() {
        val parsed = ShareUriParser().parseBatchOrSubscription(XRAY_JSON_SUBSCRIPTION)

        assertEquals(2, parsed.size)
        val reality = parsed.first { it.config.transport == TransportType.RAW }.config
        assertEquals(Protocol.VLESS, reality.protocol)
        assertEquals("edge.example.test", reality.address)
        assertEquals("xtls-rprx-vision", reality.flow)
        assertEquals(SecurityType.REALITY, reality.security)
        assertEquals("public-key", reality.publicKey)
        assertEquals("a1b2", reality.shortId)

        val xhttp = parsed.first { it.config.transport == TransportType.XHTTP }.config
        assertEquals(SecurityType.TLS, xhttp.security)
        assertEquals("front.example.test", xhttp.host)
        assertEquals("/tunnel", xhttp.path)
        assertEquals("packet-up", xhttp.xhttpMode)
        assertTrue(xhttp.xhttpExtraJson.contains("X-Test"))
        assertEquals("Demo Profile (proxy-xhttp)", xhttp.remark)
    }

    @Test
    fun xrayJsonNodeRawUriCanBeSharedAndParsedAgain() {
        val parser = ShareUriParser()
        val imported = parser.parseBatchOrSubscription(XRAY_JSON_SUBSCRIPTION).first()

        val shared = parser.parseSingle(imported.rawUri).getOrThrow()

        assertEquals(imported.config, shared.config)
    }

    private companion object {
        val XRAY_JSON_SUBSCRIPTION = """
            [
              {
                "remarks": "Demo Profile",
                "outbounds": [
                  {
                    "tag": "proxy-reality",
                    "protocol": "vless",
                    "settings": {
                      "vnext": [{
                        "address": "edge.example.test",
                        "port": 443,
                        "users": [{
                          "id": "11111111-1111-1111-1111-111111111111",
                          "encryption": "none",
                          "flow": "xtls-rprx-vision"
                        }]
                      }]
                    },
                    "streamSettings": {
                      "network": "tcp",
                      "security": "reality",
                      "realitySettings": {
                        "serverName": "cdn.example.test",
                        "publicKey": "public-key",
                        "shortId": "a1b2",
                        "fingerprint": "chrome"
                      }
                    }
                  },
                  {
                    "tag": "proxy-xhttp",
                    "protocol": "vless",
                    "settings": {
                      "vnext": [{
                        "address": "xhttp.example.test",
                        "port": 8443,
                        "users": [{
                          "id": "22222222-2222-2222-2222-222222222222",
                          "encryption": "none"
                        }]
                      }]
                    },
                    "streamSettings": {
                      "network": "xhttp",
                      "security": "tls",
                      "tlsSettings": {
                        "serverName": "front.example.test",
                        "fingerprint": "chrome",
                        "alpn": ["h2"]
                      },
                      "xhttpSettings": {
                        "host": "front.example.test",
                        "path": "/tunnel",
                        "mode": "packet-up",
                        "extra": {"headers": {"X-Test": "value"}}
                      }
                    }
                  },
                  {"tag": "unsupported", "protocol": "hysteria", "settings": {}}
                ]
              }
            ]
        """.trimIndent()
    }
}
