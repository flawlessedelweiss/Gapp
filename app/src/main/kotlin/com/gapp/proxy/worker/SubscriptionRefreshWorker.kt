package com.gapp.proxy.worker

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.gapp.proxy.data.local.prefs.SettingsStore
import com.gapp.proxy.data.repository.SubscriptionRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

@HiltWorker
class SubscriptionRefreshWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted workerParams: WorkerParameters,
    private val subscriptionRepository: SubscriptionRepository,
    private val settingsStore: SettingsStore,
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        if (!settingsStore.getSnapshot().autoRefreshSubs) {
            return@withContext Result.success()
        }
        subscriptionRepository.refreshAllAutoEnabled().fold(
            onSuccess = { Result.success() },
            onFailure = { error ->
                if (error is IOException) {
                    Result.retry()
                } else {
                    Result.failure()
                }
            },
        )
    }
}