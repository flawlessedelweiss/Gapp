package com.gapp.proxy.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.provider.Settings
import androidx.core.content.ContextCompat

class BootAlwaysOnReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        if (!isAlwaysOnVpnApp(context)) return
        if (VpnService.prepare(context) != null) return
        val startIntent = Intent(context, GappVpnService::class.java).apply {
            this.action = VpnController.ACTION_START
        }
        runCatching {
            ContextCompat.startForegroundService(context, startIntent)
        }
    }

    private fun isAlwaysOnVpnApp(context: Context): Boolean {
        val alwaysOnPackage = runCatching {
            Settings.Secure.getString(context.contentResolver, ALWAYS_ON_VPN_APP)
        }.getOrNull()
        return alwaysOnPackage == context.packageName
    }

    companion object {
        private const val ALWAYS_ON_VPN_APP = "always_on_vpn_app"
    }
}
