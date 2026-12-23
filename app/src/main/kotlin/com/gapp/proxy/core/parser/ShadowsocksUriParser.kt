package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.SecurityType

class ShadowsocksUriParser : ProtocolUriParser {
    override fun canParse(uri: String): Boolean {
        val trimmed = uri.trim()
        return trimmed.length > SS_PREFIX.length &&
            trimmed.regionMatches(0, SS_PREFIX, 0, SS_PREFIX.length, ignoreCase = true)
    }

    override fun parse(uri: String): Result<NodeConfig> = runCatching {
        val trimmed = uri.trim()
        require(canParse(trimmed)) { "Not a Shadowsocks URI" }
        var remainder = trimmed.substring(SS_PREFIX.length)

        val hash = remainder.indexOf('#')
        val rawRemark: String?
        if (hash >= 0) {
            rawRemark = remainder.substring(hash + 1)
            remainder = remainder.substring(0, hash)
        } else {
            rawRemark = null
        }
        val queryIndex = remainder.indexOf('?')
        if (queryIndex >= 0) remainder = remainder.substring(0, queryIndex)

        val atIndex = remainder.lastIndexOf('@')
        val method: String
        val password: String
        val address: String
        val port: Int
        if (atIndex > 0) {
            val rawUserInfo = remainder.substring(0, atIndex)
            var hostPort = remainder.substring(atIndex + 1)
            if (hostPort.endsWith("/")) hostPort = hostPort.dropLast(1)
            val hostPortParts = parseHostPort(hostPort)
            address = hostPortParts.first
            port = hostPortParts.second
            val credentials = parseUserInfo(rawUserInfo)
            method = credentials.first
            password = credentials.second
        } else {
            val decoded = ShareBase64.decodeToString(remainder)
                ?: throw IllegalArgumentException("Invalid Shadowsocks Base64 payload")
            val innerAt = decoded.lastIndexOf('@')
            require(innerAt > 0) { "Invalid Shadowsocks legacy payload" }
            val userInfo = decoded.substring(0, innerAt)
            var hostPort = decoded.substring(innerAt + 1)
            if (hostPort.endsWith("/")) hostPort = hostPort.dropLast(1)
            val hostPortParts = parseHostPort(hostPort)
            address = hostPortParts.first
            port = hostPortParts.second
            val credentials = splitDecodedCredentials(userInfo)
            method = credentials.first
            password = credentials.second
        }

        require(method.isNotBlank()) { "Shadowsocks method must not be blank" }
        require(password.isNotEmpty()) { "Shadowsocks password must not be empty" }
        val remark = rawRemark
            ?.let(UriParseSupport::decode)
            ?.takeIf { it.isNotEmpty() }
            ?: "$address:$port"

        val config = NodeConfig(
            protocol = Protocol.SHADOWSOCKS,
            remark = remark,
            address = address,
            port = port,
            password = password,
            method = method,
            transport = com.gapp.proxy.core.model.TransportType.RAW,
            security = SecurityType.NONE,
        )
        config.validate().getOrThrow()
        config
    }

    private fun parseUserInfo(rawUserInfo: String): Pair<String, String> {
        if (rawUserInfo.contains(':')) {
            val idx = rawUserInfo.indexOf(':')
            val method = UriParseSupport.decode(rawUserInfo.substring(0, idx)).trim()
            val password = UriParseSupport.decode(rawUserInfo.substring(idx + 1))
            return validateCredentials(method, password)
        }

        val decodedDirect = ShareBase64.decodeToString(rawUserInfo)
        if (decodedDirect != null && decodedDirect.contains(':')) {
            return splitDecodedCredentials(decodedDirect)
        }

        val urlDecoded = UriParseSupport.decode(rawUserInfo)
        if (urlDecoded != rawUserInfo) {
            if (urlDecoded.contains(':')) {
                val idx = urlDecoded.indexOf(':')
                return validateCredentials(
                    urlDecoded.substring(0, idx).trim(),
                    urlDecoded.substring(idx + 1),
                )
            }
            val decodedAfterUrl = ShareBase64.decodeToString(urlDecoded)
            if (decodedAfterUrl != null && decodedAfterUrl.contains(':')) {
                return splitDecodedCredentials(decodedAfterUrl)
            }
        }
        throw IllegalArgumentException("Invalid Shadowsocks userinfo")
    }

    private fun splitDecodedCredentials(decoded: String): Pair<String, String> {
        val idx = decoded.indexOf(':')
        require(idx > 0) { "Invalid Shadowsocks credentials" }
        return validateCredentials(decoded.substring(0, idx).trim(), decoded.substring(idx + 1))
    }

    private fun validateCredentials(method: String, password: String): Pair<String, String> {
        require(method.isNotBlank()) { "Shadowsocks method must not be blank" }
        require(password.isNotEmpty()) { "Shadowsocks password must not be empty" }
        return method to password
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

    private companion object {
        const val SS_PREFIX = "ss://"
    }
}
