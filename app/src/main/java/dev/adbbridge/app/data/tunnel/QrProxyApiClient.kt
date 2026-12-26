package dev.adbbridge.app.data.tunnel

import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyIssuedP2pToken
import dev.adbbridge.app.data.model.QrProxyMapping
import dev.adbbridge.app.data.model.QrProxyServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

@Serializable
internal data class QrMappingCreateBody(
    val licenseId: String = "",
    val mappingType: String,
    val protocol: String,
    val serverPort: Int? = null,
    val domainId: String? = null,
    val subdomain: String? = null,
    val clientHost: String,
    val clientPort: Int,
    val enabled: Boolean = true,
    val p2pEnabled: Boolean = false,
    val accessMode: String = "PUBLIC",
    val description: String? = null
)

@Serializable
internal data class QrMappingEnabledBody(
    val enabled: Boolean
)

@Serializable
internal data class QrIssueP2pTokenBody(
    val ttlSeconds: Long = 7L * 24L * 3600L,
    val revokeExisting: Boolean = false
)

@Serializable
internal data class QrMappingResponseDto(
    val id: String,
    val mappingType: String = "PORT",
    val protocol: String = "TCP",
    val serverPort: Int? = null,
    val domainId: String? = null,
    val subdomain: String? = null,
    val fullDomain: String? = null,
    val accessUrl: String? = null,
    val clientHost: String = "127.0.0.1",
    val clientPort: Int = 5555,
    val enabled: Boolean = true,
    val p2pEnabled: Boolean = false,
    val accessMode: String = "PUBLIC",
    val description: String? = null
) {
    fun toMapping(active: Boolean = enabled): QrProxyMapping = QrProxyMapping(
        mappingId = id,
        mappingType = mappingType,
        protocol = protocol,
        serverPort = serverPort,
        domainId = domainId,
        subdomain = subdomain,
        domain = fullDomain,
        accessUrl = accessUrl,
        clientHost = clientHost,
        clientPort = clientPort,
        enabled = enabled,
        active = active,
        p2pEnabled = p2pEnabled,
        accessMode = accessMode,
        description = description
    )
}

@Serializable
internal data class QrIssuedP2pTokenDto(
    val mappingId: String,
    val accessToken: String,
    val expiresAtMs: Long
)

/**
 * Zero-dependency HMAC-SHA256 signed REST client for qr-proxy client management endpoints (`/client`).
 */
