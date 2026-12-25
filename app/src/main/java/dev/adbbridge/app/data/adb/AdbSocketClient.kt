package dev.adbbridge.app.data.adb

import dev.adbbridge.app.data.model.ShellExecResult
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale

/**
 * Pure-Kotlin ADB Server wire protocol codec & direct TCP socket client (127.0.0.1:5038).
 * Eliminates CLI process-fork overhead (50-200ms -> <1ms per host query, zero temp disk I/O for screencap).
 */
object AdbProtocolCodec {

    private const val SHELL_V2_STDOUT = 1
    private const val SHELL_V2_STDERR = 2
    private const val SHELL_V2_EXIT = 3

    fun encodeFrame(payload: String): ByteArray {
        val body = payload.toByteArray(Charsets.UTF_8)
        val header = String.format(Locale.US, "%04x", body.size).toByteArray(Charsets.US_ASCII)
        return header + body
    }

    fun readExact(input: InputStream, len: Int): ByteArray {
        val buf = ByteArray(len)
        var offset = 0
        while (offset < len) {
            val read = input.read(buf, offset, len - offset)
            if (read == -1) throw EOFException("ADB stream closed early ($offset/$len bytes)")
            offset += read
        }
        return buf
    }

    fun readStatusOrThrow(input: InputStream) {
        val status = String(readExact(input, 4), Charsets.US_ASCII)
        when (status) {
            "OKAY" -> return
            "FAIL" -> {
                val msg = readLengthPrefixedString(input)
                throw AdbProtocolException(msg.ifBlank { "ADB server returned FAIL" })
            }
            else -> throw AdbProtocolException("Unexpected ADB status: $status")
        }
    }

    fun readLengthPrefixedString(input: InputStream): String {
        val lenHex = String(readExact(input, 4), Charsets.US_ASCII)
        val len = lenHex.toIntOrNull(16) ?: throw AdbProtocolException("Invalid ADB length header: $lenHex")
        if (len == 0) return ""
        return String(readExact(input, len), Charsets.UTF_8)
    }

    fun readExactInto(input: InputStream, dest: ByteArray, len: Int) {
        var offset = 0
        while (offset < len) {
            val read = input.read(dest, offset, len - offset)
            if (read == -1) throw EOFException("ADB stream closed early ($offset/$len bytes)")
            offset += read
        }
    }

    fun parseShellV2Stream(input: InputStream): ShellExecResult {
        val stdout = ByteArrayOutputStream(2048)
        val stderr = ByteArrayOutputStream(256)
        var exitCode = 0
        val headerBuf = ByteArray(5)
        val scratch = ByteArray(8192)

        while (true) {
            val first = input.read()
            if (first == -1) break
            headerBuf[0] = first.toByte()
            var hOff = 1
            while (hOff < 5) {
                val r = input.read(headerBuf, hOff, 5 - hOff)
                if (r == -1) throw EOFException("ADB shell_v2 header EOF")
                hOff += r
            }

            val packetId = headerBuf[0].toInt() and 0xFF
            val len = (headerBuf[1].toInt() and 0xFF) or
                ((headerBuf[2].toInt() and 0xFF) shl 8) or
                ((headerBuf[3].toInt() and 0xFF) shl 16) or
                ((headerBuf[4].toInt() and 0xFF) shl 24)
            if (len < 0 || len > 32 * 1024 * 1024) {
                throw AdbProtocolException("Invalid shell_v2 packet size: $len")
            }
            if (len == 0) continue

            if (packetId == SHELL_V2_EXIT) {
                val exitByte = input.read()
                if (exitByte >= 0) exitCode = exitByte and 0xFF
                var skipRem = len - 1
                while (skipRem > 0) {
                    val n = input.read(scratch, 0, minOf(scratch.size, skipRem))
                    if (n < 0) break
                    skipRem -= n
                }
            } else {
                val targetOut = when (packetId) {
                    SHELL_V2_STDOUT -> stdout
                    SHELL_V2_STDERR -> stderr
                    else -> null
                }
                var rem = len
                while (rem > 0) {
                    val toRead = minOf(scratch.size, rem)
                    val n = input.read(scratch, 0, toRead)
                    if (n < 0) throw EOFException("ADB shell_v2 payload EOF")
                    targetOut?.write(scratch, 0, n)
                    rem -= n
                }
            }
        }
        return ShellExecResult(
            exitCode = exitCode,
            stdout = stdout.toString(Charsets.UTF_8.name()),
            stderr = stderr.toString(Charsets.UTF_8.name()),
            transportPath = "socket-v2"
        )
    }
}

class AdbProtocolException(message: String) : IOException(message)

interface AdbByteChannel : Closeable {
    val input: InputStream
    val output: OutputStream
    fun setReadTimeout(timeoutMs: Int) {}
}

private class TcpAdbByteChannel(private val socket: Socket) : AdbByteChannel {
    override val input: InputStream = socket.getInputStream()
    override val output: OutputStream = socket.getOutputStream()
    override fun setReadTimeout(timeoutMs: Int) {
        socket.soTimeout = timeoutMs
    }
    override fun close() = socket.close()
}

