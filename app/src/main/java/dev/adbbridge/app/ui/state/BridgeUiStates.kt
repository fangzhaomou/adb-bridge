package dev.adbbridge.app.ui.state

import android.graphics.Bitmap
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.ImageBitmap
import dev.adbbridge.app.data.model.AdbDeviceInfo
import dev.adbbridge.app.data.model.ApiAuditEntry
import dev.adbbridge.app.data.model.EnableWirelessResult
import dev.adbbridge.app.data.model.GatewayConfig
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.data.model.KeepAliveConfig
import dev.adbbridge.app.data.model.KeepAliveStatus
import dev.adbbridge.app.data.model.LanScanProgress
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.MdnsServiceInfo
import dev.adbbridge.app.data.model.PairAndProbeResult
import dev.adbbridge.app.data.model.PerfStats
import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyIssuedP2pToken
import dev.adbbridge.app.data.model.QrProxyServerStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.data.model.QuickShellCommand
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.model.SavedWirelessDevice
import dev.adbbridge.app.data.model.UiNodeInfo
import dev.adbbridge.app.data.scrcpy.ScrcpySessionState
import dev.adbbridge.app.data.scrcpy.ScrcpyStreamConfig
import dev.adbbridge.app.data.update.AppUpdateManifest
import dev.adbbridge.app.data.update.AppUpdatePatch
import dev.adbbridge.app.ui.theme.ThemeMode

enum class BridgeRoute {
    HOME_DEVICES,
    DEVICE_SHELL,
    DEVICE_SCRCPY,
    DEVICE_APPS,
    DEVICE_FILES,
    GATEWAY
}

sealed interface BridgeUiEvent {
    data class Toast(val message: String) : BridgeUiEvent
    data class Copy(val label: String, val text: String) : BridgeUiEvent
    data object RequestNotificationPermission : BridgeUiEvent
}

/** Lightweight root-level state — changes ONLY on route/theme/global-busy transitions (zero FPS/scan churn!). */
@Immutable
data class RootShellUiState(
    val route: BridgeRoute = BridgeRoute.HOME_DEVICES,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val isGlobalBusy: Boolean = false
)

/** Scoped Home screen state. */
@Immutable
data class HomeUiState(
    val adbVersion: String = "5038 TCP",
    val rootMode: Boolean = false,
    val lanIp: String = "",
    val perf: PerfStats = PerfStats(),
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val gatewayRunning: Boolean = false,
    val tunnelRunning: Boolean = false,
    val tunnelConnected: Boolean = false,
    val devices: List<AdbDeviceInfo> = emptyList(),
    val savedDevices: List<SavedWirelessDevice> = emptyList(),
    val mdnsServices: List<MdnsServiceInfo> = emptyList(),
    val lanScan: LanScanProgress = LanScanProgress(),
    val localWirelessAdb: LocalWirelessAdbStatus = LocalWirelessAdbStatus(),
    val lastWirelessResult: EnableWirelessResult? = null,
    val lastPairResult: PairAndProbeResult? = null,
    val lastConnectDiagnosis: String = "",
    val isBusy: Boolean = false,
    val connectingTargets: Set<String> = emptySet(),
    val isBatchConnecting: Boolean = false,
    val isPairing: Boolean = false,
    val isScanningMdns: Boolean = false,
    val isTogglingLocalWireless: Boolean = false,
    val isCheckingUpdate: Boolean = false,
    val availableUpdateVersion: String = ""
)

/** Scoped ADB Shell screen state. */
@Immutable
data class ShellUiState(
    val selectedSerial: String = "",
    val deviceTitle: String = "",
    val consoleOutput: String = "",
    val shellHistory: List<String> = emptyList(),
    val customQuickCommands: List<QuickShellCommand> = emptyList(),
    val logcatLines: List<String> = emptyList(),
    val uiNodes: List<UiNodeInfo> = emptyList(),
    val isBusy: Boolean = false
)

/** Scoped Scrcpy remote screen state (isolates 1s FPS ticks from all other screens!). */
@Immutable
data class ScrcpyUiState(
    val selectedSerial: String = "",
    val deviceTitle: String = "",
    val deviceScreenSize: String = "",
    val scrcpyConfig: ScrcpyStreamConfig = ScrcpyStreamConfig(),
    val scrcpyState: ScrcpySessionState = ScrcpySessionState(),
    val screenshotBitmap: Bitmap? = null,
    val isBusy: Boolean = false,
    val isCapturingScreen: Boolean = false,
    val isInstallingApk: Boolean = false
)

/** Scoped App Manager state (icons held in bounded LRU + evicted on leave/trim). */
@Immutable
data class AppsUiState(
    val selectedSerial: String = "",
    val deviceTitle: String = "",
    val installedApps: List<InstalledAppInfo> = emptyList(),
    val appIcons: Map<String, ImageBitmap> = emptyMap(),
    val isLoadingApps: Boolean = false,
    val isInstallingApk: Boolean = false,
    val isTransferringFile: Boolean = false,
    val isBusy: Boolean = false,
    val appsError: String = ""
)

/** Scoped Remote File Manager state. */
@Immutable
data class FilesUiState(
    val selectedSerial: String = "",
    val deviceTitle: String = "",
    val currentRemotePath: String = "/sdcard",
    val remoteFiles: List<RemoteFileEntry> = emptyList(),
    val isLoadingFiles: Boolean = false,
    val isTransferringFile: Boolean = false,
    val isInstallingApk: Boolean = false,
    val isBusy: Boolean = false,
    val filesError: String = "",
    val previewFileTitle: String = "",
    val previewFilePath: String = "",
    val previewFileContent: String? = null
)

/** Scoped Gateway (Local HTTP Gateway + qr-proxy Reverse Tunnel) state. */
@Immutable
data class GatewayUiState(
    val initialTab: Int = 0,
    val config: GatewayConfig = GatewayConfig(),
    val status: GatewayRuntimeStatus = GatewayRuntimeStatus(),
    val lanIp: String = "",
    val adbVersion: String = "5038 TCP",
    val perf: PerfStats = PerfStats(),
    val auditLogs: List<ApiAuditEntry> = emptyList(),
    val devices: List<AdbDeviceInfo> = emptyList(),
    val localWirelessAdb: LocalWirelessAdbStatus = LocalWirelessAdbStatus(),
    val isTogglingLocalWireless: Boolean = false,
    val qrConfig: QrProxyConfig = QrProxyConfig(),
    val qrRuntime: QrProxyTunnelRuntime = QrProxyTunnelRuntime(),
    val qrServerStatus: QrProxyServerStatus? = null,
    val isRefreshingTunnel: Boolean = false,
    val isMutatingMapping: Boolean = false,
    val tunnelError: String = "",
    val lastIssuedP2p: QrProxyIssuedP2pToken? = null,
    val keepAliveConfig: KeepAliveConfig = KeepAliveConfig(),
    val keepAliveStatus: KeepAliveStatus = KeepAliveStatus(),
    val isApplyingRootKeepAlive: Boolean = false
)

/** Isolated OTA Update dialog/download state — zero recomposition impact on active workspace screens. */
@Immutable
data class UpdateUiState(
    val isChecking: Boolean = false,
    val showDialog: Boolean = false,
    val manifest: AppUpdateManifest? = null,
    val matchedPatch: AppUpdatePatch? = null,
    val isForced: Boolean = false,
    val isDownloading: Boolean = false,
    val statusText: String = "",
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val readyApkPath: String = "",
    val needsInstallPermission: Boolean = false,
    val errorMessage: String = ""
) {
    val progress: Float
        get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}
