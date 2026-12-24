package libXray

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

interface DialerController {
    fun protectFd(fd: Long): Boolean
}

interface ProcessFinder {
    fun findProcessByConnection(
        network: String?,
        srcIP: String?,
        srcPort: Long,
        destIP: String?,
        destPort: Long,
    ): Long
}

interface TunFlowAdmission {
    fun admit(
        network: String?,
        srcIP: String?,
        srcPort: Long,
        destIP: String?,
        destPort: Long,
    ): Boolean
}

object LibXray {
    private val json = Json { ignoreUnknownKeys = true }

    @Volatile
    private var running: Boolean = false

    @Volatile
    private var dialer: DialerController? = null

    @Volatile
    private var listener: DialerController? = null

    @Volatile
    private var dnsController: DialerController? = null

    @Volatile
    private var dnsServer: String? = null

    @Volatile
    private var processFinder: ProcessFinder? = null

    @Volatile
    private var tunFlowAdmission: TunFlowAdmission? = null

    @JvmStatic
    fun invoke(requestJSON: String): String {
        val request = runCatching { json.parseToJsonElement(requestJSON) as? JsonObject }.getOrNull()
            ?: return response(false, null, "Malformed request JSON")
        val method = (request["method"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val payload = request["payload"] as? JsonObject ?: JsonObject(emptyMap())
        return when (method) {
            "runXray" -> {
                val xrayJson = (payload["xrayJson"] as? JsonPrimitive)?.contentOrNull
                if (xrayJson.isNullOrBlank()) {
                    response(false, null, "xrayJson is required")
                } else {
                    running = true
                    response(true, buildJsonObject { put("running", true) }, "")
                }
            }

            "stopXray" -> {
                running = false
                response(true, buildJsonObject { put("running", false) }, "")
            }

            "testXray" -> {
                val xrayJson = (payload["xrayJson"] as? JsonPrimitive)?.contentOrNull
                if (xrayJson.isNullOrBlank()) {
                    response(false, null, "xrayJson is required")
                } else {
                    response(true, buildJsonObject { put("valid", true) }, "")
                }
            }

            "pingBatch" -> handlePingBatch(payload)
            "resetConnections" -> {
                val keep = payload["keepLocalAddrs"] as? JsonArray
                response(
                    true,
                    buildJsonObject {
                        put("count", 0)
                        put("kept", keep?.size ?: 0)
                    },
                    "",
                )
            }

            "getXrayState" -> response(true, buildJsonObject { put("running", running) }, "")
            "xrayVersion" -> response(true, buildJsonObject { put("version", STUB_VERSION) }, "")
            else -> response(false, null, "Unsupported method: $method")
        }
    }

    private fun handlePingBatch(payload: JsonObject): String {
        val url = (payload["url"] as? JsonPrimitive)?.contentOrNull
        if (url.isNullOrBlank()) return response(false, null, "url is required")
        val configs = payload["configs"] as? JsonArray ?: JsonArray(emptyList())
        if (configs.size > MAX_PING_BATCH_CONFIGS) {
            return response(false, null, "ping batch contains more than $MAX_PING_BATCH_CONFIGS configs")
        }
        val timeoutSec = (payload["timeout"] as? JsonPrimitive)?.intOrNull ?: 5
        val warm = (payload["warm"] as? JsonPrimitive)?.contentOrNull?.toBooleanStrictOrNull() ?: false
        val baseLatency = if (warm) 5 else timeoutSec * 5
        val results = buildJsonArray {
            configs.forEachIndexed { index, config ->
                val xrayJson = ((config as? JsonObject)?.get("xrayJson") as? JsonPrimitive)?.contentOrNull
                addJsonObject {
                    put("latencyMs", if (xrayJson.isNullOrBlank()) -1 else baseLatency + index)
                }
            }
        }
        return response(true, buildJsonObject { put("results", results) }, "")
    }

    @JvmStatic
    fun registerDialerController(controller: DialerController?) {
        dialer = controller
    }

    @JvmStatic
    fun registerListenerController(controller: DialerController?) {
        listener = controller
    }

    @JvmStatic
    fun setDNS(controller: DialerController?, server: String) {
        dnsController = controller
        dnsServer = server
    }

    @JvmStatic
    fun resetDNS() {
        dnsController = null
        dnsServer = null
    }

    @JvmStatic
    fun registerProcessFinder(finder: ProcessFinder?, sdkVersion: Long) {
        processFinder = finder
    }

    @JvmStatic
    fun setTunFlowAdmission(admission: TunFlowAdmission?) {
        tunFlowAdmission = admission
    }

    private fun response(success: Boolean, data: JsonElement?, error: String): String =
        buildJsonObject {
            put("success", success)
            put("data", data ?: JsonNull)
            put("error", error)
        }.toString()

    private const val STUB_VERSION = "libXray-stub-26.0.0"
    private const val MAX_PING_BATCH_CONFIGS = 5
}
