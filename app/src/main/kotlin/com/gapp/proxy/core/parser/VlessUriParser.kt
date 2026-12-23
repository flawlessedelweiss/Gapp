package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.net.URLDecoder

interface ProtocolUriParser {
    fun canParse(uri: String): Boolean
    fun parse(uri: String): Result<NodeConfig>
}

internal data class ParsedLink(
    val userInfo: String,
    val address: String,
    val port: Int,
    val query: Map<String, String>,
    val remark: String,
)

internal data class ParsedStreamParams(
    val transport: TransportType,
    val security: SecurityType,
    val sni: String,
    val fingerprint: String,
    val alpn: List<String>,
    val pinnedPeerCertSha256: String,
    val verifyPeerCertByName: String,
    val publicKey: String,
    val shortId: String,
    val spiderX: String,
    val mldsa65Verify: String,
    val host: String,
    val path: String,
    val headerType: String,
    val serviceName: String,
    val grpcMultiMode: Boolean,
    val grpcAuthority: String,
    val xhttpMode: String,
    val xhttpExtraJson: String,
)

internal object UriParseSupport {
    private val json = Json

    fun decode(value: String): String =
        runCatching { URLDecoder.decode(value, "UTF-8") }.getOrDefault(value)

    fun parseLink(uri: String, schemePrefix: String): ParsedLink {
        val trimmed = uri.trim()
        require(trimmed.regionMatches(0, schemePrefix, 0, schemePrefix.length, ignoreCase = true)) {
            "URI does not start with $schemePrefix"
        }
        var remainder = trimmed.substring(schemePrefix.length)

        val fragmentIndex = remainder.indexOf('#')
        val rawRemark: String?
        if (fragmentIndex >= 0) {
            rawRemark = remainder.substring(fragmentIndex + 1)
            remainder = remainder.substring(0, fragmentIndex)
        } else {
            rawRemark = null
        }

        val queryIndex = remainder.indexOf('?')
        val authorityPart: String
        val rawQuery: String?
        if (queryIndex >= 0) {
            authorityPart = remainder.substring(0, queryIndex)
            rawQuery = remainder.substring(queryIndex + 1)
        } else {
            authorityPart = remainder
            rawQuery = null
        }

        val atIndex = authorityPart.lastIndexOf('@')
        require(atIndex > 0) { "URI is missing credentials" }
        val userInfo = authorityPart.substring(0, atIndex)
        require(userInfo.isNotEmpty()) { "URI credentials must not be empty" }
        val hostPort = authorityPart.substring(atIndex + 1)
        val (address, port) = parseHostPort(hostPort)

        val query = parseQuery(rawQuery)
        val remark = rawRemark
            ?.let(::decode)
            ?.takeIf { it.isNotEmpty() }
            ?: "$address:$port"

        return ParsedLink(userInfo, address, port, query, remark)
    }

    fun queryValue(query: Map<String, String>, key: String): String? =
        query[key]?.let(::decode)

    fun parseStreamParams(query: Map<String, String>, defaultSecurity: SecurityType): ParsedStreamParams {
        val transport = parseTransport(queryValue(query, "type"))
        val security = parseSecurity(query, defaultSecurity)
        val alpn = queryValue(query, "alpn")
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        val shortId = queryValue(query, "sid").orEmpty().trim()
        validateShortId(shortId)

        val fingerprint = if (security == SecurityType.REALITY) {
            queryValue(query, "fp")?.trim()?.takeIf { it.isNotEmpty() } ?: "chrome"
        } else {
            queryValue(query, "fp")?.trim().orEmpty()
        }
        val spiderX = if (security == SecurityType.REALITY) {
            queryValue(query, "spx")?.takeIf { it.isNotEmpty() } ?: "/"
        } else {
            queryValue(query, "spx") ?: "/"
        }
        val extraRaw = queryValue(query, "extra")
        val xhttpExtraJson = if (extraRaw.isNullOrBlank()) {
            ""
        } else {
            val parsed = runCatching { json.parseToJsonElement(extraRaw) }.getOrNull()
            require(parsed is JsonObject) { "extra must be a valid JSON object" }
            extraRaw
        }

        val mode = queryValue(query, "mode")?.trim()
        val isGrpc = transport == TransportType.GRPC
        val isXhttp = transport == TransportType.XHTTP

        return ParsedStreamParams(
            transport = transport,
            security = security,
            sni = queryValue(query, "sni")?.trim().orEmpty(),
            fingerprint = fingerprint,
            alpn = alpn,
            pinnedPeerCertSha256 = queryValue(query, "pcs")?.trim().orEmpty(),
            verifyPeerCertByName = queryValue(query, "vcn")?.trim().orEmpty(),
            publicKey = queryValue(query, "pbk")?.trim().orEmpty(),
            shortId = shortId,
            spiderX = spiderX,
            mldsa65Verify = queryValue(query, "pqv")?.trim().orEmpty(),
            host = queryValue(query, "host")?.trim().orEmpty(),
            path = queryValue(query, "path")?.takeIf { it.isNotEmpty() } ?: "/",
            headerType = queryValue(query, "headerType")?.trim()?.takeIf { it.isNotEmpty() } ?: "none",
            serviceName = queryValue(query, "serviceName").orEmpty(),
            grpcMultiMode = isGrpc && mode?.equals("multi", ignoreCase = true) == true,
            grpcAuthority = if (isGrpc) queryValue(query, "authority")?.trim().orEmpty() else "",
            xhttpMode = if (isXhttp && !mode.isNullOrEmpty()) mode else "auto",
            xhttpExtraJson = xhttpExtraJson,
        )
    }

