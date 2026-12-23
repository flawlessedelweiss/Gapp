package com.gapp.proxy.core.model

sealed interface VpnState {
    data object Disconnected : VpnState
    data class Connecting(val nodeId: Long, val nodeRemark: String) : VpnState
    data class Connected(val nodeId: Long, val nodeRemark: String, val connectedAtEpochMs: Long) : VpnState
    data object Stopping : VpnState
    data class Error(val message: String) : VpnState
}
