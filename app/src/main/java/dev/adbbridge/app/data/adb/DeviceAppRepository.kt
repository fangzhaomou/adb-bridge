package dev.adbbridge.app.data.adb

import android.content.Context
import dev.adbbridge.app.data.model.InstalledAppInfo
import dev.adbbridge.app.data.model.ShellExecResult
import dev.adbbridge.app.data.parser.AdbParsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Cohesive repository for remote Android device App Management:
 * - Session-cached `appmeta-helper.jar` deployment (eliminates repeated asset read + remote `stat`)
 * - In-memory Stale-While-Revalidate (SWR) app metadata cache per serial for instant re-entry
 * - Local disk WebP icon cache with versionCode invalidation
 */
class DeviceAppRepository(
    private val context: Context,
    private val runShell: suspend (String, String, Int) -> ShellExecResult,
    private val runCli: suspend (List<String>, Int) -> ShellExecResult,
    private val ensureServer: suspend () -> Boolean
) {
    private val verifiedHelperSerials = ConcurrentHashMap.newKeySet<String>()
    private val appsCache = ConcurrentHashMap<String, List<InstalledAppInfo>>()
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    @Volatile private var cachedHelperBytes: ByteArray? = null

    private fun appsDiskCacheFile(serial: String): File {
        val safeSerial = serial.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return File(context.cacheDir, "apps_meta_$safeSerial.json")
    }

    fun getCachedApps(serial: String): List<InstalledAppInfo> {
        val key = serial.trim()
        if (key.isEmpty()) return emptyList()
        appsCache[key]?.let { return it }
        // Persistent Disk SWR fallback: renders in <10ms even right after a cold app restart!
        val diskFile = appsDiskCacheFile(key)
        if (diskFile.exists() && diskFile.length() > 4L) {
            val loaded = runCatching {
                json.decodeFromString<List<InstalledAppInfo>>(diskFile.readText())
            }.getOrNull()
            if (!loaded.isNullOrEmpty()) {
                appsCache[key] = loaded
                return loaded
            }
        }
        return emptyList()
    }

    private fun saveAppsCache(serial: String, apps: List<InstalledAppInfo>) {
        appsCache[serial] = apps
        runCatching {
            appsDiskCacheFile(serial).writeText(json.encodeToString(apps))
        }
    }

    fun invalidate(serial: String? = null) {
        if (serial.isNullOrBlank()) {
            verifiedHelperSerials.clear()
            appsCache.clear()
        } else {
            val k = serial.trim()
            verifiedHelperSerials.remove(k)
            appsCache.remove(k)
        }
    }

    private suspend fun ensureHelperPushed(serial: String): Boolean = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext false
        if (target in verifiedHelperSerials) return@withContext true

        val assetBytes = cachedHelperBytes ?: runCatching {
            context.assets.open("appmeta-helper.jar").use { it.readBytes() }
        }.getOrNull()?.also { cachedHelperBytes = it } ?: return@withContext false

        val localJar = File(context.cacheDir, "appmeta-helper-v1.jar")
        if (!localJar.exists() || localJar.length() != assetBytes.size.toLong()) {
            runCatching { localJar.writeBytes(assetBytes) }.onFailure { return@withContext false }
        }
        val expectedSize = assetBytes.size.toLong()
        val remotePath = "/data/local/tmp/adbbridge-appmeta.jar"
        val check = runShell(target, "stat -c %s $remotePath 2>/dev/null || wc -c < $remotePath 2>/dev/null", 5)
        if (check.stdout.trim().toLongOrNull() == expectedSize) {
            verifiedHelperSerials.add(target)
            return@withContext true
        }
        ensureServer()
        val pushRes = runCli(listOf("-s", target, "push", localJar.absolutePath, remotePath), 15)
        if (!pushRes.isSuccess) return@withContext false
        runShell(target, "chmod 444 $remotePath", 5)
        verifiedHelperSerials.add(target)
        true
    }

    private fun appIconCacheFile(serial: String, app: InstalledAppInfo): File {
        val safeSerial = serial.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        val dir = File(File(context.cacheDir, "app_icons"), safeSerial).apply { mkdirs() }
        return File(dir, "${app.packageName}_${app.versionCode}.webp")
    }

    suspend fun readCachedIcons(
        serial: String,
        apps: List<InstalledAppInfo>
    ): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target) || apps.isEmpty()) return@withContext emptyMap()
        val out = LinkedHashMap<String, ByteArray>(apps.size)
        apps.forEach { app ->
            val file = appIconCacheFile(target, app)
            if (file.exists() && file.length() > 16L) {
                runCatching { file.readBytes() }.getOrNull()?.let { out[app.packageName] = it }
            }
        }
        out
    }

    suspend fun fetchIconsBatch(
        serial: String,
        apps: List<InstalledAppInfo>,
        sizePx: Int = 84
    ): Map<String, ByteArray> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target) || apps.isEmpty()) return@withContext emptyMap()

        val result = LinkedHashMap<String, ByteArray>(apps.size)
        val missing = ArrayList<InstalledAppInfo>()
        apps.forEach { app ->
            val file = appIconCacheFile(target, app)
            if (file.exists() && file.length() > 16L) {
                runCatching { file.readBytes() }.getOrNull()?.let { result[app.packageName] = it }
                    ?: missing.add(app)
            } else {
                missing.add(app)
            }
        }
        if (missing.isEmpty()) return@withContext result

        if (!ensureHelperPushed(target)) return@withContext result
        val safeSize = sizePx.coerceIn(48, 128)
        val validMissing = missing.filter { AdbParsers.isValidPackageName(it.packageName) }
        if (validMissing.isEmpty()) return@withContext result

        val args = validMissing.joinToString(" ") { AdbParsers.shellQuote(it.packageName) }
        val cmd = "CLASSPATH=/data/local/tmp/adbbridge-appmeta.jar app_process / dev.adbbridge.helper.AppMetaMain icons $safeSize $args"
        val res = runShell(target, cmd, 25)
        val fetched = AdbParsers.parseAppMetaIcons(res.stdout)
        val byPkg = validMissing.associateBy { it.packageName }
        fetched.forEach { (pkg, bytes) ->
            result[pkg] = bytes
            byPkg[pkg]?.let { app ->
                runCatching { appIconCacheFile(target, app).writeBytes(bytes) }
            }
        }
        result
    }

    suspend fun listInstalledApps(serial: String): Result<List<InstalledAppInfo>> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) {
            return@withContext Result.failure(IllegalArgumentException("无效设备序列号"))
        }
        // Single-round-trip fast path: run AppMetaMain directly if jar exists on target!
        val remotePath = "/data/local/tmp/adbbridge-appmeta.jar"
        val fastCmd = "if [ -s $remotePath ]; then CLASSPATH=$remotePath app_process / dev.adbbridge.helper.AppMetaMain list; else echo __NEED_PUSH__; fi"
        var helperRes = runShell(target, fastCmd, 20)
        if (helperRes.stdout.contains("__NEED_PUSH__")) {
            verifiedHelperSerials.remove(target)
            if (ensureHelperPushed(target)) {
                helperRes = runShell(target, "CLASSPATH=$remotePath app_process / dev.adbbridge.helper.AppMetaMain list", 20)
            }
        }
        val richApps = AdbParsers.parseAppMetaList(helperRes.stdout)
        if (richApps.isNotEmpty()) {
            verifiedHelperSerials.add(target)
            saveAppsCache(target, richApps)
            return@withContext Result.success(richApps)
        }
        verifiedHelperSerials.remove(target)
        val res = runShell(
            target,
            "echo '===3==='; pm list packages -3 -f 2>/dev/null; echo '===S==='; pm list packages -s -f 2>/dev/null",
            20
        )
        val apps = AdbParsers.parseInstalledApps(res.stdout)
        if (!res.isSuccess && apps.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(res.combined.ifBlank { "读取应用列表失败" })
            )
        }
        saveAppsCache(target, apps)
        Result.success(apps)
    }

    suspend fun launchApp(serial: String, packageName: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        val pkg = packageName.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        if (!AdbParsers.isValidPackageName(pkg)) return@withContext ShellExecResult(-1, "", "无效的应用包名：$pkg")
        val quotedPkg = AdbParsers.shellQuote(pkg)
        val cmd = """
            COMP=${'$'}(cmd package resolve-activity --brief $quotedPkg 2>/dev/null | tail -n 1 | tr -d '\r')
            if [ -n "${'$'}COMP" ] && echo "${'$'}COMP" | grep -q '/'; then
              am start -n "${'$'}COMP"
            else
              monkey -p $quotedPkg -c android.intent.category.LAUNCHER 1
            fi
        """.trimIndent()
        val res = runShell(target, cmd, 8)
        val combined = res.combined
        if (combined.contains("No activities found to run", ignoreCase = true) ||
            combined.contains("Error type", ignoreCase = true) ||
            (combined.contains("Activity class", ignoreCase = true) && combined.contains("does not exist", ignoreCase = true))
        ) {
            return@withContext res.copy(
                exitCode = 1,
                stderr = "该应用没有可启动的桌面入口（可能是后台服务或无界面组件）"
            )
        }
        res
    }

    suspend fun uninstallApp(
        serial: String,
        packageName: String,
        keepData: Boolean = false
    ): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        val pkg = packageName.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        if (!AdbParsers.isValidPackageName(pkg)) return@withContext ShellExecResult(-1, "", "无效的应用包名：$pkg")
        val flag = if (keepData) "-k " else ""
        val res = runShell(target, "pm uninstall $flag${AdbParsers.shellQuote(pkg)}", 30)
        val ok = res.isSuccess && res.combined.contains("Success", ignoreCase = true)
        if (ok) {
            appsCache[target] = appsCache[target]?.filterNot { it.packageName == pkg }.orEmpty()
            res.copy(exitCode = 0)
        } else {
            res.copy(exitCode = if (res.exitCode == 0) 1 else res.exitCode)
        }
    }

    suspend fun forceStopApp(serial: String, packageName: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        val pkg = packageName.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        if (!AdbParsers.isValidPackageName(pkg)) return@withContext ShellExecResult(-1, "", "无效的应用包名：$pkg")
        runShell(target, "am force-stop ${AdbParsers.shellQuote(pkg)}", 10)
    }

    suspend fun installRemoteApk(serial: String, remotePath: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val norm = AdbParsers.normalizeRemotePath(remotePath)
        val quoted = AdbParsers.shellQuote(norm)
        val cmd = if (norm.startsWith("/data/local/tmp/")) {
            "pm install -r -t $quoted"
        } else {
            val staged = "/data/local/tmp/.adb_bridge_inst_${System.currentTimeMillis()}.apk"
            "cp $quoted $staged && pm install -r -t $staged; RET=${'$'}?; rm -f $staged; exit ${'$'}RET"
        }
        val res = runShell(target, cmd, 90)
        val ok = res.isSuccess && res.combined.contains("Success", ignoreCase = true)
        if (ok) {
            appsCache.remove(target)
            res.copy(exitCode = 0)
        } else {
            res.copy(exitCode = if (res.exitCode == 0) 1 else res.exitCode)
        }
    }
}
