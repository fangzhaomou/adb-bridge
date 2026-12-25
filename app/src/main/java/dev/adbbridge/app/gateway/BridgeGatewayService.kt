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

class BridgeGatewayService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val app = application as AdbBridgeApp
        when (intent?.action) {
            ACTION_STOP -> {
                app.httpServer.stop()
                app.updateGatewayStatus(
                    GatewayRuntimeStatus(
                        running = false,
                        port = app.configStore.load().port,
                        lanIp = app.adbEngine.getLocalLanIp()
                    )
                )
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val cfg = app.configStore.load()
                val lanIp = app.adbEngine.getLocalLanIp().ifBlank { "127.0.0.1" }
                ensureChannel()
                val notification = buildNotification(lanIp, cfg.port, cfg.readOnly)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }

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
                            lastError = ex.message ?: "启动 HTTP 服务失败"
                        )
                    )
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
                return START_NOT_STICKY
            }
        }
    }

    override fun onDestroy() {
        val app = application as AdbBridgeApp
        app.httpServer.stop()
        app.updateGatewayStatus(
            app.gatewayStatus.value.copy(running = false)
        )
        super.onDestroy()
    }

    private fun ensureChannel() {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (manager.getNotificationChannel(CHANNEL_ID) == null) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "AdbBridge 局域网 API 网关",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "AdbBridge 远程设备控制网关运行状态"
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(lanIp: String, port: Int, readOnly: Boolean): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, BridgeGatewayService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val modeLabel = if (readOnly) "只读模式" else "全控模式"
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setContentTitle("AdbBridge 网关运行中 ($modeLabel)")
            .setContentText("监听 http://$lanIp:$port · 需 Bearer Token 鉴权")
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(0, "停止网关", stopIntent)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "adb_bridge_gateway_channel"
        private const val NOTIFICATION_ID = 18686
        const val ACTION_START = "dev.adbbridge.app.action.START_GATEWAY"
        const val ACTION_STOP = "dev.adbbridge.app.action.STOP_GATEWAY"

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
    }
}
