package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType

class TrojanUriParser : ProtocolUriParser {
    override fun canParse(uri: String): Boolean {
        val trimmed = uri.trim()
        return trimmed.length > TROJAN_PREFIX.length &&
            trimmed.regionMatches(0, TROJAN_PREFIX, 0, TROJAN_PREFIX.length, ignoreCase = true)
    }

    override fun parse(uri: String): Result<NodeConfig> = runCatching {
        val trimmed = uri.trim()
        require(canParse(trimmed)) { "Not a Trojan URI" }
        val link = UriParseSupport.parseLink(trimmed, TROJAN_PREFIX)
        val password = UriParseSupport.decode(link.userInfo)
        require(password.isNotBlank()) { "Trojan password must not be blank" }
        val stream = UriParseSupport.parseStreamParams(link.query, SecurityType.TLS)
        val config = NodeConfig(
            protocol = Protocol.TROJAN,
            remark = link.remark,
            address = link.address,
            port = link.port,
            password = password,
            transport = stream.transport,
            security = stream.security,
            sni = stream.sni,
            fingerprint = stream.fingerprint,
            alpn = stream.alpn,
            pinnedPeerCertSha256 = stream.pinnedPeerCertSha256,
            verifyPeerCertByName = stream.verifyPeerCertByName,
            publicKey = stream.publicKey,
            shortId = stream.shortId,
            spiderX = stream.spiderX,
            mldsa65Verify = stream.mldsa65Verify,
            host = stream.host,
            path = stream.path,
            headerType = stream.headerType,
            serviceName = stream.serviceName,
            grpcMultiMode = stream.grpcMultiMode,
            grpcAuthority = stream.grpcAuthority,
            xhttpMode = stream.xhttpMode,
            xhttpExtraJson = stream.xhttpExtraJson,
        )
        config.validate().getOrThrow()
        config
    }

    private companion object {
        const val TROJAN_PREFIX = "trojan://"
    }
}
