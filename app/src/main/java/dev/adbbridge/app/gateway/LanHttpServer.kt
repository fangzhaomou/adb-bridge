package dev.adbbridge.app.gateway

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URLDecoder
import java.util.Locale

data class LanHttpRequest(
    val method: String,
    val path: String,
    val queryParams: Map<String, String>,
    val headers: Map<String, String>,
    val remoteHost: String,
    val contentLength: Long,
    val isChunked: Boolean,
    private val bodyStream: InputStream
) {
    fun header(name: String): String = headers[name.lowercase(Locale.US)].orEmpty()

    fun readBodyBytes(maxBytes: Int = 2 * 1024 * 1024): ByteArray {
        val out = ByteArrayOutputStream()
        copyBodyTo(out, maxBytes.toLong())
        return out.toByteArray()
    }

    fun copyBodyTo(output: java.io.OutputStream, maxBytes: Long = 256L * 1024L * 1024L): Long {
        if (isChunked) {
            return readChunkedBody(bodyStream, output, maxBytes)
        }
        if (contentLength <= 0L) return 0L
        val limit = minOf(contentLength, maxBytes)
        val buf = ByteArray(16 * 1024)
        var remaining = limit
        var copied = 0L
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = bodyStream.read(buf, 0, toRead)
            if (n < 0) break
            output.write(buf, 0, n)
            remaining -= n
            copied += n
        }
        return copied
    }
}

data class LanHttpResponse(
    val statusCode: Int,
    val statusText: String,
    val contentType: String,
    val body: ByteArray
) {
    companion object {
        fun json(statusCode: Int, jsonBody: String): LanHttpResponse = LanHttpResponse(
            statusCode = statusCode,
            statusText = reasonPhrase(statusCode),
            contentType = "application/json; charset=utf-8",
            body = jsonBody.toByteArray(Charsets.UTF_8)
        )

        fun bytes(statusCode: Int, contentType: String, data: ByteArray): LanHttpResponse = LanHttpResponse(
            statusCode = statusCode,
            statusText = reasonPhrase(statusCode),
            contentType = contentType,
            body = data
        )

        private fun reasonPhrase(code: Int): String = when (code) {
            200 -> "OK"
            400 -> "Bad Request"
            401 -> "Unauthorized"
            403 -> "Forbidden"
            404 -> "Not Found"
            405 -> "Method Not Allowed"
            413 -> "Payload Too Large"
            500 -> "Internal Server Error"
            else -> "Status $code"
        }
    }
}

/**
 * Zero-dependency pure-Kotlin HTTP/1.1 server for local LAN AI Gateway.
 * Replaces 4 Ktor server libraries (~1,777 DEX classes) with a ~200-line bounded-concurrency server.
 */
class LanHttpServer(
    private val handler: suspend (LanHttpRequest) -> LanHttpResponse
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val workerDispatcher = Dispatchers.IO.limitedParallelism(8)

    @Volatile private var serverSocket: ServerSocket? = null
    @Volatile private var scope: CoroutineScope? = null
    @Volatile private var acceptJob: Job? = null

    val isRunning: Boolean
        get() = serverSocket?.let { !it.isClosed } == true

    val boundPort: Int
        get() = serverSocket?.localPort ?: -1

    @Synchronized
    fun start(port: Int, host: String = "0.0.0.0") {
        stop()
        val bindAddr = InetAddress.getByName(host)
        val ss = ServerSocket().apply {
            reuseAddress = true
            bind(java.net.InetSocketAddress(bindAddr, port), 128)
            soTimeout = 1000
        }
        val srvScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        serverSocket = ss
        scope = srvScope
        acceptJob = srvScope.launch(Dispatchers.IO) {
            while (isActive && !ss.isClosed) {
                val client = try {
                    ss.accept()
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: IOException) {
                    break
                }
                srvScope.launch(workerDispatcher) {
                    handleClient(client)
                }
            }
        }
    }

    @Synchronized
    fun stop() {
        acceptJob?.cancel()
        acceptJob = null
        runCatching { serverSocket?.close() }
        serverSocket = null
        runCatching { scope?.cancel() }
        scope = null
    }

    private suspend fun handleClient(socket: Socket) {
        socket.use { sock ->
            runCatching {
                sock.soTimeout = 30_000
                sock.tcpNoDelay = true
                val input = BufferedInputStream(sock.getInputStream(), 16 * 1024)
                val output = BufferedOutputStream(sock.getOutputStream(), 16 * 1024)
                val remoteHost = sock.inetAddress?.hostAddress.orEmpty()

                val request = parseHttpRequest(input, remoteHost)
                val response = if (request == null) {
                    LanHttpResponse.json(400, """{"ok":false,"error":"Malformed HTTP request"}""")
                } else {
                    try {
                        handler(request)
                    } catch (ex: Exception) {
                        val safeMsg = (ex.message ?: "Internal error").replace("\\", "\\\\").replace("\"", "\\\"")
                        LanHttpResponse.json(500, """{"ok":false,"error":"$safeMsg"}""")
                    }
                }
                writeHttpResponse(output, response)
            }
        }
    }
}

