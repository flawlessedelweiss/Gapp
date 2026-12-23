package com.gapp.proxy.ui.subscriptions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gapp.proxy.data.local.db.SubscriptionEntity
import com.gapp.proxy.data.repository.SubscriptionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SubscriptionsUiState(
    val subscriptions: List<SubscriptionEntity> = emptyList(),
    val refreshingIds: Set<Long> = emptySet(),
    val isRefreshingAll: Boolean = false,
    val isAdding: Boolean = false,
    val message: String? = null,
)

private data class SubscriptionExtras(
    val refreshingIds: Set<Long> = emptySet(),
    val isRefreshingAll: Boolean = false,
    val isAdding: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
class SubscriptionsViewModel @Inject constructor(
    private val subscriptionRepository: SubscriptionRepository,
) : ViewModel() {

    private val extras = MutableStateFlow(SubscriptionExtras())

    val uiState: StateFlow<SubscriptionsUiState> = combine(
        subscriptionRepository.observeSubscriptions(),
        extras,
    ) { subscriptions, extra ->
        SubscriptionsUiState(
            subscriptions = subscriptions,
            refreshingIds = extra.refreshingIds,
            isRefreshingAll = extra.isRefreshingAll,
            isAdding = extra.isAdding,
            message = extra.message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = SubscriptionsUiState(),
    )

    fun refreshSubscription(subscriptionId: Long) {
        val current = extras.value
        if (current.isRefreshingAll || subscriptionId in current.refreshingIds) return
        extras.update { it.copy(refreshingIds = it.refreshingIds + subscriptionId) }
        viewModelScope.launch {
            val outcome = runCatching {
                subscriptionRepository.refreshSubscription(subscriptionId).getOrThrow()
            }
            extras.update { state ->
                state.copy(refreshingIds = state.refreshingIds - subscriptionId)
            }
            outcome.onSuccess { count ->
                postMessage("Updated $count node${if (count == 1) "" else "s"}")
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to refresh subscription")
            }
        }
    }

    fun refreshAll() {
        if (extras.value.isRefreshingAll) return
        extras.update { it.copy(isRefreshingAll = true) }
        viewModelScope.launch {
            val outcome = runCatching {
                subscriptionRepository.refreshAllAutoEnabled().getOrThrow()
            }
            extras.update { it.copy(isRefreshingAll = false) }
            outcome.onSuccess { count ->
                val text = if (count == 0) {
                    "No subscriptions updated"
                } else {
                    "Updated $count node${if (count == 1) "" else "s"}"
                }
                postMessage(text)
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to refresh subscriptions")
            }
        }
    }

    fun addSubscription(
        name: String,
        url: String,
        autoUpdate: Boolean,
        intervalHours: Int,
    ) {
        if (extras.value.isAdding) return
        val trimmedName = name.trim()
        val trimmedUrl = url.trim()
        if (trimmedName.isEmpty()) {
            postMessage("Subscription name is required")
            return
        }
        if (trimmedUrl.isEmpty()) {
            postMessage("Subscription URL is required")
            return
        }
        extras.update { it.copy(isAdding = true) }
        viewModelScope.launch {
            val outcome = runCatching {
                subscriptionRepository.addAndRefresh(
                    name = trimmedName,
                    url = trimmedUrl,
                    autoUpdate = autoUpdate,
                    intervalHours = intervalHours.coerceIn(1, 168),
                ).getOrThrow()
            }
            extras.update { it.copy(isAdding = false) }
            outcome.onSuccess { subscription ->
                postMessage("Added ${subscription.name}")
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to add subscription")
            }
        }
    }

    fun deleteSubscription(subscription: SubscriptionEntity) {
        viewModelScope.launch {
            runCatching {
                subscriptionRepository.deleteSubscription(subscription)
            }.onSuccess {
                postMessage("Deleted ${subscription.name}")
            }.onFailure { error ->
                postMessage(error.message ?: "Failed to delete subscription")
            }
        }
    }

    fun consumeMessage() {
        extras.update { it.copy(message = null) }
    }

    private fun postMessage(message: String) {
        extras.update { it.copy(message = message) }
    }
}
