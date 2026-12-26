package dev.adbbridge.app.data.prefs

import android.content.Context
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.GatewayConfig
import dev.adbbridge.app.data.model.KeepAliveConfig
import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QuickShellCommand
import dev.adbbridge.app.data.model.SavedWirelessDevice
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * In-memory cached SharedPreferences store — eliminates repeated JSON deserialization on hot paths
 * (device refreshes, gateway request guards, ViewModel updates) and avoids main-thread I/O bloat.
 */
class BridgeConfigStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences("adb_bridge_config", Context.MODE_PRIVATE)
    }
    private val random by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { SecureRandom() }
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Volatile private var cachedConfig: GatewayConfig? = null
    @Volatile private var cachedSavedDevices: List<SavedWirelessDevice>? = null
    @Volatile private var cachedShellHistory: List<String>? = null
    @Volatile private var cachedQuickCommands: List<QuickShellCommand>? = null
    @Volatile private var cachedThemeName: String? = null
    @Volatile private var cachedQrProxyConfig: QrProxyConfig? = null
    @Volatile private var cachedKeepAliveConfig: KeepAliveConfig? = null

    fun load(): GatewayConfig {
        cachedConfig?.let { return it }
        synchronized(this) {
            cachedConfig?.let { return it }
            var token = prefs.getString(KEY_TOKEN, null).orEmpty()
            if (token.length < 32) {
                token = generateTokenHex()
                prefs.edit().putString(KEY_TOKEN, token).apply()
            }
            val cfg = GatewayConfig(
                port = prefs.getInt(KEY_PORT, DEFAULT_PORT).coerceIn(1024, 65535),
                token = token,
                readOnly = prefs.getBoolean(KEY_READ_ONLY, false),
                preferRootForAdb = prefs.getBoolean(KEY_PREFER_ROOT, true)
            )
            cachedConfig = cfg
            return cfg
        }
    }

    @Synchronized
    fun updatePort(port: Int): GatewayConfig {
        val safePort = port.coerceIn(1024, 65535)
        prefs.edit().putInt(KEY_PORT, safePort).apply()
        val next = load().copy(port = safePort)
        cachedConfig = next
        return next
    }

    @Synchronized
    fun updateReadOnly(readOnly: Boolean): GatewayConfig {
        prefs.edit().putBoolean(KEY_READ_ONLY, readOnly).apply()
        val next = load().copy(readOnly = readOnly)
        cachedConfig = next
        return next
    }

    @Synchronized
    fun updatePreferRoot(preferRoot: Boolean): GatewayConfig {
        prefs.edit().putBoolean(KEY_PREFER_ROOT, preferRoot).apply()
        val next = load().copy(preferRootForAdb = preferRoot)
        cachedConfig = next
        return next
    }

    @Synchronized
    fun rotateToken(): GatewayConfig {
        val nextToken = generateTokenHex()
        prefs.edit().putString(KEY_TOKEN, nextToken).apply()
        val next = load().copy(token = nextToken)
        cachedConfig = next
        return next
    }

    fun isReadOnly(): Boolean = load().readOnly

    fun verifyToken(candidate: String?): Boolean {
        if (candidate.isNullOrBlank()) return false
        val expected = load().token
        return MessageDigest.isEqual(
            expected.toByteArray(Charsets.UTF_8),
            candidate.trim().toByteArray(Charsets.UTF_8)
        )
    }

    // ---- Saved / Favorite Wireless Devices ----

    fun loadSavedWirelessDevices(): List<SavedWirelessDevice> {
        cachedSavedDevices?.let { return it }
        synchronized(this) {
            cachedSavedDevices?.let { return it }
            val raw = prefs.getString(KEY_SAVED_WIRELESS, null).orEmpty()
            val list = if (raw.isBlank()) {
                emptyList()
            } else {
                runCatching { json.decodeFromString<List<SavedWirelessDevice>>(raw) }
                    .getOrDefault(emptyList())
                    .sortedWith(
                        compareByDescending<SavedWirelessDevice> { it.pinned }
                            .thenByDescending { it.lastConnectedAt }
                    )
            }
            cachedSavedDevices = list
            return list
        }
    }

    @Synchronized
    fun recordWirelessConnect(
        address: String,
        model: String = "",
        androidVersion: String = ""
    ): List<SavedWirelessDevice> {
        val normalized = address.trim()
        if (normalized.isEmpty()) return loadSavedWirelessDevices()
        val now = System.currentTimeMillis()
        val current = loadSavedWirelessDevices().toMutableList()
        val idx = current.indexOfFirst { it.address.equals(normalized, ignoreCase = true) }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(
                lastModel = model.ifBlank { prev.lastModel },
                lastAndroidVersion = androidVersion.ifBlank { prev.lastAndroidVersion },
                lastConnectedAt = now,
                connectCount = prev.connectCount + 1
            )
        } else {
            current.add(
                SavedWirelessDevice(
                    address = normalized,
                    lastModel = model,
                    lastAndroidVersion = androidVersion,
                    pinned = false,
                    lastConnectedAt = now,
                    connectCount = 1
                )
            )
        }
        return saveWirelessList(current)
    }

    @Synchronized
    fun upsertSavedWirelessDevice(
        address: String,
        alias: String = "",
        pinned: Boolean? = null,
        lastModel: String = "",
        lastAndroidVersion: String = ""
    ): List<SavedWirelessDevice> {
        val normalized = address.trim()
        if (normalized.isEmpty()) return loadSavedWirelessDevices()
        val current = loadSavedWirelessDevices().toMutableList()
        val idx = current.indexOfFirst { it.address.equals(normalized, ignoreCase = true) }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(
                alias = alias.trim(),
                pinned = pinned ?: prev.pinned,
                lastModel = lastModel.ifBlank { prev.lastModel },
                lastAndroidVersion = lastAndroidVersion.ifBlank { prev.lastAndroidVersion }
            )
        } else {
            current.add(
                SavedWirelessDevice(
                    address = normalized,
                    alias = alias.trim(),
                    lastModel = lastModel,
                    lastAndroidVersion = lastAndroidVersion,
                    pinned = pinned ?: true,
                    lastConnectedAt = System.currentTimeMillis(),
                    connectCount = 0
                )
            )
        }
        return saveWirelessList(current)
    }

    @Synchronized
    fun togglePinWirelessDevice(address: String): List<SavedWirelessDevice> {
        val current = loadSavedWirelessDevices().toMutableList()
        val idx = current.indexOfFirst { it.address.equals(address.trim(), ignoreCase = true) }
        if (idx >= 0) {
            val prev = current[idx]
            current[idx] = prev.copy(pinned = !prev.pinned)
        } else {
            current.add(
                SavedWirelessDevice(
                    address = address.trim(),
                    pinned = true,
                    lastConnectedAt = System.currentTimeMillis()
                )
            )
        }
        return saveWirelessList(current)
    }

    @Synchronized
    fun removeSavedWirelessDevice(address: String): List<SavedWirelessDevice> {
        val next = loadSavedWirelessDevices().filterNot { it.address.equals(address.trim(), ignoreCase = true) }
        return saveWirelessList(next)
    }

    private fun saveWirelessList(list: List<SavedWirelessDevice>): List<SavedWirelessDevice> {
        val sorted = list.sortedWith(
            compareByDescending<SavedWirelessDevice> { it.pinned }
                .thenByDescending { it.lastConnectedAt }
        ).take(MAX_SAVED_DEVICES)
        cachedSavedDevices = sorted
        prefs.edit().putString(KEY_SAVED_WIRELESS, json.encodeToString(sorted)).apply()
        return sorted
    }

    // ---- Shell Command History ----

    fun loadShellHistory(): List<String> {
        cachedShellHistory?.let { return it }
        synchronized(this) {
            cachedShellHistory?.let { return it }
            val raw = prefs.getString(KEY_SHELL_HISTORY, null).orEmpty()
            val list = if (raw.isBlank()) emptyList()
            else runCatching { json.decodeFromString<List<String>>(raw) }.getOrDefault(emptyList())
            cachedShellHistory = list
            return list
        }
    }

    @Synchronized
    fun recordShellCommand(command: String): List<String> {
        val trimmed = command.trim()
        if (trimmed.isEmpty()) return loadShellHistory()
        val next = (listOf(trimmed) + loadShellHistory().filterNot { it == trimmed }).take(12)
        cachedShellHistory = next
        prefs.edit().putString(KEY_SHELL_HISTORY, json.encodeToString(next)).apply()
        return next
    }

    // ---- Custom Quick Shell Commands ----

    fun loadCustomQuickCommands(): List<QuickShellCommand> {
        cachedQuickCommands?.let { return it }
        synchronized(this) {
            cachedQuickCommands?.let { return it }
            val raw = prefs.getString(KEY_CUSTOM_QUICK_CMDS, null).orEmpty()
            val list = if (raw.isBlank()) emptyList()
            else runCatching { json.decodeFromString<List<QuickShellCommand>>(raw) }.getOrDefault(emptyList())
            cachedQuickCommands = list
            return list
        }
    }

    @Synchronized
    fun addCustomQuickCommand(title: String, command: String, category: String = "自定义"): List<QuickShellCommand> {
        val cleanTitle = title.trim().take(20)
        val cleanCmd = command.trim()
        if (cleanTitle.isEmpty() || cleanCmd.isEmpty()) return loadCustomQuickCommands()
        val entry = QuickShellCommand(
            id = "custom_${System.currentTimeMillis()}",
            title = cleanTitle,
            command = cleanCmd,
            category = category.ifBlank { "自定义" },
            isCustom = true
        )
        val next = (loadCustomQuickCommands() + entry).take(24)
        cachedQuickCommands = next
        prefs.edit().putString(KEY_CUSTOM_QUICK_CMDS, json.encodeToString(next)).apply()
        return next
    }

    @Synchronized
    fun removeCustomQuickCommand(id: String): List<QuickShellCommand> {
        val next = loadCustomQuickCommands().filterNot { it.id == id }
        cachedQuickCommands = next
        prefs.edit().putString(KEY_CUSTOM_QUICK_CMDS, json.encodeToString(next)).apply()
        return next
    }

    // ---- Theme & Cached ADB Version Persistence ----

    fun loadThemeModeName(): String {
        cachedThemeName?.let { return it }
        val value = prefs.getString(KEY_THEME_MODE, "SYSTEM").orEmpty().ifBlank { "SYSTEM" }
        cachedThemeName = value
        return value
    }

    fun saveThemeModeName(name: String) {
        cachedThemeName = name
        prefs.edit().putString(KEY_THEME_MODE, name).apply()
    }

    fun loadCachedAdbVersion(): String = prefs.getString(KEY_ADB_VERSION, "").orEmpty()

    fun saveCachedAdbVersion(version: String) {
        if (version.isNotBlank()) prefs.edit().putString(KEY_ADB_VERSION, version).apply()
    }

    fun loadIgnoredUpdateVersionCode(): Int = prefs.getInt(KEY_IGNORED_UPDATE_CODE, 0)

    fun saveIgnoredUpdateVersionCode(versionCode: Int) {
        prefs.edit().putInt(KEY_IGNORED_UPDATE_CODE, versionCode).apply()
    }

    // ---- qr-proxy Tunnel Configuration ----

    fun loadQrProxyConfig(): QrProxyConfig {
        cachedQrProxyConfig?.let { return it }
        synchronized(this) {
            cachedQrProxyConfig?.let { return it }
            val raw = prefs.getString(KEY_QR_PROXY_CONFIG, null).orEmpty()
            val decoded = if (raw.isBlank()) {
                QrProxyConfig()
            } else {
                runCatching { json.decodeFromString<QrProxyConfig>(raw) }
                    .getOrDefault(QrProxyConfig())
            }
            val builtInApi = BuildConfig.DEFAULT_QR_PROXY_API_URL.trim().trimEnd('/')
            val builtInKey = BuildConfig.DEFAULT_QR_PROXY_LICENSE_KEY.trim()
            val builtInSecret = BuildConfig.DEFAULT_QR_PROXY_LICENSE_SECRET.trim()
            val builtInClientId = BuildConfig.DEFAULT_QR_PROXY_CLIENT_ID.trim()

            val needsBuiltInSeed = decoded.licenseKey.isBlank() &&
                decoded.licenseSecret.isBlank() &&
                builtInKey.isNotEmpty() &&
                builtInSecret.isNotEmpty()

            val seeded = if (needsBuiltInSeed) {
                decoded.copy(
                    apiBaseUrl = builtInApi.ifBlank { decoded.apiBaseUrl.ifBlank { QrProxyConfig.DEFAULT_API_BASE_URL } },
                    licenseKey = builtInKey,
                    licenseSecret = builtInSecret,
                    clientId = builtInClientId.ifBlank { decoded.clientId }
                )
            } else {
                decoded.copy(
                    apiBaseUrl = decoded.apiBaseUrl.ifBlank {
                        builtInApi.ifBlank { QrProxyConfig.DEFAULT_API_BASE_URL }
                    }
                )
            }

            val ensured = if (seeded.clientId.isBlank()) {
                seeded.copy(
                    clientId = builtInClientId.ifBlank { "adb-bridge-${generateShortHex(4)}" }
                )
            } else {
                seeded
            }

            if (needsBuiltInSeed || ensured.clientId != decoded.clientId) {
                prefs.edit().putString(KEY_QR_PROXY_CONFIG, json.encodeToString(ensured)).apply()
            }
            cachedQrProxyConfig = ensured
            return ensured
        }
    }

    @Synchronized
    fun saveQrProxyConfig(config: QrProxyConfig): QrProxyConfig {
        val current = loadQrProxyConfig()
        val normalizedTransport = config.transport.trim().lowercase().let {
            if (it in setOf("auto", "quic", "tls", "ws")) it else "auto"
        }
        val clean = config.copy(
            apiBaseUrl = config.apiBaseUrl.trim().trimEnd('/').ifBlank { QrProxyConfig.DEFAULT_API_BASE_URL },
            tunnelServerAddr = config.tunnelServerAddr.trim(),
            wsUrl = config.wsUrl.trim(),
            licenseKey = config.licenseKey.trim(),
            licenseSecret = config.licenseSecret.trim(),
            clientId = config.clientId.trim().ifBlank { current.clientId.ifBlank { "adb-bridge-${generateShortHex(4)}" } },
            transport = normalizedTransport,
            certFingerprint = config.certFingerprint.trim()
        )
        cachedQrProxyConfig = clean
        prefs.edit().putString(KEY_QR_PROXY_CONFIG, json.encodeToString(clean)).apply()
        return clean
    }

    // ---- Keep-Alive Config & Desired Running Intents ----

    fun loadKeepAliveConfig(): KeepAliveConfig {
        cachedKeepAliveConfig?.let { return it }
        synchronized(this) {
            cachedKeepAliveConfig?.let { return it }
            val raw = prefs.getString(KEY_KEEP_ALIVE_CONFIG, null).orEmpty()
            val cfg = if (raw.isBlank()) {
                KeepAliveConfig()
            } else {
                runCatching { json.decodeFromString<KeepAliveConfig>(raw) }.getOrDefault(KeepAliveConfig())
            }
            cachedKeepAliveConfig = cfg
            return cfg
        }
    }

    @Synchronized
    fun saveKeepAliveConfig(config: KeepAliveConfig): KeepAliveConfig {
        val clean = if (!config.autoStartOnBoot) {
            config.copy(autoEnableLocal5555OnBoot = false)
        } else {
            config
        }
        cachedKeepAliveConfig = clean
        prefs.edit().putString(KEY_KEEP_ALIVE_CONFIG, json.encodeToString(clean)).apply()
        return clean
    }

    fun isDesiredHttpGatewayRunning(): Boolean = prefs.getBoolean(KEY_DESIRED_HTTP_RUNNING, false)

    fun setDesiredHttpGatewayRunning(running: Boolean) {
        prefs.edit().putBoolean(KEY_DESIRED_HTTP_RUNNING, running).apply()
    }

    fun isDesiredTunnelRunning(): Boolean = prefs.getBoolean(KEY_DESIRED_TUNNEL_RUNNING, false)

    fun setDesiredTunnelRunning(running: Boolean) {
        prefs.edit().putBoolean(KEY_DESIRED_TUNNEL_RUNNING, running).apply()
    }

    fun hasAppliedRootKeepAlive(): Boolean = prefs.getBoolean(KEY_ROOT_KEEP_ALIVE_APPLIED, false)

    fun markRootKeepAliveApplied(applied: Boolean) {
        prefs.edit().putBoolean(KEY_ROOT_KEEP_ALIVE_APPLIED, applied).apply()
    }

    fun loadFloatingDockRight(): Boolean = prefs.getBoolean(KEY_FLOATING_DOCK_RIGHT, true)

    fun loadFloatingYRatio(): Float = prefs.getFloat(KEY_FLOATING_Y_RATIO, 0.24f).coerceIn(0.06f, 0.86f)

    fun saveFloatingPosition(dockRight: Boolean, yRatio: Float) {
        prefs.edit()
            .putBoolean(KEY_FLOATING_DOCK_RIGHT, dockRight)
            .putFloat(KEY_FLOATING_Y_RATIO, yRatio.coerceIn(0.06f, 0.86f))
            .apply()
    }

    private fun generateTokenHex(): String {
        val bytes = ByteArray(32)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    private fun generateShortHex(byteLen: Int): String {
        val bytes = ByteArray(byteLen)
        random.nextBytes(bytes)
        return bytes.joinToString("") { "%02x".format(it) }
    }

    companion object {
        const val DEFAULT_PORT = 18686
        private const val MAX_SAVED_DEVICES = 30
        private const val KEY_TOKEN = "bearer_token"
        private const val KEY_PORT = "gateway_port"
        private const val KEY_READ_ONLY = "read_only_mode"
        private const val KEY_PREFER_ROOT = "prefer_root_for_adb"
        private const val KEY_SAVED_WIRELESS = "saved_wireless_devices_json"
        private const val KEY_SHELL_HISTORY = "shell_history_json"
        private const val KEY_CUSTOM_QUICK_CMDS = "custom_quick_shell_cmds_json"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_ADB_VERSION = "cached_adb_version"
        private const val KEY_IGNORED_UPDATE_CODE = "ignored_update_version_code"
        private const val KEY_QR_PROXY_CONFIG = "qr_proxy_config_json"
        private const val KEY_KEEP_ALIVE_CONFIG = "keep_alive_config_json"
        private const val KEY_DESIRED_HTTP_RUNNING = "desired_http_gateway_running"
        private const val KEY_DESIRED_TUNNEL_RUNNING = "desired_tunnel_running"
        private const val KEY_ROOT_KEEP_ALIVE_APPLIED = "root_keep_alive_applied"
        private const val KEY_FLOATING_DOCK_RIGHT = "floating_dock_right"
        private const val KEY_FLOATING_Y_RATIO = "floating_y_ratio"
    }
}
