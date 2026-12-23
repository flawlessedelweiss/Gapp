package com.gapp.proxy.core.parser

import com.gapp.proxy.core.model.SubscriptionHeaders

object SubscriptionHeaderParser {
    fun parse(headers: Map<String, String>): SubscriptionHeaders {
        val normalized = HashMap<String, String>(headers.size)
        headers.forEach { (key, value) ->
            val normalizedKey = key.trim().lowercase()
            if (normalizedKey.isNotEmpty()) normalized[normalizedKey] = value.trim()
        }

        var upload = 0L
        var download = 0L
        var total = 0L
        var expire: Long? = null
        normalized["subscription-userinfo"]?.let { raw ->
            raw.split(';').forEach { segment ->
                val part = segment.trim()
                if (part.isEmpty()) return@forEach
                val eq = part.indexOf('=')
                if (eq <= 0) return@forEach
                val name = part.substring(0, eq).trim().lowercase()
                val number = part.substring(eq + 1).trim().toLongOrNull() ?: return@forEach
                when (name) {
                    "upload" -> upload = number
                    "download" -> download = number
                    "total" -> total = number
                    "expire" -> expire = number
                }
            }
        }

        val title = normalized["profile-title"]
            ?.takeIf { it.isNotEmpty() }
            ?.let(::parseTitle)
        val interval = normalized["profile-update-interval"]
            ?.toIntOrNull()
            ?.coerceIn(1, 168)
            ?: 24

        return SubscriptionHeaders(
            profileTitle = title,
            uploadBytes = upload,
            downloadBytes = download,
            totalBytes = total,
            expireEpochSec = expire,
            updateIntervalHours = interval,
        )
    }

    private fun parseTitle(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isNotEmpty() && trimmed.startsWith("base64:", ignoreCase = true)) {
            val encoded = trimmed.substring("base64:".length)
            return ShareBase64.decodeToString(encoded)?.trim()?.takeIf { it.isNotEmpty() }
        }
        return trimmed.takeIf { it.isNotEmpty() }
    }
}
