package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType
import com.gapp.proxy.core.model.TransportType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class VmessUriParser : ProtocolUriParser {
    override fun canParse(uri: String): Boolean {
        val trimmed = uri.trim()
        return trimmed.length > VMESS_PREFIX.length &&
            trimmed.regionMatches(0, VMESS_PREFIX, 0, VMESS_PREFIX.length, ignoreCase = true)
    }

    override fun parse(uri: String): Result<NodeConfig> = runCatching {
        val trimmed = uri.trim()
        require(canParse(trimmed)) { "Not a VMess URI" }
        val afterScheme = trimmed.substring(VMESS_PREFIX.length)
        val boundary = afterScheme.indexOfFirst { it == '?' || it == '#' }
        val authority = if (boundary >= 0) afterScheme.substring(0, boundary) else afterScheme
        if (authority.contains('@')) parseUrlNode(trimmed) else parseJsonNode(trimmed)
    }

    private fun parseJsonNode(uri: String): NodeConfig {
        var payload = uri.substring(VMESS_PREFIX.length)
        val hash = payload.indexOf('#')
        val fragmentRemark: String?
        if (hash >= 0) {
            fragmentRemark = UriParseSupport.decode(payload.substring(hash + 1)).takeIf { it.isNotEmpty() }
            payload = payload.substring(0, hash)
        } else {
            fragmentRemark = null
        }
        val queryIndex = payload.indexOf('?')
        if (queryIndex >= 0) payload = payload.substring(0, queryIndex)

        val jsonText = ShareBase64.decodeToString(payload)
            ?: throw IllegalArgumentException("Invalid VMess Base64 payload")
        val element = runCatching { Json.parseToJsonElement(jsonText.trim()) }.getOrNull()
        require(element is JsonObject) { "VMess payload must be a JSON object" }
        val obj = element

        val rawAddress = obj.stringValue("add")?.trim().orEmpty()
        val address = if (rawAddress.startsWith("[") && rawAddress.endsWith("]")) {
            rawAddress.substring(1, rawAddress.length - 1)
        } else {
            rawAddress
        }
        require(address.isNotBlank()) { "VMess address is required" }

        val portText = obj.stringValue("port")?.trim()
        val port = portText?.toIntOrNull()
        require(port != null && port in 1..65535) { "Invalid VMess port: $portText" }

        val uuid = obj.stringValue("id")?.trim().orEmpty()
        require(uuid.isNotBlank()) { "VMess id is required" }

        val transport = parseTransport(obj.stringValue("net"))
        val rawPath = obj.stringValue("path")?.takeIf { it.isNotEmpty() }
        val path = if (transport == TransportType.GRPC) "/" else rawPath ?: "/"
        val serviceName = if (transport == TransportType.GRPC) rawPath.orEmpty() else ""
        val security = if (obj.stringValue("tls")?.trim()?.equals("tls", ignoreCase = true) == true) {
            SecurityType.TLS
        } else {
            SecurityType.NONE
        }
        val host = obj.stringValue("host")?.trim().orEmpty()
        val headerType = obj.stringValue("type")?.trim()?.takeIf { it.isNotEmpty() } ?: "none"
        val remark = obj.stringValue("ps")?.takeIf { it.isNotBlank() }
            ?: fragmentRemark
            ?: "$address:$port"
        val vmessSecurity = obj.stringValue("scy")?.trim()?.takeIf { it.isNotEmpty() } ?: "auto"
        val sni = obj.stringValue("sni")?.trim().orEmpty()
        val fingerprint = obj.stringValue("fp")?.trim().orEmpty()
        val alpn = parseAlpn(obj["alpn"])

        val config = NodeConfig(
            protocol = Protocol.VMESS,
            remark = remark,
            address = address,
            port = port,
            uuid = uuid,
            vmessSecurity = vmessSecurity,
            transport = transport,
            security = security,
            sni = sni,
            fingerprint = fingerprint,
            alpn = alpn,
            host = host,
            path = path,
            headerType = headerType,
            serviceName = serviceName,
        )
        config.validate().getOrThrow()
        return config
    }

    private fun parseUrlNode(uri: String): NodeConfig {
        val link = UriParseSupport.parseLink(uri, VMESS_PREFIX)
        val uuid = UriParseSupport.decode(link.userInfo)
        require(uuid.isNotBlank()) { "VMess uuid must not be blank" }

        val query = LinkedHashMap(link.query)
        if (!query.containsKey("type") && query.containsKey("net")) {
            query["type"] = query.getValue("net")
        }
        if (!query.containsKey("security") && query.containsKey("tls")) {
            val tls = UriParseSupport.decode(query.getValue("tls")).trim().lowercase()
            query["security"] = if (tls == "tls") "tls" else "none"
        }
        val stream = UriParseSupport.parseStreamParams(query, SecurityType.NONE)
        val vmessSecurity = UriParseSupport.queryValue(link.query, "scy")
            ?.trim()
            ?.takeIf { it.isNotEmpty() } ?: "auto"

        val config = NodeConfig(
            protocol = Protocol.VMESS,
            remark = link.remark,
            address = link.address,
            port = link.port,
            uuid = uuid,
            vmessSecurity = vmessSecurity,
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
        return config
    }

    private fun parseTransport(raw: String?): TransportType =
        when (raw?.trim()?.lowercase().orEmpty()) {
            "", "tcp", "raw" -> TransportType.RAW
            "ws", "websocket" -> TransportType.WS
            "grpc" -> TransportType.GRPC
            "xhttp", "splithttp" -> TransportType.XHTTP
            else -> throw IllegalArgumentException("Unsupported VMess transport: $raw")
        }

    private fun parseAlpn(element: JsonElement?): List<String> {
        if (element == null || element is JsonNull) return emptyList()
        return when (element) {
            is JsonArray -> element.mapNotNull { item ->
                if (item is JsonPrimitive && item !is JsonNull) {
                    item.content.trim().takeIf { it.isNotEmpty() }
                } else {
                    null
                }
            }
            is JsonPrimitive -> element.content
                .split(',')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
            else -> emptyList()
        }
    }

    private fun JsonObject.stringValue(key: String): String? {
        val element = this[key] ?: return null
        if (element is JsonNull) return null
        val primitive = element as? JsonPrimitive ?: return null
        return primitive.content
    }

    private companion object {
        const val VMESS_PREFIX = "vmess://"
    }
}
