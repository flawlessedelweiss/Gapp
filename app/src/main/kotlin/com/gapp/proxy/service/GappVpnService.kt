package com.gapp.proxy.service

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.util.Log
import androidx.core.app.ServiceCompat
import com.gapp.proxy.R
import com.gapp.proxy.core.model.AppSettings
import com.gapp.proxy.core.model.SplitTunnelMode
import com.gapp.proxy.core.model.TrafficSnapshot
import com.gapp.proxy.core.model.VpnState
import com.gapp.proxy.core.xray.LogRingBuffer
import com.gapp.proxy.data.local.prefs.SettingsStore
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import javax.inject.Inject

internal interface SplitTunnelApplier {
    fun addAllowedApplication(packageName: String)
    fun addDisallowedApplication(packageName: String)
}

internal object VpnSplitTunnelConfig {
    fun apply(
        applier: SplitTunnelApplier,
        mode: SplitTunnelMode,
        packages: Collection<String>,
        selfPackageName: String,
    ) {
        when (mode) {
            SplitTunnelMode.ALL, SplitTunnelMode.DENYLIST -> {
                applier.addDisallowedApplication(selfPackageName)
                if (mode == SplitTunnelMode.DENYLIST) {
                    packages.asSequence()
                        .map { it.trim() }
                        .filter { it.isNotEmpty() && it != selfPackageName }
                        .distinct()
                        .forEach { applier.addDisallowedApplication(it) }
                }
            }
            SplitTunnelMode.ALLOWLIST -> {
                packages.asSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() && it != selfPackageName }
                    .distinct()
                    .forEach { applier.addAllowedApplication(it) }
            }
        }
    }
}

internal data class ProxyTrafficCounters(
    val uplinkBytes: Long,
    val downlinkBytes: Long,
)

internal object XrayMetricsParser {
    fun parseProxyTraffic(rawJson: String): ProxyTrafficCounters? {
        if (rawJson.isBlank()) return null
        val root = try {
            Json.parseToJsonElement(rawJson)
        } catch (_: Throwable) {
            return null
        }
        val stats = (root as? JsonObject)?.get("stats") as? JsonObject ?: return null
        val outbound = stats["outbound"] as? JsonObject ?: return null
        val proxy = outbound["proxy"] as? JsonObject ?: return null
        val uplink = parseLong(proxy["uplink"]) ?: 0L
        val downlink = parseLong(proxy["downlink"]) ?: 0L
        return ProxyTrafficCounters(
            uplinkBytes = uplink.coerceAtLeast(0L),
            downlinkBytes = downlink.coerceAtLeast(0L),
        )
    }

    fun computeSnapshot(
        current: ProxyTrafficCounters,
        previous: ProxyTrafficCounters?,
        previousSnapshot: TrafficSnapshot = TrafficSnapshot(),
        elapsedMs: Long,
    ): TrafficSnapshot {
        val previousUplink = previous?.uplinkBytes ?: 0L
        val previousDownlink = previous?.downlinkBytes ?: 0L
        val deltaUplink = if (current.uplinkBytes >= previousUplink) {
            current.uplinkBytes - previousUplink
        } else {
            current.uplinkBytes
        }
        val deltaDownlink = if (current.downlinkBytes >= previousDownlink) {
            current.downlinkBytes - previousDownlink
        } else {
            current.downlinkBytes
        }
        val safeElapsed = elapsedMs.coerceAtLeast(0L)
        return TrafficSnapshot(
            uplinkBps = if (safeElapsed > 0L) deltaUplink * 1000L / safeElapsed else 0L,
            downlinkBps = if (safeElapsed > 0L) deltaDownlink * 1000L / safeElapsed else 0L,
            totalUplinkBytes = previousSnapshot.totalUplinkBytes + deltaUplink,
            totalDownlinkBytes = previousSnapshot.totalDownlinkBytes + deltaDownlink,
        )
    }

