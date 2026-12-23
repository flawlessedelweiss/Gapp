package com.gapp.proxy.ui.navigation

import kotlinx.serialization.Serializable

@Serializable
sealed interface Route {
    @Serializable
    data object Home : Route

    @Serializable
    data object Subscriptions : Route

    @Serializable
    data object QrScanner : Route

    @Serializable
    data object Routing : Route

    @Serializable
    data object AppPicker : Route

    @Serializable
    data object Settings : Route

    @Serializable
    data object Logs : Route
}
