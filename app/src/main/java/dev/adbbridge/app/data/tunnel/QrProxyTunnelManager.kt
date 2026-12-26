package dev.adbbridge.app.data.tunnel

import android.content.Context
import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Supervises the native arm64 `libqrproxy.so` (`proxy-client-cli`) child process:
 * - Writes runtime TOML with strict 0600 permissions under `filesDir` (never passes secrets on CLI argv)
 * - Streams merged stdout/stderr into structured `QrProxyTunnelRuntime` StateFlow
 * - Guarantees clean process teardown & config file shredding on stop/exit (zero orphan processes)
 */
class QrProxyTunnelManager(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _runtime = MutableStateFlow(QrProxyTunnelRuntime())
    val runtime: StateFlow<QrProxyTunnelRuntime> = _runtime.asStateFlow()

    private val lock = Any()
    private val stoppingIntentional = AtomicBoolean(false)
    @Volatile private var currentProcess: Process? = null
    @Volatile private var readerJob: Job? = null

    private fun binaryFile(): File = File(appContext.applicationInfo.nativeLibraryDir, BINARY_NAME)
    private fun runtimeConfigFile(): File = File(appContext.filesDir, RUNTIME_TOML_NAME)

    fun isBinaryAvailable(): Boolean {
        val bin = binaryFile()
        return bin.exists() && bin.canExecute()
    }

    fun isRunning(): Boolean = _runtime.value.running

    fun start(config: QrProxyConfig, endpoint: ResolvedTunnelEndpoint) {
        val bin = binaryFile()
        if (!bin.exists()) {
            val err = "内置穿透组件缺失（${bin.name}）"
            _runtime.update { it.copy(running = false, connected = false, lastError = err) }
            throw IOException(err)
        }
        if (!config.isConfigured) {
            val err = "请先填写 License Key 与 License Secret"
            _runtime.update { it.copy(running = false, connected = false, lastError = err) }
            throw IOException(err)
        }

        stopInternal(clearError = true)

        val tomlFile = runtimeConfigFile()
        val tomlContent = QrProxyCrypto.buildClientToml(config, endpoint)
        writePrivateFile(tomlFile, tomlContent)

        synchronized(lock) {
            stoppingIntentional.set(false)
            val pb = ProcessBuilder(bin.absolutePath, "run", "--config", tomlFile.absolutePath)
                .directory(appContext.filesDir)
                .redirectErrorStream(true)
            pb.environment()["RUST_LOG"] = "warn"

            val proc = pb.start()
            currentProcess = proc
            val startedAt = System.currentTimeMillis()
            val effectiveClientId = config.clientId.ifBlank { "adb-bridge" }
            _runtime.value = QrProxyTunnelRuntime(
                running = true,
                connected = false,
                reconnecting = false,
                transport = config.transport,
                serverAddr = endpoint.serverAddr,
                clientId = effectiveClientId,
                startedAtMillis = startedAt,
                lastError = "",
                recentLogs = listOf("正在启动 qr-proxy v2 隧道 → ${endpoint.serverAddr}")
            )

            readerJob = scope.launch {
                try {
                    proc.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                        while (true) {
                            val line = reader.readLine() ?: break
                            _runtime.update { cur -> QrProxyCrypto.parseTunnelLogLine(line, cur) }
                        }
                    }
                } catch (_: Exception) {
                    // Stream closed during intentional stop or process exit
                } finally {
                    val exitCode = runCatching { proc.waitFor() }.getOrDefault(-1)
                    val intentional = stoppingIntentional.get()
                    synchronized(lock) {
                        if (currentProcess === proc) {
                            currentProcess = null
                        }
                    }
                    shredPrivateFile(tomlFile)
                    if (!intentional) {
                        _runtime.update { cur ->
                            val msg = if (cur.lastError.isNotBlank()) cur.lastError
                            else "穿透进程已退出 (code=$exitCode)"
                            cur.copy(
                                running = false,
                                connected = false,
                                reconnecting = false,
                                lastError = msg,
                                recentLogs = (cur.recentLogs + msg).takeLast(40)
                            )
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        stopInternal(clearError = true, waitBlocking = false)
    }

    private fun stopInternal(clearError: Boolean, waitBlocking: Boolean = true) {
        val procToStop: Process?
        val jobToCancel: Job?
        synchronized(lock) {
            stoppingIntentional.set(true)
            procToStop = currentProcess
            currentProcess = null
            jobToCancel = readerJob
            readerJob = null
        }

        if (procToStop != null) {
            if (waitBlocking) {
                runCatching { procToStop.destroy() }
                runCatching {
                    if (!procToStop.waitFor(400, TimeUnit.MILLISECONDS)) {
                        procToStop.destroyForcibly()
                    }
                }
            } else {
                scope.launch {
                    runCatching { procToStop.destroy() }
                    runCatching {
                        if (!procToStop.waitFor(400, TimeUnit.MILLISECONDS)) {
                            procToStop.destroyForcibly()
                        }
                    }
                }
            }
        }
        jobToCancel?.cancel()
        shredPrivateFile(runtimeConfigFile())

        _runtime.update { cur ->
            cur.copy(
                running = false,
                connected = false,
                reconnecting = false,
                lastError = if (clearError) "" else cur.lastError,
                recentLogs = if (procToStop != null) (cur.recentLogs + "穿透隧道已停止").takeLast(40) else cur.recentLogs
            )
        }
    }

    private fun writePrivateFile(file: File, content: String) {
        if (file.exists()) file.delete()
        file.writeText(content, Charsets.UTF_8)
        file.setReadable(false, false)
        file.setWritable(false, false)
        file.setReadable(true, true)
        file.setWritable(true, true)
    }

    private fun shredPrivateFile(file: File) {
        runCatching {
            if (file.exists()) file.delete()
        }
    }

    companion object {
        private const val BINARY_NAME = "libqrproxy.so"
        private const val RUNTIME_TOML_NAME = "qrproxy_runtime.toml"
    }
}
