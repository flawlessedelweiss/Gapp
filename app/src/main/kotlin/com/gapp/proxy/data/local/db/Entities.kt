package com.gapp.proxy.data.local.db

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gapp.proxy.core.model.Protocol
import com.gapp.proxy.core.model.RuleMatchType
import com.gapp.proxy.core.model.RuleOutbound

@Entity(tableName = "subscriptions", indices = [Index(value = ["url"], unique = true)])
data class SubscriptionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val url: String,
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireEpochSec: Long? = null,
    val updateIntervalHours: Int = 24,
    val autoUpdateEnabled: Boolean = true,
    val lastUpdatedEpochMs: Long = 0L,
    val userAgent: String = "Gapp/1.0 (Xray-core)",
)

@Entity(
    tableName = "nodes",
    foreignKeys = [
        ForeignKey(
            entity = SubscriptionEntity::class,
            parentColumns = ["id"],
            childColumns = ["subscriptionId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("subscriptionId"), Index("latencyMs")],
)
data class NodeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val subscriptionId: Long? = null,
    val remark: String,
    val protocol: Protocol,
    val address: String,
    val port: Int,
    val rawUri: String,
    val configJson: String,
    val latencyMs: Int? = null,
    val sortOrder: Int = 0,
    val updatedAtEpochMs: Long = 0L,
)

@Entity(tableName = "custom_rules", indices = [Index("priority")])
data class CustomRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val matchType: RuleMatchType,
    val value: String,
    val outbound: RuleOutbound,
    val enabled: Boolean = true,
    val priority: Int = 0,
)
