package com.gapp.proxy.ui.home

import com.gapp.proxy.data.local.db.NodeEntity
import java.util.Locale

internal data class NodeRegionGroup(
    val key: String,
    val region: String,
    val subscriptionId: Long?,
    val nodes: List<NodeEntity>,
)

internal fun groupNodesByRegion(nodes: List<NodeEntity>): List<NodeRegionGroup> {
    val grouped = LinkedHashMap<Pair<Long?, String>, MutableList<NodeEntity>>()
    val labels = HashMap<Pair<Long?, String>, String>()

    nodes.forEach { node ->
        val identity = regionIdentity(node.remark)
        val groupKey = node.subscriptionId to identity.key
        grouped.getOrPut(groupKey) { mutableListOf() } += node
        labels.putIfAbsent(groupKey, identity.label)
    }

    return grouped.map { (groupKey, groupedNodes) ->
        val (subscriptionId, normalizedKey) = groupKey
        NodeRegionGroup(
            key = "${subscriptionId ?: "local"}:$normalizedKey",
            region = labels.getValue(groupKey),
            subscriptionId = subscriptionId,
            nodes = groupedNodes,
        )
    }
}

internal fun fastestNode(nodes: List<NodeEntity>): NodeEntity? =
    nodes.filter { (it.latencyMs ?: -1) > 0 }.minByOrNull { it.latencyMs!! }
        ?: nodes.firstOrNull { it.latencyMs == null }
        ?: nodes.firstOrNull()

private data class RegionIdentity(val key: String, val label: String)

private fun regionIdentity(remark: String): RegionIdentity {
    val original = remark.trim().ifBlank { "Other" }
    val flag = firstCountryFlag(original)
    if (flag != null) {
        val countryName = countryNameAfterFlag(original, flag)
        return RegionIdentity(
            key = "flag:$flag",
            label = if (countryName.isNullOrBlank()) flag else "$flag $countryName",
        )
    }

    var label = original
    while (true) {
        val withoutNumber = NUMBERED_REGION_SUFFIX.replaceFirst(label, "")
            .trimEnd { it in REGION_SEPARATORS }
        if (withoutNumber.isBlank() || withoutNumber == label) break
        label = withoutNumber
    }

    val normalizedLabel = label.lowercase(Locale.ROOT).replace(WHITESPACE, " ")
    return RegionIdentity(key = "name:$normalizedLabel", label = label)
}

private fun firstCountryFlag(value: String): String? {
    val codePoints = value.codePoints().toArray()
    val first = codePoints.indexOfFirst { it in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END }
    if (first < 0 || first + 1 >= codePoints.size) return null
    val second = codePoints[first + 1]
    if (second !in REGIONAL_INDICATOR_START..REGIONAL_INDICATOR_END) return null
    return String(codePoints, first, 2)
}

private fun countryNameAfterFlag(value: String, flag: String): String? {
    val remainder = value.substringAfter(flag)
    val words = REGION_WORD.findAll(remainder).map { it.value }.toList()
    val name = mutableListOf<String>()
    for (word in words) {
        val normalized = word.lowercase(Locale.ROOT)
        when {
            normalized.matches(Regex("x\\d+")) || normalized in IGNORED_REGION_WORDS -> continue
            normalized in REGION_METADATA_WORDS -> break
            else -> name += word
        }
    }
    return name.takeIf { it.isNotEmpty() }?.joinToString(" ")
}

private val NUMBERED_REGION_SUFFIX = Regex(
    """(?:[\s._#\-–—/]+(?:node|server|srv|нода|сервер)?[\s._#\-–—/]*\d+|[\[(]\s*\d+\s*[\])])\s*$""",
    RegexOption.IGNORE_CASE,
)
private val REGION_WORD = Regex("[\\p{L}][\\p{L}\\p{M}\\d'’.-]*")
private val IGNORED_REGION_WORDS = setOf("x", "x10", "x20", "x30", "x50", "x100")
private val REGION_METADATA_WORDS = setOf(
    "ai", "tcp", "udp", "ws", "grpc", "xhttp", "http", "tls", "reality", "raw",
    "vless", "vmess", "trojan", "shadowsocks", "ss", "socks", "hysteria", "tuic",
    "premium", "basic", "standard", "direct", "proxy", "auto", "авто",
)
private val REGION_SEPARATORS = charArrayOf(' ', '.', '_', '#', '-', '–', '—', '/', '|', '·', ',', ':', ';')
private val WHITESPACE = Regex("\\s+")
private const val REGIONAL_INDICATOR_START = 0x1F1E6
private const val REGIONAL_INDICATOR_END = 0x1F1FF
