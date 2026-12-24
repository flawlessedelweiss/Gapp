package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.NodeConfig
import java.io.ByteArrayOutputStream

data class ParsedShareNode(val rawUri: String, val config: NodeConfig)

interface UriParser {
    fun parseSingle(uri: String): Result<ParsedShareNode>
    fun parseBatchOrSubscription(rawPayload: String): List<ParsedShareNode>
}

internal object ShareBase64 {
    private val reverse = IntArray(128) { -1 }.also { table ->
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
        for (i in alphabet.indices) table[alphabet[i].code] = i
    }

    fun decode(text: String): ByteArray? {
        val normalized = StringBuilder(text.length)
        for (ch in text) {
            if (ch.isWhitespace()) continue
            normalized.append(
                when (ch) {
                    '-' -> '+'
                    '_' -> '/'
                    else -> ch
                },
            )
        }
        var dataLen = normalized.length
        while (dataLen > 0 && normalized[dataLen - 1] == '=') dataLen--
        if (dataLen % 4 == 1) return null
        val output = ByteArrayOutputStream()
        var i = 0
        while (i < dataLen) {
            val c0 = value(normalized[i])
            val c1 = if (i + 1 < dataLen) value(normalized[i + 1]) else -1
            val c2 = if (i + 2 < dataLen) value(normalized[i + 2]) else -1
            val c3 = if (i + 3 < dataLen) value(normalized[i + 3]) else -1
            if (c0 < 0 || c1 < 0) return null
            if (i + 2 < dataLen && c2 < 0) return null
            if (i + 3 < dataLen && c3 < 0) return null
            val triple = (c0 shl 18) or (c1 shl 12) or
                ((if (c2 >= 0) c2 else 0) shl 6) or (if (c3 >= 0) c3 else 0)
            output.write((triple shr 16) and 0xFF)
            if (i + 2 < dataLen) output.write((triple shr 8) and 0xFF)
            if (i + 3 < dataLen) output.write(triple and 0xFF)
            i += 4
        }
        return output.toByteArray()
    }

    fun decodeToString(text: String): String? = decode(text)?.toString(Charsets.UTF_8)

    private fun value(ch: Char): Int = if (ch.code < 128) reverse[ch.code] else -1
}

class ShareUriParser : UriParser {
    private val parsers: List<ProtocolUriParser> = listOf(
        VlessUriParser(),
        TrojanUriParser(),
        VmessUriParser(),
        ShadowsocksUriParser(),
    )
    private val xrayConfigParser = XrayConfigSubscriptionParser()

    override fun parseSingle(uri: String): Result<ParsedShareNode> {
        val trimmed = uri.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Share URI must not be blank"))
        }
        val parser = parsers.firstOrNull { it.canParse(trimmed) }
            ?: return Result.failure(IllegalArgumentException("Unsupported share URI scheme"))
        return parser.parse(trimmed).map { ParsedShareNode(rawUri = trimmed, config = it) }
    }

    override fun parseBatchOrSubscription(rawPayload: String): List<ParsedShareNode> {
        val payload = rawPayload.trim().removePrefix("\uFEFF")
        if (payload.isEmpty()) return emptyList()

        val direct = parseLines(payload)
        if (direct.isNotEmpty()) return direct

        val jsonNodes = xrayConfigParser.parse(payload)
        if (jsonNodes.isNotEmpty()) return jsonNodes

        val decoded = ShareBase64.decodeToString(payload) ?: return emptyList()
        val unwrapped = decoded.trim().removePrefix("\uFEFF")
        if (unwrapped.isEmpty()) return emptyList()
        val decodedJsonNodes = xrayConfigParser.parse(unwrapped)
        if (decodedJsonNodes.isNotEmpty()) return decodedJsonNodes
        return parseLines(unwrapped)
    }

    private fun parseLines(text: String): List<ParsedShareNode> =
        text.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> parseSingle(line).getOrNull() }
            .toList()
}
