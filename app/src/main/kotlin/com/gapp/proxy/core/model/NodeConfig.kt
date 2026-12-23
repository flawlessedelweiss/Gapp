package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

@Serializable
data class NodeConfig(
    val protocol: Protocol,
    val remark: String,
    val address: String,
    val port: Int,
    val uuid: String = "",
    val password: String = "",
    val method: String = "",
    val flow: String = "",
    val vlessEncryption: String = "none",
    val vmessSecurity: String = "auto",
    val transport: TransportType = TransportType.RAW,
    val security: SecurityType = SecurityType.NONE,
    val sni: String = "",
    val fingerprint: String = "",
    val alpn: List<String> = emptyList(),
    val pinnedPeerCertSha256: String = "",
    val verifyPeerCertByName: String = "",
    val publicKey: String = "",
    val shortId: String = "",
    val spiderX: String = "/",
    val mldsa65Verify: String = "",
    val host: String = "",
    val path: String = "/",
    val headerType: String = "none",
    val serviceName: String = "",
    val grpcMultiMode: Boolean = false,
    val grpcAuthority: String = "",
    val xhttpMode: String = "auto",
    val xhttpExtraJson: String = "",
) {
    fun validationError(): String? {
        if (port !in 1..65535) return "Port must be in 1..65535"
        if (address.isBlank()) return "Address must not be blank"

        if (flow.isNotEmpty()) {
            if (flow != VISION_FLOW) {
                return "Unsupported flow: $flow"
            }
            if (protocol != Protocol.VLESS || transport != TransportType.RAW ||
                (security != SecurityType.TLS && security != SecurityType.REALITY)
            ) {
                return "$VISION_FLOW is only valid for VLESS over RAW with TLS or REALITY"
            }
        }

        if (security == SecurityType.REALITY) {
            if (transport != TransportType.RAW &&
                transport != TransportType.GRPC &&
                transport != TransportType.XHTTP
            ) {
                return "REALITY only supports RAW, GRPC, or XHTTP transports"
            }
            if (fingerprint.isBlank()) return "REALITY requires a non-blank fingerprint"
            if (!spiderX.startsWith("/")) return "REALITY spiderX must start with '/'"
            if (publicKey.isBlank()) return "REALITY requires a non-blank publicKey"
            if (shortId.length > 16) return "REALITY shortId must be at most 16 hex characters"
            if (shortId.length % 2 != 0) return "REALITY shortId must have even length"
            if (!shortId.all { it.isHexDigit() }) return "REALITY shortId must be hexadecimal"
        }

        if (xhttpExtraJson.isNotBlank()) {
            val parsed = runCatching { Json.parseToJsonElement(xhttpExtraJson) }.getOrNull()
            if (parsed !is JsonObject) return "xhttpExtraJson must be a valid JSON object"
        }

        return null
    }

    fun validate(): Result<Unit> {
        val error = validationError()
        return if (error == null) {
            Result.success(Unit)
        } else {
            Result.failure(IllegalArgumentException(error))
        }
    }

    val isValid: Boolean
        get() = validationError() == null

    private fun Char.isHexDigit(): Boolean =
        this in '0'..'9' || this in 'a'..'f' || this in 'A'..'F'

    companion object {
        const val VISION_FLOW = "xtls-rprx-vision"
    }
}
