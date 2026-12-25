package dev.adbbridge.app.data.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.runtime.Immutable
import androidx.core.content.FileProvider
import dev.adbbridge.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.MessageDigest
import java.util.Locale
import javax.net.ssl.SSLException
import kotlin.coroutines.coroutineContext

/**
 * Binary incremental patch entry (`ABDIFF1`) hosted alongside the full APK.
 */
@Immutable
@Serializable
data class AppUpdatePatch(
    val fromVersionCode: Int = 0,
    val fromVersionName: String = "",
    val fromSha256: String = "",
    val patchFilename: String = "",
    val patchUrl: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = ""
)

/**
 * Remote update manifest served by Cloudflare Workers + R2 (`adb-bridge/latest.json`).
 */
@Immutable
@Serializable
data class AppUpdateManifest(
    val app: String = "adb-bridge",
    val versionCode: Int = 0,
    val versionName: String = "",
    val minSupportedVersionCode: Int = 1,
    val forceUpdate: Boolean = false,
    val publishedAt: String = "",
    val apkFilename: String = "",
    val downloadUrl: String = "",
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val releaseNotes: String = "",
    val patches: List<AppUpdatePatch> = emptyList()
)

@Immutable
data class UpdateCheckOutcome(
    val manifest: AppUpdateManifest,
    val hasUpdate: Boolean,
    val isForced: Boolean,
    val matchedPatch: AppUpdatePatch? = null
)

/**
 * Pure-Kotlin, zero-extra-dependency OTA update engine for Cloudflare Workers + R2:
 * - Fetches `latest.json` with `Cache-Control: no-cache`
 * - Evaluates semantic versionCode + `forceUpdate` / `minSupportedVersionCode`
 * - Streams APK with real-time progress callbacks, reuses already-verified cached APK
 * - Enforces SHA-256 digest verification before exposing FileProvider install intent
 */
object AppUpdateLogic {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    fun parseManifest(rawJson: String): AppUpdateManifest =
        json.decodeFromString(AppUpdateManifest.serializer(), rawJson)

    fun evaluate(
        manifest: AppUpdateManifest,
        currentVersionCode: Int,
        installedApkSha256: String = ""
    ): UpdateCheckOutcome {
        val validUrl = manifest.downloadUrl.startsWith("https://")
        val hasUpdate = validUrl && manifest.versionCode > currentVersionCode
        val isForced = hasUpdate && (
            manifest.forceUpdate || currentVersionCode < manifest.minSupportedVersionCode
        )
        val cleanInstalledSha = installedApkSha256.trim().lowercase(Locale.US)
        val matchedPatch = if (hasUpdate && cleanInstalledSha.length == 64) {
            manifest.patches.firstOrNull { patch ->
                patch.fromVersionCode == currentVersionCode &&
                    patch.fromSha256.trim().lowercase(Locale.US) == cleanInstalledSha &&
                    patch.patchUrl.startsWith("https://") &&
                    patch.sha256.trim().length == 64 &&
                    patch.sizeBytes > 0L &&
                    (manifest.sizeBytes <= 0L || patch.sizeBytes < manifest.sizeBytes)
            }
        } else {
            null
        }
        return UpdateCheckOutcome(
            manifest = manifest,
            hasUpdate = hasUpdate,
            isForced = isForced,
            matchedPatch = matchedPatch
        )
    }

    fun safePatchFilename(patch: AppUpdatePatch, targetVersionCode: Int): String {
        val candidate = patch.patchFilename.trim().ifBlank {
            "patch-${patch.fromVersionCode}-to-$targetVersionCode.abdiff"
        }
        val clean = candidate.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return if (clean.endsWith(".abdiff", ignoreCase = true)) clean else "$clean.abdiff"
    }

    fun safeApkFilename(manifest: AppUpdateManifest): String {
        val candidate = manifest.apkFilename.trim().ifBlank {
            "adb-bridge-v${manifest.versionName.ifBlank { manifest.versionCode.toString() }}.apk"
        }
        val clean = candidate.replace(Regex("""[^A-Za-z0-9._-]"""), "_")
        return if (clean.endsWith(".apk", ignoreCase = true)) clean else "$clean.apk"
    }

    fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16 * 1024)
        FileInputStream(file).use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
    }

    fun friendlyErrorMessage(error: Throwable, isDownload: Boolean): String = when (error) {
        is SocketTimeoutException, is kotlinx.coroutines.TimeoutCancellationException ->
            if (isDownload) "下载连接超时，已保留断点，点击可继续续传" else "检查更新超时，请稍后重试"
        is UnknownHostException -> "无法解析更新服务器域名，请检查网络"
        is SSLException -> "安全连接握手失败，请检查系统时间或网络环境"
        else -> error.message?.takeIf { it.isNotBlank() && !it.equals("timeout", ignoreCase = true) }
            ?: if (isDownload) "下载失败，已保留断点，请重试" else "检查更新失败，请检查网络"
    }
}

class AppUpdateManager(
    private val context: Context,
    private val manifestUrl: String = BuildConfig.UPDATE_MANIFEST_URL
) {
    private val updatesDir: File
        get() = File(context.cacheDir, "updates").apply { mkdirs() }

    @Volatile
    private var cachedInstalledSignature: String = ""

    @Volatile
    private var cachedInstalledSha256: String = ""

    fun getInstalledApkFile(): File? = runCatching {
        context.applicationInfo.sourceDir?.takeIf { it.isNotBlank() }?.let(::File)?.takeIf { it.exists() && it.canRead() }
    }.getOrNull()

    fun getInstalledApkSha256(): String {
        val apk = getInstalledApkFile() ?: return ""
        val sig = "${apk.absolutePath}|${apk.length()}|${apk.lastModified()}"
        if (sig == cachedInstalledSignature && cachedInstalledSha256.length == 64) {
            return cachedInstalledSha256
        }
        return runCatching {
            val sha = AppUpdateLogic.computeSha256(apk)
            cachedInstalledSignature = sig
            cachedInstalledSha256 = sha
            sha
        }.getOrDefault("")
    }

    suspend fun checkForUpdate(
        currentVersionCode: Int = BuildConfig.VERSION_CODE
    ): Result<UpdateCheckOutcome> = withContext(Dispatchers.IO) {
        runCatching {
            withTimeout(12_000L) {
                val conn = (URL(manifestUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    useCaches = false
                    setRequestProperty("Cache-Control", "no-cache")
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "AdbBridge/${BuildConfig.VERSION_NAME} (Android)")
                }
                try {
                    val code = conn.responseCode
                    if (code == 404) {
                        throw IOException("远端尚未发布更新清单 (HTTP 404)")
                    }
                    if (code !in 200..299) {
                        throw IOException("更新服务返回 HTTP $code")
                    }
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val manifest = AppUpdateLogic.parseManifest(body)
                    val installedSha = if (manifest.versionCode > currentVersionCode && manifest.patches.isNotEmpty()) {
                        getInstalledApkSha256()
                    } else {
                        ""
                    }
                    AppUpdateLogic.evaluate(manifest, currentVersionCode, installedSha)
                } finally {
                    conn.disconnect()
                }
            }
        }.recoverCatching { err ->
            if (err is kotlinx.coroutines.CancellationException && err !is kotlinx.coroutines.TimeoutCancellationException) throw err
            throw IOException(AppUpdateLogic.friendlyErrorMessage(err, isDownload = false), err)
        }
    }

    /**
     * Downloads update via incremental `ABDIFF1` patch when available (reconstructing target APK
     * byte-for-byte with v1/v2/v3 signatures intact), with seamless fallback to full APK download
     * on any patch mismatch or error. Supports HTTP Range resume + auto-retry + SHA-256 verification.
     */
    suspend fun downloadAndVerifyApk(
        manifest: AppUpdateManifest,
        matchedPatch: AppUpdatePatch? = null,
        onStage: (String) -> Unit = {},
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!manifest.downloadUrl.startsWith("https://")) {
                throw IllegalArgumentException("仅允许通过 HTTPS 下载更新包")
            }
            val expectedApkSha = manifest.sha256.trim().lowercase(Locale.US)
            val apkFilename = AppUpdateLogic.safeApkFilename(manifest)
            val finalApkFile = File(updatesDir, apkFilename)

            // 1. Reuse already downloaded / reconstructed & SHA-256 verified APK instantly!
            if (finalApkFile.exists() && finalApkFile.length() > 0L && expectedApkSha.length == 64) {
                if (AppUpdateLogic.computeSha256(finalApkFile) == expectedApkSha) {
                    val size = finalApkFile.length()
                    onStage("已就绪")
                    onProgress(size, size)
                    return@runCatching finalApkFile
                }
                runCatching { finalApkFile.delete() }
            }

            // 2. Try incremental ABDIFF1 patch first when baseline APK matches
            val installedApk = getInstalledApkFile()
            if (matchedPatch != null && installedApk != null && matchedPatch.patchUrl.startsWith("https://")) {
                val patchFilename = AppUpdateLogic.safePatchFilename(matchedPatch, manifest.versionCode)
                val patchFile = File(updatesDir, patchFilename)
                val rebuiltTmp = File(updatesDir, "$apkFilename.rebuilt")
                val patchExpectedSha = matchedPatch.sha256.trim().lowercase(Locale.US)

                // Prune unrelated old artifacts while preserving current patch/apk .part files
                pruneStaleCache(keep = setOf(apkFilename, "$apkFilename.part", patchFilename, "$patchFilename.part"))

                val incrementalResult = runCatching {
                    onStage("增量下载中")
                    downloadFileWithResume(
                        url = matchedPatch.patchUrl,
                        destFile = patchFile,
                        expectedSize = matchedPatch.sizeBytes,
                        expectedSha = patchExpectedSha,
                        onProgress = onProgress
                    )
                    coroutineContext.ensureActive()
                    onStage("合成安装包...")
                    runCatching { rebuiltTmp.delete() }
                    BinaryPatchApplier.apply(installedApk, patchFile, rebuiltTmp)

                    val rebuiltSha = AppUpdateLogic.computeSha256(rebuiltTmp)
                    if (expectedApkSha.length == 64 && rebuiltSha != expectedApkSha) {
                        throw IOException("合成安装包 SHA-256 校验不匹配")
                    }
                    if (finalApkFile.exists()) finalApkFile.delete()
                    if (!rebuiltTmp.renameTo(finalApkFile)) {
                        rebuiltTmp.copyTo(finalApkFile, overwrite = true)
                        rebuiltTmp.delete()
                    }
                    runCatching { patchFile.delete() }
                    onStage("增量合成完成")
                    finalApkFile
                }

                if (incrementalResult.isSuccess) {
                    return@runCatching incrementalResult.getOrThrow()
                }
                val err = incrementalResult.exceptionOrNull()
                if (err is kotlinx.coroutines.CancellationException && err !is kotlinx.coroutines.TimeoutCancellationException) {
                    throw err
                }
                // Patch failed -> clean up patch artifacts and fall back seamlessly to full APK download
                runCatching { patchFile.delete() }
                runCatching { File(updatesDir, "$patchFilename.part").delete() }
                runCatching { rebuiltTmp.delete() }
                onStage("补丁异常，已自动切换整包下载")
                onProgress(0L, manifest.sizeBytes)
            } else {
                pruneStaleCache(keep = setOf(apkFilename, "$apkFilename.part"))
                onStage("下载安装包中")
            }

            // 3. Full APK download with HTTP Range resume & SHA-256 verification
            downloadFileWithResume(
                url = manifest.downloadUrl,
                destFile = finalApkFile,
                expectedSize = manifest.sizeBytes,
                expectedSha = expectedApkSha,
                onProgress = onProgress
            )
            onStage("校验通过")
            finalApkFile
        }
    }

    private fun pruneStaleCache(keep: Set<String>) {
        updatesDir.listFiles()?.forEach { old ->
            if (old.name !in keep) runCatching { old.delete() }
        }
    }

    private suspend fun downloadFileWithResume(
        url: String,
        destFile: File,
        expectedSize: Long,
        expectedSha: String,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ) {
        if (destFile.exists() && destFile.length() > 0L && expectedSha.length == 64) {
            if (AppUpdateLogic.computeSha256(destFile) == expectedSha) {
                val sz = destFile.length()
                onProgress(sz, sz)
                return
            }
            runCatching { destFile.delete() }
        }

        val partFile = File(destFile.parentFile, "${destFile.name}.part")
        var totalBytes = expectedSize.coerceAtLeast(0L)
        var downloaded = partFile.takeIf { it.exists() && it.length() > 0L }?.length() ?: 0L
        if (totalBytes > 0L && downloaded > totalBytes) {
            runCatching { partFile.delete() }
            downloaded = 0L
        }

        val maxStallRetries = 5
        val maxTotalLegs = 12
        var consecutiveStalls = 0
        var totalLegs = 0
        val buffer = ByteArray(16 * 1024)

        while (totalBytes <= 0L || downloaded < totalBytes) {
            coroutineContext.ensureActive()
            totalLegs++
            val startOffset = partFile.takeIf { it.exists() && it.length() > 0L }?.length() ?: 0L
            downloaded = startOffset
            var bytesReadThisLeg = 0L

            val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "AdbBridge/${BuildConfig.VERSION_NAME} (Android)")
                if (startOffset > 0L) {
                    setRequestProperty("Range", "bytes=$startOffset-")
                }
            }
            try {
                val code = conn.responseCode
                if (code == 416) {
                    runCatching { partFile.delete() }
                    downloaded = 0L
                    if (totalLegs < maxTotalLegs) continue
                    throw IOException("断点续传偏移失效，请重试下载")
                }
                if (code !in 200..299) {
                    throw IOException("下载更新失败 (HTTP $code)")
                }
                val isPartial = code == HttpURLConnection.HTTP_PARTIAL && startOffset > 0L
                val existingBytes = if (isPartial) startOffset else 0L
                val bodyLength = conn.contentLengthLong
                val legTotal = when {
                    bodyLength > 0L -> existingBytes + bodyLength
                    expectedSize > 0L -> expectedSize
                    else -> 0L
                }
                if (legTotal > 0L) totalBytes = legTotal
                downloaded = existingBytes
                var lastEmitAt = 0L

                onProgress(downloaded, totalBytes)
                conn.inputStream.use { inp ->
                    FileOutputStream(partFile, isPartial).use { out ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val n = inp.read(buffer)
                            if (n <= 0) break
                            out.write(buffer, 0, n)
                            downloaded += n
                            bytesReadThisLeg += n
                            val now = System.currentTimeMillis()
                            if (now - lastEmitAt >= 100L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                onProgress(downloaded, totalBytes)
                                lastEmitAt = now
                            }
                        }
                        out.fd.sync()
                    }
                }

                if (totalBytes <= 0L || downloaded >= totalBytes) break

                if (bytesReadThisLeg > 0L) consecutiveStalls = 0 else consecutiveStalls++
                if (consecutiveStalls >= maxStallRetries || totalLegs >= maxTotalLegs) {
                    throw IOException("下载中断，已保留断点，点击可继续续传")
                }
                delay(400L)
            } catch (err: Exception) {
                if (err is kotlinx.coroutines.CancellationException && err !is kotlinx.coroutines.TimeoutCancellationException) {
                    throw err
                }
                val resumable = err is SocketTimeoutException || err is IOException
                if (resumable && totalLegs < maxTotalLegs) {
                    if (bytesReadThisLeg > 0L) consecutiveStalls = 0 else consecutiveStalls++
                    if (consecutiveStalls < maxStallRetries) {
                        delay(600L)
                        continue
                    }
                }
                throw IOException(AppUpdateLogic.friendlyErrorMessage(err, isDownload = true), err)
            } finally {
                conn.disconnect()
            }
        }

        if (downloaded <= 0L || !partFile.exists()) {
            runCatching { partFile.delete() }
            throw IOException("下载文件为空")
        }

        val actualSha = AppUpdateLogic.computeSha256(partFile)
        if (expectedSha.length == 64 && actualSha != expectedSha) {
            runCatching { partFile.delete() }
            throw IOException("文件 SHA-256 校验不匹配，已拦截")
        }

        if (destFile.exists()) destFile.delete()
        if (!partFile.renameTo(destFile)) {
            partFile.copyTo(destFile, overwrite = true)
            partFile.delete()
        }
        onProgress(downloaded, maxOf(totalBytes, downloaded))
    }

    fun canRequestPackageInstalls(): Boolean = context.packageManager.canRequestPackageInstalls()

    fun buildInstallSettingsIntent(): Intent = Intent(
        Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
        Uri.parse("package:${context.packageName}")
    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun buildInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}
