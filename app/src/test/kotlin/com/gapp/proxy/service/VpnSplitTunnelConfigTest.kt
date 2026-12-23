package com.gapp.proxy.service

import com.gapp.proxy.core.model.SplitTunnelMode
import com.gapp.proxy.core.model.TrafficSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnSplitTunnelConfigTest {

    @Test
    fun allMode_excludesSelfAndNeverMixesAllowedAndDisallowed() {
        val applier = RecordingApplier()

        VpnSplitTunnelConfig.apply(
            applier = applier,
            mode = SplitTunnelMode.ALL,
            packages = linkedSetOf("com.app.one", SELF_PACKAGE),
            selfPackageName = SELF_PACKAGE,
        )

        assertEquals(listOf(SELF_PACKAGE), applier.disallowed)
        assertTrue(applier.allowed.isEmpty())
        assertNoMixing(applier)
    }

    @Test
    fun denylistMode_excludesSelfAndListedPackages() {
        val applier = RecordingApplier()

        VpnSplitTunnelConfig.apply(
            applier = applier,
            mode = SplitTunnelMode.DENYLIST,
            packages = linkedSetOf(
                "com.app.one",
                SELF_PACKAGE,
                "com.app.two",
                "",
                " com.app.one ",
            ),
            selfPackageName = SELF_PACKAGE,
        )

        assertEquals(listOf(SELF_PACKAGE, "com.app.one", "com.app.two"), applier.disallowed)
        assertTrue(applier.allowed.isEmpty())
        assertNoMixing(applier)
    }

    @Test
    fun allowlistMode_allowsListedPackagesAndOmitsSelf() {
        val applier = RecordingApplier()

        VpnSplitTunnelConfig.apply(
            applier = applier,
            mode = SplitTunnelMode.ALLOWLIST,
            packages = linkedSetOf(
                "com.app.one",
                SELF_PACKAGE,
                "com.app.two",
                "com.app.one",
                "",
            ),
            selfPackageName = SELF_PACKAGE,
        )

        assertEquals(listOf("com.app.one", "com.app.two"), applier.allowed)
        assertTrue(applier.disallowed.isEmpty())
        assertNoMixing(applier)
    }

    @Test
    fun allowlistMode_withOnlySelfAppliesNothing() {
        val applier = RecordingApplier()

        VpnSplitTunnelConfig.apply(
            applier = applier,
            mode = SplitTunnelMode.ALLOWLIST,
            packages = setOf(SELF_PACKAGE),
            selfPackageName = SELF_PACKAGE,
        )

        assertTrue(applier.allowed.isEmpty())
        assertTrue(applier.disallowed.isEmpty())
        assertNoMixing(applier)
    }

    @Test
    fun metricsParser_parsesNestedProxyCounters() {
        val counters = XrayMetricsParser.parseProxyTraffic(
            """{"stats":{"outbound":{"proxy":{"uplink":1500,"downlink":2500}}}}""",
        )

        assertEquals(ProxyTrafficCounters(1500L, 2500L), counters)
    }

    @Test
    fun metricsParser_parsesNumericStringCounters() {
        val counters = XrayMetricsParser.parseProxyTraffic(
            """{"stats":{"outbound":{"proxy":{"uplink":"1200","downlink":"3400"}}}}""",
        )

        assertEquals(ProxyTrafficCounters(1200L, 3400L), counters)
    }

    @Test
    fun metricsParser_computesByteDeltasAndTotals() {
        val previousSnapshot = TrafficSnapshot(
            uplinkBps = 111L,
            downlinkBps = 222L,
            totalUplinkBytes = 1000L,
            totalDownlinkBytes = 2000L,
        )

        val snapshot = XrayMetricsParser.computeSnapshot(
            current = ProxyTrafficCounters(uplinkBytes = 1500L, downlinkBytes = 2500L),
            previous = ProxyTrafficCounters(uplinkBytes = 1000L, downlinkBytes = 2000L),
            previousSnapshot = previousSnapshot,
            elapsedMs = 1000L,
        )

        assertEquals(500L, snapshot.uplinkBps)
        assertEquals(500L, snapshot.downlinkBps)
        assertEquals(1500L, snapshot.totalUplinkBytes)
        assertEquals(2500L, snapshot.totalDownlinkBytes)
    }

    @Test
    fun metricsParser_computesFirstPollFromZeroAndRespectsElapsed() {
        val snapshot = XrayMetricsParser.computeSnapshot(
            current = ProxyTrafficCounters(uplinkBytes = 1500L, downlinkBytes = 3000L),
            previous = null,
            previousSnapshot = TrafficSnapshot(),
            elapsedMs = 500L,
        )

        assertEquals(3000L, snapshot.uplinkBps)
        assertEquals(6000L, snapshot.downlinkBps)
        assertEquals(1500L, snapshot.totalUplinkBytes)
        assertEquals(3000L, snapshot.totalDownlinkBytes)
    }

    @Test
    fun metricsParser_treatsLowerCountersAsCounterReset() {
        val snapshot = XrayMetricsParser.computeSnapshot(
            current = ProxyTrafficCounters(uplinkBytes = 100L, downlinkBytes = 200L),
            previous = ProxyTrafficCounters(uplinkBytes = 5000L, downlinkBytes = 6000L),
            previousSnapshot = TrafficSnapshot(
                totalUplinkBytes = 5000L,
                totalDownlinkBytes = 6000L,
            ),
            elapsedMs = 1000L,
        )

        assertEquals(100L, snapshot.uplinkBps)
        assertEquals(200L, snapshot.downlinkBps)
        assertEquals(5100L, snapshot.totalUplinkBytes)
        assertEquals(6200L, snapshot.totalDownlinkBytes)
    }

    @Test
    fun metricsParser_zeroElapsedProducesZeroBps() {
        val snapshot = XrayMetricsParser.computeSnapshot(
            current = ProxyTrafficCounters(uplinkBytes = 500L, downlinkBytes = 700L),
            previous = ProxyTrafficCounters(uplinkBytes = 100L, downlinkBytes = 200L),
            previousSnapshot = TrafficSnapshot(),
            elapsedMs = 0L,
        )

        assertEquals(0L, snapshot.uplinkBps)
        assertEquals(0L, snapshot.downlinkBps)
        assertEquals(400L, snapshot.totalUplinkBytes)
        assertEquals(500L, snapshot.totalDownlinkBytes)
    }

    @Test
    fun metricsParser_returnsNullForInvalidOrMissingShape() {
        assertNull(XrayMetricsParser.parseProxyTraffic(""))
        assertNull(XrayMetricsParser.parseProxyTraffic("not json"))
        assertNull(XrayMetricsParser.parseProxyTraffic("""{"stats":{}}"""))
        assertNull(
            XrayMetricsParser.parseProxyTraffic(
                """{"stats":{"outbound":{"direct":{"uplink":1,"downlink":2}}}}""",
            ),
        )
    }

    private fun assertNoMixing(applier: RecordingApplier) {
        assertTrue(applier.allowed.isEmpty() || applier.disallowed.isEmpty())
    }

    private class RecordingApplier : SplitTunnelApplier {
        val allowed = mutableListOf<String>()
        val disallowed = mutableListOf<String>()

        override fun addAllowedApplication(packageName: String) {
            allowed += packageName
        }

        override fun addDisallowedApplication(packageName: String) {
            disallowed += packageName
        }
    }

    companion object {
        private const val SELF_PACKAGE = "com.gapp.proxy"
    }
}
