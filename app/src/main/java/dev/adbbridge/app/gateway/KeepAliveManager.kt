package dev.adbbridge.app.gateway

import android.annotation.SuppressLint
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import dev.adbbridge.app.data.model.KeepAliveStatus
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Manages scoped background keep-alive resources for `BridgeGatewayService`:
 * - Acquires `PARTIAL_WAKE_LOCK` and `WIFI_MODE_FULL_LOW_LATENCY` ONLY while HTTP Gateway or qr-proxy is running
 * - Releases locks strictly when all services stop (zero idle drain)
 * - Probes system battery optimization whitelist & App Standby Bucket accurately
 * - Builds safe system/OEM settings intents (HyperOS/MIUI AutoStart + Battery Optimization fallback)
 */
class KeepAliveManager(
    context: Context,
    private val configStore: BridgeConfigStore
) {
    private val appContext = context.applicationContext
    private val powerManager by lazy {
        appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val wifiManager by lazy {
        appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    }
    private val usageStatsManager by lazy {
        appContext.getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager
    }

    private val lock = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    @Volatile private var floatingVisibleProvider: () -> Boolean = { false }

    private val _status = MutableStateFlow(snapshotStatus())
    val status: StateFlow<KeepAliveStatus> = _status.asStateFlow()

    fun bindFloatingVisibleProvider(provider: () -> Boolean) {
        floatingVisibleProvider = provider
    }

    fun isIgnoringBatteryOptimizations(): Boolean {
        return runCatching {
            powerManager?.isIgnoringBatteryOptimizations(appContext.packageName) == true
        }.getOrDefault(false)
    }

    fun canDrawOverlays(): Boolean {
        return runCatching { Settings.canDrawOverlays(appContext) }.getOrDefault(false)
    }

    fun buildOverlayPermissionIntent(): Intent {
        val direct = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${appContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return if (direct.resolveActivity(appContext.packageManager) != null) direct else buildAppDetailsIntent()
    }

    fun getStandbyBucketLabel(): String {
        val bucket = runCatching { usageStatsManager?.appStandbyBucket ?: -1 }.getOrDefault(-1)
        return formatStandbyBucketLabel(bucket)
    }

    fun refreshStatus(lastMessage: String? = null): KeepAliveStatus {
        val next = snapshotStatus(lastMessage = lastMessage ?: _status.value.lastMessage)
        _status.value = next
        return next
    }

    @SuppressLint("WakelockTimeout")
    fun acquireLocks() {
        synchronized(lock) {
            if (wakeLock?.isHeld != true) {
                runCatching {
                    val wl = powerManager?.newWakeLock(
                        PowerManager.PARTIAL_WAKE_LOCK,
                        WAKE_LOCK_TAG
                    )?.apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                    wakeLock = wl
                }
            }
            if (wifiLock?.isHeld != true) {
                runCatching {
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                    } else {
                        @Suppress("DEPRECATION")
                        WifiManager.WIFI_MODE_FULL_HIGH_PERF
                    }
                    val wl = wifiManager?.createWifiLock(mode, WIFI_LOCK_TAG)?.apply {
                        setReferenceCounted(false)
                        acquire()
                    }
                    wifiLock = wl
                }
            }
        }
        refreshStatus()
    }

    fun releaseLocks() {
        synchronized(lock) {
            runCatching {
                wakeLock?.let { if (it.isHeld) it.release() }
            }
            wakeLock = null
            runCatching {
                wifiLock?.let { if (it.isHeld) it.release() }
            }
            wifiLock = null
        }
        refreshStatus()
    }

    fun areLocksHeld(): Boolean = synchronized(lock) {
        wakeLock?.isHeld == true || wifiLock?.isHeld == true
    }

    @SuppressLint("BatteryLife")
    fun buildRequestIgnoreBatteryOptimizationIntent(): Intent {
        val pkgUri = Uri.parse("package:${appContext.packageName}")
        val direct = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (direct.resolveActivity(appContext.packageManager) != null) return direct

        val settingsList = Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (settingsList.resolveActivity(appContext.packageManager) != null) return settingsList

        return buildAppDetailsIntent()
    }

    fun buildOemAutoStartIntent(): Intent {
        val candidates = listOf(
            // Xiaomi HyperOS / MIUI
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.miui.securitycenter", "com.miui.powercenter.PowerSettings"),
            // ColorOS / Realme / OnePlus
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"),
            // vivo / iQOO
            ComponentName("com.iqoo.secure", "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            // Huawei / Honor
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.hihonor.systemmanager", "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            // Samsung
            ComponentName("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity")
        )
        for (cn in candidates) {
            val intent = Intent().apply {
                component = cn
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (intent.resolveActivity(appContext.packageManager) != null) {
                return intent
            }
        }
        return buildAppDetailsIntent()
    }

    fun buildAppDetailsIntent(): Intent =
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.parse("package:${appContext.packageName}")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    private fun snapshotStatus(lastMessage: String = ""): KeepAliveStatus {
        val wlHeld: Boolean
        val wifiHeld: Boolean
        synchronized(lock) {
            wlHeld = wakeLock?.isHeld == true
            wifiHeld = wifiLock?.isHeld == true
        }
        return KeepAliveStatus(
            ignoringBatteryOptimizations = isIgnoringBatteryOptimizations(),
            overlayPermissionGranted = canDrawOverlays(),
            floatingWindowVisible = runCatching { floatingVisibleProvider() }.getOrDefault(false),
            wakeLockHeld = wlHeld,
            wifiLockHeld = wifiHeld,
            standbyBucketLabel = getStandbyBucketLabel(),
            rootExemptApplied = configStore.hasAppliedRootKeepAlive(),
            lastMessage = lastMessage
        )
    }

    companion object {
        private const val WAKE_LOCK_TAG = "dev.adbbridge.app:GatewayWakeLock"
        private const val WIFI_LOCK_TAG = "dev.adbbridge.app:GatewayWifiLock"

        fun formatStandbyBucketLabel(bucket: Int): String = when (bucket) {
            UsageStatsManager.STANDBY_BUCKET_ACTIVE -> "活跃"
            UsageStatsManager.STANDBY_BUCKET_WORKING_SET -> "工作集"
            UsageStatsManager.STANDBY_BUCKET_FREQUENT -> "常用"
            UsageStatsManager.STANDBY_BUCKET_RARE -> "极少"
            45 -> "受限" // STANDBY_BUCKET_RESTRICTED (API 30+)
            else -> "标准"
        }
    }
}
