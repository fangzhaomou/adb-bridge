package dev.adbbridge.app.data.adb

import android.content.Context
import com.topjohnwu.superuser.Shell
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.model.AdbDeviceInfo
import dev.adbbridge.app.data.model.BatchConnectSummary
import dev.adbbridge.app.data.model.EnableWirelessResult
import dev.adbbridge.app.data.model.InputRequest
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.data.model.LanScanCandidate
import dev.adbbridge.app.data.model.LanScanProgress
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.MdnsServiceInfo
import dev.adbbridge.app.data.model.PairAndProbeResult
import dev.adbbridge.app.data.model.PerfStats
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.model.ShellExecResult
import dev.adbbridge.app.data.model.UiNodeInfo
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import dev.adbbridge.app.data.scrcpy.ScrcpyProtocol
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Proxy
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Cohesive ADB engine facade:
 * - Zero-fork 127.0.0.1:5038 TCP transport (`AdbSocketClient`)
 * - Delegates /24 LAN scanning to single-thread NIO `LanScanner`
 * - Delegates App & File domain logic to `DeviceAppRepository` and `DeviceFileRepository`
 * - Lazy `libsu` configuration & zero-fork startup version check
 */
class AdbEngine(
    private val context: Context,
    private val configStore: BridgeConfigStore
) {
    companion object {
        const val ADB_SERVER_PORT = 5038
        private const val ROOT_HOME_DIR = "/data/adb/adb-bridge-home"
        private const val META_CACHE_TTL_MS = 30_000L
        private const val ENV_CACHE_TTL_MS = 20_000L
    }

    private data class CachedDeviceProps(
        val model: String,
        val androidVersion: String,
        val sdkInt: String,
        val wifiIp: String,
        val batteryLevel: Int?,
        val screenSize: String,
        val tcpLatencyMs: Long?,
        val updatedAt: Long
    )

    private val socketClient = AdbSocketClient(port = ADB_SERVER_PORT)
    private val nsdDiscovery by lazy(LazyThreadSafetyMode.SYNCHRONIZED) { NsdAdbDiscovery(context) }
    private val serverStartMutex = Mutex()
    private val libsuConfigured = AtomicBoolean(false)

    private val devicePropsCache = ConcurrentHashMap<String, CachedDeviceProps>()
    private val verifiedScrcpySerials = ConcurrentHashMap.newKeySet<String>()

    val apps = DeviceAppRepository(
        context = context,
        runShell = { serial, cmd, timeout -> runShell(serial, cmd, timeout) },
        runCli = { args, timeout -> runAdbCli(args, timeout) },
        ensureServer = { ensureServerFast() }
    )

    val files = DeviceFileRepository(
        context = context,
        runShell = { serial, cmd, timeout -> runShell(serial, cmd, timeout) },
        runCli = { args, timeout -> runAdbCli(args, timeout) },
        ensureServer = { ensureServerFast() }
    )

    @Volatile private var serverVerifiedUp: Boolean = false
    @Volatile private var cachedAdbVersion: String = ""
    @Volatile private var cachedRootMode: Boolean? = null
    @Volatile private var cachedRootCheckedAt: Long = 0L
    @Volatile private var cachedLanIp: String = ""
    @Volatile private var cachedLanCheckedAt: Long = 0L
    @Volatile private var cachedDeviceCount: Int = 0
    @Volatile private var lastPerfPublishedAt: Long = 0L

    private val socketCalls = AtomicLong(0L)
    private val cliCalls = AtomicLong(0L)
    private val cacheHits = AtomicLong(0L)
    private val totalSocketMicros = AtomicLong(0L)
    private val latencySamples = AtomicLong(0L)

    private val _perfStats = MutableStateFlow(PerfStats())
    val perfStats: StateFlow<PerfStats> = _perfStats.asStateFlow()

    private val adbBinaryFile: File
        get() = File(context.applicationInfo.nativeLibraryDir, "libadb.so")

    private val appHomeDir: File
        get() = File(context.filesDir, "adb-home").apply { mkdirs() }

    private val appTmpDir: File
        get() = File(context.cacheDir, "adb-tmp").apply { mkdirs() }

    fun invalidateCaches() {
        cachedRootCheckedAt = 0L
        cachedLanCheckedAt = 0L
        devicePropsCache.clear()
        verifiedScrcpySerials.clear()
        apps.invalidate()
        files.clearCache()
    }

    fun trimTransientCaches() {
        files.clearCache()
    }

    private fun ensureLibsuConfigured() {
        if (libsuConfigured.compareAndSet(false, true)) {
            runCatching {
                Shell.enableVerboseLogging = BuildConfig.DEBUG
                Shell.setDefaultBuilder(
                    Shell.Builder.create()
                        .setFlags(Shell.FLAG_MOUNT_MASTER)
                        .setTimeout(10)
                )
            }
        }
    }

    suspend fun isRootAvailable(
        forceRefresh: Boolean = false,
        ignorePreference: Boolean = false
    ): Boolean = withContext(Dispatchers.IO) {
        if (!ignorePreference && !configStore.load().preferRootForAdb) return@withContext false
        val now = System.currentTimeMillis()
        val existing = cachedRootMode
        if (!forceRefresh && existing != null && now - cachedRootCheckedAt < ENV_CACHE_TTL_MS) {
            cacheHits.incrementAndGet()
            return@withContext existing
        }
        ensureLibsuConfigured()
        val cached = Shell.getCachedShell()
        val ok = if (cached != null && cached.isRoot && cached.isAlive) {
            true
        } else {
            runCatching { cached?.close() }
            val fresh = runCatching { Shell.getShell() }.getOrNull()
            fresh != null && fresh.isRoot && fresh.isAlive
        }
        cachedRootMode = ok
        cachedRootCheckedAt = now
        ok
    }

    fun getLocalLanIp(forceRefresh: Boolean = false): String {
        val now = System.currentTimeMillis()
        if (!forceRefresh && cachedLanIp.isNotEmpty() && now - cachedLanCheckedAt < ENV_CACHE_TTL_MS) {
            cacheHits.incrementAndGet()
            return cachedLanIp
        }
        val detected = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            var bestPrio = Int.MAX_VALUE
            var bestIp = ""
            for (ni in interfaces) {
                if (!ni.isUp || ni.isLoopback || ni.isVirtual) continue
                val name = ni.name.orEmpty().lowercase()
                val prio = when {
                    name.startsWith("wlan") -> 0
                    name.startsWith("eth") -> 1
                    else -> 2
                }
                if (prio >= bestPrio) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        val ip = addr.hostAddress.orEmpty()
                        if (AdbParsers.isPrivateLanAddress(ip)) {
                            bestPrio = prio
                            bestIp = ip
                            break
                        }
                    }
                }
            }
            bestIp
        }.getOrDefault("")
        cachedLanIp = detected
        cachedLanCheckedAt = now
        return detected
    }

    /**
     * Zero-fork startup version query: resolves 5038 protocol version in <1ms over TCP and
     * reuses cached CLI version string instead of forking `libadb.so version` on every cold start.
     */
    suspend fun getAdbVersion(): String = withContext(Dispatchers.IO) {
        if (cachedAdbVersion.isNotBlank()) {
            cacheHits.incrementAndGet()
            return@withContext cachedAdbVersion
        }
        val protoVer = runCatching {
            ensureServerFast()
            measureSocket { socketClient.hostQuery("host:version", 3000) }
        }.getOrNull()

        val persisted = configStore.loadCachedAdbVersion()
        if (persisted.isNotBlank() && (protoVer == null || persisted.contains("0x$protoVer"))) {
            cachedAdbVersion = persisted
            return@withContext persisted
        }

        val resolved = if (protoVer != null) {
            "ADB 1.0.41 (Proto 0x$protoVer)"
        } else if (!adbBinaryFile.exists()) {
            "未找到 libadb.so"
        } else {
            "ADB 引擎就绪"
        }
        cachedAdbVersion = resolved
        if (protoVer != null) configStore.saveCachedAdbVersion(resolved)
        resolved
    }

    suspend fun ensureServerFast(): Boolean = withContext(Dispatchers.IO) {
        if (serverVerifiedUp) return@withContext true
        serverStartMutex.withLock {
            if (serverVerifiedUp) return@withLock true
            if (socketClient.isServerReachable()) {
                serverVerifiedUp = true
                return@withLock true
            }
            val startRes = runAdbCli(listOf("start-server"), timeoutSec = 15)
            val reachable = socketClient.isServerReachable()
            serverVerifiedUp = reachable || startRes.isSuccess
            serverVerifiedUp
        }
    }

    suspend fun restartServer(): ShellExecResult = withContext(Dispatchers.IO) {
        serverVerifiedUp = false
        invalidateCaches()
        runCatching { socketClient.hostAction("host:kill", 3000) }
        delay(300)
        val res = runAdbCli(listOf("start-server"), timeoutSec = 15)
        serverVerifiedUp = socketClient.isServerReachable()
        res
    }

    suspend fun listDevices(
        enrichDetails: Boolean = true,
        forceRefreshMeta: Boolean = false
    ): List<AdbDeviceInfo> = withContext(Dispatchers.IO) {
        ensureServerFast()
        val raw = runSocketWithRetry { socketClient.hostQuery("host:devices-l", 5000) }
        val baseList = AdbParsers.parseDevicesList(raw)
        cachedDeviceCount = baseList.count { it.isOnline }

        val activeSerials = baseList.map { it.serial }.toSet()
        devicePropsCache.keys.retainAll(activeSerials)

        if (!enrichDetails || baseList.isEmpty()) return@withContext baseList

        val enriched = coroutineScope {
            baseList.map { dev ->
                async {
                    if (!dev.isOnline) dev else enrichDeviceCached(dev, forceRefreshMeta)
                }
            }.awaitAll()
        }

        // Single lookup outside loop (eliminates N+1 JSON deserialization!)
        val savedMap = configStore.loadSavedWirelessDevices()
            .associateBy { it.address.lowercase() }
        enriched.forEach { dev ->
            if (dev.isWireless && dev.isOnline && AdbParsers.isValidAddress(dev.serial)) {
                val existing = savedMap[dev.serial.lowercase()]
                if (existing != null && (existing.lastModel != dev.displayName || existing.lastAndroidVersion != dev.androidVersion)) {
                    configStore.upsertSavedWirelessDevice(
                        address = dev.serial,
                        alias = existing.alias,
                        pinned = existing.pinned,
                        lastModel = dev.displayName,
                        lastAndroidVersion = dev.androidVersion
                    )
                }
            }
        }
        enriched
    }

    fun getLastKnownOnlineCount(): Int = cachedDeviceCount

    suspend fun observeDeviceChanges(
        isActive: () -> Boolean,
        onEvent: (List<AdbDeviceInfo>) -> Unit
    ) = withContext(Dispatchers.IO) {
        while (isActive()) {
            try {
                ensureServerFast()
                socketClient.trackDevicesLoop(isActive) { raw ->
                    val parsed = AdbParsers.parseDevicesList(raw)
                    cachedDeviceCount = parsed.count { it.isOnline }
                    onEvent(parsed)
                }
            } catch (_: Exception) {
                serverVerifiedUp = false
                delay(2500)
            }
        }
    }

    private suspend fun enrichDeviceCached(dev: AdbDeviceInfo, forceRefresh: Boolean): AdbDeviceInfo {
        val now = System.currentTimeMillis()
        val cached = devicePropsCache[dev.serial]
        if (!forceRefresh && cached != null && now - cached.updatedAt < META_CACHE_TTL_MS) {
            cacheHits.incrementAndGet()
            return dev.copy(
                model = cached.model,
                androidVersion = cached.androidVersion,
                sdkInt = cached.sdkInt,
                wifiIp = cached.wifiIp.ifBlank { dev.wifiIp },
                batteryLevel = cached.batteryLevel,
                screenSize = cached.screenSize,
                tcpLatencyMs = cached.tcpLatencyMs
            )
        }

        val probe = """
            echo "MODEL=$(getprop ro.product.model)"
            echo "MARKET=$(getprop ro.product.marketname)"
            echo "ANDROID=$(getprop ro.build.version.release)"
            echo "SDK=$(getprop ro.build.version.sdk)"
            echo "IP=$(ip -4 addr show wlan0 2>/dev/null; ip route 2>/dev/null)"
            echo "SIZE=$(wm size 2>/dev/null)"
            echo "BAT=$(dumpsys battery 2>/dev/null | grep -m1 'level:')"
        """.trimIndent()
        val res = runShell(dev.serial, probe, timeoutSec = 8)
        if (!res.isSuccess && res.stdout.isBlank()) return dev

        var model = dev.model
        var market = ""
        var androidVer = ""
        var sdk = ""
        val ipLines = StringBuilder()
        var screenSize = ""
        var battery: Int? = null

        res.stdout.lineSequence().forEach { line ->
            when {
                line.startsWith("MODEL=") -> model = line.removePrefix("MODEL=").trim().ifBlank { model }
                line.startsWith("MARKET=") -> market = line.removePrefix("MARKET=").trim()
                line.startsWith("ANDROID=") -> androidVer = line.removePrefix("ANDROID=").trim()
                line.startsWith("SDK=") -> sdk = line.removePrefix("SDK=").trim()
                line.startsWith("IP=") -> ipLines.appendLine(line.removePrefix("IP="))
                line.startsWith("SIZE=") -> screenSize = AdbParsers.parseScreenSize(line.removePrefix("SIZE="))
                line.startsWith("BAT=") -> battery = AdbParsers.parseBatteryLevel(line.removePrefix("BAT="))
                else -> ipLines.appendLine(line)
            }
        }
        val detectedIp = AdbParsers.parseWifiIp(ipLines.toString()).ifBlank { dev.wifiIp }
        val finalModel = market.ifBlank { model }
        val wirelessLatency = if (dev.isWireless) {
            runCatching {
                runShell(dev.serial, "true", timeoutSec = 4).durationMs.coerceAtLeast(1L)
            }.getOrNull()
        } else {
            null
        }
        devicePropsCache[dev.serial] = CachedDeviceProps(
            model = finalModel,
            androidVersion = androidVer,
            sdkInt = sdk,
            wifiIp = detectedIp,
            batteryLevel = battery,
            screenSize = screenSize,
            tcpLatencyMs = wirelessLatency,
            updatedAt = now
        )
        return dev.copy(
            model = finalModel,
            androidVersion = androidVer,
            sdkInt = sdk,
            wifiIp = detectedIp,
            batteryLevel = battery,
            screenSize = screenSize,
            tcpLatencyMs = wirelessLatency
        )
    }

    suspend fun listMdnsServices(includeNsd: Boolean = true): List<MdnsServiceInfo> = withContext(Dispatchers.IO) {
        ensureServerFast()
        coroutineScope {
            val adbJob = async {
                val raw = runCatching {
                    runSocketWithRetry { socketClient.hostQuery("host:mdns:services", 5000) }
                }.getOrElse {
                    runAdbCli(listOf("mdns", "services"), timeoutSec = 8).stdout
                }
                AdbParsers.parseMdnsServices(raw)
            }
            val nsdJob = async {
                if (includeNsd) runCatching { nsdDiscovery.discover(1600L) }.getOrDefault(emptyList())
                else emptyList()
            }
            val merged = LinkedHashMap<String, MdnsServiceInfo>()
            (adbJob.await() + nsdJob.await()).forEach { svc ->
                val key = "${svc.address}|${svc.serviceType.lowercase()}"
                merged.putIfAbsent(key, svc)
            }
            merged.values.sortedWith(
                compareBy<MdnsServiceInfo> { it.isPairingService }.thenBy { it.address }
            )
        }
    }

    /**
     * Delegates to single-thread non-blocking NIO `LanScanner` (~500-750ms, 1 thread, zero native heap spike).
     */
    suspend fun scanLanSubnet(
        subnetPrefix: String = "",
        port: Int = 5555,
        onProgress: (LanScanProgress) -> Unit = {}
    ): Result<List<LanScanCandidate>> = withContext(Dispatchers.IO) {
        val localIp = getLocalLanIp(forceRefresh = true)
        val resolvedPrefix = subnetPrefix.trim().removeSuffix(".").ifBlank {
            AdbParsers.extractSubnetPrefix(localIp)
        }
        if (!AdbParsers.isValidSubnetPrefix(resolvedPrefix)) {
            return@withContext Result.failure(
                IllegalArgumentException("无效的局域网段前缀（例：192.168.8），请确认已连接 Wi-Fi")
            )
        }
        val safePort = port.coerceIn(1, 65535)
        val currentDevices = runCatching { listDevices(enrichDetails = false) }.getOrDefault(emptyList())
        val preConnected = currentDevices
            .filter { it.isOnline && it.isWireless && it.wifiIp.startsWith("$resolvedPrefix.") && it.portNumber == safePort }
            .map { dev ->
                LanScanCandidate(
                    address = "${dev.wifiIp}:$safePort",
                    ip = dev.wifiIp,
                    port = safePort,
                    latencyMs = devicePropsCache[dev.serial]?.tcpLatencyMs ?: 1L,
                    alreadyConnected = true
                )
            }
        val skipIps = buildSet {
            preConnected.forEach { add(it.ip) }
            if (localIp.isNotBlank()) add(localIp)
        }
        runCatching {
            LanScanner.scanSubnet(
                subnetPrefix = resolvedPrefix,
                port = safePort,
                skipIps = skipIps,
                preConnected = preConnected,
                onProgress = onProgress
            )
        }
    }

    private fun probeTcpPort(ip: String, port: Int, timeoutMs: Int): Long? {
        val t0 = System.nanoTime()
        return runCatching {
            Socket(Proxy.NO_PROXY).use { sock ->
                sock.connect(InetSocketAddress(ip, port), timeoutMs)
            }
            ((System.nanoTime() - t0) / 1_000_000L).coerceAtLeast(1L)
        }.getOrNull()
    }

    suspend fun connect(address: String): ShellExecResult = withContext(Dispatchers.IO) {
        val normalized = AdbParsers.normalizeWirelessAddress(address)
        if (normalized.isEmpty()) {
            return@withContext ShellExecResult(-1, "", "无效的地址格式，请使用 IP 或 IP:端口")
        }
        ensureServerFast()
        val start = System.currentTimeMillis()
        runCatching {
            val resp = runSocketWithRetry(recordLatency = false) { socketClient.hostQuery("host:connect:$normalized", 10_000) }
            val ok = resp.contains("connected", ignoreCase = true) &&
                !resp.contains("failed", ignoreCase = true) &&
                !resp.contains("cannot", ignoreCase = true) &&
                !resp.contains("unable", ignoreCase = true)
            if (ok) configStore.recordWirelessConnect(normalized)
            ShellExecResult(
                exitCode = if (ok) 0 else 1,
                stdout = resp,
                stderr = if (ok) "" else resp,
                durationMs = System.currentTimeMillis() - start,
                transportPath = "socket"
            )
        }.getOrElse { ex ->
            ShellExecResult(1, "", ex.message ?: "连接失败", System.currentTimeMillis() - start, "socket")
        }
    }

    suspend fun reconnect(address: String): ShellExecResult = withContext(Dispatchers.IO) {
        val normalized = AdbParsers.normalizeWirelessAddress(address)
        if (normalized.isEmpty()) return@withContext ShellExecResult(-1, "", "无效的重连地址：$address")
        ensureServerFast()
        runCatching { socketClient.hostQuery("host:disconnect:$normalized", 4000) }
        devicePropsCache.remove(normalized)
        delay(180)
        connect(normalized)
    }

    suspend fun disconnect(address: String = ""): ShellExecResult = withContext(Dispatchers.IO) {
        ensureServerFast()
        val raw = address.trim()
        val service = if (raw.isBlank()) "host:disconnect:" else "host:disconnect:$raw"
        val start = System.currentTimeMillis()
        runCatching {
            val resp = runSocketWithRetry { socketClient.hostQuery(service, 8000) }
            if (raw.isBlank()) devicePropsCache.clear() else devicePropsCache.remove(raw)
            ShellExecResult(0, resp.ifBlank { "disconnected" }, "", System.currentTimeMillis() - start, "socket")
        }.getOrElse { ex ->
            ShellExecResult(1, "", ex.message ?: "断开失败", System.currentTimeMillis() - start, "socket")
        }
    }

    suspend fun pruneOfflineWireless(): BatchConnectSummary = withContext(Dispatchers.IO) {
        val offlineWifi = listDevices(enrichDetails = false).filter { it.isWireless && it.state == "offline" }
        if (offlineWifi.isEmpty()) return@withContext BatchConnectSummary(0, 0, 0, listOf("当前没有离线的无线设备"))
        var ok = 0
        var fail = 0
        val details = ArrayList<String>(offlineWifi.size)
        offlineWifi.forEach { dev ->
            val res = disconnect(dev.serial)
            if (res.isSuccess) {
                ok++
                details += "已清理 ${dev.serial}"
            } else {
                fail++
                details += "清理失败 ${dev.serial}: ${res.combined}"
            }
        }
        BatchConnectSummary(offlineWifi.size, ok, fail, details)
    }

    suspend fun reconnectBatch(addresses: List<String>, skipAlreadyOnline: Boolean = true): BatchConnectSummary =
        withContext(Dispatchers.IO) {
            val currentOnline = if (skipAlreadyOnline) {
                listDevices(enrichDetails = false).filter { it.isOnline && it.isWireless }.map { it.serial }.toSet()
            } else emptySet()
            val targets = addresses
                .map { AdbParsers.normalizeWirelessAddress(it) }
                .filter { it.isNotEmpty() && it !in currentOnline }
                .distinct()
            if (targets.isEmpty()) return@withContext BatchConnectSummary(0, 0, 0, listOf("所有目标设备已在线"))

            val sem = Semaphore(6)
            val results = coroutineScope {
                targets.map { addr ->
                    async { sem.withPermit { addr to reconnect(addr) } }
                }.awaitAll()
            }
            val succeeded = results.count { it.second.isSuccess }
            BatchConnectSummary(
                attempted = results.size,
                succeeded = succeeded,
                failed = results.size - succeeded,
                details = results.map { (addr, res) ->
                    if (res.isSuccess) "✓ $addr (${res.durationMs}ms)" else "✕ $addr: ${res.combined}"
                }
            )
        }

    suspend fun pair(address: String, code: String): ShellExecResult {
        val parsed = AdbParsers.parsePairCommand("$address $code")
        val addr = parsed?.first ?: address.trim().replace('：', ':')
        val pin = parsed?.second ?: code.trim()
        if (!AdbParsers.isValidAddress(addr)) return ShellExecResult(-1, "", "无效的配对地址，请使用 IP:配对端口")
        if (!AdbParsers.isValidPairCode(pin)) return ShellExecResult(-1, "", "无效的配对码（需为数字）")
        ensureServerFast()
        return runAdbCli(listOf("pair", addr, pin), timeoutSec = 20)
    }

    suspend fun pairAndProbe(address: String, code: String, autoConnect: Boolean = true): PairAndProbeResult =
        withContext(Dispatchers.IO) {
            val pairRes = pair(address, code)
            val pairedOk = pairRes.isSuccess && pairRes.combined.contains("Successfully paired", ignoreCase = true)
            val cleanAddr = address.trim().replace('：', ':')
            if (!pairedOk) {
                return@withContext PairAndProbeResult(false, cleanAddr, pairRes.combined.ifBlank { "配对失败" })
            }
            val targetHost = cleanAddr.substringBeforeLast(':')
            var discovered = ""
            for (attempt in 1..2) {
                val match = runCatching { listMdnsServices(includeNsd = true) }.getOrDefault(emptyList())
                    .firstOrNull { !it.isPairingService && it.address.substringBeforeLast(':') == targetHost }
                if (match != null) {
                    discovered = match.address
                    break
                }
                if (attempt == 1) delay(600)
            }
            var autoConnected = false
            var detail = pairRes.combined
            if (discovered.isNotBlank() && autoConnect) {
                val connRes = connect(discovered)
                autoConnected = connRes.isSuccess
                detail = if (autoConnected) "配对并自动连接：$discovered" else "配对成功，发现端口 $discovered"
            }
            PairAndProbeResult(true, cleanAddr, detail, discovered, autoConnected)
        }

    suspend fun enableWireless(serial: String, port: Int = 5555): EnableWirelessResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext EnableWirelessResult(false, target, "", port, "", "无效设备序列号")
        val safePort = port.coerceIn(1024, 65535)
        ensureServerFast()

        val ipRes = runShell(target, "ip -4 addr show wlan0 2>/dev/null; ip route 2>/dev/null", timeoutSec = 8)
        val fallbackIp = if (target.contains(':') && !target.contains("._adb-tls-")) {
            target.substringBeforeLast(':').removePrefix("[").removeSuffix("]")
        } else ""
        val wifiIp = AdbParsers.parseWifiIp(ipRes.stdout).ifBlank { fallbackIp }
        if (wifiIp.isBlank()) {
            return@withContext EnableWirelessResult(
                false, target, "", safePort, "",
                "未能获取目标 Wi-Fi IP，请确认目标与本机处于同一局域网",
                System.currentTimeMillis() - startMs
            )
        }
        val wirelessAddr = "$wifiIp:$safePort"
        if (target.equals(wirelessAddr, ignoreCase = true)) {
            return@withContext EnableWirelessResult(
                true, target, wifiIp, safePort, wirelessAddr,
                "设备已通过固定网络 ADB ($wirelessAddr) 在线",
                System.currentTimeMillis() - startMs
            )
        }

        val tcpipOut = runCatching {
            runSocketWithRetry(recordLatency = false) { socketClient.deviceServiceText(target, "tcpip:$safePort", 10_000) }
        }.getOrElse { ex ->
            return@withContext EnableWirelessResult(
                false, target, wifiIp, safePort, wirelessAddr,
                "tcpip:$safePort 失败：${ex.message}",
                System.currentTimeMillis() - startMs
            )
        }

        var lastResp = tcpipOut
        for (attempt in 1..5) {
            delay(if (attempt == 1) 1400L else 1000L)
            if (attempt > 1) runCatching { disconnect(wirelessAddr) }
            val conn = connect(wirelessAddr)
            lastResp = conn.combined
            if (conn.isSuccess) {
                return@withContext EnableWirelessResult(
                    true, target, wifiIp, safePort, wirelessAddr,
                    "已固定至 $wirelessAddr（免配对码，可拔线直连）",
                    System.currentTimeMillis() - startMs
                )
            }
        }
        EnableWirelessResult(
            false, target, wifiIp, safePort, wirelessAddr,
            "已触发 tcpip:$safePort，自动连接失败：$lastResp",
            System.currentTimeMillis() - startMs
        )
    }

    suspend fun getLocalWirelessAdbStatus(forceRefreshRoot: Boolean = false): LocalWirelessAdbStatus =
        withContext(Dispatchers.IO) {
            val lanIp = getLocalLanIp()
            val hasRoot = isRootAvailable(forceRefresh = forceRefreshRoot, ignorePreference = true)
            if (!hasRoot) {
                val listening5555 = probeLocalTcpListening(5555)
                return@withContext LocalWirelessAdbStatus(
                    supported = false,
                    enabled = listening5555,
                    listening = listening5555,
                    port = 5555,
                    address = if (listening5555 && lanIp.isNotBlank()) "$lanIp:5555" else if (listening5555) "127.0.0.1:5555" else ""
                )
            }
            val res = execRootShell("getprop service.adb.tcp.port", 5)
            val propPort = AdbParsers.parseLocalAdbTcpPort(res.stdout)
            val checkPort = propPort ?: 5555
            val listening = probeLocalTcpListening(checkPort)
            val effectiveEnabled = listening || propPort != null
            val displayHost = lanIp.ifBlank { "127.0.0.1" }
            LocalWirelessAdbStatus(
                supported = true,
                enabled = effectiveEnabled,
                listening = listening,
                port = checkPort,
                address = if (effectiveEnabled) "$displayHost:$checkPort" else ""
            )
        }

    suspend fun setLocalWirelessAdb(enable: Boolean, port: Int = 5555): Result<LocalWirelessAdbStatus> =
        withContext(Dispatchers.IO) {
            if (!isRootAvailable(forceRefresh = true, ignorePreference = true)) {
                return@withContext Result.failure(IllegalStateException("未获取 Root 权限，请在 Magisk / KernelSU 授权 AdbBridge 后重试"))
            }
            val safePort = port.coerceIn(1024, 65535)
            val cmd = if (enable) {
                // Ensure global adb_enabled=1 so HyperOS / Android 14-16 init allows adbd TCP listener
                "settings put global adb_enabled 1 2>/dev/null || true; " +
                    "setprop service.adb.tcp.port $safePort && " +
                    "stop adbd && sleep 0.2 && start adbd"
            } else {
                "setprop service.adb.tcp.port -1 && stop adbd && sleep 0.2 && start adbd"
            }
            val res = execRootShell(cmd, 10)
            if (!res.isSuccess) {
                return@withContext Result.failure(IllegalStateException(res.combined.ifBlank { "Root 执行切换 adbd 失败 (exit=${res.exitCode})" }))
            }

            if (enable) {
                var listening = false
                for (attempt in 0 until 8) {
                    delay(250)
                    if (probeLocalTcpListening(safePort)) {
                        listening = true
                        break
                    }
                    if (attempt == 3) {
                        execRootShell("setprop service.adb.tcp.port $safePort; setprop ctl.restart adbd", 6)
                    }
                }
                val finalStatus = getLocalWirelessAdbStatus(forceRefreshRoot = false)
                if (!listening && !finalStatus.listening) {
                    return@withContext Result.failure(
                        IllegalStateException("已写入端口 $safePort，但本机 127.0.0.1:$safePort 暂未监听，请确认系统「开发者选项 → USB 调试」已开启")
                    )
                }
                Result.success(finalStatus.copy(enabled = true, listening = true))
            } else {
                delay(450)
                Result.success(getLocalWirelessAdbStatus(forceRefreshRoot = false))
            }
        }

    private fun probeLocalTcpListening(port: Int, timeoutMs: Int = 180): Boolean {
        return runCatching {
            java.net.Socket().use { sock ->
                sock.connect(java.net.InetSocketAddress("127.0.0.1", port), timeoutMs)
                true
            }
        }.getOrDefault(false)
    }

    /**
     * Applies comprehensive Root-level background keep-alive exemptions for Android 10–16 & HyperOS:
     * - Doze deviceidle whitelist (`dumpsys deviceidle whitelist +pkg`)
     * - AppOps background execution & wake-lock allow (`RUN_IN_BACKGROUND`, `RUN_ANY_IN_BACKGROUND`, `WAKE_LOCK`, `AUTO_START`)
     * - Standby bucket promotion to `active` (`am set-standby-bucket pkg active`)
     */
    suspend fun applyRootKeepAliveExemption(packageName: String): Result<String> = withContext(Dispatchers.IO) {
        if (!isRootAvailable(forceRefresh = true, ignorePreference = true)) {
            return@withContext Result.failure(
                IllegalStateException("未获取 Root 权限，请在 Magisk / KernelSU 授权后重试，或点击上方「电池优化白名单」手动开启无限制")
            )
        }
        val pkg = packageName.trim()
        if (pkg.isEmpty() || !pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }) {
            return@withContext Result.failure(IllegalArgumentException("无效包名"))
        }
        val cmd = buildRootKeepAliveShellCommand(pkg)
        val res = execRootShell(cmd, 12)
        if (!res.isSuccess) {
            return@withContext Result.failure(IllegalStateException(res.combined.ifBlank { "执行 Root 保活加固失败" }))
        }
        Result.success("已通过 Root 写入 Doze 白名单、后台常驻权限与活跃待机分组")
    }

    suspend fun grantOverlayPermissionWithRoot(packageName: String): Result<Unit> = withContext(Dispatchers.IO) {
        if (!isRootAvailable(forceRefresh = false, ignorePreference = true)) {
            return@withContext Result.failure(IllegalStateException("Root 不可用"))
        }
        val pkg = packageName.trim()
        if (pkg.isEmpty() || !pkg.all { it.isLetterOrDigit() || it == '.' || it == '_' }) {
            return@withContext Result.failure(IllegalArgumentException("无效包名"))
        }
        val res = execRootShell("cmd appops set $pkg SYSTEM_ALERT_WINDOW allow", 6)
        if (res.isSuccess) Result.success(Unit)
        else Result.failure(IllegalStateException(res.combined.ifBlank { "Root 授予悬浮窗权限失败" }))
    }

    internal fun buildRootKeepAliveShellCommand(pkg: String): String =
        listOf(
            "dumpsys deviceidle whitelist +$pkg",
            "cmd appops set $pkg RUN_IN_BACKGROUND allow 2>/dev/null || true",
            "cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow 2>/dev/null || true",
            "cmd appops set $pkg WAKE_LOCK allow 2>/dev/null || true",
            "cmd appops set $pkg AUTO_START allow 2>/dev/null || true",
            "cmd appops set $pkg SYSTEM_ALERT_WINDOW allow 2>/dev/null || true",
            "am set-standby-bucket $pkg active 2>/dev/null || true"
        ).joinToString("; ")

    suspend fun runShell(serial: String, command: String, timeoutSec: Int = 15): ShellExecResult =
        withContext(Dispatchers.IO) {
            val target = serial.trim()
            if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
            val safeTimeoutMs = timeoutSec.coerceIn(3, 60) * 1000
            ensureServerFast()
            runCatching {
                runSocketWithRetry(recordLatency = false) { socketClient.deviceShell(target, command, safeTimeoutMs) }
            }.getOrElse { ex ->
                ShellExecResult(1, "", ex.message ?: "Shell 执行失败", transportPath = "socket-err")
            }
        }

    suspend fun rebootDevice(serial: String, mode: String = ""): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val cleanMode = mode.trim().lowercase()
        if (cleanMode.isNotEmpty() && cleanMode !in setOf("bootloader", "recovery", "fastboot")) {
            return@withContext ShellExecResult(-1, "", "不支持的重启模式：$cleanMode")
        }
        ensureServerFast()
        val start = System.currentTimeMillis()
        runCatching {
            val out = runSocketWithRetry { socketClient.deviceServiceText(target, "reboot:$cleanMode", 10_000) }
            ShellExecResult(0, out.ifBlank { "reboot triggered" }, "", System.currentTimeMillis() - start, "socket")
        }.getOrElse { ex ->
            ShellExecResult(1, "", ex.message ?: "重启指令发送失败", System.currentTimeMillis() - start, "socket")
        }
    }

    suspend fun captureScreenshot(serial: String): Result<ByteArray> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext Result.failure(IllegalArgumentException("无效设备序列号"))
        ensureServerFast()
        runCatching {
            val bytes = runSocketWithRetry(recordLatency = false) { socketClient.deviceExecBinary(target, "screencap -p", 20_000) }
            if (bytes.size < 64) throw IllegalStateException("截屏数据为空，请确认目标亮屏")
            bytes
        }
    }

    suspend fun dumpUiTree(serial: String): Result<List<UiNodeInfo>> = withContext(Dispatchers.IO) {
        val remoteTmp = "/sdcard/.adb_bridge_ui_dump.xml"
        val res = runShell(serial, "uiautomator dump $remoteTmp >/dev/null 2>&1 && cat $remoteTmp; rm -f $remoteTmp", 20)
        if (!res.stdout.contains("<hierarchy")) {
            return@withContext Result.failure(IllegalStateException("获取 UI 控件树失败：${res.combined.ifBlank { "屏幕可能息屏或受保护" }}"))
        }
        Result.success(AdbParsers.parseUiTreeXml(res.stdout))
    }

    suspend fun sendInput(serial: String, req: InputRequest): ShellExecResult {
        val shellCmd = when (req.action.lowercase()) {
            "tap" -> {
                val x = req.x ?: return ShellExecResult(-1, "", "tap 缺少 x")
                val y = req.y ?: return ShellExecResult(-1, "", "tap 缺少 y")
                "input tap $x $y"
            }
            "swipe" -> {
                val x1 = req.x ?: return ShellExecResult(-1, "", "swipe 缺少 x")
                val y1 = req.y ?: return ShellExecResult(-1, "", "swipe 缺少 y")
                val x2 = req.x2 ?: return ShellExecResult(-1, "", "swipe 缺少 x2")
                val y2 = req.y2 ?: return ShellExecResult(-1, "", "swipe 缺少 y2")
                val dur = (req.durationMs ?: 300).coerceIn(50, 5000)
                "input swipe $x1 $y1 $x2 $y2 $dur"
            }
            "keyevent" -> {
                val key = req.key?.trim().orEmpty()
                if (!AdbParsers.isValidKeyevent(key)) return ShellExecResult(-1, "", "无效 keyevent：$key")
                "input keyevent $key"
            }
            "text" -> {
                val text = req.text.orEmpty()
                if (text.isEmpty()) return ShellExecResult(-1, "", "text 不能为空")
                "input text ${AdbParsers.shellQuote(text.replace(" ", "%s"))}"
            }
            else -> return ShellExecResult(-1, "", "不支持的 action：${req.action}")
        }
        return runShell(serial, shellCmd, timeoutSec = 10)
    }

    suspend fun installApk(serial: String, apkFile: File): ShellExecResult {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return ShellExecResult(-1, "", "无效设备序列号")
        if (!apkFile.exists() || apkFile.length() == 0L) return ShellExecResult(-1, "", "APK 文件不存在或为空")
        ensureServerFast()
        val res = runAdbCli(listOf("-s", target, "install", "-r", "-t", apkFile.absolutePath), timeoutSec = 90)
        if (res.isSuccess) apps.invalidate(target)
        return res
    }

    suspend fun installApkStream(serial: String, input: InputStream): ShellExecResult = withContext(Dispatchers.IO) {
        val tmpApk = File(context.cacheDir, "pick_${System.currentTimeMillis()}.apk")
        try {
            tmpApk.outputStream().use { out -> input.copyTo(out) }
            installApk(serial, tmpApk)
        } finally {
            runCatching { tmpApk.delete() }
        }
    }

    // Delegated App & File helpers (preserve 100% clean API surface)
    suspend fun listInstalledApps(serial: String): Result<List<InstalledAppInfo>> = apps.listInstalledApps(serial)
    suspend fun readCachedAppIcons(serial: String, list: List<InstalledAppInfo>): Map<String, ByteArray> = apps.readCachedIcons(serial, list)
    suspend fun fetchAppIconsBatch(serial: String, list: List<InstalledAppInfo>, sizePx: Int = 84): Map<String, ByteArray> =
        apps.fetchIconsBatch(serial, list, sizePx)
    suspend fun launchApp(serial: String, packageName: String): ShellExecResult = apps.launchApp(serial, packageName)
    suspend fun uninstallApp(serial: String, packageName: String, keepData: Boolean = false): ShellExecResult =
        apps.uninstallApp(serial, packageName, keepData)
    suspend fun forceStopApp(serial: String, packageName: String): ShellExecResult = apps.forceStopApp(serial, packageName)
    suspend fun installRemoteApk(serial: String, remotePath: String): ShellExecResult = apps.installRemoteApk(serial, remotePath)

    suspend fun listRemoteFiles(serial: String, dirPath: String): Result<List<RemoteFileEntry>> = files.listFiles(serial, dirPath)
    suspend fun pushFileStream(serial: String, input: InputStream, remotePath: String): ShellExecResult =
        files.pushStream(serial, input, remotePath)
    suspend fun pullFileToStream(serial: String, remotePath: String, output: OutputStream): ShellExecResult =
        files.pullToStream(serial, remotePath, output)
    suspend fun readRemoteTextPreview(serial: String, remotePath: String, maxBytes: Int = 65_536): Result<String> =
        files.readTextPreview(serial, remotePath, maxBytes)
    suspend fun createRemoteDirectory(serial: String, dirPath: String): ShellExecResult = files.createDirectory(serial, dirPath)
    suspend fun renameRemotePath(serial: String, oldPath: String, newPath: String): ShellExecResult =
        files.renamePath(serial, oldPath, newPath)
    suspend fun deleteRemotePath(serial: String, remotePath: String): ShellExecResult = files.deletePath(serial, remotePath)

    suspend fun ensureScrcpyServerPushed(serial: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        if (target in verifiedScrcpySerials) return@withContext ShellExecResult(0, "session-cached", "", 0L, "cache")

        val localJar = File(context.cacheDir, "scrcpy-server-3.3.1.jar")
        if (!localJar.exists() || localJar.length() < 10_000L) {
            runCatching {
                context.assets.open("scrcpy-server").use { inp ->
                    localJar.outputStream().use { out -> inp.copyTo(out) }
                }
            }.onFailure { ex ->
                return@withContext ShellExecResult(-1, "", "未找到内置 scrcpy-server：${ex.message}")
            }
        }
        val expectedSize = localJar.length()
        val remotePath = ScrcpyProtocol.REMOTE_SERVER_PATH
        val check = runShell(target, "stat -c %s $remotePath 2>/dev/null || wc -c < $remotePath 2>/dev/null", timeoutSec = 5)
        if (check.stdout.trim().toLongOrNull() == expectedSize) {
            verifiedScrcpySerials.add(target)
            return@withContext ShellExecResult(0, "cached", "", 1L, "socket")
        }
        ensureServerFast()
        val res = runAdbCli(listOf("-s", target, "push", localJar.absolutePath, remotePath), timeoutSec = 20)
        if (res.isSuccess) verifiedScrcpySerials.add(target)
        res
    }

    suspend fun diagnoseWirelessFailure(rawAddress: String): String = withContext(Dispatchers.IO) {
        val localIp = getLocalLanIp(forceRefresh = true)
        if (localIp.isBlank()) return@withContext "未连接 Wi-Fi，请接入与目标相同的局域网。"
        val normalized = AdbParsers.normalizeWirelessAddress(rawAddress)
        if (normalized.isEmpty()) return@withContext "地址格式无效，请输入如 192.168.8.105:5555。"
        val host = normalized.substringBeforeLast(':')
        val port = normalized.substringAfterLast(':').toIntOrNull() ?: 5555
        val localPrefix = AdbParsers.extractSubnetPrefix(localIp)
        val targetPrefix = AdbParsers.extractSubnetPrefix(host)
        if (localPrefix.isNotBlank() && targetPrefix.isNotBlank() && localPrefix != targetPrefix) {
            return@withContext "跨网段（本机 $localPrefix.x，目标 $targetPrefix.x），请切至同一局域网。"
        }
        val rtt = probeTcpPort(host, port, timeoutMs = 400)
        if (rtt == null) {
            if (port != 5555) "$host:$port 未监听（Android 11+ 动态端口可能已变，请刷新 mDNS 或扫 :5555）。"
            else "$host:5555 不可达（目标可能未开启 tcpip 5555 或无线调试）。"
        } else {
            "$host:$port 端口可达（${rtt}ms），请检查目标授权弹窗或重新配对。"
        }
    }

    suspend fun getLogcat(serial: String, lines: Int = 120, filter: String = ""): ShellExecResult {
        val safeLines = lines.coerceIn(10, 500)
        val cmd = if (filter.isBlank()) "logcat -d -t $safeLines"
        else "logcat -d -t ${safeLines * 3} | grep -i -F ${AdbParsers.shellQuote(filter.trim())} | tail -n $safeLines"
        return runShell(serial, cmd, timeoutSec = 15)
    }

    private suspend fun <T> runSocketWithRetry(recordLatency: Boolean = true, block: () -> T): T {
        return try {
            measureSocket(recordLatency, block)
        } catch (first: Exception) {
            if (first is AdbProtocolException) throw first
            serverVerifiedUp = false
            ensureServerFast()
            measureSocket(recordLatency, block)
        }
    }

    private inline fun <T> measureSocket(recordLatency: Boolean = true, block: () -> T): T {
        val t0 = System.nanoTime()
        val result = block()
        val elapsedMicros = ((System.nanoTime() - t0) / 1000L).coerceAtLeast(1L)
        socketCalls.incrementAndGet()
        if (recordLatency) {
            totalSocketMicros.addAndGet(elapsedMicros)
            publishPerf(lastMicros = elapsedMicros)
        }
        return result
    }

    private fun publishPerf(lastMicros: Long) {
        if (lastMicros > 0L) latencySamples.incrementAndGet()
        val now = System.currentTimeMillis()
        if (now - lastPerfPublishedAt < 250L && lastMicros == 0L) return
        lastPerfPublishedAt = now
        val samples = latencySamples.get().coerceAtLeast(1L)
        val avg = totalSocketMicros.get() / samples
        val current = _perfStats.value
        _perfStats.value = PerfStats(
            transportEngine = "5038 TCP",
            lastLatencyMicros = if (lastMicros > 0L) lastMicros else current.lastLatencyMicros,
            avgLatencyMicros = avg,
            socketFastCalls = socketCalls.get(),
            cliFallbackCalls = cliCalls.get(),
            cacheHits = cacheHits.get()
        )
    }

    private suspend fun runAdbCli(
        args: List<String>,
        timeoutSec: Int,
        includePort: Boolean = true
    ): ShellExecResult = withContext(Dispatchers.IO) {
        val bin = adbBinaryFile
        if (!bin.exists()) return@withContext ShellExecResult(-1, "", "内置 ADB 不存在：${bin.absolutePath}")
        cliCalls.incrementAndGet()
        val fullArgs = buildList {
            if (includePort) {
                add("-P")
                add(ADB_SERVER_PORT.toString())
            }
            addAll(args)
        }
        val startMs = System.currentTimeMillis()
        val result = if (isRootAvailable()) {
            val quotedArgs = fullArgs.joinToString(" ") { AdbParsers.shellQuote(it) }
            val cmd = "${buildRootEnvPrefix()} ${AdbParsers.shellQuote(bin.absolutePath)} $quotedArgs"
            execRootShell(cmd, timeoutSec)
        } else {
            execNormalProcess(listOf(bin.absolutePath) + fullArgs, timeoutSec)
        }
        publishPerf(lastMicros = 0L)
        result.copy(durationMs = System.currentTimeMillis() - startMs, transportPath = "cli")
    }

    private fun buildRootEnvPrefix(): String {
        val tmp = "$ROOT_HOME_DIR/tmp"
        return "mkdir -p $ROOT_HOME_DIR $tmp && chmod 700 $ROOT_HOME_DIR && HOME=$ROOT_HOME_DIR TMPDIR=$tmp"
    }

    private fun execRootShell(command: String, timeoutSec: Int): ShellExecResult {
        return runCatching {
            ensureLibsuConfigured()
            var shell = Shell.getShell()
            if (!shell.isRoot) {
                runCatching { shell.close() }
                shell = Shell.getShell()
            }
            if (!shell.isRoot) return ShellExecResult(126, "", "Root 权限未就绪")
            val stdout = ArrayList<String>()
            val stderr = ArrayList<String>()
            val quoted = AdbParsers.shellQuote(command)
            val wrapped = "if command -v timeout >/dev/null 2>&1; then timeout $timeoutSec sh -c $quoted; else sh -c $quoted; fi"
            val res = Shell.cmd(wrapped)
                .to(stdout, stderr)
                .exec()
            ShellExecResult(res.code, stdout.joinToString("\n"), stderr.joinToString("\n"))
        }.getOrElse { ex ->
            ShellExecResult(-1, "", ex.message ?: "Root ADB 异常")
        }
    }

    private fun execNormalProcess(command: List<String>, timeoutSec: Int): ShellExecResult {
        var proc: Process? = null
        return runCatching {
            val pb = ProcessBuilder(command)
            pb.environment()["HOME"] = appHomeDir.absolutePath
            pb.environment()["TMPDIR"] = appTmpDir.absolutePath
            proc = pb.start()
            val p = proc!!
            val out = StringBuilder()
            val err = StringBuilder()
            val t1 = Thread({
                runCatching { p.inputStream.bufferedReader().forEachLine { if (out.isNotEmpty()) out.append('\n'); out.append(it) } }
            }, "adb-stdout").apply { isDaemon = true; start() }
            val t2 = Thread({
                runCatching { p.errorStream.bufferedReader().forEachLine { if (err.isNotEmpty()) err.append('\n'); err.append(it) } }
            }, "adb-stderr").apply { isDaemon = true; start() }
            val finished = p.waitFor(timeoutSec.toLong(), TimeUnit.SECONDS)
            if (!finished) {
                p.destroyForcibly()
                return ShellExecResult(124, out.toString(), "执行超时 (${timeoutSec}s)")
            }
            t1.join(800)
            t2.join(800)
            ShellExecResult(p.exitValue(), out.toString(), err.toString())
        }.getOrElse { ex ->
            runCatching { proc?.destroyForcibly() }
            ShellExecResult(-1, "", ex.message ?: "ADB 进程异常")
        }
    }
}
