package com.gapp.proxy.core.xray

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import libXray.DialerController
import libXray.LibXray
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class BatchPingItem(
    val nodeId: Long,
    val xrayJson: String,
    val outboundTag: String = "proxy",
)

data class BatchPingResult(
    val nodeId: Long,
    val latencyMs: Int,
)

interface XrayNativeBridge {
    fun ensureControllersRegistered()
    fun attachProtector(protector: ((Int) -> Boolean)?)
    suspend fun startCore(xrayJson: String, directDnsIp: String): Result<Unit>
    suspend fun stopCore(): Result<Unit>
    suspend fun testConfig(xrayJson: String): Result<Unit>
    suspend fun resetConnections(keepLocalAddrs: List<String> = emptyList()): Result<Int>
    suspend fun pingBatch(items: List<BatchPingItem>, url: String, timeoutSec: Int = 5): Result<List<BatchPingResult>>

    suspend fun pingBatchWithProgress(
        items: List<BatchPingItem>,
        url: String,
        timeoutSec: Int,
        onBatchResults: suspend (List<BatchPingResult>) -> Unit,
    ): Result<List<BatchPingResult>> {
        val result = pingBatch(items, url, timeoutSec)
        result.getOrNull()?.let { onBatchResults(it) }
        return result
    }

    fun isRunning(): Boolean
    fun coreVersion(): String
}

class DelegatingDialerController : DialerController {
    private val protectorRef = AtomicReference<((Int) -> Boolean)?>(null)

    fun attachProtector(protector: ((Int) -> Boolean)?) {
        protectorRef.set(protector)
    }

    override fun protectFd(fd: Long): Boolean {
        if (fd < 0L || fd > Int.MAX_VALUE.toLong()) return false
        val protector = protectorRef.get() ?: return false
        return try {
            protector(fd.toInt())
        } catch (_: Throwable) {
            false
        }
    }
}

@Serializable
internal data class ApiV3Response(
    val success: Boolean = false,
    val data: JsonElement? = null,
    val error: String = "",
)

internal object XrayApiV3 {
    val json: Json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun buildRequest(method: String, payload: JsonObject = JsonObject(emptyMap())): String =
        buildJsonObject {
            put("apiVersion", 3)
            put("method", method)
            put("payload", payload)
        }.toString()

    fun parseResponse(raw: String): ApiV3Response =
        try {
            json.decodeFromString(ApiV3Response.serializer(), raw)
        } catch (t: Throwable) {
            ApiV3Response(
                success = false,
                data = null,
                error = "Malformed native response: ${t.message ?: raw.take(200)}",
            )
        }
}

class LibXrayBridgeImpl(
    private val dialerController: DelegatingDialerController,
) : XrayNativeBridge {

    override fun ensureControllersRegistered() {
        if (controllersRegistered.compareAndSet(false, true)) {
            try {
                LibXray.registerDialerController(dialerController)
                LibXray.registerListenerController(dialerController)
            } catch (t: Throwable) {
                controllersRegistered.set(false)
                throw t
            }
        }
    }

    override fun attachProtector(protector: ((Int) -> Boolean)?) {
        dialerController.attachProtector(protector)
    }

    override suspend fun startCore(xrayJson: String, directDnsIp: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                ensureControllersRegistered()
                LibXray.setDNS(dialerController, "${directDnsIp.trim()}:53")
                val response = invoke(
                    "runXray",
                    buildJsonObject { put("xrayJson", xrayJson) },
                )
                if (!response.success) {
                    runCatching { LibXray.resetDNS() }
                    throw IllegalStateException(response.error.ifBlank { "runXray failed" })
                }
            }
        }

    override suspend fun stopCore(): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val response = invoke("stopXray", JsonObject(emptyMap()))
            if (response.success) {
                Result.success(Unit)
            } else {
                Result.failure(IllegalStateException(response.error.ifBlank { "stopXray failed" }))
            }
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            runCatching { LibXray.resetDNS() }
        }
    }

    override suspend fun testConfig(xrayJson: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val response = invoke(
                "testXray",
                buildJsonObject { put("xrayJson", xrayJson) },
            )
            if (!response.success) {
                throw IllegalStateException(response.error.ifBlank { "testXray failed" })
            }
        }
    }

    override suspend fun resetConnections(keepLocalAddrs: List<String>): Result<Int> =
        withContext(Dispatchers.IO) {
            runCatching {
                val payload = buildJsonObject {
                    putJsonArray("keepLocalAddrs") {
                        keepLocalAddrs.forEach { add(it) }
                    }
                }
                val response = invoke("resetConnections", payload)
                if (!response.success) {
                    throw IllegalStateException(response.error.ifBlank { "resetConnections failed" })
                }
                parseResetCount(response.data)
            }
        }

    override suspend fun pingBatch(
        items: List<BatchPingItem>,
        url: String,
        timeoutSec: Int,
    ): Result<List<BatchPingResult>> =
        pingBatchWithProgress(items, url, timeoutSec) { }

    override suspend fun pingBatchWithProgress(
        items: List<BatchPingItem>,
        url: String,
        timeoutSec: Int,
        onBatchResults: suspend (List<BatchPingResult>) -> Unit,
    ): Result<List<BatchPingResult>> = withContext(Dispatchers.IO) {
        if (items.isEmpty()) return@withContext Result.success(emptyList())
        runCatching {
            val allResults = ArrayList<BatchPingResult>(items.size)
            items.chunked(MAX_PING_BATCH_ITEMS).forEach { batch ->
                val payload = buildJsonObject {
                    putJsonArray("configs") {
                        batch.forEach { item ->
                            addJsonObject {
                                put("xrayJson", item.xrayJson)
                                put("outboundTag", item.outboundTag)
                            }
                        }
                    }
                    put("timeout", timeoutSec)
                    put("url", url)
                    // Measure a request on the established connection, excluding the
                    // proxy and TLS handshakes that can inflate cold pings to 1000ms+.
                    put("warm", true)
                }
                val response = invoke("pingBatch", payload)
                if (!response.success) {
                    throw IllegalStateException(response.error.ifBlank { "pingBatch failed" })
                }
                val batchResults = parsePingResults(response.data, batch)
                allResults += batchResults
                onBatchResults(batchResults)
            }
            allResults
        }
    }

    override fun isRunning(): Boolean = runCatching {
        val response = invoke("getXrayState", JsonObject(emptyMap()))
        response.success && parseRunningState(response.data)
    }.getOrDefault(false)

    override fun coreVersion(): String = runCatching {
        val response = invoke("xrayVersion", JsonObject(emptyMap()))
        if (response.success) parseVersion(response.data) else ""
    }.getOrDefault("")

    private fun invoke(method: String, payload: JsonObject): ApiV3Response =
        XrayApiV3.parseResponse(LibXray.invoke(XrayApiV3.buildRequest(method, payload)))

    companion object {
        private const val MAX_PING_BATCH_ITEMS = 5
        private val controllersRegistered = AtomicBoolean(false)
    }
}