    private fun parseHostPort(hostPort: String): Pair<String, Int> {
        val host: String
        val portText: String
        if (hostPort.startsWith("[")) {
            val closing = hostPort.indexOf(']')
            require(closing > 1) { "Invalid bracketed IPv6 host" }
            host = hostPort.substring(1, closing)
            require(closing + 1 < hostPort.length && hostPort[closing + 1] == ':') {
                "Missing port after bracketed IPv6 host"
            }
            portText = hostPort.substring(closing + 2)
        } else {
            val colon = hostPort.lastIndexOf(':')
            require(colon > 0 && colon < hostPort.length - 1) { "URI must contain host and port" }
            host = hostPort.substring(0, colon)
            require(!host.contains(':')) { "IPv6 addresses must be enclosed in brackets" }
            portText = hostPort.substring(colon + 1)
        }
        require(host.isNotBlank()) { "URI host must not be blank" }
        val port = portText.toIntOrNull()
        require(port != null && port in 1..65535) { "Invalid port: $portText" }
        return host to port
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrEmpty()) return emptyMap()
        val result = LinkedHashMap<String, String>()
        rawQuery.split('&').forEach { pair ->
            if (pair.isEmpty()) return@forEach
            val eq = pair.indexOf('=')
            val rawKey = if (eq >= 0) pair.substring(0, eq) else pair
            val rawValue = if (eq >= 0) pair.substring(eq + 1) else ""
            val key = decode(rawKey)
            if (key.isNotEmpty()) result[key] = rawValue
        }
        return result
    }

    private fun parseTransport(raw: String?): TransportType =
        when (raw?.trim()?.lowercase().orEmpty()) {
            "", "tcp", "raw" -> TransportType.RAW
            "ws", "websocket" -> TransportType.WS
            "grpc" -> TransportType.GRPC
            "xhttp", "splithttp" -> TransportType.XHTTP
            else -> throw IllegalArgumentException("Unsupported transport type: $raw")
        }

    private fun parseSecurity(query: Map<String, String>, defaultSecurity: SecurityType): SecurityType {
        val raw = queryValue(query, "security")
        val normalized = raw?.trim()?.lowercase().orEmpty()
        return when (normalized) {
            "" -> if (query.containsKey("security")) SecurityType.NONE else defaultSecurity
            "none" -> SecurityType.NONE
            "tls" -> SecurityType.TLS
            "reality" -> SecurityType.REALITY
            else -> throw IllegalArgumentException("Unsupported security type: $raw")
        }
    }

    private fun validateShortId(shortId: String) {
        require(shortId.length <= 16) { "REALITY shortId must be at most 16 hex characters" }
        require(shortId.length % 2 == 0) { "REALITY shortId must have even length" }
        require(shortId.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            "REALITY shortId must be hexadecimal"
        }
    }
}

class VlessUriParser : ProtocolUriParser {
    override fun canParse(uri: String): Boolean {
        val trimmed = uri.trim()
        return trimmed.length > VLESS_PREFIX.length &&
            trimmed.regionMatches(0, VLESS_PREFIX, 0, VLESS_PREFIX.length, ignoreCase = true)
    }

    override fun parse(uri: String): Result<NodeConfig> = runCatching {
        val trimmed = uri.trim()
        require(canParse(trimmed)) { "Not a VLESS URI" }
        val link = UriParseSupport.parseLink(trimmed, VLESS_PREFIX)
        val uuid = UriParseSupport.decode(link.userInfo)
        require(uuid.isNotBlank()) { "VLESS uuid must not be blank" }
        val stream = UriParseSupport.parseStreamParams(link.query, SecurityType.NONE)
        val config = NodeConfig(
            protocol = Protocol.VLESS,
            remark = link.remark,
            address = link.address,
            port = link.port,
            uuid = uuid,
            flow = UriParseSupport.queryValue(link.query, "flow")?.trim().orEmpty(),
            vlessEncryption = UriParseSupport.queryValue(link.query, "encryption")
                ?.trim()
                ?.takeIf { it.isNotEmpty() } ?: "none",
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
        const val VLESS_PREFIX = "vless://"
    }
}
