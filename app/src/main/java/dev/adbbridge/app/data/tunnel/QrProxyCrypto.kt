package dev.adbbridge.app.data.tunnel

import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyServerStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ResolvedTunnelEndpoint(
    val serverAddr: String,
    val wsUrl: String = "",
    val tlsServerName: String = "",
    val certFingerprint: String = "",
    val publicDisplayHost: String = ""
)

@Serializable
internal data class P2pShareWireItem(
    val name: String,
    val mappingId: String,
    val accessToken: String? = null,
    val suggestedPort: Int? = null,
    val localBind: String? = null,
    val preferP2p: Boolean = true,
    val apiBaseUrl: String? = null,
    val serverAddr: String? = null,
    val expiresAtMs: Long? = null
)

/**
 * Pure-JVM cryptographic, TOML generation, and log-parsing helpers for qr-proxy v2.
 * Strictly aligned byte-for-byte with:
 * - `qr-proxy/proxy-core/src/secret.rs`
 * - `qr-proxy/proxy-core/src/p2p_share.rs`
 * - `qr-proxy/proxy-server/src/repository/signed_auth_repository.rs`
 * - `qr-proxy/proxy-client-cli/src/runner.rs`
 */
object QrProxyCrypto {

    const val P2P_SHARE_SINGLE_PREFIX = "qrp2p://v1/"
    private const val WIRE_VERSION_V1: Byte = 0x01
    private const val FLAG_PASSPHRASE: Byte = 0x01
    private const val NONCE_LEN = 12
    private const val TAG_LEN = 16
    private const val HEADER_LEN = 2 + NONCE_LEN + TAG_LEN
    private const val PASSPHRASE_KDF_ROUNDS = 8_192

    private val DEFAULT_DOMAIN_SEED = "qr-proxy::p2p-share::v1::default-envelope".toByteArray(Charsets.UTF_8)
    private val ENC_KEY_LABEL = "qr-proxy::p2p-share::v1::enc-key".toByteArray(Charsets.UTF_8)
    private val MAC_KEY_LABEL = "qr-proxy::p2p-share::v1::mac-key".toByteArray(Charsets.UTF_8)
    private val HEX_CHARS = "0123456789abcdef".toCharArray()
    private val B64URL_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_".toCharArray()
    private val random = SecureRandom()

    private val shareJson = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    fun normalizeLicenseKey(licenseKey: String): String =
        licenseKey.trim().lowercase(Locale.US)

    /**
     * Derives the 32-byte raw signing key: `SHA256("LICENSE\n<normalizedKey>\n<plainSecret>")`.
     */
    fun deriveLicenseSignKeyBytes(licenseKey: String, licenseSecret: String): ByteArray {
        val normalizedKey = normalizeLicenseKey(licenseKey)
        val payload = "LICENSE\n$normalizedKey\n${licenseSecret.trim()}".toByteArray(Charsets.UTF_8)
        return sha256(payload)
    }

    /**
     * Computes `X-QP-Signature` for `qr-proxy` client REST endpoints (`/client`):
     * `HMAC_SHA256(derivedKeyBytes, "${METHOD}\n${pathAndQuery}\n${nonce}\n${sha256Hex(body)}")`.
     */
    fun signHttpRequest(
        licenseKey: String,
        licenseSecret: String,
        method: String,
        pathAndQuery: String,
        nonce: String,
        bodyBytes: ByteArray
    ): String {
        val signKey = deriveLicenseSignKeyBytes(licenseKey, licenseSecret)
        val bodyHash = sha256Hex(bodyBytes)
        val canonical = "${method.trim().uppercase(Locale.US)}\n$pathAndQuery\n$nonce\n$bodyHash"
        return toHexLower(hmacSha256(signKey, canonical.toByteArray(Charsets.UTF_8)))
    }

    fun generateNonceHex(byteLen: Int = 16): String {
        val bytes = ByteArray(byteLen.coerceIn(8, 32))
        random.nextBytes(bytes)
        return toHexLower(bytes)
    }

