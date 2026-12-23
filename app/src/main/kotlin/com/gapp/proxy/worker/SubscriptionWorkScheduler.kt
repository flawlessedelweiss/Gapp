package com.gapp.proxy.worker

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import com.gapp.proxy.data.repository.SubscriptionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SubscriptionWorkScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val subscriptionRepository: SubscriptionRepository,
) {

    suspend fun reschedule() {
        val workManager = WorkManager.getInstance(context)
        val autoEnabled = subscriptionRepository.observeSubscriptions()
            .first()
            .filter { it.autoUpdateEnabled }
        if (autoEnabled.isEmpty()) {
            workManager.cancelUniqueWork(WORK_NAME)
            return
        }
        val intervalHours = autoEnabled
            .minOf { it.updateIntervalHours }
            .coerceAtLeast(MIN_INTERVAL_HOURS)
        val request = PeriodicWorkRequestBuilder<SubscriptionRefreshWorker>(
            intervalHours.toLong(),
            TimeUnit.HOURS,
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS,
            )
            .build()
        workManager.enqueueUniquePeriodicWork(
            WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    companion object {
        const val WORK_NAME = "subscription_auto_refresh"
        private const val MIN_INTERVAL_HOURS = 1
    }
}