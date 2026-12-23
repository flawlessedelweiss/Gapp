package com.gapp.proxy.core.model

import kotlinx.serialization.Serializable

@Serializable
data class SubscriptionHeaders(
    val profileTitle: String? = null,
    val uploadBytes: Long = 0L,
    val downloadBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val expireEpochSec: Long? = null,
    val updateIntervalHours: Int = 24,
)