    /**
     * Seals a `qrp2p://v1/<base64url>` encrypted share string compatible with `qr-proxy` desktop/CLI.
     */
    fun encodeP2pShareUri(
        name: String,
        mappingId: String,
        accessToken: String?,
        suggestedPort: Int?,
        apiBaseUrl: String?,
        serverAddr: String?,
        expiresAtMs: Long?,
        passphrase: String? = null,
        explicitNonce: ByteArray? = null
    ): String {
        val cleanId = mappingId.trim()
        require(cleanId.isNotEmpty()) { "mappingId 不能为空" }
        val cleanName = name.trim().ifBlank { "P2P $cleanId" }
        val item = P2pShareWireItem(
            name = cleanName,
            mappingId = cleanId,
            accessToken = accessToken?.trim()?.ifBlank { null },
            suggestedPort = suggestedPort?.takeIf { it in 1..65535 },
            localBind = null,
            preferP2p = true,
            apiBaseUrl = apiBaseUrl?.trim()?.ifBlank { null },
            serverAddr = serverAddr?.trim()?.ifBlank { null },
            expiresAtMs = expiresAtMs?.takeIf { it > 0L }
        )
        val plaintext = shareJson.encodeToString(item).toByteArray(Charsets.UTF_8)
        val trimmedPass = passphrase?.trim()?.ifBlank { null }
        val flags: Byte = if (trimmedPass != null) FLAG_PASSPHRASE else 0x00
        val nonce = if (explicitNonce != null) {
            require(explicitNonce.size == NONCE_LEN) { "nonce 必须为 12 字节" }
            explicitNonce.copyOf()
        } else {
            ByteArray(NONCE_LEN).also { random.nextBytes(it) }
        }
        val (encKey, macKey) = deriveShareKeys(nonce, trimmedPass)
        val ciphertext = plaintext.copyOf()
        xorKeystream(encKey, nonce, ciphertext)
        val tag = computeShareTag(macKey, WIRE_VERSION_V1, flags, nonce, ciphertext)

        val wire = ByteArray(HEADER_LEN + ciphertext.size)
        wire[0] = WIRE_VERSION_V1
        wire[1] = flags
        System.arraycopy(nonce, 0, wire, 2, NONCE_LEN)
        System.arraycopy(tag, 0, wire, 2 + NONCE_LEN, TAG_LEN)
        System.arraycopy(ciphertext, 0, wire, HEADER_LEN, ciphertext.size)
        return P2P_SHARE_SINGLE_PREFIX + base64UrlEncodeNoPad(wire)
    }

    /**
     * Decodes and verifies a `qrp2p://v1/...` share string back to plaintext JSON (used for validation/tests).
     */
    fun decodeP2pSharePayloadJson(raw: String, passphrase: String? = null): String {
        val trimmed = raw.trim()
        require(trimmed.startsWith(P2P_SHARE_SINGLE_PREFIX)) { "缺少 qrp2p://v1/ 前缀" }
        val wire = base64UrlDecode(trimmed.removePrefix(P2P_SHARE_SINGLE_PREFIX))
        require(wire.size >= HEADER_LEN) { "分享串不完整" }
        val version = wire[0]
        require(version == WIRE_VERSION_V1) { "不支持的分享串版本：$version" }
        val flags = wire[1]
        val protected = (flags.toInt() and FLAG_PASSPHRASE.toInt()) != 0
        val trimmedPass = passphrase?.trim()?.ifBlank { null }
        if (protected) requireNotNull(trimmedPass) { "需要口令" }

        val nonce = wire.copyOfRange(2, 2 + NONCE_LEN)
        val expectedTag = wire.copyOfRange(2 + NONCE_LEN, HEADER_LEN)
        val ciphertext = wire.copyOfRange(HEADER_LEN, wire.size)
        val (encKey, macKey) = deriveShareKeys(nonce, if (protected) trimmedPass else null)
        val actualTag = computeShareTag(macKey, version, flags, nonce, ciphertext)
        require(MessageDigest.isEqual(expectedTag, actualTag)) { "标签校验失败或口令错误" }

        val plaintext = ciphertext.copyOf()
        xorKeystream(encKey, nonce, plaintext)
        return plaintext.toString(Charsets.UTF_8)
    }

