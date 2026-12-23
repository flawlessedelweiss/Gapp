package com.gapp.proxy.di

import android.content.Context
import androidx.room.Room
import com.gapp.proxy.data.local.db.CustomRuleDao
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.SubscriptionDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun provideGappDatabase(@ApplicationContext context: Context): GappDatabase =
        Room.databaseBuilder(context, GappDatabase::class.java, GappDatabase.DB_NAME).build()

    @Provides
    @Singleton
    fun provideSubscriptionDao(database: GappDatabase): SubscriptionDao = database.subscriptionDao()

    @Provides
    @Singleton
    fun provideNodeDao(database: GappDatabase): NodeDao = database.nodeDao()

    @Provides
    @Singleton
    fun provideCustomRuleDao(database: GappDatabase): CustomRuleDao = database.customRuleDao()
}
