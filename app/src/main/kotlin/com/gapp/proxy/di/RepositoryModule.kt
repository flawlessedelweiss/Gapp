package com.gapp.proxy.di

import android.content.Context
import com.gapp.proxy.core.parser.UriParser
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.data.local.db.CustomRuleDao
import com.gapp.proxy.data.local.db.GappDatabase
import com.gapp.proxy.data.local.db.NodeDao
import com.gapp.proxy.data.local.db.SubscriptionDao
import com.gapp.proxy.data.local.prefs.SettingsDataStore
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.BackupRepository
import com.gapp.proxy.data.repository.BackupRepositoryImpl
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.data.repository.NodeRepositoryImpl
import com.gapp.proxy.data.repository.PingRepository
import com.gapp.proxy.data.repository.PingRepositoryImpl
import com.gapp.proxy.data.repository.RoutingRepository
import com.gapp.proxy.data.repository.RoutingRepositoryImpl
import com.gapp.proxy.data.repository.SubscriptionRepository
import com.gapp.proxy.data.repository.SubscriptionRepositoryImpl
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.worker.SubscriptionWorkScheduler
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object RepositoryModule {
    @Provides
    @Singleton
    fun provideSettingsStore(@ApplicationContext context: Context): SettingsStore =
        SettingsDataStore(context)

    @Provides
    @Singleton
    fun provideNodeRepository(nodeDao: NodeDao, uriParser: UriParser): NodeRepository =
        NodeRepositoryImpl(nodeDao, uriParser)

    @Provides
    @Singleton
    fun provideRoutingRepository(
        customRuleDao: CustomRuleDao,
        @ApplicationContext context: Context,
    ): RoutingRepository = RoutingRepositoryImpl(customRuleDao, context)

    @Provides
    @Singleton
    fun provideSubscriptionRepository(
        database: GappDatabase,
        subscriptionDao: SubscriptionDao,
        nodeDao: NodeDao,
        settingsStore: SettingsStore,
        uriParser: UriParser,
        httpClient: OkHttpClient,
    ): SubscriptionRepository = SubscriptionRepositoryImpl(
        database = database,
        subscriptionDao = subscriptionDao,
        nodeDao = nodeDao,
        settingsStore = settingsStore,
        uriParser = uriParser,
        httpClient = httpClient,
    )

    @Provides
    @Singleton
    fun provideBackupRepository(
        database: GappDatabase,
        subscriptionDao: SubscriptionDao,
        nodeDao: NodeDao,
        customRuleDao: CustomRuleDao,
        settingsStore: SettingsStore,
        vpnController: VpnController,
        subscriptionWorkScheduler: SubscriptionWorkScheduler,
    ): BackupRepository = BackupRepositoryImpl(
        database = database,
        subscriptionDao = subscriptionDao,
        nodeDao = nodeDao,
        customRuleDao = customRuleDao,
        settingsStore = settingsStore,
        vpnController = vpnController,
        subscriptionWorkScheduler = subscriptionWorkScheduler,
    )

    @Provides
    @Singleton
    fun providePingRepository(
        nodeDao: NodeDao,
        settingsStore: SettingsStore,
        vpnController: VpnController,
        geoAssetManager: GeoAssetManager,
        httpClient: OkHttpClient,
    ): PingRepository = PingRepositoryImpl(
        nodeDao = nodeDao,
        settingsStore = settingsStore,
        vpnController = vpnController,
        geoAssetManager = geoAssetManager,
        httpClient = httpClient,
    )
}
