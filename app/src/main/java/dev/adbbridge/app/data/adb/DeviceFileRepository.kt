package dev.adbbridge.app.data.adb

import android.content.Context
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.model.ShellExecResult
import dev.adbbridge.app.data.parser.AdbParsers
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Cohesive repository for Remote File Management with bounded in-memory SWR directory caching.
 */
class DeviceFileRepository(
    private val context: Context,
    private val runShell: suspend (String, String, Int) -> ShellExecResult,
    private val runCli: suspend (List<String>, Int) -> ShellExecResult,
    private val ensureServer: suspend () -> Boolean
) {
    private val dirCache = ConcurrentHashMap<String, List<RemoteFileEntry>>()

    private fun cacheKey(serial: String, normPath: String): String = "${serial.trim()}|$normPath"

    fun getCachedDirectory(serial: String, dirPath: String): List<RemoteFileEntry>? =
        dirCache[cacheKey(serial, AdbParsers.normalizeRemotePath(dirPath))]

    fun clearCache(serial: String? = null) {
        if (serial.isNullOrBlank()) {
            dirCache.clear()
        } else {
            val prefix = "${serial.trim()}|"
            dirCache.keys.removeAll { it.startsWith(prefix) }
        }
    }

    suspend fun listFiles(serial: String, dirPath: String): Result<List<RemoteFileEntry>> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) {
            return@withContext Result.failure(IllegalArgumentException("无效设备序列号"))
        }
        val norm = AdbParsers.normalizeRemotePath(dirPath)
        val dirArg = if (norm == "/") "/" else "$norm/"
        val res = runShell(target, "ls -la ${AdbParsers.shellQuote(dirArg)}", 15)
        val entries = AdbParsers.parseLsLaOutput(res.stdout, norm)
        if (!res.isSuccess && entries.isEmpty() && !res.stdout.trimStart().startsWith("total")) {
            return@withContext Result.failure(
                IllegalStateException(res.combined.ifBlank { "无法读取目录 $norm（可能无权限或不是文件夹）" })
            )
        }
        if (dirCache.size > 24) dirCache.clear()
        dirCache[cacheKey(target, norm)] = entries
        Result.success(entries)
    }

    suspend fun pushStream(
        serial: String,
        input: InputStream,
        remotePath: String
    ): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val norm = AdbParsers.normalizeRemotePath(remotePath)
        val tmpFile = File(context.cacheDir, "push_${System.currentTimeMillis()}.bin")
        try {
            tmpFile.outputStream().use { out -> input.copyTo(out) }
            ensureServer()
            runCli(listOf("-s", target, "push", tmpFile.absolutePath, norm), 120)
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    suspend fun pullToStream(
        serial: String,
        remotePath: String,
        output: OutputStream
    ): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val norm = AdbParsers.normalizeRemotePath(remotePath)
        val tmpFile = File(context.cacheDir, "pull_${System.currentTimeMillis()}.bin")
        try {
            ensureServer()
            val res = runCli(listOf("-s", target, "pull", norm, tmpFile.absolutePath), 120)
            if (!res.isSuccess || !tmpFile.exists()) {
                return@withContext res.copy(exitCode = if (res.exitCode == 0) 1 else res.exitCode)
            }
            val size = tmpFile.length()
            tmpFile.inputStream().use { inp -> inp.copyTo(output) }
            output.flush()
            res.copy(exitCode = 0, stdout = RemoteFileEntry.formatFileSize(size))
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    suspend fun readTextPreview(
        serial: String,
        remotePath: String,
        maxBytes: Int = 65_536
    ): Result<String> = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) {
            return@withContext Result.failure(IllegalArgumentException("无效设备序列号"))
        }
        val norm = AdbParsers.normalizeRemotePath(remotePath)
        val safeMax = maxBytes.coerceIn(1024, 131_072)
        val res = runShell(target, "head -c $safeMax ${AdbParsers.shellQuote(norm)}", 12)
        if (!res.isSuccess && res.stdout.isEmpty()) {
            return@withContext Result.failure(
                IllegalStateException(res.combined.ifBlank { "读取文件内容失败" })
            )
        }
        Result.success(res.stdout)
    }

    suspend fun createDirectory(serial: String, dirPath: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val norm = AdbParsers.normalizeRemotePath(dirPath)
        runShell(target, "mkdir -p ${AdbParsers.shellQuote(norm)}", 10)
    }

    suspend fun renamePath(serial: String, oldPath: String, newPath: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val normOld = AdbParsers.normalizeRemotePath(oldPath)
        val normNew = AdbParsers.normalizeRemotePath(newPath)
        if (normOld == normNew) return@withContext ShellExecResult(0, "", "")
        runShell(target, "mv ${AdbParsers.shellQuote(normOld)} ${AdbParsers.shellQuote(normNew)}", 15)
    }

    suspend fun deletePath(serial: String, remotePath: String): ShellExecResult = withContext(Dispatchers.IO) {
        val target = serial.trim()
        if (!AdbParsers.isValidSerial(target)) return@withContext ShellExecResult(-1, "", "无效设备序列号")
        val norm = AdbParsers.normalizeRemotePath(remotePath)
        if (AdbParsers.isProtectedDeletePath(norm)) {
            return@withContext ShellExecResult(-1, "", "已拦截危险删除：受保护系统目录 $norm")
        }
        runShell(target, "rm -rf ${AdbParsers.shellQuote(norm)}", 20)
    }
}