    /**
     * Resolves tunnel connection endpoints by merging user overrides with `/client/status` auto-discovery.
     */
    fun resolveEffectiveTunnelEndpoint(
        config: QrProxyConfig,
        status: QrProxyServerStatus?
    ): ResolvedTunnelEndpoint {
        val apiUri = runCatching { URI(config.apiBaseUrl.trim()) }.getOrNull()
        val apiHost = apiUri?.host.orEmpty().trim()
        val apiScheme = apiUri?.scheme.orEmpty().lowercase(Locale.US)
        val apiPort = apiUri?.port ?: -1

        val discoveredHost = status?.tunnelHost?.trim().orEmpty()
        val discoveredPort = status?.tunnelPort?.takeIf { it in 1..65535 } ?: QrProxyConfig.DEFAULT_TUNNEL_PORT

        val manualAddr = config.tunnelServerAddr.trim()
        val serverAddr = when {
            manualAddr.isNotEmpty() -> {
                if (manualAddr.contains(':')) manualAddr else "$manualAddr:$discoveredPort"
            }
            discoveredHost.isNotEmpty() -> "$discoveredHost:$discoveredPort"
            apiHost.isNotEmpty() -> "$apiHost:$discoveredPort"
            else -> "proxy.net.qianyingkj.com:${QrProxyConfig.DEFAULT_TUNNEL_PORT}"
        }

        val serverHostOnly = extractHostFromAddr(serverAddr)
        val wsPath = status?.v2WsPath?.trim()?.takeIf { it.startsWith("/") } ?: QrProxyConfig.DEFAULT_WS_PATH
        val resolvedWsUrl = config.wsUrl.trim().ifBlank {
            if (apiHost.isNotEmpty()) {
                val wsScheme = if (apiScheme == "http") "ws" else "wss"
                val portPart = if (apiPort > 0 && !((wsScheme == "wss" && apiPort == 443) || (wsScheme == "ws" && apiPort == 80))) {
                    ":$apiPort"
                } else ""
                "$wsScheme://$apiHost$portPart$wsPath"
            } else ""
        }

        val fingerprint = config.certFingerprint.trim().ifBlank {
            status?.v2TlsFingerprint?.trim().orEmpty()
        }

        val tlsServerName = when {
            serverHostOnly.isNotEmpty() && !isIpLiteral(serverHostOnly) -> serverHostOnly
            apiHost.isNotEmpty() && !isIpLiteral(apiHost) -> apiHost
            else -> ""
        }

        val displayHost = discoveredHost.ifBlank { serverHostOnly.ifBlank { apiHost } }
        return ResolvedTunnelEndpoint(
            serverAddr = serverAddr,
            wsUrl = resolvedWsUrl,
            tlsServerName = tlsServerName,
            certFingerprint = fingerprint,
            publicDisplayHost = displayHost
        )
    }

    /**
     * Generates a strictly escaped `[client]` TOML file consumed by `libqrproxy.so run --config <path>`.
     */
    fun buildClientToml(
        config: QrProxyConfig,
        endpoint: ResolvedTunnelEndpoint
    ): String {
        val sb = StringBuilder()
        sb.appendLine("[client]")
        sb.appendLine("server_addr = ${tomlQuote(endpoint.serverAddr)}")
        sb.appendLine("license_key = ${tomlQuote(config.licenseKey.trim())}")
        sb.appendLine("license_secret = ${tomlQuote(config.licenseSecret.trim())}")
        sb.appendLine("client_id = ${tomlQuote(config.clientId.trim().ifBlank { "adb-bridge" })}")
        sb.appendLine("protocol = \"v2\"")
        val transport = config.transport.trim().lowercase(Locale.US).let {
            if (it in setOf("auto", "quic", "tls", "ws")) it else "auto"
        }
        sb.appendLine("transport = ${tomlQuote(transport)}")
        if (endpoint.wsUrl.isNotBlank()) {
            sb.appendLine("ws_url = ${tomlQuote(endpoint.wsUrl)}")
        }
        if (endpoint.tlsServerName.isNotBlank()) {
            sb.appendLine("tls_server_name = ${tomlQuote(endpoint.tlsServerName)}")
        }
        if (endpoint.certFingerprint.isNotBlank()) {
            sb.appendLine("server_cert_fingerprint = ${tomlQuote(endpoint.certFingerprint)}")
        }
        return sb.toString()
    }