internal fun parseHttpRequest(input: BufferedInputStream, remoteHost: String): LanHttpRequest? {
    val requestLine = readAsciiLine(input, maxLen = 8192) ?: return null
    if (requestLine.isBlank()) return null
    val parts = requestLine.split(' ')
    if (parts.size < 2) return null
    val method = parts[0].uppercase(Locale.US)
    val rawTarget = parts[1]

    val qIdx = rawTarget.indexOf('?')
    val rawPath = if (qIdx >= 0) rawTarget.substring(0, qIdx) else rawTarget
    val rawQuery = if (qIdx >= 0) rawTarget.substring(qIdx + 1) else ""
    val path = decodeUrlPart(rawPath).ifBlank { "/" }
    val queryParams = parseQueryString(rawQuery)

    val headers = LinkedHashMap<String, String>()
    var headerCount = 0
    while (headerCount < 64) {
        val line = readAsciiLine(input, maxLen = 8192) ?: break
        if (line.isEmpty()) break
        val colon = line.indexOf(':')
        if (colon > 0) {
            val key = line.substring(0, colon).trim().lowercase(Locale.US)
            val value = line.substring(colon + 1).trim()
            headers[key] = value
        }
        headerCount++
    }

    val contentLength = headers["content-length"]?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
    val isChunked = headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true
    return LanHttpRequest(
        method = method,
        path = path,
        queryParams = queryParams,
        headers = headers,
        remoteHost = remoteHost,
        contentLength = contentLength,
        isChunked = isChunked,
        bodyStream = input
    )
}

private fun writeHttpResponse(output: BufferedOutputStream, response: LanHttpResponse) {
    val head = buildString(192) {
        append("HTTP/1.1 ").append(response.statusCode).append(' ').append(response.statusText).append("\r\n")
        append("Content-Type: ").append(response.contentType).append("\r\n")
        append("Content-Length: ").append(response.body.size).append("\r\n")
        append("Connection: close\r\n")
        append("\r\n")
    }
    output.write(head.toByteArray(Charsets.US_ASCII))
    if (response.body.isNotEmpty()) {
        output.write(response.body)
    }
    output.flush()
}

private fun readAsciiLine(input: InputStream, maxLen: Int): String? {
    val sb = StringBuilder(64)
    while (sb.length < maxLen) {
        val b = input.read()
        if (b < 0) return if (sb.isEmpty()) null else sb.toString()
        if (b == '\n'.code) {
            if (sb.isNotEmpty() && sb[sb.length - 1] == '\r') {
                sb.setLength(sb.length - 1)
            }
            return sb.toString()
        }
        sb.append(b.toChar())
    }
    return sb.toString()
}

private fun readChunkedBody(input: InputStream, output: java.io.OutputStream, maxBytes: Long): Long {
    var total = 0L
    val buf = ByteArray(16 * 1024)
    while (true) {
        val sizeLine = readAsciiLine(input, maxLen = 128)?.substringBefore(';')?.trim() ?: break
        val chunkSize = sizeLine.toLongOrNull(16) ?: throw IOException("Invalid chunk size: $sizeLine")
        if (chunkSize == 0L) {
            // Consume trailing CRLF / trailer lines
            while (true) {
                val trailer = readAsciiLine(input, maxLen = 256) ?: break
                if (trailer.isEmpty()) break
            }
            break
        }
        var remaining = chunkSize
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = input.read(buf, 0, toRead)
            if (n < 0) throw EOFException("Chunked stream EOF")
            if (total + n > maxBytes) throw IOException("Payload exceeds limit")
            output.write(buf, 0, n)
            remaining -= n
            total += n
        }
        readAsciiLine(input, maxLen = 8) // trailing CRLF after chunk
    }
    return total
}

internal fun parseQueryString(rawQuery: String): Map<String, String> {
    if (rawQuery.isBlank()) return emptyMap()
    val out = LinkedHashMap<String, String>()
    rawQuery.split('&').forEach { pair ->
        if (pair.isEmpty()) return@forEach
        val eq = pair.indexOf('=')
        if (eq >= 0) {
            val k = decodeUrlPart(pair.substring(0, eq))
            val v = decodeUrlPart(pair.substring(eq + 1))
            if (k.isNotEmpty()) out[k] = v
        } else {
            val k = decodeUrlPart(pair)
            if (k.isNotEmpty()) out[k] = ""
        }
    }
    return out
}

internal fun decodeUrlPart(raw: String): String =
    runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
