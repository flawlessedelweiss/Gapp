package com.gapp.proxy.data.repository

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import com.gapp.proxy.core.model.CustomRule
import com.gapp.proxy.core.model.InstalledAppInfo
import com.gapp.proxy.data.local.db.CustomRuleDao
import com.gapp.proxy.data.local.db.CustomRuleEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

interface RoutingRepository {
    fun observeCustomRules(): Flow<List<CustomRule>>
    suspend fun getEnabledRules(): List<CustomRule>
    suspend fun upsertRule(rule: CustomRule): Long
    suspend fun deleteRule(id: Long)
    suspend fun getInstalledApps(includeSystemApps: Boolean): List<InstalledAppInfo>
}

class RoutingRepositoryImpl(
    private val customRuleDao: CustomRuleDao,
    private val packageManager: PackageManager,
    private val selfPackageName: String = "com.gapp.proxy",
) : RoutingRepository {
    constructor(customRuleDao: CustomRuleDao, context: Context) : this(
        customRuleDao,
        context.packageManager,
        context.packageName,
    )

    override fun observeCustomRules(): Flow<List<CustomRule>> =
        customRuleDao.observeAll().map { rules -> rules.map { it.toDomain() } }

    override suspend fun getEnabledRules(): List<CustomRule> =
        customRuleDao.getEnabledOrdered().map { it.toDomain() }

    override suspend fun upsertRule(rule: CustomRule): Long = customRuleDao.upsert(rule.toEntity())

    override suspend fun deleteRule(id: Long) {
        customRuleDao.deleteById(id)
    }

    @Suppress("DEPRECATION")
    override suspend fun getInstalledApps(includeSystemApps: Boolean): List<InstalledAppInfo> {
        val applications = packageManager.getInstalledApplications(0)
        return applications.asSequence()
            .filter { it.packageName != selfPackageName }
            .map { info ->
                val system = (info.flags and ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (info.flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
                val label = runCatching { packageManager.getApplicationLabel(info).toString() }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
                    ?: info.packageName
                InstalledAppInfo(
                    packageName = info.packageName,
                    label = label,
                    uid = info.uid,
                    isSystemApp = system,
                )
            }
            .filter { includeSystemApps || !it.isSystemApp }
            .sortedWith(compareBy({ it.label.lowercase() }, { it.packageName }))
            .toList()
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
