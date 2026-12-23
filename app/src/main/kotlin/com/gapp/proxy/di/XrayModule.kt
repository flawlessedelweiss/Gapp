package com.gapp.proxy.di

import android.content.Context
import com.gapp.proxy.core.parser.ShareUriParser
import com.gapp.proxy.core.parser.UriParser
import com.gapp.proxy.core.xray.DelegatingDialerController
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.core.xray.LibXrayBridgeImpl
import com.gapp.proxy.core.xray.LogRingBuffer
import com.gapp.proxy.core.xray.XrayNativeBridge
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.NodeRepository
import com.gapp.proxy.data.repository.RoutingRepository
import com.gapp.proxy.service.VpnController
import com.gapp.proxy.service.VpnControllerImpl
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object XrayModule {

    @Provides
    @Singleton
    fun provideDelegatingDialerController(): DelegatingDialerController = DelegatingDialerController()

    @Provides
    @Singleton
    fun provideXrayNativeBridge(
        dialerController: DelegatingDialerController,
    ): XrayNativeBridge = LibXrayBridgeImpl(dialerController)

    @Provides
    @Singleton
    fun provideGeoAssetManager(
        @ApplicationContext context: Context,
        httpClient: OkHttpClient,
    ): GeoAssetManager = GeoAssetManager(context, httpClient)

    @Provides
    @Singleton
    fun provideLogRingBuffer(): LogRingBuffer = LogRingBuffer()

    @Provides
    @Singleton
    fun provideUriParser(): UriParser = ShareUriParser()

    @Provides
    @Singleton
    fun provideVpnController(
        @ApplicationContext context: Context,
        nodeRepository: NodeRepository,
        routingRepository: RoutingRepository,
        settingsStore: SettingsStore,
        nativeBridge: XrayNativeBridge,
        geoAssetManager: GeoAssetManager,
    ): VpnController = VpnControllerImpl(
        nodeRepository = nodeRepository,
        routingRepository = routingRepository,
        settingsStore = settingsStore,
        nativeBridge = nativeBridge,
        geoAssetManager = geoAssetManager,
        context = context,
    )
}
