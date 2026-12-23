package com.gapp.proxy.data.local.db

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class GappDatabaseTest {
    private lateinit var database: GappDatabase
    private lateinit var subscriptionDao: SubscriptionDao
    private lateinit var nodeDao: NodeDao
    private lateinit var customRuleDao: CustomRuleDao

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GappDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        subscriptionDao = database.subscriptionDao()
        nodeDao = database.nodeDao()
        customRuleDao = database.customRuleDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun deletingSubscriptionCascadesNodeDeletion() = runBlocking {
        val subId = subscriptionDao.upsert(subscription("Primary", "https://example.com/primary"))
        val otherSubId = subscriptionDao.upsert(subscription("Secondary", "https://example.com/secondary"))
        val nodeId1 = nodeDao.upsert(node(subId, "A"))
        val nodeId2 = nodeDao.upsert(node(subId, "B"))
        val otherNodeId = nodeDao.upsert(node(otherSubId, "C"))
        val standaloneId = nodeDao.upsert(node(null, "Standalone"))

        val saved = subscriptionDao.getById(subId)
        assertNotNull(saved)
        subscriptionDao.delete(saved!!)

        assertNull(nodeDao.getById(nodeId1))
        assertNull(nodeDao.getById(nodeId2))
        assertNotNull(nodeDao.getById(otherNodeId))
        assertNotNull(nodeDao.getById(standaloneId))
        assertEquals(listOf(otherNodeId, standaloneId), nodeDao.getAll().map { it.id })
    }

    @Test
    fun replaceSubscriptionNodesReplacesOnlySubscriptionNodes() = runBlocking {
        val subId = subscriptionDao.upsert(subscription("Primary", "https://example.com/primary"))
        val otherSubId = subscriptionDao.upsert(subscription("Secondary", "https://example.com/secondary"))
        val oldNodeId = nodeDao.upsert(node(subId, "Old"))
        val otherNodeId = nodeDao.upsert(node(otherSubId, "Other"))
        val standaloneId = nodeDao.upsert(node(null, "Standalone"))

        val ids = nodeDao.replaceSubscriptionNodes(
            subId,
            listOf(
                node(subId, "New 1", sortOrder = 1),
                node(subId, "New 2", sortOrder = 2),
            ),
        )

        assertEquals(2, ids.size)
        assertNull(nodeDao.getById(oldNodeId))
        assertEquals(
            listOf("New 1", "New 2"),
            nodeDao.getAll().filter { it.subscriptionId == subId }.map { it.remark },
        )
        assertNotNull(nodeDao.getById(otherNodeId))
        assertNotNull(nodeDao.getById(standaloneId))
    }

    @Test
    fun replaceSubscriptionNodesRollsBackWhenInsertFails() = runBlocking {
        val subId = subscriptionDao.upsert(subscription("Primary", "https://example.com/primary"))
        val oldNodeId = nodeDao.upsert(node(subId, "Old"))

        val result = runCatching {
            nodeDao.replaceSubscriptionNodes(subId, listOf(node(999_999L, "Invalid")))
        }

        assertTrue(result.isFailure)
        assertEquals(listOf(oldNodeId), nodeDao.getAll().map { it.id })
        assertEquals("Old", nodeDao.getById(oldNodeId)?.remark)
    }

    @Test
    fun updateLatencyUpdatesAndClearsValue() = runBlocking {
        val nodeId = nodeDao.upsert(node(null, "Node"))
        assertNull(nodeDao.getById(nodeId)?.latencyMs)

        nodeDao.updateLatency(nodeId, 87)
        assertEquals(87, nodeDao.getById(nodeId)?.latencyMs)

        nodeDao.updateLatency(nodeId, null)
        assertNull(nodeDao.getById(nodeId)?.latencyMs)
        assertEquals(Protocol.VLESS, nodeDao.getById(nodeId)?.protocol)
    }

    @Test
    fun customRulesAreOrderedByPriorityThenIdAndEnabledFiltered() = runBlocking {
        val high1 = customRuleDao.upsert(rule("High first", priority = 20, enabled = true))
        val lowFirst = customRuleDao.upsert(rule("Low first", priority = 10, enabled = true))
        val lowSecond = customRuleDao.upsert(rule("Low second", priority = 10, enabled = true))
        val disabled = customRuleDao.upsert(rule("Disabled", priority = 1, enabled = false))

        assertEquals(
            listOf(disabled, lowFirst, lowSecond, high1),
            customRuleDao.getAll().map { it.id },
        )
        assertEquals(
            listOf("Disabled", "Low first", "Low second", "High first"),
            customRuleDao.observeAll().first().map { it.name },
        )
        assertEquals(
            listOf(lowFirst, lowSecond, high1),
            customRuleDao.getEnabledOrdered().map { it.id },
        )
        assertEquals(
            listOf("Low first", "Low second", "High first"),
            customRuleDao.getEnabledOrdered().map { it.name },
        )

        val lowRule = customRuleDao.getAll().first { it.id == lowFirst }
        assertEquals(RuleMatchType.DOMAIN_SUFFIX, lowRule.matchType)
        assertEquals(RuleOutbound.DIRECT, lowRule.outbound)
        assertTrue(!customRuleDao.getAll().first { it.id == disabled }.enabled)
    }

    private fun subscription(name: String, url: String) = SubscriptionEntity(name = name, url = url)

    private fun node(subscriptionId: Long?, remark: String, sortOrder: Int = 0) = NodeEntity(
        subscriptionId = subscriptionId,
        remark = remark,
        protocol = Protocol.VLESS,
        address = "example.com",
        port = 443,
        rawUri = "vless://example",
        configJson = "{}",
        sortOrder = sortOrder,
    )

    private fun rule(name: String, priority: Int, enabled: Boolean) = CustomRuleEntity(
        name = name,
        matchType = RuleMatchType.DOMAIN_SUFFIX,
        value = "example.com",
        outbound = RuleOutbound.DIRECT,
        enabled = enabled,
        priority = priority,
    )
}
