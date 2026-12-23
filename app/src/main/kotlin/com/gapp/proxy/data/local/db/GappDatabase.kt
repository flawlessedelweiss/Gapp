package com.gapp.proxy.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverters

@Database(
    entities = [SubscriptionEntity::class, NodeEntity::class, CustomRuleEntity::class],
    version = 1,
    exportSchema = false,
)
@TypeConverters(RoomTypeConverters::class)
abstract class GappDatabase : RoomDatabase() {
    abstract fun subscriptionDao(): SubscriptionDao

    abstract fun nodeDao(): NodeDao

    abstract fun customRuleDao(): CustomRuleDao

    companion object {
        const val DB_NAME = "gapp.db"
    }
}
