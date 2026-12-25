package dev.adbbridge.app.gateway

import android.content.Context
import dev.adbbridge.app.BuildConfig
import dev.adbbridge.app.data.adb.AdbEngine
import dev.adbbridge.app.data.model.ApiAuditEntry
import dev.adbbridge.app.data.model.ApiEnvelope
import dev.adbbridge.app.data.model.ConnectRequest
import dev.adbbridge.app.data.model.DisconnectRequest
import dev.adbbridge.app.data.model.EnableWirelessRequest
import dev.adbbridge.app.data.model.HealthData
import dev.adbbridge.app.data.model.InputRequest
import dev.adbbridge.app.data.model.LanScanRequest
import dev.adbbridge.app.data.model.LogcatData
import dev.adbbridge.app.data.model.MessageData
import dev.adbbridge.app.data.model.PairRequest
import dev.adbbridge.app.data.model.SaveWirelessDeviceRequest
import dev.adbbridge.app.data.model.ShellRequest
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.data.prefs.BridgeConfigStore
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Pure-Kotlin LAN REST API controller (zero Ktor dependency).
 * Maintains 100% route, Bearer Token, RFC1918 LAN check, read-only guardrail & JSON envelope parity
 * with the AdbBridge AI Skill CLI.
 */
class BridgeHttpServer(
    private val appContext: Context,
    private val engine: AdbEngine,
    private val configStore: BridgeConfigStore,
    private val onAudit: (ApiAuditEntry) -> Unit
) {
    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    private val server = LanHttpServer(::routeRequest)

    fun start(port: Int) {
        server.start(port = port, host = "0.0.0.0")
    }

    fun stop() {
        server.stop()
    }

    internal suspend fun routeRequest(req: LanHttpRequest): LanHttpResponse {
        val t0 = System.currentTimeMillis()
        val path = req.path.trimEnd('/').ifEmpty { "/" }

        // Public LAN-only liveness ping
        if (req.method == "GET" && path == "/api/v1/ping") {
            checkLanOnly(req)?.let { return it }
            return okJson(ApiEnvelope(ok = true, data = MessageData("AdbBridge alive")))
        }

        if (!path.startsWith("/api/v1/")) {
            return errJson(404, "未找到接口：$path")
        }
        val sub = path.removePrefix("/api/v1")

        // Static /api/v1 routes
        when {
            req.method == "GET" && sub == "/health" -> {
                guard(req, isWrite = false)?.let { return it }
                val cfg = configStore.load()
                val data = HealthData(
                    appVersion = BuildConfig.VERSION_NAME,
                    adbVersion = engine.getAdbVersion(),
                    rootMode = engine.isRootAvailable(),
                    gatewayPort = cfg.port,
                    lanIp = engine.getLocalLanIp(),
                    readOnly = cfg.readOnly,
                    connectedDeviceCount = engine.getLastKnownOnlineCount(),
                    perf = engine.perfStats.value
                )
                audit(req, 200, System.currentTimeMillis() - t0, "devices=${data.connectedDeviceCount}")
                return okJson(ApiEnvelope(ok = true, data = data))
            }

            req.method == "GET" && sub == "/devices" -> {
                guard(req, isWrite = false)?.let { return it }
                val enrich = req.queryParams["enrich"] != "false"
                val force = req.queryParams["refresh"] == "true"
                val list = engine.listDevices(enrichDetails = enrich, forceRefreshMeta = force)
                audit(req, 200, System.currentTimeMillis() - t0, "count=${list.size}")
                return okJson(ApiEnvelope(ok = true, data = list))
            }

            req.method == "GET" && sub == "/mdns" -> {
                guard(req, isWrite = false)?.let { return it }
                val list = engine.listMdnsServices(includeNsd = true)
                audit(req, 200, System.currentTimeMillis() - t0, "mdns=${list.size}")
                return okJson(ApiEnvelope(ok = true, data = list))
            }

            req.method == "POST" && sub == "/network/scan" -> {
                guard(req, isWrite = false)?.let { return it }
                val body = decodeJsonOrDefault(req, LanScanRequest())
                val res = engine.scanLanSubnet(subnetPrefix = body.subnet, port = body.port)
                return res.fold(
                    onSuccess = { list ->
                        audit(req, 200, System.currentTimeMillis() - t0, "scan :${body.port} -> ${list.size} hosts")
                        okJson(ApiEnvelope(ok = true, data = list))
                    },
                    onFailure = { ex ->
                        audit(req, 400, System.currentTimeMillis() - t0, "scan failed")
                        errJson(400, ex.message ?: "局域网扫描失败")
                    }
                )
            }

            req.method == "GET" && sub == "/network/saved" -> {
                guard(req, isWrite = false)?.let { return it }
                val list = configStore.loadSavedWirelessDevices()
                audit(req, 200, System.currentTimeMillis() - t0, "saved=${list.size}")
                return okJson(ApiEnvelope(ok = true, data = list))
            }

            req.method == "POST" && sub == "/network/saved" -> {
                guard(req, isWrite = true)?.let { return it }
                val body = decodeJsonOrNull<SaveWirelessDeviceRequest>(req)
                    ?: return badRequest(req, "请求体必须是 {\"address\":\"IP:PORT\",\"alias\":\"...\"}")
                val normalized = AdbParsers.normalizeWirelessAddress(body.address)
                if (normalized.isEmpty()) return badRequest(req, "无效的无线设备地址")
                val list = configStore.upsertSavedWirelessDevice(
                    address = normalized,
                    alias = body.alias,
                    pinned = body.pinned
                )
                audit(req, 200, System.currentTimeMillis() - t0, "save $normalized")
                return okJson(ApiEnvelope(ok = true, data = list))
            }

            req.method == "DELETE" && sub == "/network/saved" -> {
                guard(req, isWrite = true)?.let { return it }
                val addr = req.queryParams["address"].orEmpty().trim()
                if (addr.isEmpty()) return badRequest(req, "缺少 address 查询参数")
                val list = configStore.removeSavedWirelessDevice(addr)
                audit(req, 200, System.currentTimeMillis() - t0, "remove saved $addr")
                return okJson(ApiEnvelope(ok = true, data = list))
            }

            req.method == "POST" && sub == "/devices/connect" -> {
                guard(req, isWrite = true)?.let { return it }
                val body = decodeJsonOrNull<ConnectRequest>(req)
                    ?: return badRequest(req, "请求体必须是 {\"address\":\"IP:PORT\"}")
                val res = engine.connect(body.address)
                val ok = res.isSuccess
                val code = if (ok) 200 else 400
                audit(req, code, System.currentTimeMillis() - t0, "connect ${body.address}")
                return jsonResponse(code, ApiEnvelope(ok = ok, data = MessageData(body.address, res.combined), error = if (ok) null else res.combined))
            }

            req.method == "POST" && sub == "/devices/reconnect" -> {
                guard(req, isWrite = true)?.let { return it }
                val body = decodeJsonOrNull<ConnectRequest>(req)
                    ?: return badRequest(req, "请求体必须是 {\"address\":\"IP:PORT\"}")
                val res = engine.reconnect(body.address)
                val ok = res.isSuccess
                val code = if (ok) 200 else 400
                audit(req, code, System.currentTimeMillis() - t0, "reconnect ${body.address}")
                return jsonResponse(code, ApiEnvelope(ok = ok, data = MessageData(body.address, res.combined), error = if (ok) null else res.combined))
            }

            req.method == "POST" && sub == "/devices/prune-offline" -> {
                guard(req, isWrite = true)?.let { return it }
                val summary = engine.pruneOfflineWireless()
                audit(req, 200, System.currentTimeMillis() - t0, "prune offline ${summary.succeeded}/${summary.attempted}")
                return okJson(ApiEnvelope(ok = true, data = summary))
            }

            req.method == "POST" && sub == "/devices/disconnect" -> {
                guard(req, isWrite = true)?.let { return it }
                val body = decodeJsonOrDefault(req, DisconnectRequest())
                val res = engine.disconnect(body.address)
                audit(req, 200, System.currentTimeMillis() - t0, "disconnect ${body.address.ifBlank { "all" }}")
                return okJson(ApiEnvelope(ok = res.isSuccess, data = MessageData("disconnected", res.combined)))
            }

            req.method == "POST" && sub == "/devices/pair" -> {
                guard(req, isWrite = true)?.let { return it }
                val body = decodeJsonOrNull<PairRequest>(req)
                    ?: return badRequest(req, "请求体必须是 {\"address\":\"IP:PORT\",\"code\":\"123456\"}")
                val res = engine.pair(body.address, body.code)
                val ok = res.isSuccess && res.combined.contains("Successfully paired", ignoreCase = true)
                val code = if (ok) 200 else 400
                audit(req, code, System.currentTimeMillis() - t0, "pair ${body.address}")
                return jsonResponse(code, ApiEnvelope(ok = ok, data = MessageData(body.address, res.combined), error = if (ok) null else res.combined))
            }
        }

        // Dynamic /devices/{serial}/{action} routes
        if (sub.startsWith("/devices/")) {
            val rest = sub.removePrefix("/devices/")
            val slash = rest.lastIndexOf('/')
            if (slash > 0) {
                val serial = rest.substring(0, slash)
                val action = rest.substring(slash + 1)
                return handleDeviceAction(req, serial, action, t0)
            }
        }

        return errJson(404, "未找到接口：$path")
    }

    private suspend fun handleDeviceAction(
        req: LanHttpRequest,
        serial: String,
        action: String,
        t0: Long
    ): LanHttpResponse {
        return when {
        req.method == "POST" && action == "enable-wireless" -> {
            guard(req, isWrite = true)?.let { return it }
            val body = decodeJsonOrDefault(req, EnableWirelessRequest())
            val res = engine.enableWireless(serial, body.port)
            val code = if (res.success) 200 else 400
            audit(req, code, System.currentTimeMillis() - t0, "enable-wireless $serial -> ${res.wirelessAddress}")
            jsonResponse(code, ApiEnvelope(ok = res.success, data = res, error = if (res.success) null else res.detail))
        }

        req.method == "POST" && action == "shell" -> {
            guard(req, isWrite = true)?.let { return it }
            val body = decodeJsonOrNull<ShellRequest>(req)
                ?: return badRequest(req, "请求体必须是 {\"command\":\"...\"}")
            if (body.command.isBlank()) return badRequest(req, "command 不能为空")
            val res = engine.runShell(serial, body.command, body.timeoutSec)
            audit(req, 200, System.currentTimeMillis() - t0, "shell $serial: ${body.command.take(48)}")
            okJson(ApiEnvelope(ok = res.isSuccess, data = res, error = if (res.isSuccess) null else res.stderr.ifBlank { "exit=${res.exitCode}" }))
        }

        req.method == "GET" && action == "screenshot" -> {
            guard(req, isWrite = false)?.let { return it }
            engine.captureScreenshot(serial).fold(
                onSuccess = { bytes ->
                    audit(req, 200, System.currentTimeMillis() - t0, "screenshot $serial (${bytes.size}B)")
                    LanHttpResponse.bytes(200, "image/png", bytes)
                },
                onFailure = { ex ->
                    audit(req, 500, System.currentTimeMillis() - t0, "screenshot failed: ${ex.message}")
                    errJson(500, ex.message ?: "截屏失败")
                }
            )
        }

        req.method == "GET" && action == "ui-tree" -> {
            guard(req, isWrite = false)?.let { return it }
            engine.dumpUiTree(serial).fold(
                onSuccess = { nodes ->
                    audit(req, 200, System.currentTimeMillis() - t0, "ui-tree $serial (${nodes.size} nodes)")
                    okJson(ApiEnvelope(ok = true, data = nodes))
                },
                onFailure = { ex ->
                    audit(req, 500, System.currentTimeMillis() - t0, "ui-tree failed")
                    errJson(500, ex.message ?: "获取 UI 树失败")
                }
            )
        }

        req.method == "POST" && action == "input" -> {
            guard(req, isWrite = true)?.let { return it }
            val body = decodeJsonOrNull<InputRequest>(req)
                ?: return badRequest(req, "请求体格式无效")
            val res = engine.sendInput(serial, body)
            val code = if (res.isSuccess) 200 else 400
            audit(req, code, System.currentTimeMillis() - t0, "input ${body.action} -> $serial")
            jsonResponse(code, ApiEnvelope(ok = res.isSuccess, data = res, error = if (res.isSuccess) null else res.combined))
        }

        req.method == "POST" && action == "install" -> {
            guard(req, isWrite = true)?.let { return it }
            val tmpApk = File(appContext.cacheDir, "upload_${System.currentTimeMillis()}.apk")
            try {
                tmpApk.outputStream().use { out -> req.copyBodyTo(out) }
                if (tmpApk.length() == 0L) {
                    return badRequest(req, "未收到 APK 二进制内容")
                }
                val res = engine.installApk(serial, tmpApk)
                val ok = res.isSuccess && res.combined.contains("Success", ignoreCase = true)
                val code = if (ok) 200 else 400
                audit(req, code, System.currentTimeMillis() - t0, "install $serial (${tmpApk.length()}B)")
                jsonResponse(code, ApiEnvelope(ok = ok, data = res, error = if (ok) null else res.combined))
            } finally {
                runCatching { tmpApk.delete() }
            }
        }

        req.method == "GET" && action == "logcat" -> {
            guard(req, isWrite = false)?.let { return it }
            val lines = req.queryParams["lines"]?.toIntOrNull() ?: 120
            val filter = req.queryParams["filter"].orEmpty()
            val res = engine.getLogcat(serial, lines, filter)
            val logLines = res.stdout.lines().filter { it.isNotBlank() }
            audit(req, 200, System.currentTimeMillis() - t0, "logcat $serial (${logLines.size} lines)")
            okJson(ApiEnvelope(ok = res.isSuccess, data = LogcatData(serial, logLines)))
        }

        else -> errJson(404, "未找到设备接口：$action")
        }
    }

    private fun checkLanOnly(req: LanHttpRequest): LanHttpResponse? {
        if (!AdbParsers.isPrivateLanAddress(req.remoteHost)) {
            audit(req, 403, 0L, "blocked non-LAN IP ${req.remoteHost}")
            return errJson(403, "仅允许局域网私有网段访问")
        }
        return null
    }

    private fun guard(req: LanHttpRequest, isWrite: Boolean): LanHttpResponse? {
        checkLanOnly(req)?.let { return it }
        val authHeader = req.header("authorization")
        val token = if (authHeader.startsWith("Bearer ", ignoreCase = true)) {
            authHeader.substring(7).trim()
        } else {
            ""
        }
        if (!configStore.verifyToken(token)) {
            audit(req, 401, 0L, "unauthorized")
            return errJson(401, "缺少或无效的 Bearer Token")
        }
        if (isWrite && configStore.isReadOnly()) {
            audit(req, 403, 0L, "blocked by read-only mode")
            return errJson(403, "AdbBridge 当前处于只读模式，已拦截写操作")
        }
        return null
    }

    private fun badRequest(req: LanHttpRequest, message: String): LanHttpResponse {
        audit(req, 400, 0L, message)
        return errJson(400, message)
    }

    private inline fun <reified T> decodeJsonOrNull(req: LanHttpRequest): T? = runCatching {
        val text = req.readBodyBytes().toString(Charsets.UTF_8)
        if (text.isBlank()) null else json.decodeFromString<T>(text)
    }.getOrNull()

    private inline fun <reified T> decodeJsonOrDefault(req: LanHttpRequest, default: T): T =
        decodeJsonOrNull<T>(req) ?: default

    private inline fun <reified T> okJson(payload: T): LanHttpResponse =
        LanHttpResponse.json(200, json.encodeToString(payload))

    private inline fun <reified T> jsonResponse(code: Int, payload: T): LanHttpResponse =
        LanHttpResponse.json(code, json.encodeToString(payload))

    private fun errJson(code: Int, message: String): LanHttpResponse =
        LanHttpResponse.json(code, json.encodeToString(ApiEnvelope<MessageData>(ok = false, error = message)))

    private fun audit(req: LanHttpRequest, code: Int, durationMs: Long, summary: String) {
        onAudit(
            ApiAuditEntry(
                timestampMillis = System.currentTimeMillis(),
                clientIp = req.remoteHost,
                method = req.method,
                path = req.path,
                statusCode = code,
                durationMs = durationMs,
                summary = summary
            )
        )
    }
}
