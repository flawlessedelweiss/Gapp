package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable

@Serializable
data class BackupSubscription(
    val name: String,
    val url: String,
    val updateIntervalHours: Int,
    val autoUpdateEnabled: Boolean,
    val userAgent: String,
)

@Serializable
data class BackupNode(
    val subscriptionUrl: String? = null,
    val rawUri: String,
    val config: NodeConfig,
    val sortOrder: Int = 0,
)

@Serializable
data class BackupPayload(
    val schemaVersion: Int = 1,
    val exportedAtEpochMs: Long,
    val settings: AppSettings,
    val subscriptions: List<BackupSubscription>,
    val standaloneNodes: List<BackupNode>,
    val customRules: List<CustomRule>,
)
