package dev.adbbridge.app.gateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import dev.adbbridge.app.AdbBridgeApp
import dev.adbbridge.app.MainActivity
import dev.adbbridge.app.R
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.tunnel.QrProxyCrypto
import dev.adbbridge.app.data.tunnel.ResolvedTunnelEndpoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Resilient foreground keeper service hosting:
 * 1) Local LAN HTTP Gateway (`BridgeHttpServer`)
 * 2) Native `qr-proxy` v2 Reverse Tunnel (`QrProxyTunnelManager`)
 *
 * Background resilience features:
 * - Scoped `PARTIAL_WAKE_LOCK` + `WIFI_MODE_FULL_LOW_LATENCY` held ONLY while active and strictly released on stop
 * - `START_STICKY` automatic process recovery based on persisted desired running intents
 * - Live `ConnectivityManager.NetworkCallback` to refresh LAN IP & notification on Wi-Fi reconnect
 */
class BridgeGatewayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tunnelObserverJob: Job? = null
    private var restoreJob: Job? = null
    private var networkRefreshJob: Job? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var foregroundActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as AdbBridgeApp
        ensureTunnelObserver(app)

        val action = intent?.action
        when (action) {
            null, ACTION_RESTORE_SAVED -> {
                val includeBootLocal5555 = intent?.getBooleanExtra(EXTRA_INCLUDE_BOOT_5555, false) == true
                handleRestoreSaved(app, isSystemRestart = action == null, includeBootLocal5555 = includeBootLocal5555)
                return stickyReturnMode(app)
            }

            ACTION_SYNC_LOCKS -> {
                if (hasAnyActiveSubsystem(app)) {
                    syncKeepAliveLocks(app)
                    refreshForegroundOrStop(app)
                } else {
                    app.keepAliveManager.releaseLocks()
                    unregisterNetworkMonitor()
                    shutdownService(app)
                }
                return stickyReturnMode(app)
            }

            ACTION_STOP -> {
                app.configStore.setDesiredHttpGatewayRunning(false)
                stopHttpGateway(app)
                refreshForegroundOrStop(app)
                return stickyReturnMode(app)
            }

            ACTION_STOP_TUNNEL -> {
                app.configStore.setDesiredTunnelRunning(false)
                app.qrProxyTunnel.stop()
                refreshForegroundOrStop(app)
                return stickyReturnMode(app)
            }

            ACTION_STOP_ALL -> {
                app.configStore.setDesiredHttpGatewayRunning(false)
                app.configStore.setDesiredTunnelRunning(false)
                stopHttpGateway(app)
                app.qrProxyTunnel.stop()
                shutdownService(app)
                return START_NOT_STICKY
            }

            ACTION_START_TUNNEL -> {
                enterForeground(app)
                app.configStore.setDesiredTunnelRunning(true)
                val qrConfig = app.configStore.loadQrProxyConfig()
                val explicitAddr = intent.getStringExtra(EXTRA_SERVER_ADDR).orEmpty()
                val endpoint = if (explicitAddr.isNotBlank()) {
                    ResolvedTunnelEndpoint(
                        serverAddr = explicitAddr,
                        wsUrl = intent.getStringExtra(EXTRA_WS_URL).orEmpty(),
                        tlsServerName = intent.getStringExtra(EXTRA_TLS_SNI).orEmpty(),
                        certFingerprint = intent.getStringExtra(EXTRA_CERT_FP).orEmpty(),
                        publicDisplayHost = explicitAddr.substringBeforeLast(':')
                    )
                } else {
                    QrProxyCrypto.resolveEffectiveTunnelEndpoint(qrConfig, null)
                }
                runCatching {
                    app.qrProxyTunnel.start(qrConfig, endpoint)
                }.onFailure {
                    app.configStore.setDesiredTunnelRunning(false)
                }
                refreshForegroundOrStop(app)
                return stickyReturnMode(app)
            }

            else -> {
                enterForeground(app)
                app.configStore.setDesiredHttpGatewayRunning(true)
                startHttpGateway(app)
                refreshForegroundOrStop(app)
                return stickyReturnMode(app)
            }
        }
    }

    override fun onDestroy() {
        val app = application as AdbBridgeApp
        restoreJob?.cancel()
        networkRefreshJob?.cancel()
        tunnelObserverJob?.cancel()
        serviceScope.cancel()
        unregisterNetworkMonitor()
        app.keepAliveManager.releaseLocks()
        stopHttpGateway(app)
        app.qrProxyTunnel.stop()
        foregroundActive = false
        super.onDestroy()
    }

    private fun handleRestoreSaved(
        app: AdbBridgeApp,
        isSystemRestart: Boolean,
        includeBootLocal5555: Boolean
    ) {
        val keepAlive = app.configStore.loadKeepAliveConfig()
        val wantHttp = app.configStore.isDesiredHttpGatewayRunning()
        val wantTunnel = app.configStore.isDesiredTunnelRunning()
        if (isSystemRestart && !keepAlive.autoRecoverOnKill) {
            shutdownService(app)
            return
        }
        if (!wantHttp && !wantTunnel && !includeBootLocal5555) {
            shutdownService(app)
            return
        }

        enterForeground(app)
        restoreJob?.cancel()
        restoreJob = serviceScope.launch(Dispatchers.IO) {
            if (includeBootLocal5555) {
                runCatching { app.adbEngine.setLocalWirelessAdb(enable = true, port = 5555) }
                    .getOrNull()?.onSuccess { app.updateLocalWirelessStatus(it) }
            }
            if (wantHttp && !app.gatewayStatus.value.running) {
                startHttpGateway(app)
            }
            if (wantTunnel && !app.qrProxyTunnel.isRunning()) {
                val qrCfg = app.configStore.loadQrProxyConfig()
                if (qrCfg.isConfigured) {
                    val discovered = runCatching { app.qrProxyApi.fetchStatus(qrCfg).getOrNull() }.getOrNull()
                    val ep = QrProxyCrypto.resolveEffectiveTunnelEndpoint(qrCfg, discovered)
                    runCatching { app.qrProxyTunnel.start(qrCfg, ep) }
                } else {
                    app.configStore.setDesiredTunnelRunning(false)
                }
            }
            serviceScope.launch {
                refreshForegroundOrStop(app)
            }
        }
    }

    private fun startHttpGateway(app: AdbBridgeApp) {
        val cfg = app.configStore.load()
        val lanIp = app.adbEngine.getLocalLanIp(forceRefresh = true).ifBlank { "127.0.0.1" }
        runCatching {
            app.httpServer.start(cfg.port)
            app.updateGatewayStatus(
                GatewayRuntimeStatus(
                    running = true,
                    port = cfg.port,
                    lanIp = lanIp,
                    startedAtMillis = System.currentTimeMillis(),
                    lastError = ""
                )
            )
        }.onFailure { ex ->
            app.configStore.setDesiredHttpGatewayRunning(false)
            app.updateGatewayStatus(
                GatewayRuntimeStatus(
                    running = false,
                    port = cfg.port,
                    lanIp = lanIp,
                    lastError = ex.message ?: "启动 HTTP 网关失败"
                )
            )
        }
    }

    private fun ensureTunnelObserver(app: AdbBridgeApp) {
        if (tunnelObserverJob != null) return
        tunnelObserverJob = serviceScope.launch {
            var initialized = false
            app.qrProxyTunnel.runtime.collect {
                if (!initialized) {
                    initialized = true
                    return@collect
                }
                if (foregroundActive) {
                    refreshForegroundOrStop(app)
                } else {
                    app.syncFloatingOverlay()
                }
            }
        }
    }

    private fun registerNetworkMonitor(app: AdbBridgeApp) {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = scheduleNetworkRefresh(app)
            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = scheduleNetworkRefresh(app)
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }
    }

    private fun unregisterNetworkMonitor() {
        val cb = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(cb) }
    }

    private fun scheduleNetworkRefresh(app: AdbBridgeApp) {
        networkRefreshJob?.cancel()
        networkRefreshJob = serviceScope.launch(Dispatchers.IO) {
            delay(800)
            val newIp = app.adbEngine.getLocalLanIp(forceRefresh = true)
            val cur = app.gatewayStatus.value
            if (cur.running && newIp.isNotBlank() && cur.lanIp != newIp) {
                app.updateGatewayStatus(cur.copy(lanIp = newIp))
            }
            serviceScope.launch {
                if (foregroundActive) refreshForegroundOrStop(app)
            }
        }
    }

    private fun stopHttpGateway(app: AdbBridgeApp) {
        app.httpServer.stop()
        app.updateGatewayStatus(
            GatewayRuntimeStatus(
                running = false,
                port = app.configStore.load().port,
                lanIp = app.adbEngine.getLocalLanIp()
            )
        )
    }

    private fun hasAnyActiveSubsystem(app: AdbBridgeApp): Boolean =
        app.gatewayStatus.value.running || app.qrProxyTunnel.isRunning()

    private fun stickyReturnMode(app: AdbBridgeApp): Int {
        val wantRecover = app.configStore.loadKeepAliveConfig().autoRecoverOnKill
        val activeOrRestoring = hasAnyActiveSubsystem(app) || restoreJob?.isActive == true
        return if (wantRecover && activeOrRestoring) START_STICKY else START_NOT_STICKY
    }

    private fun syncKeepAliveLocks(app: AdbBridgeApp) {
        val active = hasAnyActiveSubsystem(app)
        val shouldHold = active && app.configStore.loadKeepAliveConfig().holdWakeAndWifiLock
        if (shouldHold) {
            app.keepAliveManager.acquireLocks()
        } else {
            app.keepAliveManager.releaseLocks()
        }
    }

    private fun enterForeground(app: AdbBridgeApp) {
        ensureChannel()
        val notification = buildNotification(app)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundActive = true
        registerNetworkMonitor(app)
    }

    private fun refreshForegroundOrStop(app: AdbBridgeApp) {
        val active = hasAnyActiveSubsystem(app)
        if (!active && restoreJob?.isActive != true) {
            shutdownService(app)
            return
        }
        syncKeepAliveLocks(app)
        registerNetworkMonitor(app)
        app.syncFloatingOverlay()
        ensureChannel()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(app))
    }

    private fun shutdownService(app: AdbBridgeApp) {
        foregroundActive = false
        unregisterNetworkMonitor()
        app.keepAliveManager.releaseLocks()
        app.syncFloatingOverlay()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AdbBridge 网关与内网穿透",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "AdbBridge 局域网网关、qr-proxy 内网穿透与后台保活状态"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(app: AdbBridgeApp): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopAllIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BridgeGatewayService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val httpStatus = app.gatewayStatus.value
        val tunnelStatus = app.qrProxyTunnel.runtime.value
        val cfg = app.configStore.load()
        val locksHeld = app.keepAliveManager.areLocksHeld()

        val title = when {
            httpStatus.running && tunnelStatus.running -> "AdbBridge 网关与内网穿透运行中"
            tunnelStatus.running -> "AdbBridge 内网穿透 · ${tunnelStatus.statusLabel}"
            httpStatus.running -> {
                val modeLabel = if (cfg.readOnly) "只读模式" else "全控模式"
                "AdbBridge 网关运行中 ($modeLabel)"
            }
            else -> "AdbBridge 正在恢复后台服务..."
        }

        val parts = buildList {
            if (httpStatus.running) {
                val ip = httpStatus.lanIp.ifBlank { "127.0.0.1" }
                add("HTTP http://$ip:${httpStatus.port}")
            }
            if (tunnelStatus.running) {
                add("qr-proxy ${tunnelStatus.statusLabel}")
            }
            if (locksHeld) {
                add("锁屏保活中")
            }
        }
        val bodyText = parts.joinToString(" · ").ifBlank { "后台服务守护中" }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle(title)
            .setContentText(bodyText)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "全部停止", stopAllIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "adb_bridge_gateway_channel"
        private const val NOTIFICATION_ID = 18686
        const val ACTION_START = "dev.adbbridge.app.action.START_GATEWAY"
        const val ACTION_STOP = "dev.adbbridge.app.action.STOP_GATEWAY"
        const val ACTION_START_TUNNEL = "dev.adbbridge.app.action.START_TUNNEL"
        const val ACTION_STOP_TUNNEL = "dev.adbbridge.app.action.STOP_TUNNEL"
        const val ACTION_STOP_ALL = "dev.adbbridge.app.action.STOP_ALL_GATEWAY"
        const val ACTION_RESTORE_SAVED = "dev.adbbridge.app.action.RESTORE_SAVED_GATEWAY"
        const val ACTION_SYNC_LOCKS = "dev.adbbridge.app.action.SYNC_KEEP_ALIVE_LOCKS"

        private const val EXTRA_SERVER_ADDR = "extra_server_addr"
        private const val EXTRA_WS_URL = "extra_ws_url"
        private const val EXTRA_TLS_SNI = "extra_tls_sni"
        private const val EXTRA_CERT_FP = "extra_cert_fp"
        private const val EXTRA_INCLUDE_BOOT_5555 = "extra_include_boot_5555"

        fun start(context: Context) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_START
            }
            context.startForegroundService(intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_STOP
            }
            context.startService(intent)
        }

        fun startTunnel(context: Context, endpoint: ResolvedTunnelEndpoint) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_START_TUNNEL
                putExtra(EXTRA_SERVER_ADDR, endpoint.serverAddr)
                putExtra(EXTRA_WS_URL, endpoint.wsUrl)
                putExtra(EXTRA_TLS_SNI, endpoint.tlsServerName)
                putExtra(EXTRA_CERT_FP, endpoint.certFingerprint)
            }
            context.startForegroundService(intent)
        }

        fun stopTunnel(context: Context) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_STOP_TUNNEL
            }
            context.startService(intent)
        }

        fun stopAll(context: Context) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_STOP_ALL
            }
            runCatching { context.startService(intent) }
        }

        fun restoreSaved(context: Context, includeBootLocal5555: Boolean = false) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_RESTORE_SAVED
                putExtra(EXTRA_INCLUDE_BOOT_5555, includeBootLocal5555)
            }
            context.startForegroundService(intent)
        }

        fun syncLocks(context: Context) {
            val intent = Intent(context, BridgeGatewayService::class.java).apply {
                action = ACTION_SYNC_LOCKS
            }
            runCatching { context.startService(intent) }
        }
    }
}
