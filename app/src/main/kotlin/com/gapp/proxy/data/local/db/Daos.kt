package com.gapp.proxy.data.local.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Dao
interface SubscriptionDao {
    @Query("SELECT * FROM subscriptions ORDER BY id ASC")
    fun observeAll(): Flow<List<SubscriptionEntity>>

    @Query("SELECT * FROM subscriptions ORDER BY id ASC")
    suspend fun getAll(): List<SubscriptionEntity>

    @Query("SELECT * FROM subscriptions WHERE id = :id")
    suspend fun getById(id: Long): SubscriptionEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: SubscriptionEntity): Long

    @Delete
    suspend fun delete(entity: SubscriptionEntity)

    @Query("DELETE FROM subscriptions")
    suspend fun deleteAll()
}

@Dao
interface NodeDao {
    @Query("SELECT * FROM nodes ORDER BY sortOrder ASC, id ASC")
    fun observeAll(): Flow<List<NodeEntity>>

    @Query("SELECT * FROM nodes WHERE subscriptionId = :subId ORDER BY sortOrder ASC, id ASC")
    fun observeBySubscription(subId: Long): Flow<List<NodeEntity>>

    @Query("SELECT * FROM nodes ORDER BY sortOrder ASC, id ASC")
    suspend fun getAll(): List<NodeEntity>

    @Query("SELECT * FROM nodes WHERE id = :id")
    suspend fun getById(id: Long): NodeEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(nodes: List<NodeEntity>): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(node: NodeEntity): Long

    @Query("UPDATE nodes SET latencyMs = :latencyMs WHERE id = :nodeId")
    suspend fun updateLatency(nodeId: Long, latencyMs: Int?)

    @Query("DELETE FROM nodes WHERE subscriptionId = :subId")
    suspend fun deleteBySubscription(subId: Long)

    @Query("DELETE FROM nodes WHERE id = :nodeId")
    suspend fun deleteById(nodeId: Long)

    @Query("DELETE FROM nodes WHERE subscriptionId IS NULL")
    suspend fun deleteStandaloneNodes()

    @Transaction
    suspend fun replaceSubscriptionNodes(subId: Long, nodes: List<NodeEntity>): List<Long> {
        deleteBySubscription(subId)
        return insertAll(nodes)
    }
}

@Dao
interface CustomRuleDao {
    @Query("SELECT * FROM custom_rules ORDER BY priority ASC, id ASC")
    fun observeAll(): Flow<List<CustomRuleEntity>>

    @Query("SELECT * FROM custom_rules WHERE enabled = 1 ORDER BY priority ASC, id ASC")
    suspend fun getEnabledOrdered(): List<CustomRuleEntity>

    @Query("SELECT * FROM custom_rules ORDER BY priority ASC, id ASC")
    suspend fun getAll(): List<CustomRuleEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(rule: CustomRuleEntity): Long

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(rules: List<CustomRuleEntity>)

    @Query("DELETE FROM custom_rules WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM custom_rules")
    suspend fun deleteAll()
}