    /**
     * Parses a single stdout/stderr line from `proxy-client-cli` into updated runtime state.
     */
    fun parseTunnelLogLine(rawLine: String, current: QrProxyTunnelRuntime): QrProxyTunnelRuntime {
        val line = sanitizeLogLine(rawLine).trim()
        if (line.isEmpty()) return current
        val nextLogs = (current.recentLogs + line).takeLast(40)

        return when {
            line.contains("客户端已在线") -> {
                val transportMatch = Regex("""transport=([A-Za-z0-9_-]+)""").find(line)?.groupValues?.getOrNull(1)
                    ?: current.transport.ifBlank { "v2" }
                current.copy(
                    running = true,
                    connected = true,
                    reconnecting = false,
                    transport = transportMatch.lowercase(Locale.US),
                    lastError = "",
                    recentLogs = nextLogs
                )
            }
            line.contains("连接失败") -> {
                val detail = line
                    .substringAfter("连接失败：", line)
                    .substringBefore("，")
                    .trim()
                current.copy(
                    running = true,
                    connected = false,
                    reconnecting = true,
                    lastError = detail.ifBlank { line },
                    recentLogs = nextLogs
                )
            }
            line.contains("连接已断开") -> {
                current.copy(
                    running = true,
                    connected = false,
                    reconnecting = true,
                    lastError = "隧道连接中断，正在自动重连",
                    recentLogs = nextLogs
                )
            }
            line.contains("客户端已停止") -> {
                current.copy(
                    running = false,
                    connected = false,
                    reconnecting = false,
                    recentLogs = nextLogs
                )
            }
            else -> current.copy(recentLogs = nextLogs)
        }
    }

    internal fun sanitizeLogLine(line: String): String =
        line.replace(Regex("""(license_secret\s*=\s*)([^\s,，"]+)""", RegexOption.IGNORE_CASE), "$1[REDACTED]")

    private fun deriveShareKeys(nonce: ByteArray, passphrase: String?): Pair<ByteArray, ByteArray> {
        val master = if (passphrase != null) {
            val secretBytes = passphrase.toByteArray(Charsets.UTF_8)
            val initInput = ByteArray(DEFAULT_DOMAIN_SEED.size + nonce.size)
            System.arraycopy(DEFAULT_DOMAIN_SEED, 0, initInput, 0, DEFAULT_DOMAIN_SEED.size)
            System.arraycopy(nonce, 0, initInput, DEFAULT_DOMAIN_SEED.size, nonce.size)
            var acc = hmacSha256(secretBytes, initInput)
            val roundInput = ByteArray(32 + nonce.size + 4)
            for (round in 0 until PASSPHRASE_KDF_ROUNDS) {
                System.arraycopy(acc, 0, roundInput, 0, 32)
                System.arraycopy(nonce, 0, roundInput, 32, nonce.size)
                val base = 32 + nonce.size
                roundInput[base] = (round ushr 24).toByte()
                roundInput[base + 1] = (round ushr 16).toByte()
                roundInput[base + 2] = (round ushr 8).toByte()
                roundInput[base + 3] = round.toByte()
                acc = hmacSha256(secretBytes, roundInput)
            }
            acc
        } else {
            val md = MessageDigest.getInstance("SHA-256")
            md.update(DEFAULT_DOMAIN_SEED)
            md.update(nonce)
            md.digest()
        }
        val encKey = hmacSha256(master, ENC_KEY_LABEL)
        val macKey = hmacSha256(master, MAC_KEY_LABEL)
        return encKey to macKey
    }

    private fun xorKeystream(encKey: ByteArray, nonce: ByteArray, buf: ByteArray) {
        var offset = 0
        var blockIdx = 0
        val md = MessageDigest.getInstance("SHA-256")
        val idxBytes = ByteArray(4)
        while (offset < buf.size) {
            idxBytes[0] = (blockIdx ushr 24).toByte()
            idxBytes[1] = (blockIdx ushr 16).toByte()
            idxBytes[2] = (blockIdx ushr 8).toByte()
            idxBytes[3] = blockIdx.toByte()
            md.reset()
            md.update(encKey)
            md.update(nonce)
            md.update(idxBytes)
            val keystream = md.digest()
            val len = minOf(32, buf.size - offset)
            for (i in 0 until len) {
                buf[offset + i] = (buf[offset + i].toInt() xor keystream[i].toInt()).toByte()
            }
            offset += len
            blockIdx++
        }
    }

