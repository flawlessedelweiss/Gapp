package com.gapp.proxy.data.repository

import androidx.room.withTransaction
import com.gapp.proxy.core.model.SubscriptionHeaders
import com.gapp.proxy.core.parser.ParsedShareNode
import com.gapp.proxy.core.parser.SubscriptionHeaderParser
import com.gapp.proxy.core.parser.UriParser
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

interface SubscriptionRepository {
    fun observeSubscriptions(): Flow<List<SubscriptionEntity>>
    suspend fun addAndRefresh(
        name: String,
        url: String,
        autoUpdate: Boolean = true,
        intervalHours: Int = 24,
    ): Result<SubscriptionEntity>

    suspend fun refreshSubscription(subscriptionId: Long): Result<Int>
    suspend fun refreshAllAutoEnabled(): Result<Int>
    suspend fun deleteSubscription(entity: SubscriptionEntity)
}

class SubscriptionRepositoryImpl(
    private val database: GappDatabase,
    private val subscriptionDao: SubscriptionDao,
    private val nodeDao: NodeDao,
    private val settingsStore: SettingsStore,
    private val uriParser: UriParser,
    private val httpClient: OkHttpClient,
    private val json: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true },
    private val clock: () -> Long = System::currentTimeMillis,
) : SubscriptionRepository {

    override fun observeSubscriptions(): Flow<List<SubscriptionEntity>> =
        subscriptionDao.observeAll()

    override suspend fun addAndRefresh(
        name: String,
        url: String,
        autoUpdate: Boolean,
        intervalHours: Int,
    ): Result<SubscriptionEntity> = runCatching {
        val trimmedName = name.trim()
        if (trimmedName.isEmpty()) {
            throw IllegalArgumentException("Subscription name must not be blank")
        }
        val trimmedUrl = url.trim()
        if (trimmedUrl.isEmpty() || trimmedUrl.toHttpUrlOrNull() == null) {
            throw IllegalArgumentException("Invalid subscription URL")
        }
        val clampedInterval = intervalHours.coerceIn(1, 168)
        val existing = subscriptionDao.getAll().firstOrNull { it.url == trimmedUrl }
        if (existing != null) {
            val updated = existing.copy(
                name = trimmedName,
                autoUpdateEnabled = autoUpdate,
                updateIntervalHours = clampedInterval,
            )
            return@runCatching refreshInternal(updated).updated
        }
        val candidate = SubscriptionEntity(
            name = trimmedName,
            url = trimmedUrl,
            autoUpdateEnabled = autoUpdate,
            updateIntervalHours = clampedInterval,
        )
        val id = subscriptionDao.upsert(candidate)
        val saved = candidate.copy(id = id)
        try {
            refreshInternal(saved).updated
        } catch (error: Throwable) {
            runCatching {
                nodeDao.deleteBySubscription(id)
                subscriptionDao.delete(saved)
            }
            throw error
        }
    }

    override suspend fun refreshSubscription(subscriptionId: Long): Result<Int> = runCatching {
        val entity = subscriptionDao.getById(subscriptionId)
            ?: throw NoSuchElementException("Subscription $subscriptionId not found")
        refreshInternal(entity).count
    }

    override suspend fun refreshAllAutoEnabled(): Result<Int> = runCatching {
        var total = 0
        subscriptionDao.getAll()
            .filter { it.autoUpdateEnabled }
            .forEach { subscription ->
                total += refreshInternal(subscription).count
            }
        total
    }

    override suspend fun deleteSubscription(entity: SubscriptionEntity) {
        subscriptionDao.delete(entity)
    }

    private data class FetchedSubscription(
        val headers: SubscriptionHeaders,
        val nodes: List<ParsedShareNode>,
    )

    private data class RefreshOutcome(
        val updated: SubscriptionEntity,
        val count: Int,
    )

    private suspend fun refreshInternal(entity: SubscriptionEntity): RefreshOutcome {
        val oldNodes = nodeDao.getAll().filter { it.subscriptionId == entity.id }
        val selectedId = settingsStore.getSnapshot().selectedNodeId
        val selectedOld = oldNodes.firstOrNull { it.id == selectedId }

        val fetched = fetch(entity)

        val now = clock()
        val entities = fetched.nodes.mapIndexed { index, share ->
            val config = share.config
            NodeEntity(
                subscriptionId = entity.id,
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

        val selectedIndex = selectedOld?.let { old -> findMatchingIndex(fetched.nodes, old) }
        val updatedEntity = entity.copy(
            name = fetched.headers.profileTitle?.takeIf { it.isNotBlank() } ?: entity.name,
            uploadBytes = fetched.headers.uploadBytes,
            downloadBytes = fetched.headers.downloadBytes,
            totalBytes = fetched.headers.totalBytes,
            expireEpochSec = fetched.headers.expireEpochSec,
            updateIntervalHours = fetched.headers.updateIntervalHours,
            lastUpdatedEpochMs = now,
        )

        val newIds = database.withTransaction {
            subscriptionDao.upsert(updatedEntity)
            nodeDao.replaceSubscriptionNodes(entity.id, entities)
        }

        if (selectedOld != null && selectedId != null) {
            if (selectedIndex != null && selectedIndex < newIds.size) {
                val newSelectedId = newIds[selectedIndex]
                if (newSelectedId != selectedId) {
                    settingsStore.setSelectedNodeId(newSelectedId)
                }
            } else {
                settingsStore.setSelectedNodeId(null)
            }
        }

        return RefreshOutcome(updated = updatedEntity, count = newIds.size)
    }

    private fun findMatchingIndex(nodes: List<ParsedShareNode>, old: NodeEntity): Int? {
        val byRawUri = nodes.indexOfFirst { it.rawUri == old.rawUri }
        if (byRawUri >= 0) return byRawUri
        val byTuple = nodes.indexOfFirst { share ->
            val config = share.config
            config.protocol == old.protocol &&
                config.address == old.address &&
                config.port == old.port &&
                config.remark == old.remark
        }
        return byTuple.takeIf { it >= 0 }
    }

    private suspend fun fetch(entity: SubscriptionEntity): FetchedSubscription =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(entity.url)
                .header("User-Agent", entity.userAgent)
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Subscription request failed with HTTP ${response.code}")
                }
                val body = response.body?.string()
                    ?: throw IOException("Subscription response body is empty")
                val headerMap = buildMap {
                    response.headers.names().forEach { name ->
                        put(name, response.header(name).orEmpty())
                    }
                }
                val headers = SubscriptionHeaderParser.parse(headerMap)
                val nodes = uriParser.parseBatchOrSubscription(body)
                if (nodes.isEmpty()) {
                    throw IllegalArgumentException("No valid nodes found")
                }
                FetchedSubscription(headers = headers, nodes = nodes)
            }
        }
}
