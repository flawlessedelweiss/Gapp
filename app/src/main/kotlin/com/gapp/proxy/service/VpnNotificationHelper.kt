package com.gapp.proxy.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.Manifest
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.gapp.proxy.MainActivity
import com.gapp.proxy.R
import com.gapp.proxy.core.model.TrafficSnapshot
import java.util.Locale

class VpnNotificationHelper(
    private val context: Context,
) {
    init {
        ensureChannel()
    }

    fun ensureChannel() {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = CHANNEL_DESCRIPTION
            setSound(null, null)
            enableVibration(false)
            enableLights(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        manager.createNotificationChannel(channel)
    }

    fun buildNotification(nodeRemark: String, traffic: TrafficSnapshot): Notification {
        ensureChannel()
        val title = nodeRemark.trim().ifEmpty { context.getString(R.string.app_name) }
        val speedText = formatSpeed(traffic.uplinkBps, traffic.downlinkBps)
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(speedText)
            .setContentIntent(contentPendingIntent())
            .addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Disconnect",
                stopPendingIntent(),
            )
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(false)
            .setShowWhen(false)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    fun updateNotification(nodeRemark: String, traffic: TrafficSnapshot) {
        if (!canPostNotifications()) return
        val notification = buildNotification(nodeRemark, traffic)
        try {
            NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification)
        } catch (_: SecurityException) {
        }
    }

    fun cancel() {
        runCatching {
            NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
        }
    }

    fun formatSpeed(uplinkBps: Long, downlinkBps: Long): String =
        "↑ ${formatBytesPerSecond(uplinkBps)} / ↓ ${formatBytesPerSecond(downlinkBps)}"

    fun formatSpeed(bytesPerSecond: Long): String = formatBytesPerSecond(bytesPerSecond)

    private fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun contentPendingIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            CONTENT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun stopPendingIntent(): PendingIntent {
        val intent = Intent().apply {
            setClassName(context.packageName, VPN_SERVICE_CLASS_NAME)
            action = VpnController.ACTION_STOP
        }
        return PendingIntent.getForegroundService(
            context,
            STOP_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun formatBytesPerSecond(bytesPerSecond: Long): String {
        val value = bytesPerSecond.coerceAtLeast(0L)
        return when {
            value < 1024L -> "$value B/s"
            value < 1024L * 1024L -> String.format(Locale.US, "%.1f KB/s", value / 1024.0)
            value < 1024L * 1024L * 1024L -> String.format(
                Locale.US,
                "%.1f MB/s",
                value / (1024.0 * 1024.0),
            )
            else -> String.format(
                Locale.US,
                "%.1f GB/s",
                value / (1024.0 * 1024.0 * 1024.0),
            )
        }
    }

    companion object {
        const val CHANNEL_ID = "vpn_status"
        const val NOTIFICATION_ID = 1001
        private const val CHANNEL_NAME = "VPN Status"
        private const val CHANNEL_DESCRIPTION = "Active VPN connection and live traffic speed"
        private const val CONTENT_REQUEST_CODE = 1001
        private const val STOP_REQUEST_CODE = 1002
        private const val VPN_SERVICE_CLASS_NAME = "com.gapp.proxy.service.GappVpnService"
    }
}
