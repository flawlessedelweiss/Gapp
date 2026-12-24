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
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import java.net.URLEncoder

internal class XrayConfigSubscriptionParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parse(rawPayload: String): List<ParsedShareNode> {
        val root = runCatching { json.parseToJsonElement(rawPayload) }.getOrNull() ?: return emptyList()
        return profileObjects(root).flatMap(::parseProfile)
    }

    private fun profileObjects(element: JsonElement): List<JsonObject> = when (element) {
        is JsonArray -> element.mapNotNull { it as? JsonObject }
        is JsonObject -> {
            if (element.array("outbounds") != null) {
                listOf(element)
            } else {
                val wrapped = listOf("configs", "profiles", "nodes", "data")
                    .firstNotNullOfOrNull { key -> element[key] }
                when (wrapped) {
                    is JsonArray -> wrapped.mapNotNull { it as? JsonObject }
                    is JsonObject -> profileObjects(wrapped)
                    else -> emptyList()
                }
            }
        }
        else -> emptyList()
    }

    private fun parseProfile(profile: JsonObject): List<ParsedShareNode> {
        val outbounds = profile.array("outbounds")
            ?.mapNotNull { it as? JsonObject }
            ?: return emptyList()
        val supported = outbounds.filter { outbound ->
            outbound.string("protocol")?.lowercase() in SUPPORTED_PROTOCOLS
        }
        val profileName = profile.string("remarks")?.trim().orEmpty()

        return supported.flatMap { outbound ->
            val nodes = parseOutbound(outbound)
            val tag = outbound.string("tag")?.trim().orEmpty()
            nodes.mapIndexed { index, node ->
                val endpoint = "${node.address}:${node.port}"
                val suffix = buildList {
                    if (supported.size > 1 && tag.isNotEmpty()) add(tag)
                    if (nodes.size > 1) add(endpoint)
                }.joinToString(" · ")
                val remark = when {
                    profileName.isBlank() && suffix.isBlank() -> endpoint
                    profileName.isBlank() -> suffix
                    suffix.isBlank() -> profileName
                    else -> "$profileName ($suffix)"
                }
                val namedNode = node.copy(
                    remark = if (nodes.size > 1 && suffix.isBlank()) "$remark ${index + 1}" else remark,
                )
                ParsedShareNode(
                    rawUri = XrayShareUriBuilder.build(namedNode),
                    config = namedNode,
                )
            }
        }
    }

    private fun parseOutbound(outbound: JsonObject): List<NodeConfig> = runCatching {
        val protocol = when (outbound.string("protocol")?.lowercase()) {
            "vless" -> Protocol.VLESS
            "vmess" -> Protocol.VMESS
            "trojan" -> Protocol.TROJAN
            "shadowsocks" -> Protocol.SHADOWSOCKS
            else -> return emptyList()
        }
        val settings = outbound.objectValue("settings") ?: return emptyList()
        val stream = parseStream(outbound.objectValue("streamSettings") ?: JsonObject(emptyMap()))
            ?: return emptyList()

        when (protocol) {
            Protocol.VLESS, Protocol.VMESS -> settings.array("vnext")
                .orEmpty()
                .mapNotNull { it as? JsonObject }
                .flatMap { server ->
                    val address = server.string("address")?.trim().orEmpty()
                    val port = server.int("port") ?: return@flatMap emptyList()
                    if (address.isBlank()) return@flatMap emptyList()
                    server.array("users")
                        .orEmpty()
                        .mapNotNull { it as? JsonObject }
                        .mapNotNull { user ->
                            val id = user.string("id")?.trim().orEmpty()
                            if (id.isBlank()) return@mapNotNull null
                            val config = NodeConfig(
                                protocol = protocol,
                                remark = "",
                                address = address,
                                port = port,
                                uuid = id,
                                flow = if (protocol == Protocol.VLESS) user.string("flow").orEmpty() else "",
                                vlessEncryption = user.string("encryption")?.ifBlank { "none" } ?: "none",
                                vmessSecurity = user.string("security")?.ifBlank { "auto" } ?: "auto",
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
                            config.takeIf { it.validationError() == null }
                        }
                }

            Protocol.TROJAN, Protocol.SHADOWSOCKS -> settings.array("servers")
                .orEmpty()
                .mapNotNull { it as? JsonObject }
                .mapNotNull { server ->
                    val address = server.string("address")?.trim().orEmpty()
                    val port = server.int("port") ?: return@mapNotNull null
                    val secret = server.string("password").orEmpty()
                    if (address.isBlank() || secret.isBlank()) return@mapNotNull null
                    if (protocol == Protocol.SHADOWSOCKS &&
                        (stream.transport != TransportType.RAW || stream.security != SecurityType.NONE ||
                            server.string("method").isNullOrBlank())
                    ) {
                        return@mapNotNull null
                    }
                    val config = NodeConfig(
                        protocol = protocol,
                        remark = "",
                        address = address,
                        port = port,
                        password = secret,
                        method = if (protocol == Protocol.SHADOWSOCKS) {
                            server.string("method").orEmpty()
                        } else {
                            ""
                        },
                        transport = stream.transport,
                        security = stream.security,
                        sni = stream.sni,
                        fingerprint = stream.fingerprint,
                        alpn = stream.alpn,
                        pinnedPeerCertSha256 = stream.pinnedPeerCertSha256,
                        verifyPeerCertByName = stream.verifyPeerCertByName,
                        host = stream.host,
                        path = stream.path,
                        headerType = stream.headerType,
                        serviceName = stream.serviceName,
                        grpcMultiMode = stream.grpcMultiMode,
                        grpcAuthority = stream.grpcAuthority,
                        xhttpMode = stream.xhttpMode,
                        xhttpExtraJson = stream.xhttpExtraJson,
                    )
                    config.takeIf { it.validationError() == null }
                }
        }
    }.getOrDefault(emptyList())

    private fun parseStream(stream: JsonObject): ParsedStream? {
        val transport = when (stream.string("network")?.lowercase().orEmpty()) {
            "", "tcp", "raw" -> TransportType.RAW
            "ws", "websocket" -> TransportType.WS
            "grpc" -> TransportType.GRPC
            "xhttp", "splithttp" -> TransportType.XHTTP
            else -> return null
        }
        val securityObject: JsonObject
        val security = when (stream.string("security")?.lowercase().orEmpty()) {
            "", "none" -> {
                securityObject = JsonObject(emptyMap())
                SecurityType.NONE
            }
            "tls" -> {
                securityObject = stream.objectValue("tlsSettings") ?: JsonObject(emptyMap())
                SecurityType.TLS
            }
            "reality" -> {
                securityObject = stream.objectValue("realitySettings") ?: JsonObject(emptyMap())
                SecurityType.REALITY
            }
            else -> return null
        }
        val networkObject = when (transport) {
            TransportType.RAW -> stream.objectValue("tcpSettings")
            TransportType.WS -> stream.objectValue("wsSettings")
            TransportType.GRPC -> stream.objectValue("grpcSettings")
            TransportType.XHTTP -> stream.objectValue("xhttpSettings")
        } ?: JsonObject(emptyMap())
        val headers = networkObject.objectValue("headers")
        val extra = networkObject.objectValue("extra")?.toString().orEmpty()
        val alpn = when (val value = securityObject["alpn"]) {
            is JsonArray -> value.mapNotNull { item -> item.stringOrNull()?.trim()?.takeIf(String::isNotEmpty) }
            is JsonPrimitive -> value.contentOrNull.orEmpty().split(',').map(String::trim).filter(String::isNotEmpty)
            else -> emptyList()
        }
        val headerType = networkObject.objectValue("header")?.string("type")
            ?.takeIf { transport == TransportType.RAW }
            ?: "none"

        return ParsedStream(
            transport = transport,
            security = security,
            sni = securityObject.string("serverName").orEmpty(),
            fingerprint = securityObject.string("fingerprint").orEmpty(),
            alpn = alpn,
            pinnedPeerCertSha256 = securityObject.string("pinnedPeerCertSha256").orEmpty(),
            verifyPeerCertByName = securityObject.string("verifyPeerCertByName").orEmpty(),
            publicKey = securityObject.string("publicKey").orEmpty(),
            shortId = securityObject.string("shortId").orEmpty(),
            spiderX = securityObject.string("spiderX")?.ifBlank { "/" } ?: "/",
            mldsa65Verify = securityObject.string("mldsa65Verify").orEmpty(),
            host = networkObject.string("host")
                ?: headers?.string("Host")
                ?: "",
            path = networkObject.string("path")?.ifBlank { "/" } ?: "/",
            headerType = headerType,
            serviceName = networkObject.string("serviceName").orEmpty(),
            grpcMultiMode = networkObject.boolean("multiMode") ||
                networkObject.string("mode")?.equals("multi", ignoreCase = true) == true,
            grpcAuthority = networkObject.string("authority").orEmpty(),
            xhttpMode = networkObject.string("mode")?.ifBlank { "auto" } ?: "auto",
            xhttpExtraJson = extra,
        )
    }

    private data class ParsedStream(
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

    private fun JsonObject.array(key: String): JsonArray? = this[key] as? JsonArray

    private fun JsonObject.objectValue(key: String): JsonObject? = this[key] as? JsonObject

    private fun JsonObject.string(key: String): String? = this[key].stringOrNull()

    private fun JsonObject.int(key: String): Int? {
        val value = this[key] as? JsonPrimitive ?: return null
        return value.intOrNull ?: value.contentOrNull?.toIntOrNull()
    }

    private fun JsonObject.boolean(key: String): Boolean =
        (this[key] as? JsonPrimitive)?.booleanOrNull ?: false

    private fun JsonElement?.stringOrNull(): String? = when (this) {
        null, JsonNull -> null
        is JsonPrimitive -> contentOrNull
        else -> null
    }

    companion object {
        private val SUPPORTED_PROTOCOLS = setOf("vless", "vmess", "trojan", "shadowsocks")
    }
}

private object XrayShareUriBuilder {
    fun build(node: NodeConfig): String {
        val address = if (node.address.contains(':') && !node.address.startsWith('[')) {
            "[${node.address}]"
        } else {
            node.address
        }
        val authority = when (node.protocol) {
            Protocol.VLESS, Protocol.VMESS -> "${encode(node.uuid)}@$address:${node.port}"
            Protocol.TROJAN -> "${encode(node.password)}@$address:${node.port}"
            Protocol.SHADOWSOCKS -> "${encode(node.method)}:${encode(node.password)}@$address:${node.port}"
        }
        val scheme = when (node.protocol) {
            Protocol.VLESS -> "vless://"
            Protocol.VMESS -> "vmess://"
            Protocol.TROJAN -> "trojan://"
            Protocol.SHADOWSOCKS -> "ss://"
        }
        val query = mutableListOf<Pair<String, String>>()
        if (node.protocol == Protocol.VLESS) {
            query += "encryption" to node.vlessEncryption.ifBlank { "none" }
            if (node.flow.isNotBlank()) query += "flow" to node.flow
        }
        if (node.protocol == Protocol.VMESS && node.vmessSecurity.isNotBlank()) {
            query += "scy" to node.vmessSecurity
        }
        if (node.protocol != Protocol.SHADOWSOCKS) {
            query += "type" to when (node.transport) {
                TransportType.RAW -> "tcp"
                TransportType.WS -> "ws"
                TransportType.GRPC -> "grpc"
                TransportType.XHTTP -> "xhttp"
            }
            query += "security" to when (node.security) {
                SecurityType.NONE -> "none"
                SecurityType.TLS -> "tls"
                SecurityType.REALITY -> "reality"
            }
            addIfNotBlank(query, "sni", node.sni)
            addIfNotBlank(query, "fp", node.fingerprint)
            if (node.alpn.isNotEmpty()) query += "alpn" to node.alpn.joinToString(",")
            addIfNotBlank(query, "pcs", node.pinnedPeerCertSha256)
            addIfNotBlank(query, "vcn", node.verifyPeerCertByName)
            addIfNotBlank(query, "pbk", node.publicKey)
            addIfNotBlank(query, "sid", node.shortId)
            addIfNotBlank(query, "spx", node.spiderX)
            addIfNotBlank(query, "pqv", node.mldsa65Verify)
            addIfNotBlank(query, "host", node.host)
            addIfNotBlank(query, "path", node.path.takeUnless { it == "/" }.orEmpty())
            addIfNotBlank(query, "headerType", node.headerType.takeUnless { it == "none" }.orEmpty())
            addIfNotBlank(query, "serviceName", node.serviceName)
            if (node.grpcMultiMode) query += "mode" to "multi"
            addIfNotBlank(query, "authority", node.grpcAuthority)
            if (node.transport == TransportType.XHTTP) {
                addIfNotBlank(query, "mode", node.xhttpMode.takeUnless { it == "auto" }.orEmpty())
                addIfNotBlank(query, "extra", node.xhttpExtraJson)
            }
        }
        val queryText = query.joinToString("&") { (key, value) -> "${encode(key)}=${encode(value)}" }
        val fragment = node.remark.takeIf { it.isNotBlank() }?.let { "#${encode(it)}" }.orEmpty()
        return buildString {
            append(scheme)
            append(authority)
            if (queryText.isNotEmpty()) {
                append('?')
                append(queryText)
            }
            append(fragment)
        }
    }

    private fun addIfNotBlank(query: MutableList<Pair<String, String>>, key: String, value: String) {
        if (value.isNotBlank()) query += key to value
    }

    private fun encode(value: String): String =
        URLEncoder.encode(value, Charsets.UTF_8.name()).replace("+", "%20")
}
