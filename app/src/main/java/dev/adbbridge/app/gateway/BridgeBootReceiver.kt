package dev.adbbridge.app.gateway

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.adbbridge.app.AdbBridgeApp

/**
 * Restores previously active gateway / qr-proxy tunnel / local 5555 ADB service on boot or app update,
 * strictly gated by the user's explicit `autoStartOnBoot` preference (off by default, zero idle work).
 */
class BridgeBootReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action !in SUPPORTED_ACTIONS) return

        val app = context.applicationContext as? AdbBridgeApp ?: return
        val store = app.configStore
        val keepAlive = store.loadKeepAliveConfig()
        val isPackageReplaced = action == Intent.ACTION_MY_PACKAGE_REPLACED

        val wantHttp = store.isDesiredHttpGatewayRunning()
        val wantTunnel = store.isDesiredTunnelRunning()
        val wantLocal5555 = !isPackageReplaced && keepAlive.autoStartOnBoot && keepAlive.autoEnableLocal5555OnBoot

        val shouldRestore = if (isPackageReplaced) {
            keepAlive.autoRecoverOnKill && (wantHttp || wantTunnel)
        } else {
            keepAlive.autoStartOnBoot && (wantHttp || wantTunnel || wantLocal5555)
        }

        if (shouldRestore) {
            runCatching {
                BridgeGatewayService.restoreSaved(context.applicationContext, includeBootLocal5555 = wantLocal5555)
            }
        }
    }

    companion object {
        private val SUPPORTED_ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON"
        )
    }
}
