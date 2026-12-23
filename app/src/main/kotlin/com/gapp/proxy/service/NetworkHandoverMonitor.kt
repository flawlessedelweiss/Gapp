package com.gapp.proxy.service

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

class NetworkHandoverMonitor(
    context: Context,
    private val debounceMs: Long = 1_500L,
    private val handler: Handler = Handler(Looper.getMainLooper()),
) {
    private val connectivityManager: ConnectivityManager? =
        context.getSystemService(ConnectivityManager::class.java)
    private val lock = Any()
    private var registered = false
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var onHandover: (() -> Unit)? = null
    private var lastNetworkHandle: Long? = null

    private val debounceRunnable = Runnable {
        val currentCallback = synchronized(lock) {
            if (registered) onHandover else null
        }
        currentCallback?.invoke()
    }

    val isRunning: Boolean
        get() = synchronized(lock) { registered }

    fun start(onNetworkChanged: () -> Unit) {
        val manager = connectivityManager
            ?: throw IllegalStateException("ConnectivityManager is unavailable")
        synchronized(lock) {
            onHandover = onNetworkChanged
            if (registered) return
            lastNetworkHandle = manager.activeNetwork?.networkHandle
            val networkCallback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    handleNetwork(network)
                }

                override fun onCapabilitiesChanged(
                    network: Network,
                    networkCapabilities: NetworkCapabilities,
                ) {
                    handleNetwork(network)
                }

                override fun onLost(network: Network) = Unit
            }
            try {
                manager.registerDefaultNetworkCallback(networkCallback)
            } catch (error: Throwable) {
                onHandover = null
                throw error
            }
            callback = networkCallback
            registered = true
        }
    }

    fun stop() {
        val currentCallback: ConnectivityManager.NetworkCallback?
        synchronized(lock) {
            currentCallback = callback
            callback = null
            registered = false
            onHandover = null
            lastNetworkHandle = null
        }
        if (currentCallback != null) {
            runCatching { connectivityManager?.unregisterNetworkCallback(currentCallback) }
        }
        handler.removeCallbacks(debounceRunnable)
    }

    private fun handleNetwork(network: Network) {
        val handle = network.networkHandle
        val changed = synchronized(lock) {
            if (!registered) return
            val previous = lastNetworkHandle
            when {
                previous == null -> {
                    lastNetworkHandle = handle
                    false
                }
                previous != handle -> {
                    lastNetworkHandle = handle
                    true
                }
                else -> false
            }
        }
        if (changed) {
            handler.removeCallbacks(debounceRunnable)
            handler.postDelayed(debounceRunnable, debounceMs.coerceAtLeast(0L))
        }
    }
}