internal fun parsePingResults(data: JsonElement?, items: List<BatchPingItem>): List<BatchPingResult> {
    val array = when (data) {
        is JsonArray -> data
        is JsonObject -> (data["results"] ?: data["data"] ?: data["items"] ?: data["pings"]) as? JsonArray
        else -> null
    }
    if (array == null) return items.map { BatchPingResult(it.nodeId, -1) }
    return items.mapIndexed { index, item ->
        BatchPingResult(item.nodeId, extractLatencyMs(array.getOrNull(index)))
    }
}

internal fun parseResetCount(data: JsonElement?): Int {
    parseNumber(data)?.let { return if (it < 0) 0 else it }
    if (data is JsonObject) {
        val keys = listOf("count", "resetConnections", "reset", "closed", "affected", "connections", "results")
        for (key in keys) {
            val parsed = parseNumber(data[key]) ?: continue
            return if (parsed < 0) 0 else parsed
        }
    }
    return 0
}

internal fun parseRunningState(data: JsonElement?): Boolean {
    val primitive = data as? JsonPrimitive
    if (primitive != null && primitive !is JsonNull) {
        primitive.booleanOrNull?.let { return it }
        val content = primitive.contentOrNull?.trim()?.lowercase() ?: return false
        return content in RUNNING_STATES
    }
    if (data is JsonObject) {
        for (key in listOf("running", "isRunning", "active", "started", "enabled")) {
            val value = data[key] as? JsonPrimitive ?: continue
            if (value is JsonNull) continue
            value.booleanOrNull?.let { return it }
            val content = value.contentOrNull?.trim()?.lowercase()
            if (content != null) return content in RUNNING_STATES
        }
        val state = (data["state"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase()
        if (state != null) return state in RUNNING_STATES
    }
    return false
}

internal fun parseVersion(data: JsonElement?): String {
    val primitive = data as? JsonPrimitive
    if (primitive != null && primitive !is JsonNull) {
        return primitive.contentOrNull.orEmpty()
    }
    if (data is JsonObject) {
        for (key in listOf("version", "xrayVersion", "coreVersion")) {
            val value = data[key] as? JsonPrimitive ?: continue
            if (value is JsonNull) continue
            val content = value.contentOrNull
            if (!content.isNullOrBlank()) return content
        }
    }
    return ""
}

private fun extractLatencyMs(element: JsonElement?): Int {
    parseNumber(element)?.let { return if (it < 0) -1 else it }
    if (element is JsonObject) {
        val keys = listOf("latencyMs", "latency", "delay", "delayMs", "rtt", "ping", "time", "duration")
        for (key in keys) {
            val parsed = parseNumber(element[key]) ?: continue
            return if (parsed < 0) -1 else parsed
        }
        val nested = element["result"]
        if (nested != null) return extractLatencyMs(nested)
    }
    return -1
}

private fun parseNumber(element: JsonElement?): Int? {
    val primitive = element as? JsonPrimitive ?: return null
    if (primitive is JsonNull) return null
    if (primitive.booleanOrNull != null) return null
    primitive.intOrNull?.let { return it }
    primitive.longOrNull?.let { return clampToInt(it) }
    primitive.doubleOrNull?.let { return clampToInt(it.toLong()) }
    val content = primitive.contentOrNull ?: return null
    val match = NUMBER_PATTERN.find(content) ?: return null
    return match.value.toIntOrNull() ?: match.value.toLongOrNull()?.let { clampToInt(it) }
}

private fun clampToInt(value: Long): Int = when {
    value > Int.MAX_VALUE.toLong() -> Int.MAX_VALUE
    value < Int.MIN_VALUE.toLong() -> Int.MIN_VALUE
    else -> value.toInt()
}

private val NUMBER_PATTERN = Regex("-?\\d+")
private val RUNNING_STATES = setOf("true", "running", "started", "active", "up", "1")
