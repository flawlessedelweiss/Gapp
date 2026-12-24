package com.gapp.proxy.ui.home

import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.data.local.db.NodeEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeRegionGroupingTest {

    @Test
    fun groupsNumberedServersByRegionAndKeepsSubscriptionsSeparate() {
        val groups = groupNodesByRegion(
            listOf(
                node(1, 10, "🇺🇸 USA 01"),
                node(2, 10, "🇺🇸 USA 02"),
                node(3, 20, "🇺🇸 USA 01"),
                node(4, 10, "Germany #01"),
                node(5, 10, "Germany #02"),
                node(6, 10, "Private relay"),
            ),
        )

        assertEquals(4, groups.size)
        assertEquals("🇺🇸 USA", groups[0].region)
        assertEquals(listOf(1L, 2L), groups[0].nodes.map { it.id })
        assertEquals(20L, groups[1].subscriptionId)
        assertEquals(1, groups[1].nodes.size)
        assertEquals("Germany", groups[2].region)
        assertEquals(listOf(4L, 5L), groups[2].nodes.map { it.id })
        assertEquals("Private relay", groups[3].region)
        assertTrue(groups[0].key != groups[1].key)
    }

    @Test
    fun stripsNodeAndBracketNumberSuffixes() {
        val groups = groupNodesByRegion(
            listOf(
                node(1, 1, "JP-Tokyo-node 1"),
                node(2, 1, "JP-Tokyo-node 2"),
                node(3, 1, "🇫🇷 Paris (01)"),
                node(4, 1, "🇫🇷 Paris (02)"),
            ),
        )

        assertEquals(listOf("JP-Tokyo", "🇫🇷 Paris"), groups.map { it.region })
        assertTrue(groups.all { it.nodes.size == 2 })
    }

    @Test
    fun groupsSubscriptionNamesByFlagEvenWhenProviderAddsCountAndTransportTags() {
        val groups = groupNodesByRegion(
            listOf(
                node(1, 1, "🇳🇱 x10 🛜 Нидерланды 2 xhttp | AI"),
                node(2, 1, "🇳🇱 x10 🛜 Нидерланды 3 🚀AI"),
                node(3, 1, "🇳🇱 Amsterdam 04 VLESS"),
            ),
        )

        assertEquals(1, groups.size)
        assertEquals("🇳🇱 Нидерланды", groups.single().region)
        assertEquals(listOf(1L, 2L, 3L), groups.single().nodes.map { it.id })
    }

    @Test
    fun omitsProviderAutoLabelsFromRegionName() {
        val group = groupNodesByRegion(
            listOf(
                node(1, 1, "🇪🇺 Европа Авто 01"),
                node(2, 1, "🇪🇺 Европа Авто 02"),
            ),
        ).single()

        assertEquals("🇪🇺 Европа", group.region)
    }

    @Test
    fun fastestNodePrefersLowestSuccessfulPingAndFallsBackToFirstUntestedNode() {
        val slow = node(1, 1, "🇳🇱 Netherlands 01").copy(latencyMs = 71)
        val fast = node(2, 1, "🇳🇱 Netherlands 02").copy(latencyMs = 34)
        val untested = node(3, 1, "🇳🇱 Netherlands 03")

        assertEquals(fast.id, fastestNode(listOf(slow, fast, untested))?.id)
        assertEquals(untested.id, fastestNode(listOf(slow.copy(latencyMs = -1), untested))?.id)
    }

    private fun node(id: Long, subscriptionId: Long?, remark: String) = NodeEntity(
        id = id,
        subscriptionId = subscriptionId,
        remark = remark,
        protocol = Protocol.VLESS,
        address = "node-$id.example.com",
        port = 443,
        rawUri = "vless://node-$id.example.com:443",
        configJson = "{}",
    )
}