    private fun parseLong(element: Any?): Long? {
        val primitive = element as? JsonPrimitive ?: return null
        if (primitive is JsonNull) return null
        primitive.longOrNull?.let { return it }
        primitive.doubleOrNull?.let { return it.toLong() }
        return primitive.contentOrNull?.trim()?.toLongOrNull()
    }
}

internal fun allocateFreeLoopbackPort(): Int =
    ServerSocket(0, 0, InetAddress.getByName("127.0.0.1")).use { it.localPort }

@AndroidEntryPoint
class GappVpnService : VpnService() {

    @Inject
    lateinit var vpnController: VpnController

    @Inject
    lateinit var settingsStore: SettingsStore

    @Inject
    lateinit var logRingBuffer: LogRingBuffer

    @Inject
    lateinit var okHttpClient: OkHttpClient

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val serviceMutex = Mutex()
    private lateinit var notificationHelper: VpnNotificationHelper
    private lateinit var handoverMonitor: NetworkHandoverMonitor
    private var metricsJob: Job? = null
    private var logTailJob: Job? = null
    private var tunInterface: ParcelFileDescriptor? = null

    @Volatile
    private var activeNodeRemark: String? = null

    override fun onCreate() {
        super.onCreate()
        notificationHelper = VpnNotificationHelper(applicationContext)
        handoverMonitor = NetworkHandoverMonitor(applicationContext)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val notification = notificationHelper.buildNotification(
            currentRemarkForNotification(),
            vpnController.trafficFlow.value,
        )
        ServiceCompat.startForeground(
            this,
            VpnNotificationHelper.NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
        )
        when (action) {
            VpnController.ACTION_STOP -> {
                serviceScope.launch {
                    stopVpnSession()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
            VpnController.ACTION_RELOAD -> {
                serviceScope.launch {
                    vpnController.reloadIfConnected()
                    refreshNotification()
                }
                return START_STICKY
            }
            null, VpnController.ACTION_START -> {
                serviceScope.launch {
                    if (!startVpnSession()) stopSelf()
                }
                return START_STICKY
            }
            else -> {
                serviceScope.launch {
                    stopVpnSession()
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onRevoke() {
        serviceScope.launch {
            stopVpnSession()
            stopSelf()
        }
    }

    override fun onDestroy() {
        runBlocking { stopVpnSession() }
        serviceScope.cancel()
        if (::handoverMonitor.isInitialized) handoverMonitor.stop()
        if (::notificationHelper.isInitialized) notificationHelper.cancel()
        super.onDestroy()
    }

    private suspend fun startVpnSession(): Boolean = serviceMutex.withLock {
        if (tunInterface != null) {
            refreshNotification()
            return@withLock true
        }
        val settings = settingsStore.getSnapshot()
        var pendingTun: ParcelFileDescriptor? = null
        try {
            val builder = Builder()
                .setMtu(settings.vpnMtu)
                .addAddress(IPV4_ADDRESS, IPV4_PREFIX)
                .addRoute(IPV4_ROUTE, 0)
                .addDnsServer(DNS_ADDRESS)
            if (settings.ipv6Enabled) {
                builder.addAddress(IPV6_ADDRESS, IPV6_PREFIX)
                builder.addRoute(IPV6_ROUTE, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                builder.setMetered(false)
            }
            applySplitTunnel(builder, settings)
            builder.setSession(SESSION_NAME)
            val established = builder.establish()
                ?: throw IllegalStateException("Failed to establish TUN interface")
            pendingTun = established
            val metricsPort = allocateFreeLoopbackPort()
            val logFile = File(cacheDir, LOG_FILE_NAME)
            startLogTailJob(logFile)
            val nodeConfig = vpnController.startCoreSession(
                tunFd = established.fd,
                metricsPort = metricsPort,
                logFilePath = logFile.absolutePath,
                protector = { fd -> protect(fd) },
            ).getOrElse { throw it }
            tunInterface = established
            activeNodeRemark = nodeConfig.remark
            startMetricsJob(metricsPort)
            startHandoverMonitor()
            notificationHelper.updateNotification(
                nodeConfig.remark,
                vpnController.trafficFlow.value,
            )
            true
        } catch (error: Throwable) {
            val message = error.message ?: error::class.java.simpleName
            Log.e(TAG, "Failed to start VPN session: $message", error)
            logRingBuffer.append("VPN startup failed: $message")
            stopAuxiliaryJobs()
            runCatching { vpnController.stopCoreSession() }
            val pfd = tunInterface ?: pendingTun
            tunInterface = null
            activeNodeRemark = null
            runCatching { pfd?.close() }
            notificationHelper.cancel()
            false
        }
    }

    private suspend fun stopVpnSession() {
        serviceMutex.withLock {
            stopAuxiliaryJobs()
            runCatching { vpnController.stopCoreSession() }
            val pfd = tunInterface
            tunInterface = null
            activeNodeRemark = null
            runCatching { pfd?.close() }
            runCatching {
                ServiceCompat.stopForeground(this@GappVpnService, ServiceCompat.STOP_FOREGROUND_REMOVE)
            }
            if (::notificationHelper.isInitialized) notificationHelper.cancel()
        }
    }

    private fun applySplitTunnel(builder: Builder, settings: AppSettings) {
        val applier = object : SplitTunnelApplier {
            override fun addAllowedApplication(packageName: String) {
                try {
                    builder.addAllowedApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                    Unit
                }
            }

            override fun addDisallowedApplication(packageName: String) {
                try {
                    builder.addDisallowedApplication(packageName)
                } catch (_: PackageManager.NameNotFoundException) {
                    Unit
                }
            }
        }
        VpnSplitTunnelConfig.apply(
            applier = applier,
            mode = settings.splitTunnelMode,
            packages = settings.splitTunnelPackages,
            selfPackageName = packageName,
        )
    }

    private fun currentRemarkForNotification(): String = when (val state = vpnController.vpnState.value) {
        is VpnState.Connected -> state.nodeRemark
        is VpnState.Connecting -> state.nodeRemark
        else -> activeNodeRemark ?: getString(R.string.app_name)
    }

    private fun refreshNotification() {
        val state = vpnController.vpnState.value
        val remark = when (state) {
            is VpnState.Connected -> state.nodeRemark
            is VpnState.Connecting -> state.nodeRemark
            else -> activeNodeRemark ?: getString(R.string.app_name)
        }
        runCatching {
            notificationHelper.updateNotification(remark, vpnController.trafficFlow.value)
        }
    }

    private fun startMetricsJob(metricsPort: Int) {
        metricsJob?.cancel()
        metricsJob = serviceScope.launch { runMetricsLoop(metricsPort) }
    }

    private fun startLogTailJob(file: File) {
        logTailJob?.cancel()
        val initialPosition = if (file.isFile) file.length() else 0L
        logTailJob = serviceScope.launch { tailLogFile(file, initialPosition) }
    }

    private fun startHandoverMonitor() {
        try {
            handoverMonitor.start {
                serviceScope.launch { vpnController.onDefaultNetworkChanged() }
            }
        } catch (_: Throwable) {
            Unit
        }
    }

    private fun stopAuxiliaryJobs() {
        metricsJob?.cancel()
        metricsJob = null
        logTailJob?.cancel()
        logTailJob = null
        if (::handoverMonitor.isInitialized) handoverMonitor.stop()
    }

    private suspend fun runMetricsLoop(metricsPort: Int) {
        val client = okHttpClient.newBuilder()
            .connectTimeout(METRICS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(METRICS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .writeTimeout(METRICS_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
        var previousCounters: ProxyTrafficCounters? = null
        var previousSnapshot = TrafficSnapshot()
        var lastPollMs = SystemClock.elapsedRealtime() - METRICS_INTERVAL_MS
        while (currentCoroutineContext().isActive) {
            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - lastPollMs).coerceAtLeast(1L)
            lastPollMs = now
            val counters = fetchProxyTraffic(client, metricsPort)
            if (counters != null) {
                val snapshot = XrayMetricsParser.computeSnapshot(
                    current = counters,
                    previous = previousCounters,
                    previousSnapshot = previousSnapshot,
                    elapsedMs = elapsed,
                )
                previousCounters = counters
                previousSnapshot = snapshot
                vpnController.updateTrafficSnapshot(snapshot)
                refreshNotification()
            }
            delay(METRICS_INTERVAL_MS)
        }
    }

    private fun fetchProxyTraffic(
        client: OkHttpClient,
        metricsPort: Int,
    ): ProxyTrafficCounters? {
        val request = Request.Builder()
            .url("http://127.0.0.1:$metricsPort/debug/vars")
            .get()
            .build()
        return try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    null
                } else {
                    val body = response.body?.string()
                    if (body.isNullOrBlank()) null else XrayMetricsParser.parseProxyTraffic(body)
                }
            }
        } catch (_: Throwable) {
            null
        }
    }

    private suspend fun tailLogFile(file: File, initialPosition: Long) {
        var position = initialPosition
        val pending = ByteArrayOutputStream()
        while (currentCoroutineContext().isActive) {
            try {
                if (!file.exists()) {
                    if (position != 0L) {
                        position = 0L
                        pending.reset()
                    }
                } else {
                    val length = file.length()
                    if (length < position) {
                        position = 0L
                        pending.reset()
                    }
                    if (length > position) {
                        RandomAccessFile(file, "r").use { raf ->
                            raf.seek(position)
                            val buffer = ByteArray(LOG_READ_CHUNK)
                            var remaining = length - position
                            while (remaining > 0L) {
                                val toRead = minOf(remaining, buffer.size.toLong()).toInt()
                                val read = raf.read(buffer, 0, toRead)
                                if (read <= 0) break
                                pending.write(buffer, 0, read)
                                position += read
                                remaining -= read
                            }
                        }
                        val data = pending.toByteArray()
                        var lastNewline = -1
                        for (index in data.indices) {
                            if (data[index] == NEWLINE_BYTE) lastNewline = index
                        }
                        if (lastNewline >= 0) {
                            val complete = String(data, 0, lastNewline + 1, Charsets.UTF_8)
                            complete.lineSequence().forEach { rawLine ->
                                val line = rawLine.trimEnd('\r')
                                if (line.isNotEmpty()) logRingBuffer.append(line)
                            }
                            pending.reset()
                            val tailStart = lastNewline + 1
                            if (tailStart < data.size) {
                                pending.write(data, tailStart, data.size - tailStart)
                            }
                        } else if (pending.size() > MAX_PENDING_LOG_BYTES) {
                            val text = String(pending.toByteArray(), Charsets.UTF_8)
                            if (text.isNotEmpty()) logRingBuffer.append(text)
                            pending.reset()
                        }
                    }
                }
            } catch (_: Throwable) {
                Unit
            }
            delay(LOG_TAIL_INTERVAL_MS)
        }
    }

    companion object {
        private const val TAG = "GappVpnService"
        private const val IPV4_ADDRESS = "10.10.14.1"
        private const val IPV4_PREFIX = 24
        private const val IPV4_ROUTE = "0.0.0.0"
        private const val DNS_ADDRESS = "10.10.14.2"
        private const val IPV6_ADDRESS = "fd00::1"
        private const val IPV6_PREFIX = 64
        private const val IPV6_ROUTE = "::"
        private const val SESSION_NAME = "Gapp"
        private const val LOG_FILE_NAME = "xray.log"
        private const val METRICS_INTERVAL_MS = 1_000L
        private const val METRICS_TIMEOUT_SEC = 2L
        private const val LOG_TAIL_INTERVAL_MS = 500L
        private const val LOG_READ_CHUNK = 8 * 1024
        private const val MAX_PENDING_LOG_BYTES = 64 * 1024
        private val NEWLINE_BYTE: Byte = '\n'.code.toByte()
    }
}