    private fun computeShareTag(
        macKey: ByteArray,
        version: Byte,
        flags: Byte,
        nonce: ByteArray,
        ciphertext: ByteArray
    ): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(macKey, "HmacSHA256"))
        mac.update(byteArrayOf(version, flags))
        mac.update(nonce)
        mac.update(ciphertext)
        return mac.doFinal().copyOfRange(0, TAG_LEN)
    }

    private fun extractHostFromAddr(addr: String): String {
        val trimmed = addr.trim()
        if (trimmed.startsWith("[")) {
            return trimmed.substringAfter("[").substringBefore("]")
        }
        return if (trimmed.contains(":")) trimmed.substringBeforeLast(":") else trimmed
    }

    private fun isIpLiteral(host: String): Boolean {
        if (host.contains(':')) return true // IPv6
        val parts = host.split('.')
        return parts.size == 4 && parts.all { p -> p.toIntOrNull()?.let { it in 0..255 } == true }
    }

    private fun tomlQuote(value: String): String {
        val escaped = buildString(value.length + 2) {
            append('"')
            for (ch in value) {
                when (ch) {
                    '\\' -> append("\\\\")
                    '"' -> append("\\\"")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
            append('"')
        }
        return escaped
    }

    fun sha256(bytes: ByteArray): ByteArray =
        MessageDigest.getInstance("SHA-256").digest(bytes)

    fun sha256Hex(bytes: ByteArray): String = toHexLower(sha256(bytes))

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    private fun toHexLower(bytes: ByteArray): String {
        val out = CharArray(bytes.size * 2)
        for (i in bytes.indices) {
            val v = bytes[i].toInt() and 0xFF
            out[i * 2] = HEX_CHARS[v ushr 4]
            out[i * 2 + 1] = HEX_CHARS[v and 0x0F]
        }
        return String(out)
    }

    private fun base64UrlEncodeNoPad(input: ByteArray): String {
        val sb = StringBuilder((input.size * 4 + 2) / 3)
        var i = 0
        while (i < input.size) {
            val b0 = input[i].toInt() and 0xFF
            val hasB1 = i + 1 < input.size
            val hasB2 = i + 2 < input.size
            val b1 = if (hasB1) input[i + 1].toInt() and 0xFF else 0
            val b2 = if (hasB2) input[i + 2].toInt() and 0xFF else 0
            val triple = (b0 shl 16) or (b1 shl 8) or b2
            sb.append(B64URL_CHARS[(triple ushr 18) and 0x3F])
            sb.append(B64URL_CHARS[(triple ushr 12) and 0x3F])
            if (hasB1) sb.append(B64URL_CHARS[(triple ushr 6) and 0x3F])
            if (hasB2) sb.append(B64URL_CHARS[triple and 0x3F])
            i += 3
        }
        return sb.toString()
    }

    private fun base64UrlDecode(input: String): ByteArray {
        val clean = input.trim().trimEnd('=')
        require(clean.isNotEmpty()) { "编码内容为空" }
        val vals = IntArray(clean.length)
        for (i in clean.indices) {
            vals[i] = when (val c = clean[i]) {
                in 'A'..'Z' -> c - 'A'
                in 'a'..'z' -> c - 'a' + 26
                in '0'..'9' -> c - '0' + 52
                '-', '+' -> 62
                '_', '/' -> 63
                else -> throw IllegalArgumentException("非法 Base64URL 字符: $c")
            }
        }
        require(vals.size % 4 != 1) { "Base64URL 长度非法" }
        val out = ByteArray((vals.size * 3) / 4)
        var outIdx = 0
        var i = 0
        while (i < vals.size) {
            val c0 = vals[i]
            val c1 = vals[i + 1]
            out[outIdx++] = ((c0 shl 2) or (c1 ushr 4)).toByte()
            if (i + 2 < vals.size) {
                val c2 = vals[i + 2]
                out[outIdx++] = (((c1 and 0x0F) shl 4) or (c2 ushr 2)).toByte()
                if (i + 3 < vals.size) {
                    val c3 = vals[i + 3]
                    out[outIdx++] = (((c2 and 0x03) shl 6) or c3).toByte()
                }
            }
            i += 4
        }
        return out
    }
}
