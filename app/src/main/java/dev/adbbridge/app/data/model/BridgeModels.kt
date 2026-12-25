package dev.adbbridge.app.data.model

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable
import java.util.Locale

@Serializable
data class ApiEnvelope<T>(
    val ok: Boolean,
    val data: T? = null,
    val error: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

@Immutable
@Serializable
data class AdbDeviceInfo(
    val serial: String,
    val state: String,
    val transport: String, // "usb" or "wifi"
    val model: String = "",
    val product: String = "",
    val device: String = "",
    val androidVersion: String = "",
    val sdkInt: String = "",
    val wifiIp: String = "",
    val batteryLevel: Int? = null,
    val screenSize: String = "",
    val tcpLatencyMs: Long? = null
) {
    val isOnline: Boolean get() = state == "device"
    val isWireless: Boolean get() = transport == "wifi"
    val displayName: String get() = model.ifBlank { device.ifBlank { serial } }
    val portNumber: Int?
        get() = if (serial.contains(':')) serial.substringAfterLast(':').toIntOrNull() else null
    val isDynamicWirelessPort: Boolean
        get() = isWireless && (serial.contains("._adb-tls-") || (portNumber != null && portNumber != 5555))
}

@Immutable
@Serializable
data class MdnsServiceInfo(
    val instanceName: String,
    val serviceType: String,
    val address: String,
    val source: String = "adb"
) {
    val isPairingService: Boolean
        get() = serviceType.contains("pairing", ignoreCase = true)
    val isTlsConnect: Boolean
        get() = serviceType.contains("tls-connect", ignoreCase = true)
    val serviceLabel: String
        get() = when {
            isPairingService -> "配对服务"
            isTlsConnect -> "TLS 无线调试"
            else -> "TCP ADB"
        }
}

@Immutable
@Serializable
data class SavedWirelessDevice(
    val address: String,
    val alias: String = "",
    val lastModel: String = "",
    val lastAndroidVersion: String = "",
    val pinned: Boolean = false,
    val lastConnectedAt: Long = 0L,
    val connectCount: Int = 0
) {
    val displayTitle: String
        get() = alias.ifBlank { lastModel.ifBlank { address } }
}

@Immutable
@Serializable
data class LanScanCandidate(
    val address: String,
    val ip: String,
    val port: Int,
    val latencyMs: Long,
    val alreadyConnected: Boolean = false
)

@Immutable
@Serializable
data class LanScanProgress(
    val scanning: Boolean = false,
    val subnetPrefix: String = "",
    val port: Int = 5555,
    val scanned: Int = 0,
    val total: Int = 254,
    val candidates: List<LanScanCandidate> = emptyList()
)

@Immutable
@Serializable
data class PairAndProbeResult(
    val success: Boolean,
    val pairAddress: String,
    val output: String,
    val discoveredConnectAddress: String = "",
    val autoConnected: Boolean = false
)

@Immutable
@Serializable
data class BatchConnectSummary(
    val attempted: Int,
    val succeeded: Int,
    val failed: Int,
    val details: List<String> = emptyList()
)

@Immutable
@Serializable
data class LocalWirelessAdbStatus(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val port: Int = 5555,
    val address: String = ""
)

@Immutable
@Serializable
data class QuickShellCommand(
    val id: String,
    val title: String,
    val command: String,
    val category: String = "系统", // "系统" | "调试" | "自定义"
    val isCustom: Boolean = false
)

@Immutable
@Serializable
data class InstalledAppInfo(
    val packageName: String,
    val isSystem: Boolean = false,
    val apkPath: String = "",
    val appLabel: String = "",
    val versionName: String = "",
    val versionCode: Long = 0L
) {
    val displayTitle: String
        get() = appLabel.ifBlank { shortName }

    val shortName: String
        get() = packageName.substringAfterLast('.').ifBlank { packageName }

    val apkFileName: String
        get() = apkPath.substringAfterLast('/').ifBlank { "$packageName.apk" }

    val versionSummary: String
        get() = when {
            versionName.isNotBlank() && versionCode > 0L -> "v$versionName ($versionCode)"
            versionName.isNotBlank() -> "v$versionName"
            versionCode > 0L -> "build $versionCode"
            else -> ""
        }
}

@Immutable
@Serializable
data class RemoteFileEntry(
    val name: String,
    val fullPath: String,
    val isDirectory: Boolean,
    val isSymlink: Boolean = false,
    val symlinkTarget: String = "",
    val sizeBytes: Long = 0L,
    val modifiedText: String = "",
    val permissions: String = ""
) {
    val isHidden: Boolean get() = name.startsWith(".")

    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase(Locale.US)

    val isApk: Boolean
        get() = !isDirectory && extension == "apk"

    val isTextPreviewable: Boolean
        get() = !isDirectory && extension in TEXT_PREVIEW_EXTENSIONS

    val formattedSize: String
        get() = formatFileSize(sizeBytes)

    companion object {
        private val TEXT_PREVIEW_EXTENSIONS = setOf(
            "txt", "log", "json", "xml", "prop", "sh", "md", "ini", "conf",
            "cfg", "csv", "yaml", "yml", "rc", "properties", "gradle",
            "kt", "java", "py", "js", "ts", "html", "css", "sql", "env"
        )

        fun formatFileSize(bytes: Long): String {
            if (bytes < 0L) return "--"
            if (bytes < 1024L) return "$bytes B"
            val kb = bytes / 1024.0
            if (kb < 1024.0) return String.format(Locale.US, "%.1f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024.0) return String.format(Locale.US, "%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format(Locale.US, "%.2f GB", gb)
        }
    }
}

@Immutable
@Serializable
data class ShellExecResult(
    val exitCode: Int,
    val stdout: String,
    val stderr: String,
    val durationMs: Long = 0L,
    val transportPath: String = "socket"
) {
    val isSuccess: Boolean get() = exitCode == 0
    val combined: String
        get() = listOf(stdout.trim(), stderr.trim()).filter { it.isNotEmpty() }.joinToString("\n")
}

@Immutable
@Serializable
data class EnableWirelessResult(
    val success: Boolean,
    val usbSerial: String,
    val wifiIp: String,
    val port: Int,
    val wirelessAddress: String,
    val detail: String,
    val durationMs: Long = 0L
)

@Immutable
@Serializable
data class UiNodeInfo(
    val index: Int,
    val text: String,
    val contentDesc: String,
    val resourceId: String,
    val className: String,
    val clickable: Boolean,
    val enabled: Boolean,
    val bounds: String,
    val centerX: Int,
    val centerY: Int
)

@Immutable
@Serializable
data class PerfStats(
    val transportEngine: String = "ADB TCP 直连",
    val lastLatencyMicros: Long = 0L,
    val avgLatencyMicros: Long = 0L,
    val socketFastCalls: Long = 0L,
    val cliFallbackCalls: Long = 0L,
    val cacheHits: Long = 0L
) {
    val lastLatencyDisplay: String
        get() = formatMicros(lastLatencyMicros)
    val avgLatencyDisplay: String
        get() = formatMicros(avgLatencyMicros)

    private fun formatMicros(us: Long): String = when {
        us <= 0L -> "< 1 ms"
        us < 1000L -> "${us} µs"
        us < 10_000L -> String.format(Locale.US, "%.2f ms", us / 1000.0)
        else -> "${us / 1000} ms"
    }
}

@Immutable
@Serializable
data class HealthData(
    val appVersion: String,
    val adbVersion: String,
    val rootMode: Boolean,
    val gatewayPort: Int,
    val lanIp: String,
    val readOnly: Boolean,
    val connectedDeviceCount: Int,
    val perf: PerfStats = PerfStats()
)

@Serializable
data class ConnectRequest(
    val address: String
)

@Serializable
data class DisconnectRequest(
    val address: String = ""
)

@Serializable
data class PairRequest(
    val address: String,
    val code: String
)

@Serializable
data class LanScanRequest(
    val subnet: String = "",
    val port: Int = 5555
)

@Serializable
data class SaveWirelessDeviceRequest(
    val address: String,
    val alias: String = "",
    val pinned: Boolean = false
)

@Serializable
data class EnableWirelessRequest(
    val port: Int = 5555
)

@Serializable
data class ShellRequest(
    val command: String,
    val timeoutSec: Int = 15
)

@Serializable
data class InputRequest(
    val action: String, // "tap", "swipe", "keyevent", "text"
    val x: Int? = null,
    val y: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val durationMs: Int? = null,
    val key: String? = null,
    val text: String? = null
)

@Serializable
data class LogcatData(
    val serial: String,
    val lines: List<String>
)

@Serializable
data class MessageData(
    val message: String,
    val output: String = ""
)

@Immutable
data class ApiAuditEntry(
    val id: Long = System.nanoTime(),
    val timestampMillis: Long,
    val clientIp: String,
    val method: String,
    val path: String,
    val statusCode: Int,
    val durationMs: Long = 0L,
    val summary: String
)

@Immutable
data class GatewayConfig(
    val port: Int = 18686,
    val token: String = "",
    val readOnly: Boolean = false,
    val preferRootForAdb: Boolean = true
)

@Immutable
data class GatewayRuntimeStatus(
    val running: Boolean = false,
    val port: Int = 18686,
    val lanIp: String = "",
    val startedAtMillis: Long = 0L,
    val lastError: String = ""
)