class QrProxyApiClient {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }

    suspend fun fetchStatus(config: QrProxyConfig): Result<QrProxyServerStatus> =
        signedRequest(config, "GET", "/client/status", null).mapCatching { dataEl ->
            json.decodeFromJsonElement(QrProxyServerStatus.serializer(), dataEl)
        }

    suspend fun createMapping(
        config: QrProxyConfig,
        mappingType: String,
        protocol: String,
        clientHost: String,
        clientPort: Int,
        accessMode: String,
        subdomain: String? = null,
        description: String? = null
    ): Result<QrProxyMapping> {
        val cleanMode = accessMode.trim().uppercase().let {
            if (it in setOf("PUBLIC", "PUBLIC_AND_P2P", "P2P_ONLY")) it else "PUBLIC"
        }
        val body = QrMappingCreateBody(
            licenseId = "",
            mappingType = mappingType.uppercase(),
            protocol = protocol.uppercase(),
            serverPort = null,
            domainId = null,
            subdomain = subdomain?.trim()?.ifBlank { null },
            clientHost = clientHost.trim().ifBlank { "127.0.0.1" },
            clientPort = clientPort,
            enabled = true,
            p2pEnabled = cleanMode != "PUBLIC",
            accessMode = cleanMode,
            description = description?.trim()?.ifBlank { null }
        )
        val rawBody = json.encodeToString(body).toByteArray(Charsets.UTF_8)
        return signedRequest(config, "POST", "/client/mappings", rawBody).mapCatching { dataEl ->
            json.decodeFromJsonElement(QrMappingResponseDto.serializer(), dataEl).toMapping(active = true)
        }
    }

    suspend fun setMappingEnabled(
        config: QrProxyConfig,
        mappingId: String,
        enabled: Boolean
    ): Result<QrProxyMapping> {
        val rawBody = json.encodeToString(QrMappingEnabledBody(enabled = enabled)).toByteArray(Charsets.UTF_8)
        return signedRequest(config, "PUT", "/client/mappings/${mappingId.trim()}/enabled", rawBody).mapCatching { dataEl ->
            json.decodeFromJsonElement(QrMappingResponseDto.serializer(), dataEl).toMapping(active = enabled)
        }
    }

    suspend fun deleteMapping(
        config: QrProxyConfig,
        mappingId: String
    ): Result<Unit> =
        signedRequest(config, "DELETE", "/client/mappings/${mappingId.trim()}", null).map { Unit }

    suspend fun issueP2pToken(
        config: QrProxyConfig,
        mapping: QrProxyMapping,
        resolvedServerAddr: String,
        ttlSeconds: Long = 7L * 24L * 3600L,
        revokeExisting: Boolean = false
    ): Result<QrProxyIssuedP2pToken> {
        val rawBody = json.encodeToString(
            QrIssueP2pTokenBody(ttlSeconds = ttlSeconds, revokeExisting = revokeExisting)
        ).toByteArray(Charsets.UTF_8)
        return signedRequest(config, "POST", "/client/mappings/${mapping.mappingId}/p2p-token", rawBody).mapCatching { dataEl ->
            val dto = json.decodeFromJsonElement(QrIssuedP2pTokenDto.serializer(), dataEl)
            val shareUri = QrProxyCrypto.encodeP2pShareUri(
                name = mapping.displayTitle,
                mappingId = dto.mappingId,
                accessToken = dto.accessToken,
                suggestedPort = mapping.clientPort,
                apiBaseUrl = config.apiBaseUrl,
                serverAddr = resolvedServerAddr,
                expiresAtMs = dto.expiresAtMs
            )
            QrProxyIssuedP2pToken(
                mappingId = dto.mappingId,
                accessToken = dto.accessToken,
                expiresAtMs = dto.expiresAtMs,
                shareUri = shareUri
            )
        }
    }

    private suspend fun signedRequest(
        config: QrProxyConfig,
        method: String,
        pathAndQuery: String,
        bodyBytes: ByteArray?
    ): Result<JsonElement> = withContext(Dispatchers.IO) {
        runCatching {
            val baseUrl = config.apiBaseUrl.trim().trimEnd('/')
            val licenseKey = config.licenseKey.trim()
            val licenseSecret = config.licenseSecret.trim()
            if (baseUrl.isEmpty()) throw IOException("请先填写 qr-proxy 服务端地址")
            if (licenseKey.isEmpty() || licenseSecret.isEmpty()) {
                throw IOException("请先配置 License Key 与 License Secret")
            }

            val payload = bodyBytes ?: ByteArray(0)
            val normalizedKey = QrProxyCrypto.normalizeLicenseKey(licenseKey)
            val nonce = QrProxyCrypto.generateNonceHex()
            val signature = QrProxyCrypto.signHttpRequest(
                licenseKey = licenseKey,
                licenseSecret = licenseSecret,
                method = method,
                pathAndQuery = pathAndQuery,
                nonce = nonce,
                bodyBytes = payload
            )

            val conn = (URL("$baseUrl$pathAndQuery").openConnection() as HttpURLConnection).apply {
                requestMethod = method
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                instanceFollowRedirects = true
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "AdbBridge-Android")
                setRequestProperty("X-QP-Auth-Type", "LICENSE")
                setRequestProperty("X-QP-Key", normalizedKey)
                setRequestProperty("X-QP-Nonce", nonce)
                setRequestProperty("X-QP-Signature", signature)
                if (bodyBytes != null) {
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    setFixedLengthStreamingMode(payload.size)
                }
            }

            try {
                if (bodyBytes != null) {
                    conn.outputStream.use { it.write(payload) }
                }
                val status = conn.responseCode
                val rawText = (if (status in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()

                val root = runCatching { json.parseToJsonElement(rawText) as? JsonObject }.getOrNull()
                val codeText = (root?.get("code") as? JsonPrimitive)?.contentOrNull
                val msgText = (root?.get("msg") as? JsonPrimitive)?.contentOrNull.orEmpty()

                if (status !in 200..299) {
                    val detail = msgText.ifBlank { rawText.take(140).ifBlank { "HTTP $status" } }
                    throw IOException(detail)
                }
                if (codeText != null && codeText != "0") {
                    throw IOException(msgText.ifBlank { "服务端错误码 $codeText" })
                }
                root?.get("data") ?: throw IOException("服务端响应缺少 data 字段")
            } finally {
                conn.disconnect()
            }
        }
    }

    companion object {
        private const val CONNECT_TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 12_000
    }
}
