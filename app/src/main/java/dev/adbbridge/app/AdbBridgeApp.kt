package dev.adbbridge.app

import android.app.Application
import android.content.ComponentCallbacks2
import dev.adbbridge.app.data.adb.AdbEngine
import dev.adbbridge.app.data.model.ApiAuditEntry
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.model.KeepAliveStatus
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import dev.adbbridge.app.data.tunnel.QrProxyApiClient
import dev.adbbridge.app.data.tunnel.QrProxyTunnelManager
import dev.adbbridge.app.gateway.BridgeGatewayService
import dev.adbbridge.app.gateway.BridgeHttpServer
import dev.adbbridge.app.gateway.FloatingStatusOverlay
import dev.adbbridge.app.gateway.KeepAliveManager
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Zero-I/O Application startup: all heavy subsystems (ConfigStore, AdbEngine, LAN HTTP Gateway)
 * initialize lazily on demand so cold start does ZERO disk/network/classloading work on Main Thread.
 */
class AdbBridgeApp : Application() {

    val configStore: BridgeConfigStore by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BridgeConfigStore(this)
    }

    val adbEngine: AdbEngine by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        AdbEngine(this, configStore)
    }

    val httpServer: BridgeHttpServer by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        BridgeHttpServer(
            appContext = this,
            engine = adbEngine,
            configStore = configStore,
            onAudit = { entry ->
                _auditLogs.update { prev -> (listOf(entry) + prev).take(100) }
            }
        )
    }

    val qrProxyApi: QrProxyApiClient by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        QrProxyApiClient()
    }

    val qrProxyTunnel: QrProxyTunnelManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        QrProxyTunnelManager(this)
    }

    val qrProxyRuntime: StateFlow<QrProxyTunnelRuntime>
        get() = qrProxyTunnel.runtime

    @Volatile private var floatingOverlayInitialized = false

    val keepAliveManager: KeepAliveManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        KeepAliveManager(this, configStore).also { mgr ->
            mgr.bindFloatingVisibleProvider {
                floatingOverlayInitialized && floatingOverlay.isVisible
            }
        }
    }

    val keepAliveStatus: StateFlow<KeepAliveStatus>
        get() = keepAliveManager.status

    val floatingOverlay: FloatingStatusOverlay by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        floatingOverlayInitialized = true
        FloatingStatusOverlay(
            context = this,
            configStore = configStore,
            onStopAllServices = { BridgeGatewayService.stopAll(this) },
            onHideOverlay = {
                val cur = configStore.loadKeepAliveConfig()
                configStore.saveKeepAliveConfig(cur.copy(floatingWindowEnabled = false))
                syncFloatingOverlay()
                keepAliveManager.refreshStatus()
            },
            onVisibilityChanged = {
                keepAliveManager.refreshStatus()
            }
        )
    }

    private val _gatewayStatus = MutableStateFlow(GatewayRuntimeStatus())
    val gatewayStatus: StateFlow<GatewayRuntimeStatus> = _gatewayStatus.asStateFlow()

    private val _localWirelessStatus = MutableStateFlow(LocalWirelessAdbStatus())
    val localWirelessStatus: StateFlow<LocalWirelessAdbStatus> = _localWirelessStatus.asStateFlow()

    private val _auditLogs = MutableStateFlow<List<ApiAuditEntry>>(emptyList())
    val auditLogs: StateFlow<List<ApiAuditEntry>> = _auditLogs.asStateFlow()

    private val _memoryTrimSignals = MutableSharedFlow<Int>(extraBufferCapacity = 1)
    val memoryTrimSignals: SharedFlow<Int> = _memoryTrimSignals.asSharedFlow()

    override fun onCreate() {
        super.onCreate()
        // Intentionally empty: zero blocking I/O, zero network scan, zero HTTP server allocation on Main Thread.
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            runCatching { adbEngine.trimTransientCaches() }
            _memoryTrimSignals.tryEmit(level)
        }
    }

    fun updateGatewayStatus(status: GatewayRuntimeStatus) {
        _gatewayStatus.value = status
        syncFloatingOverlay()
    }

    fun updateLocalWirelessStatus(status: LocalWirelessAdbStatus) {
        _localWirelessStatus.value = status
        syncFloatingOverlay()
    }

    fun syncFloatingOverlay() {
        val cfg = configStore.loadKeepAliveConfig()
        if (!floatingOverlayInitialized && !cfg.floatingWindowEnabled) return
        floatingOverlay.sync(
            config = cfg,
            httpStatus = _gatewayStatus.value,
            tunnelRuntime = qrProxyTunnel.runtime.value,
            localAdb = _localWirelessStatus.value
        )
    }

    fun clearAuditLogs() {
        _auditLogs.value = emptyList()
    }
}
