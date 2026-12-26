package dev.adbbridge.app.gateway

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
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
import kotlinx.coroutines.launch

/**
 * Unified foreground keeper service hosting:
 * 1) Local LAN HTTP Gateway (`BridgeHttpServer`)
 * 2) Native `qr-proxy` v2 Reverse Tunnel (`QrProxyTunnelManager`)
 *
 * Each subsystem can be started/stopped independently; the foreground notification stays alive
 * as long as either subsystem is active and updates live with protocol/status details.
 */
class BridgeGatewayService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tunnelObserverJob: Job? = null
    @Volatile private var foregroundActive = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as AdbBridgeApp
        ensureTunnelObserver(app)

        when (intent?.action) {
            ACTION_STOP -> {
                stopHttpGateway(app)
                refreshForegroundOrStop(app)
                return START_NOT_STICKY
            }

            ACTION_STOP_TUNNEL -> {
                app.qrProxyTunnel.stop()
                refreshForegroundOrStop(app)
                return START_NOT_STICKY
            }

            ACTION_STOP_ALL -> {
                stopHttpGateway(app)
                app.qrProxyTunnel.stop()
                shutdownService()
                return START_NOT_STICKY
            }

            ACTION_START_TUNNEL -> {
                enterForeground(app)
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
                }
                refreshForegroundOrStop(app)
                return START_NOT_STICKY
            }

            else -> {
                enterForeground(app)
                val cfg = app.configStore.load()
                val lanIp = app.adbEngine.getLocalLanIp().ifBlank { "127.0.0.1" }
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
                    app.updateGatewayStatus(
                        GatewayRuntimeStatus(
                            running = false,
                            port = cfg.port,
                            lanIp = lanIp,
                            lastError = ex.message ?: "启动 HTTP 网关失败"
                        )
                    )
                }
                refreshForegroundOrStop(app)
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        val app = application as AdbBridgeApp
        tunnelObserverJob?.cancel()
        serviceScope.cancel()
        stopHttpGateway(app)
        app.qrProxyTunnel.stop()
        foregroundActive = false
        super.onDestroy()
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
                }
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
    }

    private fun refreshForegroundOrStop(app: AdbBridgeApp) {
        val httpRunning = app.gatewayStatus.value.running
        val tunnelRunning = app.qrProxyTunnel.isRunning()
        if (!httpRunning && !tunnelRunning) {
            shutdownService()
            return
        }
        ensureChannel()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(NOTIFICATION_ID, buildNotification(app))
    }

    private fun shutdownService() {
        foregroundActive = false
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
                description = "AdbBridge 局域网网关与 qr-proxy 内网穿透运行状态"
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

        val title = when {
            httpStatus.running && tunnelStatus.running -> "AdbBridge 网关与内网穿透运行中"
            tunnelStatus.running -> "AdbBridge 内网穿透 · ${tunnelStatus.statusLabel}"
            else -> {
                val modeLabel = if (cfg.readOnly) "只读模式" else "全控模式"
                "AdbBridge 网关运行中 ($modeLabel)"
            }
        }

        val parts = buildList {
            if (httpStatus.running) {
                val ip = httpStatus.lanIp.ifBlank { "127.0.0.1" }
                add("HTTP http://$ip:${httpStatus.port}")
            }
            if (tunnelStatus.running) {
                add("qr-proxy ${tunnelStatus.statusLabel} (${tunnelStatus.serverAddr})")
            }
        }
        val bodyText = parts.joinToString(" · ").ifBlank { "后台网关服务待命中" }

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

        private const val EXTRA_SERVER_ADDR = "extra_server_addr"
        private const val EXTRA_WS_URL = "extra_ws_url"
        private const val EXTRA_TLS_SNI = "extra_tls_sni"
        private const val EXTRA_CERT_FP = "extra_cert_fp"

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
    }
}
