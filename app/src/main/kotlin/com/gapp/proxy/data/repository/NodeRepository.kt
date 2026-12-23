package com.gapp.proxy.data.repository

import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.core.parser.UriParser
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface NodeRepository {
    fun observeNodes(): Flow<List<NodeEntity>>
    suspend fun getNode(id: Long): NodeEntity?
    suspend fun getNodeConfig(id: Long): NodeConfig?
    suspend fun importUris(rawText: String, subscriptionId: Long? = null): Result<Int>
    suspend fun deleteNode(id: Long)
    suspend fun sortNodesByLatency()
}

class NodeRepositoryImpl(
    private val nodeDao: NodeDao,
    private val uriParser: UriParser,
    private val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true },
) : NodeRepository {
    override fun observeNodes(): Flow<List<NodeEntity>> = nodeDao.observeAll()

    override suspend fun getNode(id: Long): NodeEntity? = nodeDao.getById(id)

    override suspend fun getNodeConfig(id: Long): NodeConfig? {
        val entity = nodeDao.getById(id) ?: return null
        return runCatching { json.decodeFromString<NodeConfig>(entity.configJson) }.getOrNull()
    }

    override suspend fun importUris(rawText: String, subscriptionId: Long?): Result<Int> = runCatching {
        val parsed = uriParser.parseBatchOrSubscription(rawText)
        if (parsed.isEmpty()) {
            throw IllegalArgumentException("No valid nodes found")
        }
        val now = System.currentTimeMillis()
        val entities = parsed.mapIndexed { index, share ->
            val config = share.config
            NodeEntity(
                subscriptionId = subscriptionId,
                remark = config.remark,
                protocol = config.protocol,
                address = config.address,
                port = config.port,
                rawUri = share.rawUri,
                configJson = json.encodeToString(config),
                latencyMs = null,
                sortOrder = index,
                updatedAtEpochMs = now,
            )
        }
        nodeDao.insertAll(entities)
        entities.size
    }

    override suspend fun deleteNode(id: Long) {
        nodeDao.deleteById(id)
    }

    override suspend fun sortNodesByLatency() {
        val sorted = nodeDao.getAll().sortedWith(
            compareBy<NodeEntity> { latencyRank(it.latencyMs) }
                .thenBy { positiveLatency(it.latencyMs) }
                .thenBy { it.sortOrder }
                .thenBy { it.id },
        )
        sorted.forEachIndexed { index, node ->
            nodeDao.upsert(node.copy(sortOrder = index))
        }
    }

    private fun latencyRank(latencyMs: Int?): Int = when {
        latencyMs == null -> 1
        latencyMs > 0 -> 0
        else -> 2
    }

    private fun positiveLatency(latencyMs: Int?): Int =
        if (latencyMs != null && latencyMs > 0) latencyMs else Int.MAX_VALUE
}
