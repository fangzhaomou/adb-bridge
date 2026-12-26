package dev.adbbridge.app

import android.app.Application
import android.content.ComponentCallbacks2
import dev.adbbridge.app.data.adb.AdbEngine
import dev.adbbridge.app.data.model.ApiAuditEntry
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.model.KeepAliveStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import dev.adbbridge.app.data.tunnel.QrProxyApiClient
import dev.adbbridge.app.data.tunnel.QrProxyTunnelManager
import dev.adbbridge.app.gateway.BridgeHttpServer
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

    val keepAliveManager: KeepAliveManager by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        KeepAliveManager(this, configStore)
    }

    val keepAliveStatus: StateFlow<KeepAliveStatus>
        get() = keepAliveManager.status

    private val _gatewayStatus = MutableStateFlow(GatewayRuntimeStatus())
    val gatewayStatus: StateFlow<GatewayRuntimeStatus> = _gatewayStatus.asStateFlow()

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
    }

    fun clearAuditLogs() {
        _auditLogs.value = emptyList()
    }
}
