package com.gapp.proxy

import android.app.Application
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.gapp.proxy.core.xray.GeoAssetManager
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.worker.SubscriptionWorkScheduler
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltAndroidApp
class GappApp : Application(), Configuration.Provider {

    @Inject
    lateinit var hiltWorkerFactory: HiltWorkerFactory

    @Inject
    lateinit var geoAssetManager: GeoAssetManager

    @Inject
    lateinit var settingsStore: SettingsStore

    @Inject
    lateinit var subscriptionWorkScheduler: SubscriptionWorkScheduler

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(hiltWorkerFactory)
            .build()

    override fun onCreate() {
        super.onCreate()
        appScope.launch {
            geoAssetManager.ensureBundledAssetsCopied()
        }
        appScope.launch {
            settingsStore.settingsFlow
                .distinctUntilChanged { old, new ->
                    old.autoRefreshSubs == new.autoRefreshSubs
                }
                .collect {
                    runCatching { subscriptionWorkScheduler.reschedule() }
                }
        }
    }
}
