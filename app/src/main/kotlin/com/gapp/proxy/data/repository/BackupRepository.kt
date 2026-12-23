package com.gapp.proxy.data.repository

import androidx.room.withTransaction
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.BackupNode
import com.gapp.proxy.core.model.BackupPayload
import com.gapp.proxy.core.model.BackupSubscription
import com.gapp.proxy.core.model.CustomRule
import com.gapp.proxy.core.model.NodeConfig
import com.gapp.proxy.data.local.db.CustomRuleDao
import com.gapp.proxy.data.local.db.CustomRuleEntity
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.NodeEntity
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.worker.SubscriptionWorkScheduler
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

interface BackupRepository {
    suspend fun exportBackupJson(): Result<String>
    suspend fun importBackupJson(rawJson: String): Result<Unit>
}

class BackupRepositoryImpl(
    private val database: GappDatabase,
    private val subscriptionDao: SubscriptionDao,
    private val nodeDao: NodeDao,
    private val customRuleDao: CustomRuleDao,
    private val settingsStore: SettingsStore,
    private val vpnController: VpnController,
    private val subscriptionWorkScheduler: SubscriptionWorkScheduler,
) : BackupRepository {

    private val configJson: Json = Json { encodeDefaults = true; ignoreUnknownKeys = true }
    private val payloadJson: Json = Json {
        prettyPrint = true
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    override suspend fun exportBackupJson(): Result<String> = runCatching {
        val settings: AppSettings = settingsStore.getSnapshot()
        val subscriptions = subscriptionDao.getAll()
        val urlById = subscriptions.associate { it.id to it.url }
        val nodes = nodeDao.getAll().map { entity ->
            BackupNode(
                subscriptionUrl = entity.subscriptionId?.let { urlById[it] },
                rawUri = entity.rawUri,
                config = configJson.decodeFromString<NodeConfig>(entity.configJson),
                sortOrder = entity.sortOrder,
            )
        }
        val rules = customRuleDao.getAll().map { it.toDomain() }
        val payload = BackupPayload(
            exportedAtEpochMs = System.currentTimeMillis(),
            settings = settings,
            subscriptions = subscriptions.map { entity ->
                BackupSubscription(
                    name = entity.name,
                    url = entity.url,
                    updateIntervalHours = entity.updateIntervalHours,
                    autoUpdateEnabled = entity.autoUpdateEnabled,
                    userAgent = entity.userAgent,
                )
            },
            standaloneNodes = nodes,
            customRules = rules,
        )
        payloadJson.encodeToString(payload)
    }

    override suspend fun importBackupJson(rawJson: String): Result<Unit> = runCatching {
        val payload = payloadJson.decodeFromString<BackupPayload>(rawJson)
        require(payload.schemaVersion == BACKUP_SCHEMA_VERSION) {
            "Unsupported backup schema version: ${payload.schemaVersion}"
        }
        vpnController.disconnect()
        database.withTransaction {
            subscriptionDao.deleteAll()
            nodeDao.deleteStandaloneNodes()
            customRuleDao.deleteAll()

            val idByUrl = HashMap<String, Long>()
            payload.subscriptions.forEach { backup ->
                val newId = subscriptionDao.upsert(
                    SubscriptionEntity(
                        name = backup.name,
                        url = backup.url,
                        updateIntervalHours = backup.updateIntervalHours,
                        autoUpdateEnabled = backup.autoUpdateEnabled,
                        userAgent = backup.userAgent,
                    ),
                )
                idByUrl[backup.url] = newId
            }
            payload.standaloneNodes.forEach { backup ->
                nodeDao.upsert(
                    NodeEntity(
                        subscriptionId = backup.subscriptionUrl?.let { idByUrl[it] },
                        remark = backup.config.remark,
                        protocol = backup.config.protocol,
                        address = backup.config.address,
                        port = backup.config.port,
                        rawUri = backup.rawUri,
                        configJson = configJson.encodeToString(backup.config),
                        sortOrder = backup.sortOrder,
                        updatedAtEpochMs = System.currentTimeMillis(),
                    ),
                )
            }
            payload.customRules.forEach { rule ->
                customRuleDao.upsert(rule.toEntity())
            }
        }
        settingsStore.replaceAll(payload.settings)
        subscriptionWorkScheduler.reschedule()
    }

    companion object {
        const val BACKUP_SCHEMA_VERSION = 1
    }
}

private fun CustomRuleEntity.toDomain(): CustomRule = CustomRule(
    id = id,
    name = name,
    matchType = matchType,
    value = value,
    outbound = outbound,
    enabled = enabled,
    priority = priority,
)

private fun CustomRule.toEntity(): CustomRuleEntity = CustomRuleEntity(
    id = id,
    name = name,
    matchType = matchType,
    value = value,
    outbound = outbound,
    enabled = enabled,
    priority = priority,
)