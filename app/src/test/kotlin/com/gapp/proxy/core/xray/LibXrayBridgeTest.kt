package com.gapp.proxy.core.xray

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LibXrayBridgeTest {

    @Test
    fun apiV3RequestSerialization_containsEnvelopeAndPayload() {
        val payload = buildJsonObject {
            put("xrayJson", "{\"log\":{}}")
        }
        val raw = XrayApiV3.buildRequest("runXray", payload)
        val obj = Json.parseToJsonElement(raw).jsonObject

        assertEquals(3, obj["apiVersion"]!!.jsonPrimitive.int)
        assertEquals("runXray", obj["method"]!!.jsonPrimitive.content)
        assertEquals("{\"log\":{}}", obj["payload"]!!.jsonObject["xrayJson"]!!.jsonPrimitive.content)
    }

    @Test
    fun apiV3ResponseParsing_successAndFailure() {
        val ok = XrayApiV3.parseResponse("""{"success":true,"data":{"running":true},"error":""}""")
        assertTrue(ok.success)
        assertTrue(parseRunningState(ok.data))
        assertEquals("", ok.error)

        val bad = XrayApiV3.parseResponse("""{"success":false,"data":null,"error":"boom"}""")
        assertFalse(bad.success)
        assertEquals("boom", bad.error)
        assertFalse(parseRunningState(bad.data))

        val malformed = XrayApiV3.parseResponse("not-json")
        assertFalse(malformed.success)
        assertTrue(malformed.error.isNotBlank())
    }

    @Test
    fun delegatingDialerController_delegatesAndFailsClosed() {
        val controller = DelegatingDialerController()

        assertFalse(controller.protectFd(7L))

        controller.attachProtector { fd -> fd == 7 }
        assertTrue(controller.protectFd(7L))
        assertFalse(controller.protectFd(8L))

        controller.attachProtector { throw IllegalStateException("protect failed") }
        assertFalse(controller.protectFd(7L))

        controller.attachProtector { true }
        assertFalse(controller.protectFd(-1L))
        assertFalse(controller.protectFd(Int.MAX_VALUE.toLong() + 1L))

        controller.attachProtector(null)
        assertFalse(controller.protectFd(7L))
    }

    @Test
    fun logRingBuffer_evictsOldestLines() {
        val buffer = LogRingBuffer(capacity = 3)
        buffer.append("one")
        buffer.append("two")
        buffer.append("three")
        assertEquals(listOf("one", "two", "three"), buffer.linesFlow.value)

        buffer.append("four")
        buffer.append("five")
        assertEquals(listOf("three", "four", "five"), buffer.linesFlow.value)

        buffer.clear()
        assertEquals(emptyList<String>(), buffer.linesFlow.value)
    }

    @Test
    fun logRingBuffer_defaultCapacityIsFiveHundred() {
        val buffer = LogRingBuffer()
        repeat(505) { buffer.append("line-$it") }
        val lines = buffer.linesFlow.value
        assertEquals(500, lines.size)
        assertEquals("line-5", lines.first())
        assertEquals("line-504", lines.last())
    }

    @Test
    fun bridgeLifecycleAndPingAgainstStub() = runBlocking {
        val controller = DelegatingDialerController()
        controller.attachProtector { true }
        val bridge = LibXrayBridgeImpl(controller)
        bridge.ensureControllersRegistered()

        assertTrue(bridge.startCore("{}", "8.8.8.8").isSuccess)
        assertTrue(bridge.isRunning())
        assertTrue(bridge.testConfig("{}").isSuccess)

        val items = (1L..12L).map { nodeId ->
            BatchPingItem(nodeId = nodeId, xrayJson = "{}")
        }
        val progressBatchSizes = mutableListOf<Int>()
        val pings = bridge.pingBatchWithProgress(
            items = items,
            url = "https://cp.cloudflare.com/generate_204",
            timeoutSec = 5,
        ) { batch ->
            progressBatchSizes += batch.size
        }.getOrThrow()
        assertEquals(items.map { it.nodeId }, pings.map { it.nodeId })
        assertEquals(listOf(5, 5, 2), progressBatchSizes)
        assertTrue(pings.all { it.latencyMs >= 0 })
        assertTrue("Warm ping should exclude the connection handshake: $pings", pings.all { it.latencyMs < 10 })

        assertEquals(0, bridge.resetConnections(listOf("10.0.0.2")).getOrThrow())
        assertTrue(bridge.coreVersion().isNotBlank())

        assertTrue(bridge.stopCore().isSuccess)
        assertFalse(bridge.isRunning())
    }
}