class AdbSocketClient(
    private val host: String = "127.0.0.1",
    private val port: Int = AdbEngine.ADB_SERVER_PORT,
    private val channelFactory: ((Int) -> AdbByteChannel)? = null
) {
    private fun openChannel(timeoutMs: Int): AdbByteChannel {
        channelFactory?.let { return it(timeoutMs) }
        val connectTimeout = if (timeoutMs <= 0) 1500 else minOf(timeoutMs, 1500)
        val socket = Socket(Proxy.NO_PROXY)
        socket.connect(InetSocketAddress(host, port), connectTimeout)
        socket.tcpNoDelay = true
        socket.soTimeout = timeoutMs
        return TcpAdbByteChannel(socket)
    }

    fun isServerReachable(): Boolean {
        return runCatching {
            openChannel(600).use { ch ->
                ch.output.write(AdbProtocolCodec.encodeFrame("host:version"))
                ch.output.flush()
                val input = BufferedInputStream(ch.input)
                AdbProtocolCodec.readStatusOrThrow(input)
                AdbProtocolCodec.readLengthPrefixedString(input)
                true
            }
        }.getOrDefault(false)
    }

    fun hostQuery(service: String, timeoutMs: Int = 6000): String {
        openChannel(timeoutMs).use { ch ->
            val out = ch.output
            val input = BufferedInputStream(ch.input)
            out.write(AdbProtocolCodec.encodeFrame(service))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)
            return AdbProtocolCodec.readLengthPrefixedString(input)
        }
    }

    fun hostAction(service: String, timeoutMs: Int = 8000): String {
        openChannel(timeoutMs).use { ch ->
            val out = ch.output
            val input = BufferedInputStream(ch.input)
            out.write(AdbProtocolCodec.encodeFrame(service))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)
            return runCatching { AdbProtocolCodec.readLengthPrefixedString(input) }.getOrDefault("OK")
        }
    }

    fun deviceShell(serial: String, command: String, timeoutMs: Int = 15_000): ShellExecResult {
        val startMs = System.currentTimeMillis()
        // Try shell,v2 first for clean stdout/stderr/exitCode separation
        try {
            openChannel(timeoutMs).use { ch ->
                val out = ch.output
                val input = BufferedInputStream(ch.input, 16 * 1024)
                out.write(AdbProtocolCodec.encodeFrame("host:transport:$serial"))
                out.flush()
                AdbProtocolCodec.readStatusOrThrow(input)

                out.write(AdbProtocolCodec.encodeFrame("shell,v2,raw:$command"))
                out.flush()
                AdbProtocolCodec.readStatusOrThrow(input)

                return AdbProtocolCodec.parseShellV2Stream(input).copy(
                    durationMs = System.currentTimeMillis() - startMs
                )
            }
        } catch (_: AdbProtocolException) {
            // Fallback to legacy shell: protocol for older adbd targets
        }

        openChannel(timeoutMs).use { ch ->
            val out = ch.output
            val input = BufferedInputStream(ch.input, 16 * 1024)
            out.write(AdbProtocolCodec.encodeFrame("host:transport:$serial"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            out.write(AdbProtocolCodec.encodeFrame("shell:$command"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            val output = input.readBytes().toString(Charsets.UTF_8)
            return ShellExecResult(
                exitCode = 0,
                stdout = output,
                stderr = "",
                durationMs = System.currentTimeMillis() - startMs,
                transportPath = "socket-legacy"
            )
        }
    }

    fun deviceServiceText(serial: String, service: String, timeoutMs: Int = 12_000): String {
        openChannel(timeoutMs).use { ch ->
            val out = ch.output
            val input = BufferedInputStream(ch.input)
            out.write(AdbProtocolCodec.encodeFrame("host:transport:$serial"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            out.write(AdbProtocolCodec.encodeFrame(service))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            return input.readBytes().toString(Charsets.UTF_8)
        }
    }

    fun deviceExecBinary(serial: String, command: String, timeoutMs: Int = 20_000): ByteArray {
        openChannel(timeoutMs).use { ch ->
            val out = ch.output
            val input = DataInputStream(BufferedInputStream(ch.input, 64 * 1024))
            out.write(AdbProtocolCodec.encodeFrame("host:transport:$serial"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            out.write(AdbProtocolCodec.encodeFrame("exec:$command"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            val baos = ByteArrayOutputStream(256 * 1024)
            val chunk = ByteArray(32 * 1024)
            while (true) {
                val n = input.read(chunk)
                if (n <= 0) break
                baos.write(chunk, 0, n)
            }
            return baos.toByteArray()
        }
    }

    fun openDeviceService(serial: String, service: String, timeoutMs: Int = 0): AdbByteChannel {
        val ch = openChannel(timeoutMs)
        try {
            val out = ch.output
            val input = ch.input
            out.write(AdbProtocolCodec.encodeFrame("host:transport:$serial"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)

            out.write(AdbProtocolCodec.encodeFrame(service))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)
            return ch
        } catch (ex: Exception) {
            runCatching { ch.close() }
            throw ex
        }
    }

    /**
     * Blocking event-driven listener for `host:track-devices-l`.
     * Pushes instantaneously whenever USB OTG or Wi-Fi devices attach/detach/change state.
     */
    fun trackDevicesLoop(isActive: () -> Boolean, onDevicesRaw: (String) -> Unit) {
        openChannel(0).use { ch ->
            val out = ch.output
            val input = BufferedInputStream(ch.input)
            out.write(AdbProtocolCodec.encodeFrame("host:track-devices-l"))
            out.flush()
            AdbProtocolCodec.readStatusOrThrow(input)
            while (isActive()) {
                val payload = AdbProtocolCodec.readLengthPrefixedString(input)
                onDevicesRaw(payload)
            }
        }
    }
}
