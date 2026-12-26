package dev.adbbridge.app.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import android.util.LruCache
import android.view.Surface
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.adbbridge.app.AdbBridgeApp
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.AdbDeviceInfo
import dev.adbbridge.app.data.model.InputRequest
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyMapping
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.model.SavedWirelessDevice
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.data.scrcpy.ScrcpyClient
import dev.adbbridge.app.data.scrcpy.ScrcpyStatus
import dev.adbbridge.app.data.scrcpy.ScrcpyStreamConfig
import dev.adbbridge.app.data.tunnel.QrProxyCrypto
import dev.adbbridge.app.data.update.AppUpdateManager
import dev.adbbridge.app.gateway.BridgeGatewayService
import dev.adbbridge.app.ui.state.AppsUiState
import dev.adbbridge.app.ui.state.BridgeRoute
import dev.adbbridge.app.ui.state.BridgeUiEvent
import dev.adbbridge.app.ui.state.FilesUiState
import dev.adbbridge.app.ui.state.GatewayUiState
import dev.adbbridge.app.ui.state.HomeUiState
import dev.adbbridge.app.ui.state.RootShellUiState
import dev.adbbridge.app.ui.state.ScrcpyUiState
import dev.adbbridge.app.ui.state.ShellUiState
import dev.adbbridge.app.ui.state.UpdateUiState
import dev.adbbridge.app.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * High-cohesion, zero-leak ViewModel exposing strictly scoped StateFlows per screen:
 * - Zero cross-screen recomposition (Scrcpy 1s FPS ticks never recompose Root/Home/Shell/Apps/Files)
 * - Async cold-start hydration (zero JSON decoding / network / CLI work on Main Thread)
 * - Bounded `LruCache<String, ImageBitmap>(48)` + automatic release on `navigateHome()` & `onTrimMemory()`
 * - Stale-While-Revalidate (SWR) instant display for App Manager and File Manager
 */
class BridgeViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as AdbBridgeApp
    private val engine by lazy { app.adbEngine }
    private val configStore by lazy { app.configStore }
    private val scrcpyClient by lazy { ScrcpyClient(engine) }
    private val updateManager by lazy { AppUpdateManager(app) }

    private val _rootState = MutableStateFlow(RootShellUiState(themeMode = ThemeMode.SYSTEM))
    val rootState: StateFlow<RootShellUiState> = _rootState.asStateFlow()

    private val _homeState = MutableStateFlow(
        HomeUiState(themeMode = ThemeMode.SYSTEM, gatewayRunning = app.gatewayStatus.value.running)
    )
    val homeState: StateFlow<HomeUiState> = _homeState.asStateFlow()

    private val _shellState = MutableStateFlow(ShellUiState())
    val shellState: StateFlow<ShellUiState> = _shellState.asStateFlow()

    private val _scrcpyState = MutableStateFlow(ScrcpyUiState())
    val scrcpyState: StateFlow<ScrcpyUiState> = _scrcpyState.asStateFlow()

    private val _appsState = MutableStateFlow(AppsUiState())
    val appsState: StateFlow<AppsUiState> = _appsState.asStateFlow()

    private val _filesState = MutableStateFlow(FilesUiState())
    val filesState: StateFlow<FilesUiState> = _filesState.asStateFlow()

    private val _gatewayState = MutableStateFlow(
        GatewayUiState(status = app.gatewayStatus.value, auditLogs = app.auditLogs.value)
    )
    val gatewayState: StateFlow<GatewayUiState> = _gatewayState.asStateFlow()

    private val _updateState = MutableStateFlow(UpdateUiState())
    val updateState: StateFlow<UpdateUiState> = _updateState.asStateFlow()

    private val _events = Channel<BridgeUiEvent>(Channel.BUFFERED)
    val events = _events.receiveAsFlow()

    private val activeBusyCount = AtomicInteger(0)
    private val firstTrackDelivered = AtomicBoolean(false)
    private val scrcpyCollectorStarted = AtomicBoolean(false)

    private var lanScanJob: Job? = null
    private var appIconsJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var selectedSerial: String = ""

    // Bounded in-memory LRU cache for decoded app icons (48 items × ~28KB ≈ 1.3MB cap)
    private val iconLru = LruCache<String, ImageBitmap>(48)
    private val attemptedIconKeys = HashSet<String>()

    init {
        viewModelScope.launch {
            app.gatewayStatus.collect { st ->
                _homeState.update { it.copy(gatewayRunning = st.running) }
                _gatewayState.update { it.copy(status = st) }
            }
        }
        viewModelScope.launch {
            app.auditLogs.collect { logs ->
                _gatewayState.update { it.copy(auditLogs = logs) }
            }
        }
        viewModelScope.launch {
            app.memoryTrimSignals.collect {
                releaseTransientScreenMemory(keepActiveRoute = true)
            }
        }

        // Async cold-start hydration off Main Thread (Home-critical prefs first; Shell/Gateway lazy!)
        viewModelScope.launch(Dispatchers.IO) {
            val savedTheme = runCatching { ThemeMode.valueOf(configStore.loadThemeModeName()) }.getOrDefault(ThemeMode.SYSTEM)
            if (savedTheme != ThemeMode.SYSTEM) {
                _rootState.update { it.copy(themeMode = savedTheme) }
                _homeState.update { it.copy(themeMode = savedTheme) }
            }
            val saved = configStore.loadSavedWirelessDevices()
            _homeState.update { it.copy(savedDevices = saved) }

            // Start perf collector after engine touches IO
            launch {
                engine.perfStats.collect { stats ->
                    _homeState.update { it.copy(perf = stats) }
                    _gatewayState.update { it.copy(perf = stats) }
                }
            }

            // Parallel host metadata (LAN IP + zero-fork ADB version + root probe)
            coroutineScope {
                val lanDeferred = async { engine.getLocalLanIp(forceRefresh = false) }
                val verDeferred = async { engine.getAdbVersion() }
                val rootDeferred = async { engine.isRootAvailable(forceRefresh = false) }

                val lan = lanDeferred.await()
                val ver = verDeferred.await()
                val root = rootDeferred.await()
                val localAdb = engine.getLocalWirelessAdbStatus(forceRefreshRoot = false)
                app.updateLocalWirelessStatus(localAdb)

                _homeState.update {
                    it.copy(adbVersion = ver, rootMode = root || localAdb.supported, lanIp = lan, localWirelessAdb = localAdb)
                }
                _gatewayState.update { it.copy(adbVersion = ver, lanIp = lan, localWirelessAdb = localAdb) }
            }

            // Defer non-Home prefs (Shell history, custom quick commands, Gateway & qr-proxy config) until after Home renders
            val cfg = configStore.load()
            val qrCfg = configStore.loadQrProxyConfig()
            val kaCfg = configStore.loadKeepAliveConfig()
            val kaStatus = app.keepAliveManager.refreshStatus()
            val history = configStore.loadShellHistory()
            val customs = configStore.loadCustomQuickCommands()
            _shellState.update { it.copy(shellHistory = history, customQuickCommands = customs) }
            _gatewayState.update {
                it.copy(
                    config = cfg,
                    qrConfig = qrCfg,
                    keepAliveConfig = kaCfg,
                    keepAliveStatus = kaStatus
                )
            }

            launch {
                app.qrProxyRuntime.collect { rt ->
                    _homeState.update {
                        it.copy(tunnelRunning = rt.running, tunnelConnected = rt.connected)
                    }
                    _gatewayState.update { it.copy(qrRuntime = rt) }
                }
            }
            launch {
                app.keepAliveStatus.collect { ka ->
                    _gatewayState.update { it.copy(keepAliveStatus = ka) }
                }
            }
        }

        // Event-driven ADB device watcher via `host:track-devices-l` (zero busy polling, coalesces startup list)
        viewModelScope.launch(Dispatchers.IO) {
            engine.observeDeviceChanges(isActive = { isActive }) { rawDevices ->
                firstTrackDelivered.set(true)
                viewModelScope.launch(Dispatchers.IO) {
                    val enriched = engine.listDevices(enrichDetails = true, forceRefreshMeta = false)
                    applyDeviceList(if (enriched.isNotEmpty() || rawDevices.isEmpty()) enriched else rawDevices)
                    refreshSavedFromStore()
                }
            }
        }

        // Fallback single fetch ONLY if track-devices-l hasn't delivered within 900ms
        viewModelScope.launch(Dispatchers.IO) {
            delay(900)
            if (!firstTrackDelivered.get()) {
                val list = runCatching { engine.listDevices(enrichDetails = true, forceRefreshMeta = false) }.getOrNull()
                if (list != null) applyDeviceList(list)
            }
        }

        // Delayed silent OTA update check off Main Thread (zero cold-start impact)
        viewModelScope.launch(Dispatchers.IO) {
            delay(2200)
            checkForUpdate(manual = false)
        }
    }

    override fun onCleared() {
        lanScanJob?.cancel()
        appIconsJob?.cancel()
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        iconLru.evictAll()
        if (scrcpyCollectorStarted.get()) {
            scrcpyClient.close()
        }
        super.onCleared()
    }

    private fun ensureScrcpyCollector() {
        if (scrcpyCollectorStarted.compareAndSet(false, true)) {
            viewModelScope.launch {
                scrcpyClient.state.collect { st ->
                    _scrcpyState.update { it.copy(scrcpyState = st) }
                }
            }
        }
    }

    private fun stopScrcpyIfInitialized() {
        if (scrcpyCollectorStarted.get()) scrcpyClient.stop()
    }

    // ---- Memory Release & Device Title Sync ----

    private fun releaseTransientScreenMemory(keepActiveRoute: Boolean = false) {
        val route = _rootState.value.route
        appIconsJob?.cancel()
        appIconsJob = null
        if (!keepActiveRoute || route != BridgeRoute.DEVICE_APPS) {
            iconLru.evictAll()
            attemptedIconKeys.clear()
            _appsState.update { it.copy(installedApps = emptyList(), appIcons = emptyMap(), appsError = "") }
        }
        if (!keepActiveRoute || route != BridgeRoute.DEVICE_SCRCPY) {
            _scrcpyState.update { it.copy(screenshotBitmap = null) }
        }
        if (!keepActiveRoute || route != BridgeRoute.DEVICE_FILES) {
            _filesState.update {
                it.copy(
                    remoteFiles = emptyList(),
                    filesError = "",
                    previewFileTitle = "",
                    previewFilePath = "",
                    previewFileContent = null
                )
            }
        }
        if (!keepActiveRoute || route != BridgeRoute.DEVICE_SHELL) {
            _shellState.update { it.copy(uiNodes = emptyList(), logcatLines = emptyList()) }
        }
    }

    private fun clearPerDeviceState() {
        releaseTransientScreenMemory(keepActiveRoute = false)
        _filesState.update { it.copy(currentRemotePath = "/sdcard") }
        _shellState.update { it.copy(consoleOutput = "") }
    }

    private fun resolveDeviceTitle(serial: String): String {
        val alias = _homeState.value.savedDevices
            .firstOrNull { it.address.equals(serial, ignoreCase = true) }?.alias.orEmpty()
        val dev = _homeState.value.devices.firstOrNull { it.serial == serial }
        return alias.ifBlank { dev?.displayName ?: serial.ifBlank { "未选择设备" } }
    }

    private fun resolveScreenSize(serial: String): String =
        _homeState.value.devices.firstOrNull { it.serial == serial }?.screenSize.orEmpty()

    private fun syncSelectedDeviceHeaders(serial: String = selectedSerial) {
        selectedSerial = serial
        val title = resolveDeviceTitle(serial)
        val screenSize = resolveScreenSize(serial)
        _shellState.update { it.copy(selectedSerial = serial, deviceTitle = title) }
        _scrcpyState.update { it.copy(selectedSerial = serial, deviceTitle = title, deviceScreenSize = screenSize) }
        _appsState.update { it.copy(selectedSerial = serial, deviceTitle = title) }
        _filesState.update { it.copy(selectedSerial = serial, deviceTitle = title) }
    }

    // ---- Navigation ----

    fun openDeviceShell(serial: String) {
        stopScrcpyIfInitialized()
        if (selectedSerial != serial) clearPerDeviceState()
        syncSelectedDeviceHeaders(serial)
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_SHELL) }
        // Silently pre-verify scrcpy-server.jar in background so tapping Scrcpy skips push/stat round-trip
        if (serial.isNotBlank()) {
            viewModelScope.launch(Dispatchers.IO) {
                runCatching { engine.ensureScrcpyServerPushed(serial) }
            }
        }
    }

    fun openDeviceScrcpy(serial: String = selectedSerial) {
        if (serial.isBlank()) return
        ensureScrcpyCollector()
        if (selectedSerial != serial) {
            stopScrcpyIfInitialized()
            clearPerDeviceState()
        }
        syncSelectedDeviceHeaders(serial)
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_SCRCPY) }
    }

    fun openDeviceApps(serial: String = selectedSerial) {
        if (serial.isBlank()) {
            emitToast("请先选择一台在线设备")
            return
        }
        stopScrcpyIfInitialized()
        val switched = selectedSerial != serial
        if (switched) clearPerDeviceState()
        syncSelectedDeviceHeaders(serial)
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_APPS) }

        // Stale-While-Revalidate: immediately show cached apps + disk icons (<10ms!) while refreshing
        val tOpen = System.currentTimeMillis()
        val cached = engine.apps.getCachedApps(serial)
        if (cached.isNotEmpty()) {
            _appsState.update { it.copy(installedApps = cached, appsError = "") }
            android.util.Log.i("AdbPerf", "APPS_SWR_MS=${System.currentTimeMillis() - tOpen}")
            viewModelScope.launch {
                val diskBytes = engine.readCachedAppIcons(serial, cached.take(40))
                if (diskBytes.isNotEmpty() && selectedSerial == serial) {
                    val decoded = decodeIconBitmaps(diskBytes)
                    if (decoded.isNotEmpty()) {
                        decoded.forEach { (k, bmp) -> iconLru.put("$serial|$k", bmp) }
                        _appsState.update { cur ->
                            if (cur.selectedSerial != serial) cur else cur.copy(appIcons = cur.appIcons + decoded)
                        }
                    }
                }
            }
        }
        refreshInstalledApps(silent = true)
    }

    fun openDeviceFiles(serial: String = selectedSerial, initialPath: String? = null) {
        if (serial.isBlank()) {
            emitToast("请先选择一台在线设备")
            return
        }
        stopScrcpyIfInitialized()
        val switched = selectedSerial != serial
        if (switched) clearPerDeviceState()
        syncSelectedDeviceHeaders(serial)
        val targetPath = AdbParsers.normalizeRemotePath(
            initialPath ?: if (switched) "/sdcard" else _filesState.value.currentRemotePath
        )
        // SWR instant display if directory cached
        val tOpen = System.currentTimeMillis()
        val cached = engine.files.getCachedDirectory(serial, targetPath)
        _filesState.update {
            it.copy(
                currentRemotePath = targetPath,
                remoteFiles = cached ?: it.remoteFiles,
                filesError = ""
            )
        }
        if (cached != null) {
            android.util.Log.i("AdbPerf", "FILES_SWR_MS=${System.currentTimeMillis() - tOpen}")
        }
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_FILES) }
        loadRemoteDirectory(targetPath, silent = true)
    }

    fun closeScrcpyToShell() {
        stopScrcpyIfInitialized()
        _scrcpyState.update { it.copy(screenshotBitmap = null) }
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_SHELL) }
    }

    fun closeSubscreenToShell() {
        stopScrcpyIfInitialized()
        releaseTransientScreenMemory(keepActiveRoute = false)
        _rootState.update { it.copy(route = BridgeRoute.DEVICE_SHELL) }
    }

    fun openGateway(initialTab: Int = 0) {
        stopScrcpyIfInitialized()
        _gatewayState.update { it.copy(initialTab = initialTab) }
        _rootState.update { it.copy(route = BridgeRoute.GATEWAY) }
        refreshKeepAliveStatus()
        val gw = _gatewayState.value
        if (gw.qrConfig.isConfigured && gw.qrServerStatus == null && !gw.isRefreshingTunnel) {
            refreshQrProxyStatus(silent = true)
        }
    }

    fun navigateHome() {
        stopScrcpyIfInitialized()
        _rootState.update { it.copy(route = BridgeRoute.HOME_DEVICES) }
        // Immediately drop heavy bitmaps & transient inspector lists to keep Home RAM lean!
        releaseTransientScreenMemory(keepActiveRoute = false)
    }

    fun navigateBack() {
        when (_rootState.value.route) {
            BridgeRoute.DEVICE_SCRCPY,
            BridgeRoute.DEVICE_APPS,
            BridgeRoute.DEVICE_FILES -> closeSubscreenToShell()
            BridgeRoute.DEVICE_SHELL, BridgeRoute.GATEWAY -> navigateHome()
            BridgeRoute.HOME_DEVICES -> Unit
        }
    }

    fun cycleTheme() {
        val next = when (_rootState.value.themeMode) {
            ThemeMode.SYSTEM -> ThemeMode.DARK
            ThemeMode.DARK -> ThemeMode.LIGHT
            ThemeMode.LIGHT -> ThemeMode.SYSTEM
        }
        configStore.saveThemeModeName(next.name)
        _rootState.update { it.copy(themeMode = next) }
        _homeState.update { it.copy(themeMode = next) }
        emitToast(
            when (next) {
                ThemeMode.SYSTEM -> "外观：跟随系统"
                ThemeMode.DARK -> "外观：深色"
                ThemeMode.LIGHT -> "外观：浅色"
            }
        )
    }

    // ---- Scrcpy Remote Control ----

    fun startScrcpy(surface: Surface) {
        if (selectedSerial.isBlank()) return
        ensureScrcpyCollector()
        scrcpyClient.start(serial = selectedSerial, surface = surface, config = _scrcpyState.value.scrcpyConfig)
    }

    fun stopScrcpy() = stopScrcpyIfInitialized()

    fun updateScrcpyConfig(config: ScrcpyStreamConfig) {
        _scrcpyState.update { it.copy(scrcpyConfig = config) }
    }

    fun sendScrcpyTouch(action: Int, pointerId: Long, x: Int, y: Int) {
        if (scrcpyCollectorStarted.get()) scrcpyClient.sendTouch(action, pointerId, x, y)
    }

    fun sendScrcpyKey(keycode: Int, label: String = "") {
        if (_scrcpyState.value.scrcpyState.status == ScrcpyStatus.LIVE) {
            scrcpyClient.sendKeyClick(keycode)
        } else {
            sendTargetInput(InputRequest(action = "keyevent", key = keycode.toString()), label.ifBlank { "按键 $keycode" })
        }
    }

    fun sendTextOrClipboard(text: String, paste: Boolean = true) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        if (_scrcpyState.value.scrcpyState.status == ScrcpyStatus.LIVE && scrcpyClient.sendClipboard(clean, paste = paste)) {
            emitToast(if (paste) "已同步并粘贴" else "已同步剪贴板")
            return
        }
        sendTargetInput(InputRequest(action = "text", text = clean), "发送文本")
    }

    fun toggleScrcpyDisplayPower() {
        if (_scrcpyState.value.scrcpyState.status == ScrcpyStatus.LIVE) {
            scrcpyClient.toggleDisplayPower()
            emitToast(if (_scrcpyState.value.scrcpyState.displayPowerOn) "已切换息屏/亮屏" else "已唤醒屏幕")
        } else {
            sendTargetInput(InputRequest(action = "keyevent", key = "KEYCODE_POWER"), "电源")
        }
    }

    fun rotateScrcpyDevice() {
        if (_scrcpyState.value.scrcpyState.status == ScrcpyStatus.LIVE) {
            scrcpyClient.rotateDevice()
            emitToast("已请求设备旋屏")
        }
    }

    fun triggerSystemPanel(action: String) {
        val live = _scrcpyState.value.scrcpyState.status == ScrcpyStatus.LIVE
        when (action) {
            "notifications" -> if (live) scrcpyClient.expandNotificationPanel() else runTargetShell("cmd statusbar expand-notifications")
            "settings" -> if (live) scrcpyClient.expandSettingsPanel() else runTargetShell("cmd statusbar expand-settings")
            "collapse" -> if (live) scrcpyClient.collapsePanels() else runTargetShell("cmd statusbar collapse")
        }
    }

    // ---- Devices & Network ADB ----

    fun refreshDevices(silent: Boolean = false, force: Boolean = true) {
        runTask {
            val ver = engine.getAdbVersion()
            val root = engine.isRootAvailable(forceRefresh = force)
            val ip = engine.getLocalLanIp(forceRefresh = force)
            val list = engine.listDevices(enrichDetails = true, forceRefreshMeta = force)
            val localStatus = engine.getLocalWirelessAdbStatus(forceRefreshRoot = force)
            app.updateLocalWirelessStatus(localStatus)
            val saved = configStore.loadSavedWirelessDevices()
            _homeState.update {
                it.copy(
                    adbVersion = ver,
                    rootMode = root || localStatus.supported,
                    lanIp = ip,
                    localWirelessAdb = localStatus,
                    savedDevices = saved
                )
            }
            _gatewayState.update { it.copy(adbVersion = ver, lanIp = ip, localWirelessAdb = localStatus) }
            applyDeviceList(list)
            if (!silent) {
                emitToast("已刷新 ${list.size} 台设备 (${engine.perfStats.value.lastLatencyDisplay})")
            }
        }
    }

    fun restartAdbServer() {
        runTask {
            stopScrcpyIfInitialized()
            val res = engine.restartServer()
            emitToast(if (res.isSuccess) "5038 引擎已重启" else "重启失败：${res.combined}")
            val list = engine.listDevices(enrichDetails = true, forceRefreshMeta = true)
            val root = engine.isRootAvailable(forceRefresh = true)
            val localStatus = engine.getLocalWirelessAdbStatus(forceRefreshRoot = false)
            app.updateLocalWirelessStatus(localStatus)
            _homeState.update { it.copy(rootMode = root || localStatus.supported, localWirelessAdb = localStatus) }
            _gatewayState.update { it.copy(localWirelessAdb = localStatus) }
            applyDeviceList(list)
        }
    }

    fun scanMdns() {
        viewModelScope.launch {
            _homeState.update { it.copy(isScanningMdns = true) }
            setGlobalBusy(true)
            try {
                val services = engine.listMdnsServices(includeNsd = true)
                _homeState.update { it.copy(mdnsServices = services) }
                emitToast(if (services.isEmpty()) "未发现 mDNS 服务" else "发现 ${services.size} 个服务")
            } catch (ex: Exception) {
                emitToast("mDNS 失败：${ex.message}")
            } finally {
                _homeState.update { it.copy(isScanningMdns = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun startLanScan(subnetPrefix: String, portText: String) {
        val port = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: 5555
        lanScanJob?.cancel()
        lanScanJob = viewModelScope.launch {
            setGlobalBusy(true)
            val t0 = System.currentTimeMillis()
            try {
                val res = engine.scanLanSubnet(
                    subnetPrefix = subnetPrefix.trim(),
                    port = port,
                    onProgress = { prog -> _homeState.update { it.copy(lanScan = prog) } }
                )
                android.util.Log.i("AdbPerf", "LAN_SCAN_INTERNAL_MS=${System.currentTimeMillis() - t0}")
                res.onSuccess { list ->
                    emitToast(if (list.isEmpty()) "未发现开放 :$port 主机" else "发现 ${list.size} 台开放主机")
                }.onFailure { ex ->
                    _homeState.update { it.copy(lanScan = it.lanScan.copy(scanning = false)) }
                    emitToast(ex.message ?: "扫描失败")
                }
            } catch (_: CancellationException) {
                _homeState.update { it.copy(lanScan = it.lanScan.copy(scanning = false)) }
            } finally {
                setGlobalBusy(false)
            }
        }
    }

    fun stopLanScan() {
        lanScanJob?.cancel()
        lanScanJob = null
        _homeState.update { it.copy(lanScan = it.lanScan.copy(scanning = false)) }
        emitToast("已停止扫描")
    }

    fun connectLanCandidatesBatch() {
        val targets = _homeState.value.lanScan.candidates.filterNot { it.alreadyConnected }.map { it.address }
        if (targets.isEmpty()) {
            emitToast("均已在线")
            return
        }
        val keys = targets.map { it.trim().lowercase() }.toSet()
        runTask {
            _homeState.update { it.copy(isBatchConnecting = true, connectingTargets = it.connectingTargets + keys) }
            try {
                val summary = engine.reconnectBatch(targets, skipAlreadyOnline = true)
                emitToast("批量连接 ${summary.succeeded}/${summary.attempted}")
                applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
                refreshSavedFromStore()
            } finally {
                _homeState.update { it.copy(isBatchConnecting = false, connectingTargets = it.connectingTargets - keys) }
            }
        }
    }

    fun connectWireless(rawAddress: String) {
        val normalized = AdbParsers.normalizeWirelessAddress(rawAddress)
        val keys = buildSet {
            val raw = rawAddress.trim().lowercase()
            if (raw.isNotEmpty()) add(raw)
            if (normalized.isNotEmpty()) add(normalized.lowercase())
        }
        runTask {
            _homeState.update { it.copy(connectingTargets = it.connectingTargets + keys) }
            try {
                val res = engine.connect(rawAddress)
                val targetLabel = normalized.ifBlank { rawAddress.trim() }
                if (res.isSuccess) {
                    _homeState.update { it.copy(lastConnectDiagnosis = "") }
                    emitToast("已连接 $targetLabel (${res.durationMs}ms)")
                } else {
                    val diag = engine.diagnoseWirelessFailure(rawAddress)
                    _homeState.update { it.copy(lastConnectDiagnosis = diag) }
                    emitToast("连接失败：${res.combined}")
                }
                applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
                refreshSavedFromStore()
                if (res.isSuccess && targetLabel.isNotBlank()) {
                    _homeState.update { cur ->
                        cur.copy(
                            lanScan = cur.lanScan.copy(
                                candidates = cur.lanScan.candidates.map { c ->
                                    if (c.address == targetLabel) c.copy(alreadyConnected = true) else c
                                }
                            )
                        )
                    }
                }
            } finally {
                _homeState.update { it.copy(connectingTargets = it.connectingTargets - keys) }
            }
        }
    }

    fun clearDiagnosis() = _homeState.update { it.copy(lastConnectDiagnosis = "") }

    fun reconnectWireless(address: String) {
        val normalized = AdbParsers.normalizeWirelessAddress(address)
        val keys = buildSet {
            val raw = address.trim().lowercase()
            if (raw.isNotEmpty()) add(raw)
            if (normalized.isNotEmpty()) add(normalized.lowercase())
        }
        runTask {
            _homeState.update { it.copy(connectingTargets = it.connectingTargets + keys) }
            try {
                val res = engine.reconnect(address)
                if (res.isSuccess) {
                    _homeState.update { it.copy(lastConnectDiagnosis = "") }
                    emitToast("已重连 $address (${res.durationMs}ms)")
                } else {
                    val diag = engine.diagnoseWirelessFailure(address)
                    _homeState.update { it.copy(lastConnectDiagnosis = diag) }
                    emitToast("重连失败：${res.combined}")
                }
                applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
                refreshSavedFromStore()
            } finally {
                _homeState.update { it.copy(connectingTargets = it.connectingTargets - keys) }
            }
        }
    }

    fun disconnectWireless(address: String) {
        runTask {
            val res = engine.disconnect(address)
            emitToast(res.combined.ifBlank { "已断开" })
            applyDeviceList(engine.listDevices(enrichDetails = true))
        }
    }

    fun pruneOfflineWireless() {
        runTask {
            val summary = engine.pruneOfflineWireless()
            emitToast(if (summary.attempted == 0) "无离线设备" else "已清理 ${summary.succeeded}/${summary.attempted}")
            applyDeviceList(engine.listDevices(enrichDetails = true))
        }
    }

    fun reconnectAllSavedOrOffline() {
        runTask {
            val cur = _homeState.value
            val targets = (cur.devices.filter { it.isWireless && !it.isOnline }.map { it.serial } +
                cur.savedDevices.filter { it.pinned }.map { it.address }).distinct()
            if (targets.isEmpty()) {
                emitToast("无待重连设备")
                return@runTask
            }
            val keys = targets.map { it.trim().lowercase() }.toSet()
            _homeState.update { it.copy(isBatchConnecting = true, connectingTargets = it.connectingTargets + keys) }
            try {
                val summary = engine.reconnectBatch(targets, skipAlreadyOnline = true)
                emitToast(if (summary.attempted == 0) "全部已在线" else "批量重连 ${summary.succeeded}/${summary.attempted}")
                applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
                refreshSavedFromStore()
            } finally {
                _homeState.update { it.copy(isBatchConnecting = false, connectingTargets = it.connectingTargets - keys) }
            }
        }
    }

    fun pairWireless(address: String, code: String, autoConnect: Boolean = true) {
        runTask {
            _homeState.update { it.copy(isPairing = true) }
            try {
                val res = engine.pairAndProbe(address, code, autoConnect = autoConnect)
                _homeState.update { it.copy(lastPairResult = res) }
                emitToast(
                    when {
                        res.autoConnected -> "配对并已连接 ${res.discoveredConnectAddress}"
                        res.success && res.discoveredConnectAddress.isNotBlank() -> "已配对，发现 ${res.discoveredConnectAddress}"
                        res.success -> "配对成功，请刷新 mDNS"
                        else -> "配对失败：${res.output}"
                    }
                )
                if (res.autoConnected) {
                    applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
                    refreshSavedFromStore()
                }
            } finally {
                _homeState.update { it.copy(isPairing = false) }
            }
        }
    }

    fun dismissPairResult() = _homeState.update { it.copy(lastPairResult = null) }
    fun dismissWirelessResult() = _homeState.update { it.copy(lastWirelessResult = null) }

    fun enableWirelessForDevice(serial: String, port: Int = 5555) {
        runTask {
            val result = engine.enableWireless(serial, port)
            _homeState.update { it.copy(lastWirelessResult = result) }
            emitToast(result.detail)
            applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
            refreshSavedFromStore()
            if (result.success) syncSelectedDeviceHeaders(result.wirelessAddress)
        }
    }

    fun enableTcpip5555InShell() {
        val serial = selectedSerial
        if (serial.isBlank()) {
            emitToast("请先选择设备")
            return
        }
        runTask {
            val result = engine.enableWireless(serial, 5555)
            val entry = buildString {
                append("$ adb -s $serial tcpip 5555\n")
                if (result.success) {
                    append("✓ 已开启固定网络 ADB（5555）\n")
                    append("adb connect ${result.wirelessAddress}\n")
                    append("[exit=0 · ${result.durationMs}ms · tcpip:5555]")
                } else {
                    append("✕ ${result.detail}\n")
                    append("[exit=1 · ${result.durationMs}ms · tcpip:5555]")
                }
            }
            _homeState.update { it.copy(lastWirelessResult = result) }
            _shellState.update { cur ->
                val prev = cur.consoleOutput.takeLast(8000)
                cur.copy(consoleOutput = if (prev.isBlank()) entry else "$prev\n\n$entry")
            }
            emitToast(if (result.success) "已开启 ${result.wirelessAddress}" else result.detail)
            applyDeviceList(engine.listDevices(enrichDetails = true, forceRefreshMeta = true))
            refreshSavedFromStore()
            if (result.success && result.wirelessAddress.isNotBlank()) {
                syncSelectedDeviceHeaders(result.wirelessAddress)
            }
        }
    }

    fun saveOrRenameWirelessDevice(address: String, alias: String, pinned: Boolean? = null) {
        val normalized = AdbParsers.normalizeWirelessAddress(address)
        if (normalized.isEmpty()) {
            emitToast("无效无线地址")
            return
        }
        val dev = _homeState.value.devices.firstOrNull { it.serial == normalized }
        val updated = configStore.upsertSavedWirelessDevice(
            address = normalized,
            alias = alias,
            pinned = pinned,
            lastModel = dev?.displayName.orEmpty(),
            lastAndroidVersion = dev?.androidVersion.orEmpty()
        )
        _homeState.update { it.copy(savedDevices = updated) }
        syncSelectedDeviceHeaders()
        emitToast(if (alias.isNotBlank()) "已备注「$alias」" else "已更新收藏")
    }

    fun togglePinWirelessDevice(address: String) {
        val updated = configStore.togglePinWirelessDevice(address)
        _homeState.update { it.copy(savedDevices = updated) }
        val isPinned = updated.firstOrNull { it.address.equals(address, ignoreCase = true) }?.pinned == true
        emitToast(if (isPinned) "已置顶" else "已取消置顶")
    }

    fun removeSavedWirelessDevice(address: String) {
        val updated = configStore.removeSavedWirelessDevice(address)
        _homeState.update { it.copy(savedDevices = updated) }
        emitToast("已移除")
    }

    fun toggleLocalWirelessAdb(enable: Boolean, port: Int = 5555) {
        if (_homeState.value.isTogglingLocalWireless) return
        viewModelScope.launch {
            _homeState.update { it.copy(isTogglingLocalWireless = true) }
            _gatewayState.update { it.copy(isTogglingLocalWireless = true) }
            setGlobalBusy(true)
            try {
                engine.setLocalWirelessAdb(enable, port).onSuccess { st ->
                    app.updateLocalWirelessStatus(st)
                    _homeState.update { it.copy(rootMode = it.rootMode || st.supported, localWirelessAdb = st) }
                    _gatewayState.update { it.copy(localWirelessAdb = st) }
                    val detail = st.address.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                    emitToast(if (st.enabled) "本机 ${st.port} ADB 服务已开启$detail" else "本机 ${st.port} ADB 服务已关闭")
                }.onFailure { ex ->
                    val latest = engine.getLocalWirelessAdbStatus(forceRefreshRoot = false)
                    app.updateLocalWirelessStatus(latest)
                    _homeState.update { it.copy(rootMode = it.rootMode || latest.supported, localWirelessAdb = latest) }
                    _gatewayState.update { it.copy(localWirelessAdb = latest) }
                    emitToast(ex.message ?: "切换本机 5555 失败")
                }
            } finally {
                _homeState.update { it.copy(isTogglingLocalWireless = false) }
                _gatewayState.update { it.copy(isTogglingLocalWireless = false) }
                setGlobalBusy(false)
            }
        }
    }

    // ---- Screenshot, UI Tree, Input, Shell, Quick Commands, Logcat, APK ----

    fun captureTargetScreen() {
        val serial = selectedSerial
        if (serial.isBlank()) return
        viewModelScope.launch {
            _scrcpyState.update { it.copy(isCapturingScreen = true) }
            setGlobalBusy(true)
            try {
                val t0 = System.currentTimeMillis()
                engine.captureScreenshot(serial).onSuccess { bytes ->
                    val bmp = withContext(Dispatchers.Default) {
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                        var sample = 1
                        while (bounds.outWidth / sample > 1280 || bounds.outHeight / sample > 1280) {
                            sample *= 2
                        }
                        // RGB_565 cuts opaque screenshot memory in HALF!
                        val opts = BitmapFactory.Options().apply {
                            inSampleSize = sample
                            inPreferredConfig = Bitmap.Config.RGB_565
                        }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
                    }
                    if (bmp != null) {
                        _scrcpyState.update { it.copy(screenshotBitmap = bmp) }
                        emitToast("截屏 ${System.currentTimeMillis() - t0}ms")
                    } else {
                        emitToast("截屏解码失败")
                    }
                }.onFailure { ex ->
                    emitToast(ex.message ?: "截屏失败")
                }
            } finally {
                _scrcpyState.update { it.copy(isCapturingScreen = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun dumpTargetUiTree() {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            engine.dumpUiTree(serial).onSuccess { nodes ->
                _shellState.update { it.copy(uiNodes = nodes) }
                emitToast("提取 ${nodes.size} 个节点")
            }.onFailure { ex ->
                emitToast(ex.message ?: "控件树失败")
            }
        }
    }

    fun sendTargetInput(req: InputRequest, label: String, autoRefreshShot: Boolean = false) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            val res = engine.sendInput(serial, req)
            if (res.isSuccess) {
                emitToast("$label (${res.durationMs}ms)")
                if (autoRefreshShot) captureTargetScreen()
            } else {
                emitToast("失败：${res.combined}")
            }
        }
    }

    fun runTargetShell(command: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val cleanCmd = command.trim()
        if (cleanCmd.isBlank()) return
        val nextHistory = configStore.recordShellCommand(cleanCmd)
        _shellState.update { it.copy(shellHistory = nextHistory) }
        runTask {
            val res = engine.runShell(serial, cleanCmd, timeoutSec = 20)
            val entry = "$ $cleanCmd\n${res.combined.ifBlank { "(无输出)" }}\n[exit=${res.exitCode} · ${res.durationMs}ms]"
            _shellState.update { cur ->
                val prev = cur.consoleOutput.takeLast(8000)
                cur.copy(consoleOutput = if (prev.isBlank()) entry else "$prev\n\n$entry")
            }
        }
    }

    fun clearConsoleOutput() = _shellState.update { it.copy(consoleOutput = "") }

    fun addCustomQuickCommand(title: String, command: String, category: String = "自定义") {
        val updated = configStore.addCustomQuickCommand(title, command, category)
        _shellState.update { it.copy(customQuickCommands = updated) }
        emitToast("已保存「${title.trim()}」")
    }

    fun removeCustomQuickCommand(id: String) {
        val updated = configStore.removeCustomQuickCommand(id)
        _shellState.update { it.copy(customQuickCommands = updated) }
        emitToast("已删除")
    }

    fun fetchTargetLogcat(filter: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            val res = engine.getLogcat(serial, lines = 150, filter = filter)
            val lines = res.stdout.lines().filter { it.isNotBlank() }
            _shellState.update { it.copy(logcatLines = lines) }
            emitToast("${lines.size} 行 (${res.durationMs}ms)")
        }
    }

    fun clearLogcatLines() = _shellState.update { it.copy(logcatLines = emptyList()) }

    fun installApkFromUri(uri: Uri) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        viewModelScope.launch {
            _appsState.update { it.copy(isInstallingApk = true, isBusy = true) }
            _scrcpyState.update { it.copy(isInstallingApk = true, isBusy = true) }
            _filesState.update { it.copy(isInstallingApk = true, isBusy = true) }
            setGlobalBusy(true)
            try {
                val res = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { stream ->
                        engine.installApkStream(serial, stream)
                    }
                }
                if (res == null) {
                    emitToast("无法读取 APK")
                } else {
                    val ok = res.isSuccess && res.combined.contains("Success", ignoreCase = true)
                    emitToast(if (ok) "安装成功 (${res.durationMs}ms)" else "安装失败：${res.combined}")
                    if (ok && (_rootState.value.route == BridgeRoute.DEVICE_APPS || _appsState.value.installedApps.isNotEmpty())) {
                        refreshInstalledApps(silent = true)
                    }
                }
            } catch (ex: Exception) {
                emitToast("安装异常：${ex.message}")
            } finally {
                _appsState.update { it.copy(isInstallingApk = false, isBusy = false) }
                _scrcpyState.update { it.copy(isInstallingApk = false, isBusy = false) }
                _filesState.update { it.copy(isInstallingApk = false, isBusy = false) }
                setGlobalBusy(false)
            }
        }
    }

    // ---- App Manager ----

    fun refreshInstalledApps(silent: Boolean = false) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        if (!silent) {
            appIconsJob?.cancel()
            attemptedIconKeys.clear()
        }
        viewModelScope.launch {
            _appsState.update { it.copy(isLoadingApps = true, appsError = "") }
            setGlobalBusy(true)
            val t0 = System.currentTimeMillis()
            try {
                engine.listInstalledApps(serial).onSuccess { list ->
                    android.util.Log.i("AdbPerf", "APPS_NETWORK_MS=${System.currentTimeMillis() - t0}")
                    val diskBytes = engine.readCachedAppIcons(serial, list.take(48))
                    val decoded = if (diskBytes.isNotEmpty()) decodeIconBitmaps(diskBytes) else emptyMap()
                    decoded.forEach { (pkg, bmp) -> iconLru.put("$serial|$pkg", bmp) }
                    _appsState.update { cur ->
                        if (cur.selectedSerial != serial) cur else cur.copy(
                            installedApps = list,
                            appIcons = snapshotIconsFor(serial, cur.appIcons + decoded),
                            appsError = ""
                        )
                    }
                    if (!silent) {
                        val userCount = list.count { !it.isSystem }
                        emitToast("共 ${list.size} 个（用户 $userCount / 系统 ${list.size - userCount}）")
                    }
                }.onFailure { ex ->
                    val msg = ex.message ?: "读取应用列表失败"
                    _appsState.update { it.copy(appsError = msg) }
                    emitToast(msg)
                }
            } finally {
                _appsState.update { it.copy(isLoadingApps = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun ensureAppIconsLoaded(apps: List<InstalledAppInfo>) {
        val serial = selectedSerial
        if (serial.isBlank() || apps.isEmpty()) return
        val existingIcons = _appsState.value.appIcons
        val toFetch = apps.filter { app ->
            val key = "$serial|${app.packageName}|${app.versionCode}"
            app.packageName !in existingIcons && iconLru.get("$serial|${app.packageName}") == null && key !in attemptedIconKeys
        }
        if (toFetch.isEmpty()) return

        appIconsJob?.cancel()
        appIconsJob = viewModelScope.launch {
            for (batch in toFetch.chunked(24)) {
                if (selectedSerial != serial || _rootState.value.route != BridgeRoute.DEVICE_APPS) break
                batch.forEach { attemptedIconKeys.add("$serial|${it.packageName}|${it.versionCode}") }
                val rawMap = engine.fetchAppIconsBatch(serial, batch, sizePx = 84)
                if (rawMap.isNotEmpty() && selectedSerial == serial) {
                    val decoded = decodeIconBitmaps(rawMap)
                    if (decoded.isNotEmpty()) {
                        decoded.forEach { (pkg, bmp) -> iconLru.put("$serial|$pkg", bmp) }
                        _appsState.update { cur ->
                            if (cur.selectedSerial != serial) cur else cur.copy(
                                appIcons = snapshotIconsFor(serial, cur.appIcons + decoded)
                            )
                        }
                    }
                }
            }
        }
    }

    private fun snapshotIconsFor(serial: String, merged: Map<String, ImageBitmap>): Map<String, ImageBitmap> {
        if (merged.size <= 48) return merged
        val prefix = "$serial|"
        val snap = iconLru.snapshot()
        val out = LinkedHashMap<String, ImageBitmap>(snap.size)
        snap.forEach { (k, bmp) ->
            if (k.startsWith(prefix)) out[k.removePrefix(prefix)] = bmp
        }
        return out
    }

    private suspend fun decodeIconBitmaps(raw: Map<String, ByteArray>): Map<String, ImageBitmap> =
        withContext(Dispatchers.Default) {
            val out = LinkedHashMap<String, ImageBitmap>(raw.size)
            raw.forEach { (pkg, bytes) ->
                runCatching {
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
                }.getOrNull()?.let { out[pkg] = it }
            }
            out
        }

    fun launchInstalledApp(packageName: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            val res = engine.launchApp(serial, packageName)
            val label = _appsState.value.installedApps.firstOrNull { it.packageName == packageName }?.displayTitle ?: packageName
            emitToast(if (res.isSuccess) "已启动 $label (${res.durationMs}ms)" else "启动失败：${res.combined.ifBlank { label }}")
        }
    }

    fun uninstallInstalledApp(packageName: String, keepData: Boolean = false) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            val res = engine.uninstallApp(serial, packageName, keepData = keepData)
            if (res.isSuccess) {
                val label = _appsState.value.installedApps.firstOrNull { it.packageName == packageName }?.displayTitle ?: packageName
                iconLru.remove("$serial|$packageName")
                _appsState.update { cur ->
                    cur.copy(
                        installedApps = cur.installedApps.filterNot { it.packageName == packageName },
                        appIcons = cur.appIcons - packageName
                    )
                }
                emitToast("已卸载 $label (${res.durationMs}ms)")
            } else {
                emitToast("卸载失败：${res.combined.ifBlank { "受保护应用" }}")
            }
        }
    }

    fun forceStopInstalledApp(packageName: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            val res = engine.forceStopApp(serial, packageName)
            emitToast(if (res.isSuccess) "已停止 $packageName" else "停止失败：${res.combined}")
        }
    }

    // ---- Remote File Manager ----

    fun loadRemoteDirectory(dirPath: String, silent: Boolean = false) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val normalized = AdbParsers.normalizeRemotePath(dirPath)
        val cached = engine.files.getCachedDirectory(serial, normalized)
        if (cached != null) {
            _filesState.update { it.copy(currentRemotePath = normalized, remoteFiles = cached, filesError = "") }
        }
        viewModelScope.launch {
            _filesState.update { it.copy(isLoadingFiles = true, filesError = "") }
            setGlobalBusy(true)
            val t0 = System.currentTimeMillis()
            try {
                engine.listRemoteFiles(serial, normalized).onSuccess { entries ->
                    android.util.Log.i("AdbPerf", "FILES_NETWORK_MS=${System.currentTimeMillis() - t0}")
                    _filesState.update {
                        it.copy(currentRemotePath = normalized, remoteFiles = entries, filesError = "")
                    }
                    if (!silent) emitToast("$normalized (${entries.size} 项)")
                }.onFailure { ex ->
                    val msg = ex.message ?: "无法打开目录"
                    _filesState.update { it.copy(filesError = msg) }
                    emitToast(msg)
                }
            } finally {
                _filesState.update { it.copy(isLoadingFiles = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun navigateParentDirectory() {
        val current = _filesState.value.currentRemotePath
        val parent = AdbParsers.parentRemotePath(current)
        if (parent != current) loadRemoteDirectory(parent, silent = true)
    }

    fun uploadLocalUriToCurrentDir(uri: Uri) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val targetDir = _filesState.value.currentRemotePath
        viewModelScope.launch {
            _filesState.update { it.copy(isTransferringFile = true, isBusy = true) }
            setGlobalBusy(true)
            try {
                val fileName = resolveDisplayName(uri)
                val remotePath = AdbParsers.joinRemotePath(targetDir, fileName)
                val res = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { stream ->
                        engine.pushFileStream(serial, stream, remotePath)
                    }
                }
                if (res == null) emitToast("无法读取文件")
                else if (res.isSuccess) {
                    emitToast("已上传 $fileName (${res.durationMs}ms)")
                    loadRemoteDirectory(targetDir, silent = true)
                } else emitToast("上传失败：${res.combined}")
            } catch (ex: Exception) {
                emitToast("上传异常：${ex.message}")
            } finally {
                _filesState.update { it.copy(isTransferringFile = false, isBusy = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun downloadRemoteFileToUri(remotePath: String, targetUri: Uri) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val fileName = remotePath.substringAfterLast('/')
        viewModelScope.launch {
            _filesState.update { it.copy(isTransferringFile = true, isBusy = true) }
            _appsState.update { it.copy(isTransferringFile = true, isBusy = true) }
            setGlobalBusy(true)
            try {
                val res = withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(targetUri)?.use { out ->
                        engine.pullFileToStream(serial, remotePath, out)
                    }
                }
                if (res == null) emitToast("无法写入目标位置")
                else if (res.isSuccess) emitToast("已下载 $fileName (${res.durationMs}ms)")
                else emitToast("下载失败：${res.combined}")
            } catch (ex: Exception) {
                emitToast("下载异常：${ex.message}")
            } finally {
                _filesState.update { it.copy(isTransferringFile = false, isBusy = false) }
                _appsState.update { it.copy(isTransferringFile = false, isBusy = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun createRemoteFolder(folderName: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val clean = folderName.trim()
        if (!AdbParsers.isValidFileName(clean)) {
            emitToast("名称无效")
            return
        }
        val dir = _filesState.value.currentRemotePath
        runTask {
            val res = engine.createRemoteDirectory(serial, AdbParsers.joinRemotePath(dir, clean))
            if (res.isSuccess) {
                emitToast("已新建 $clean")
                loadRemoteDirectory(dir, silent = true)
            } else emitToast("新建失败：${res.combined}")
        }
    }

    fun renameRemoteFile(oldPath: String, newName: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val clean = newName.trim()
        if (!AdbParsers.isValidFileName(clean)) {
            emitToast("名称无效")
            return
        }
        val newPath = AdbParsers.joinRemotePath(AdbParsers.parentRemotePath(oldPath), clean)
        runTask {
            val res = engine.renameRemotePath(serial, oldPath, newPath)
            if (res.isSuccess) {
                emitToast("已重命名")
                loadRemoteDirectory(_filesState.value.currentRemotePath, silent = true)
            } else emitToast("重命名失败：${res.combined}")
        }
    }

    fun deleteRemoteFile(remotePath: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val name = remotePath.substringAfterLast('/')
        runTask {
            val res = engine.deleteRemotePath(serial, remotePath)
            if (res.isSuccess) {
                emitToast("已删除 $name")
                loadRemoteDirectory(_filesState.value.currentRemotePath, silent = true)
            } else emitToast("删除失败：${res.combined}")
        }
    }

    fun previewRemoteTextFile(entry: RemoteFileEntry) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            engine.readRemoteTextPreview(serial, entry.fullPath).onSuccess { text ->
                _filesState.update {
                    it.copy(previewFileTitle = entry.name, previewFilePath = entry.fullPath, previewFileContent = text)
                }
            }.onFailure { ex ->
                emitToast(ex.message ?: "读取失败")
            }
        }
    }

    fun dismissFilePreview() {
        _filesState.update { it.copy(previewFileTitle = "", previewFilePath = "", previewFileContent = null) }
    }

    fun installRemoteApk(remotePath: String) {
        val serial = selectedSerial
        if (serial.isBlank()) return
        val fileName = remotePath.substringAfterLast('/')
        viewModelScope.launch {
            _filesState.update { it.copy(isInstallingApk = true, isBusy = true) }
            setGlobalBusy(true)
            try {
                val res = engine.installRemoteApk(serial, remotePath)
                if (res.isSuccess) {
                    emitToast("已安装 $fileName (${res.durationMs}ms)")
                } else {
                    emitToast("安装失败：${res.combined}")
                }
            } finally {
                _filesState.update { it.copy(isInstallingApk = false, isBusy = false) }
                setGlobalBusy(false)
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String {
        val queried = runCatching {
            app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()?.trim().orEmpty()
        val fallback = uri.lastPathSegment?.substringAfterLast('/')?.trim().orEmpty()
        val chosen = queried.ifBlank { fallback }.replace('/', '_')
        return if (AdbParsers.isValidFileName(chosen)) chosen else "upload_${System.currentTimeMillis()}.bin"
    }

    fun rebootTargetDevice(mode: String = "") {
        val serial = selectedSerial
        if (serial.isBlank()) return
        runTask {
            stopScrcpyIfInitialized()
            val res = engine.rebootDevice(serial, mode)
            emitToast(if (res.isSuccess) "已发送重启指令" else "重启失败：${res.combined}")
        }
    }

    // ---- Standalone Gateway & qr-proxy Reverse Tunnel ----

    fun toggleGateway(enable: Boolean) {
        if (enable) {
            // Defer POST_NOTIFICATIONS runtime request until user actually starts the foreground gateway!
            viewModelScope.launch { _events.send(BridgeUiEvent.RequestNotificationPermission) }
            BridgeGatewayService.start(app)
            emitToast("正在启动网关...")
        } else {
            BridgeGatewayService.stop(app)
            emitToast("已停止网关")
        }
    }

    fun runGatewaySelfCheck() {
        val gw = _gatewayState.value
        if (!gw.status.running) {
            emitToast("请先启动网关")
            return
        }
        runTask {
            val port = gw.status.port
            val token = gw.config.token
            val resultMsg = withContext(Dispatchers.IO) {
                runCatching {
                    val t0 = System.currentTimeMillis()
                    val conn = URL("http://127.0.0.1:$port/api/v1/health")
                        .openConnection(Proxy.NO_PROXY) as HttpURLConnection
                    conn.connectTimeout = 2000
                    conn.readTimeout = 2000
                    conn.setRequestProperty("Authorization", "Bearer $token")
                    val code = conn.responseCode
                    conn.disconnect()
                    val ms = (System.currentTimeMillis() - t0).coerceAtLeast(1L)
                    if (code == 200) "自检通过 :$port (${ms}ms)" else "自检异常 HTTP $code"
                }.getOrElse { ex -> "自检失败：${ex.message}" }
            }
            emitToast(resultMsg)
        }
    }

    fun updateGatewayPort(portText: String) {
        val port = portText.trim().toIntOrNull()
        if (port == null || port !in 1024..65535) {
            emitToast("端口需为 1024–65535")
            return
        }
        if (_gatewayState.value.status.running) {
            emitToast("请先停止网关")
            return
        }
        val next = configStore.updatePort(port)
        _gatewayState.update { it.copy(config = next) }
        emitToast("已保存端口 $port")
    }

    fun toggleReadOnly(readOnly: Boolean) {
        val next = configStore.updateReadOnly(readOnly)
        _gatewayState.update { it.copy(config = next) }
        emitToast(if (readOnly) "已切换只读模式" else "已切换全控模式")
    }

    fun togglePreferRoot(preferRoot: Boolean) {
        val next = configStore.updatePreferRoot(preferRoot)
        _gatewayState.update { it.copy(config = next) }
        restartAdbServer()
    }

    fun rotateBearerToken() {
        val next = configStore.rotateToken()
        _gatewayState.update { it.copy(config = next) }
        emitToast("Token 已轮换")
    }

    fun clearAuditLogs() {
        app.clearAuditLogs()
        emitToast("已清空审计记录")
    }

    fun copyText(label: String, text: String) {
        viewModelScope.launch { _events.send(BridgeUiEvent.Copy(label, text)) }
    }

    fun copySkillEnvSnippet() {
        val gw = _gatewayState.value
        val ip = gw.lanIp.ifBlank { "<局域网IP>" }
        val snippet = """
            export ADB_BRIDGE_URL="http://$ip:${gw.config.port}"
            export ADB_BRIDGE_TOKEN="${gw.config.token}"
        """.trimIndent()
        copyText("环境变量", snippet)
    }

    // ---- qr-proxy Reverse Tunnel Controls ----

    fun saveQrProxyConfig(
        apiBaseUrl: String,
        tunnelServerAddr: String,
        wsUrl: String,
        licenseKey: String,
        licenseSecret: String,
        transport: String,
        certFingerprint: String
    ) {
        val current = _gatewayState.value.qrConfig
        val saved = configStore.saveQrProxyConfig(
            QrProxyConfig(
                apiBaseUrl = apiBaseUrl,
                tunnelServerAddr = tunnelServerAddr,
                wsUrl = wsUrl,
                licenseKey = licenseKey,
                licenseSecret = licenseSecret,
                clientId = current.clientId,
                transport = transport,
                certFingerprint = certFingerprint
            )
        )
        _gatewayState.update { it.copy(qrConfig = saved, tunnelError = "") }
        if (saved.isConfigured) {
            emitToast("已保存穿透配置，正在校验连接...")
            refreshQrProxyStatus(silent = false)
        } else {
            emitToast("已保存配置")
        }
    }

    fun refreshQrProxyStatus(silent: Boolean = false) {
        val cfg = _gatewayState.value.qrConfig
        if (!cfg.isConfigured) {
            if (!silent) emitToast("请先配置 qr-proxy License 凭据")
            return
        }
        viewModelScope.launch {
            _gatewayState.update { it.copy(isRefreshingTunnel = true, tunnelError = "") }
            if (!silent) setGlobalBusy(true)
            try {
                app.qrProxyApi.fetchStatus(cfg).onSuccess { serverStatus ->
                    _gatewayState.update {
                        it.copy(
                            qrServerStatus = serverStatus,
                            tunnelError = ""
                        )
                    }
                    if (!silent) {
                        val label = serverStatus.licenseName?.takeIf { it.isNotBlank() } ?: serverStatus.licenseKey
                        emitToast("已同步 $label · ${serverStatus.mappingCount} 条通道")
                    }
                }.onFailure { ex ->
                    val msg = ex.message ?: "无法连接 qr-proxy 服务端"
                    _gatewayState.update { it.copy(tunnelError = msg) }
                    if (!silent) emitToast("同步失败：$msg")
                }
            } finally {
                _gatewayState.update { it.copy(isRefreshingTunnel = false) }
                if (!silent) setGlobalBusy(false)
            }
        }
    }

    fun toggleQrProxyTunnel(enable: Boolean) {
        if (!enable) {
            BridgeGatewayService.stopTunnel(app)
            emitToast("已停止内网穿透")
            return
        }
        val gw = _gatewayState.value
        val cfg = gw.qrConfig
        if (!cfg.isConfigured) {
            emitToast("请先配置 qr-proxy License Key 与 Secret")
            return
        }
        viewModelScope.launch {
            _events.send(BridgeUiEvent.RequestNotificationPermission)
            setGlobalBusy(true)
            try {
                // Discover authoritative tunnel host/port/fingerprint/wsPath before spawning client binary
                val latestStatus = app.qrProxyApi.fetchStatus(cfg).getOrNull() ?: gw.qrServerStatus
                if (latestStatus != null) {
                    _gatewayState.update { it.copy(qrServerStatus = latestStatus, tunnelError = "") }
                }
                val endpoint = QrProxyCrypto.resolveEffectiveTunnelEndpoint(cfg, latestStatus)
                BridgeGatewayService.startTunnel(app, endpoint)
                emitToast("正在连接穿透隧道 ${endpoint.serverAddr}...")
            } catch (ex: Exception) {
                val msg = ex.message ?: "启动穿透失败"
                _gatewayState.update { it.copy(tunnelError = msg) }
                emitToast(msg)
            } finally {
                setGlobalBusy(false)
            }
        }
    }

    fun createQrProxyMapping(
        mappingType: String,
        protocol: String,
        clientHost: String,
        clientPort: Int,
        accessMode: String,
        subdomain: String = "",
        description: String = ""
    ) {
        val cfg = _gatewayState.value.qrConfig
        if (!cfg.isConfigured) {
            emitToast("请先配置 qr-proxy License 凭据")
            return
        }
        if (clientPort !in 1..65535) {
            emitToast("端口需为 1–65535")
            return
        }
        viewModelScope.launch {
            _gatewayState.update { it.copy(isMutatingMapping = true, tunnelError = "") }
            setGlobalBusy(true)
            try {
                app.qrProxyApi.createMapping(
                    config = cfg,
                    mappingType = mappingType,
                    protocol = protocol,
                    clientHost = clientHost,
                    clientPort = clientPort,
                    accessMode = accessMode,
                    subdomain = subdomain,
                    description = description
                ).onSuccess { created ->
                    val statusRes = app.qrProxyApi.fetchStatus(cfg).getOrNull()
                    if (statusRes != null) {
                        _gatewayState.update { it.copy(qrServerStatus = statusRes, tunnelError = "") }
                    }
                    val fallbackHost = QrProxyCrypto.resolveEffectiveTunnelEndpoint(cfg, statusRes ?: _gatewayState.value.qrServerStatus).publicDisplayHost
                    val entry = created.resolvePublicEntryDisplay(fallbackHost)
                    emitToast("通道已创建：$entry")
                }.onFailure { ex ->
                    val msg = ex.message ?: "创建穿透通道失败"
                    _gatewayState.update { it.copy(tunnelError = msg) }
                    emitToast(msg)
                }
            } finally {
                _gatewayState.update { it.copy(isMutatingMapping = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun toggleQrProxyMappingEnabled(mappingId: String, enabled: Boolean) {
        val cfg = _gatewayState.value.qrConfig
        if (!cfg.isConfigured) return
        viewModelScope.launch {
            _gatewayState.update { it.copy(isMutatingMapping = true) }
            setGlobalBusy(true)
            try {
                app.qrProxyApi.setMappingEnabled(cfg, mappingId, enabled).onSuccess {
                    val statusRes = app.qrProxyApi.fetchStatus(cfg).getOrNull()
                    if (statusRes != null) {
                        _gatewayState.update { it.copy(qrServerStatus = statusRes, tunnelError = "") }
                    }
                    emitToast(if (enabled) "通道已启用" else "通道已暂停")
                }.onFailure { ex ->
                    emitToast("切换失败：${ex.message}")
                }
            } finally {
                _gatewayState.update { it.copy(isMutatingMapping = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun deleteQrProxyMapping(mappingId: String) {
        val cfg = _gatewayState.value.qrConfig
        if (!cfg.isConfigured) return
        viewModelScope.launch {
            _gatewayState.update { it.copy(isMutatingMapping = true) }
            setGlobalBusy(true)
            try {
                app.qrProxyApi.deleteMapping(cfg, mappingId).onSuccess {
                    val statusRes = app.qrProxyApi.fetchStatus(cfg).getOrNull()
                    if (statusRes != null) {
                        _gatewayState.update { it.copy(qrServerStatus = statusRes, tunnelError = "") }
                    } else {
                        _gatewayState.update { cur ->
                            val prev = cur.qrServerStatus ?: return@update cur
                            val nextList = prev.mappings.filterNot { it.mappingId == mappingId }
                            cur.copy(qrServerStatus = prev.copy(mappings = nextList, mappingCount = nextList.size))
                        }
                    }
                    emitToast("通道已删除")
                }.onFailure { ex ->
                    emitToast("删除失败：${ex.message}")
                }
            } finally {
                _gatewayState.update { it.copy(isMutatingMapping = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun shareQrProxyMappingP2p(mapping: QrProxyMapping, revokeExisting: Boolean = false) {
        val gw = _gatewayState.value
        val cfg = gw.qrConfig
        if (!cfg.isConfigured) return
        if (!mapping.allowsP2p) {
            emitToast("该通道为纯公网模式，未启用 P2P 访问")
            return
        }
        viewModelScope.launch {
            _gatewayState.update { it.copy(isMutatingMapping = true) }
            setGlobalBusy(true)
            try {
                val endpoint = QrProxyCrypto.resolveEffectiveTunnelEndpoint(cfg, gw.qrServerStatus)
                app.qrProxyApi.issueP2pToken(
                    config = cfg,
                    mapping = mapping,
                    resolvedServerAddr = endpoint.serverAddr,
                    revokeExisting = revokeExisting
                ).onSuccess { issued ->
                    _gatewayState.update { it.copy(lastIssuedP2p = issued, tunnelError = "") }
                    copyText("P2P 分享串", issued.shareUri)
                }.onFailure { ex ->
                    emitToast("签发 P2P 分享串失败：${ex.message}")
                }
            } finally {
                _gatewayState.update { it.copy(isMutatingMapping = false) }
                setGlobalBusy(false)
            }
        }
    }

    fun dismissIssuedP2p() {
        _gatewayState.update { it.copy(lastIssuedP2p = null) }
    }

    // ---- Background Keep-Alive & Root Exemption ----

    fun refreshKeepAliveStatus() {
        viewModelScope.launch(Dispatchers.IO) {
            val cfg = configStore.loadKeepAliveConfig()
            app.syncFloatingOverlay()
            val st = app.keepAliveManager.refreshStatus()
            _gatewayState.update { it.copy(keepAliveConfig = cfg, keepAliveStatus = st) }
        }
    }

    fun toggleFloatingWindow(enabled: Boolean) {
        if (!enabled) {
            val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(floatingWindowEnabled = false))
            _gatewayState.update { it.copy(keepAliveConfig = next) }
            app.syncFloatingOverlay()
            refreshKeepAliveStatus()
            emitToast("已关闭状态悬浮窗")
            return
        }
        viewModelScope.launch {
            var granted = withContext(Dispatchers.IO) { app.keepAliveManager.canDrawOverlays() }
            if (!granted) {
                // On rooted devices, grant SYSTEM_ALERT_WINDOW silently via appops to save a settings round-trip
                engine.grantOverlayPermissionWithRoot(app.packageName)
                granted = withContext(Dispatchers.IO) { app.keepAliveManager.canDrawOverlays() }
            }
            val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(floatingWindowEnabled = true))
            _gatewayState.update { it.copy(keepAliveConfig = next) }
            if (granted) {
                app.syncFloatingOverlay()
                refreshKeepAliveStatus()
                val anyActive = _gatewayState.value.status.running ||
                    _gatewayState.value.qrRuntime.running ||
                    _gatewayState.value.localWirelessAdb.enabled
                emitToast(
                    if (next.floatingOnlyWhenActive && !anyActive) {
                        "悬浮窗已开启（启动网关、穿透或 5555 时自动显示）"
                    } else {
                        "状态悬浮窗已开启，可拖动贴边、轻点展开"
                    }
                )
            } else {
                refreshKeepAliveStatus()
                emitToast("请授予「显示在其他应用上层」权限，返回后自动显示悬浮窗")
                runCatching { app.startActivity(app.keepAliveManager.buildOverlayPermissionIntent()) }
            }
        }
    }

    fun toggleFloatingOnlyWhenActive(onlyWhenActive: Boolean) {
        val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(floatingOnlyWhenActive = onlyWhenActive))
        _gatewayState.update { it.copy(keepAliveConfig = next) }
        app.syncFloatingOverlay()
        refreshKeepAliveStatus()
        emitToast(if (onlyWhenActive) "悬浮窗将在无运行服务时自动隐藏" else "悬浮窗已设为常驻显示")
    }

    fun toggleKeepAliveWakeLock(enabled: Boolean) {
        val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(holdWakeAndWifiLock = enabled))
        _gatewayState.update { it.copy(keepAliveConfig = next) }
        if (_gatewayState.value.status.running || _gatewayState.value.qrRuntime.running) {
            BridgeGatewayService.syncLocks(app)
        }
        emitToast(if (enabled) "运行期已启用锁屏 CPU 与 Wi-Fi 保活" else "已关闭运行期锁屏保活")
    }

    fun toggleKeepAliveAutoRecover(enabled: Boolean) {
        val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(autoRecoverOnKill = enabled))
        _gatewayState.update { it.copy(keepAliveConfig = next) }
        emitToast(if (enabled) "已开启被系统回收自动恢复" else "已关闭自动恢复")
    }

    fun toggleKeepAliveAutoBoot(enabled: Boolean) {
        val next = configStore.saveKeepAliveConfig(_gatewayState.value.keepAliveConfig.copy(autoStartOnBoot = enabled))
        _gatewayState.update { it.copy(keepAliveConfig = next) }
        emitToast(if (enabled) "已开启开机自动恢复（请同步在系统开启自启动）" else "已关闭开机自动恢复")
    }

    fun toggleKeepAliveBoot5555(enabled: Boolean) {
        val cur = _gatewayState.value.keepAliveConfig
        val next = configStore.saveKeepAliveConfig(
            cur.copy(
                autoStartOnBoot = if (enabled) true else cur.autoStartOnBoot,
                autoEnableLocal5555OnBoot = enabled
            )
        )
        _gatewayState.update { it.copy(keepAliveConfig = next) }
        emitToast(if (enabled) "开机将自动通过 Root 开启本机 5555" else "已关闭开机自动开启本机 5555")
    }

    fun requestBatteryOptimizationExemption() {
        runCatching {
            app.startActivity(app.keepAliveManager.buildRequestIgnoreBatteryOptimizationIntent())
        }.onFailure {
            emitToast("无法打开电池优化设置，请在系统「应用信息 → 省电策略」选择无限制")
        }
    }

    fun openOemAutoStartSettings() {
        runCatching {
            app.startActivity(app.keepAliveManager.buildOemAutoStartIntent())
        }.onFailure {
            emitToast("无法直达自启动设置，请在系统安全中心中允许 AdbBridge 自启动")
        }
    }

    fun applyRootKeepAliveExemption() {
        if (_gatewayState.value.isApplyingRootKeepAlive) return
        viewModelScope.launch {
            _gatewayState.update { it.copy(isApplyingRootKeepAlive = true) }
            setGlobalBusy(true)
            try {
                engine.applyRootKeepAliveExemption(app.packageName).onSuccess { msg ->
                    configStore.markRootKeepAliveApplied(true)
                    val refreshed = withContext(Dispatchers.IO) {
                        app.keepAliveManager.refreshStatus(lastMessage = msg)
                    }
                    _gatewayState.update { it.copy(keepAliveStatus = refreshed) }
                    emitToast(msg)
                }.onFailure { ex ->
                    emitToast(ex.message ?: "Root 保活加固失败")
                }
            } finally {
                _gatewayState.update { it.copy(isApplyingRootKeepAlive = false) }
                setGlobalBusy(false)
            }
        }
    }

    // ---- Cloudflare OTA App Updates ----

    fun checkForUpdate(manual: Boolean = true) {
        val current = _updateState.value
        if (current.isDownloading) {
            if (manual) _updateState.update { it.copy(showDialog = true) }
            return
        }
        if (current.isChecking) return

        updateCheckJob?.cancel()
        updateCheckJob = viewModelScope.launch {
            _updateState.update { it.copy(isChecking = true, errorMessage = "") }
            _homeState.update { it.copy(isCheckingUpdate = true) }

            val result = updateManager.checkForUpdate()
            result.onSuccess { outcome ->
                if (outcome.hasUpdate) {
                    val ignoredCode = withContext(Dispatchers.IO) { configStore.loadIgnoredUpdateVersionCode() }
                    val shouldShow = manual || outcome.isForced || outcome.manifest.versionCode != ignoredCode
                    _homeState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdateVersion = outcome.manifest.versionName
                        )
                    }
                    _updateState.update { cur ->
                        val sameRelease = cur.manifest?.versionCode == outcome.manifest.versionCode
                        val expectedBytes = outcome.matchedPatch?.sizeBytes ?: outcome.manifest.sizeBytes
                        cur.copy(
                            isChecking = false,
                            manifest = outcome.manifest,
                            matchedPatch = outcome.matchedPatch,
                            isForced = outcome.isForced,
                            showDialog = shouldShow || cur.showDialog,
                            statusText = if (sameRelease) cur.statusText else "",
                            downloadedBytes = if (sameRelease) cur.downloadedBytes else 0L,
                            totalBytes = if (sameRelease) cur.totalBytes else expectedBytes,
                            readyApkPath = if (sameRelease) cur.readyApkPath else "",
                            needsInstallPermission = if (sameRelease) cur.needsInstallPermission else false,
                            errorMessage = ""
                        )
                    }
                } else {
                    _homeState.update {
                        it.copy(isCheckingUpdate = false, availableUpdateVersion = "")
                    }
                    _updateState.update {
                        it.copy(
                            isChecking = false,
                            manifest = outcome.manifest,
                            isForced = false,
                            showDialog = false,
                            errorMessage = ""
                        )
                    }
                    if (manual) {
                        emitToast("已是最新版本 (v${BuildConfig.VERSION_NAME})")
                    }
                }
            }.onFailure { err ->
                _homeState.update { it.copy(isCheckingUpdate = false) }
                _updateState.update { it.copy(isChecking = false) }
                if (manual) {
                    emitToast("检查更新失败：${err.message ?: "请检查网络"}")
                }
            }
        }
    }

    fun openUpdateDialog() {
        val st = _updateState.value
        if (st.manifest != null && _homeState.value.availableUpdateVersion.isNotBlank()) {
            _updateState.update { it.copy(showDialog = true, errorMessage = "") }
        } else {
            checkForUpdate(manual = true)
        }
    }

    fun dismissUpdateDialog() {
        val st = _updateState.value
        if (!st.isForced && !st.isDownloading) {
            _updateState.update { it.copy(showDialog = false, errorMessage = "") }
        }
    }

    fun ignoreCurrentUpdate() {
        val st = _updateState.value
        val manifest = st.manifest ?: return
        if (st.isForced || st.isDownloading) return
        viewModelScope.launch(Dispatchers.IO) {
            configStore.saveIgnoredUpdateVersionCode(manifest.versionCode)
        }
        _updateState.update { it.copy(showDialog = false, errorMessage = "") }
        emitToast("已忽略 v${manifest.versionName}，可随时在本机设置中手动更新")
    }

    fun startUpdateDownload() {
        val st = _updateState.value
        val manifest = st.manifest ?: return
        if (st.isDownloading) return

        updateDownloadJob?.cancel()
        val matchedPatch = st.matchedPatch
        val expectedBytes = matchedPatch?.sizeBytes?.takeIf { it > 0L } ?: manifest.sizeBytes
        _updateState.update {
            it.copy(
                isDownloading = true,
                statusText = if (matchedPatch != null) "增量下载中" else "下载安装包中",
                downloadedBytes = 0L,
                totalBytes = expectedBytes,
                readyApkPath = "",
                needsInstallPermission = false,
                errorMessage = ""
            )
        }
        updateDownloadJob = viewModelScope.launch {
            try {
                val result = updateManager.downloadAndVerifyApk(
                    manifest = manifest,
                    matchedPatch = matchedPatch,
                    onStage = { stage ->
                        _updateState.update { cur -> cur.copy(statusText = stage) }
                    },
                    onProgress = { downloaded, total ->
                        _updateState.update { cur ->
                            cur.copy(downloadedBytes = downloaded, totalBytes = total)
                        }
                    }
                )
                result.onSuccess { apkFile ->
                    val canInstall = updateManager.canRequestPackageInstalls()
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            statusText = "",
                            readyApkPath = apkFile.absolutePath,
                            needsInstallPermission = !canInstall,
                            errorMessage = ""
                        )
                    }
                    if (canInstall) {
                        launchApkInstaller(apkFile)
                    } else {
                        emitToast("请开启“允许安装应用”权限后完成更新")
                    }
                }.onFailure { err ->
                    if (err is CancellationException) throw err
                    _updateState.update {
                        it.copy(
                            isDownloading = false,
                            statusText = "",
                            errorMessage = err.message ?: "下载失败，请重试"
                        )
                    }
                }
            } catch (_: CancellationException) {
                _updateState.update {
                    it.copy(isDownloading = false, statusText = "", downloadedBytes = 0L, errorMessage = "")
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        updateDownloadJob = null
        _updateState.update {
            it.copy(isDownloading = false, downloadedBytes = 0L, errorMessage = "")
        }
    }

    fun openUnknownSourcesSettings() {
        runCatching {
            app.startActivity(updateManager.buildInstallSettingsIntent())
        }.onFailure {
            _updateState.update { cur -> cur.copy(errorMessage = "无法打开安装权限设置页，请在系统设置中手动允许") }
        }
    }

    fun installDownloadedUpdate() {
        val path = _updateState.value.readyApkPath
        val apkFile = path.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
        if (apkFile == null) {
            _updateState.update {
                it.copy(readyApkPath = "", needsInstallPermission = false, errorMessage = "安装包缓存已失效，请重新下载")
            }
            return
        }
        if (!updateManager.canRequestPackageInstalls()) {
            _updateState.update {
                it.copy(needsInstallPermission = true, errorMessage = "尚未开启“允许安装应用”权限")
            }
            openUnknownSourcesSettings()
            return
        }
        _updateState.update { it.copy(needsInstallPermission = false, errorMessage = "") }
        launchApkInstaller(apkFile)
    }

    private fun launchApkInstaller(apkFile: File) {
        runCatching {
            app.startActivity(updateManager.buildInstallApkIntent(apkFile))
        }.onFailure { err ->
            _updateState.update {
                it.copy(errorMessage = "拉起系统安装器失败：${err.message ?: "请重试"}")
            }
        }
    }

    private fun refreshSavedFromStore() {
        val saved: List<SavedWirelessDevice> = configStore.loadSavedWirelessDevices()
        _homeState.update { it.copy(savedDevices = saved) }
        syncSelectedDeviceHeaders()
    }

    private fun applyDeviceList(list: List<AdbDeviceInfo>) {
        val sel = selectedSerial.takeIf { s -> list.any { it.serial == s } }
            ?: list.firstOrNull { it.isOnline }?.serial
            ?: list.firstOrNull()?.serial
            ?: ""
        _homeState.update { it.copy(devices = list) }
        _gatewayState.update { it.copy(devices = list) }
        syncSelectedDeviceHeaders(sel)
    }

    private fun setGlobalBusy(active: Boolean) {
        val count = if (active) activeBusyCount.incrementAndGet() else (activeBusyCount.decrementAndGet().coerceAtLeast(0))
        if (count == 0) activeBusyCount.set(0)
        val busy = count > 0
        _rootState.update { if (it.isGlobalBusy == busy) it else it.copy(isGlobalBusy = busy) }
    }

    private fun setScreenBusy(busy: Boolean) {
        _homeState.update { it.copy(isBusy = busy) }
        _shellState.update { it.copy(isBusy = busy) }
        _scrcpyState.update { it.copy(isBusy = busy) }
        _appsState.update { it.copy(isBusy = busy) }
        _filesState.update { it.copy(isBusy = busy) }
    }

    private fun runTask(block: suspend () -> Unit) {
        viewModelScope.launch {
            setGlobalBusy(true)
            setScreenBusy(true)
            try {
                block()
            } catch (ex: Exception) {
                emitToast("异常：${ex.message ?: "未知错误"}")
            } finally {
                setScreenBusy(false)
                setGlobalBusy(false)
            }
        }
    }

    private fun emitToast(msg: String) {
        viewModelScope.launch { _events.send(BridgeUiEvent.Toast(msg)) }
    }
}
