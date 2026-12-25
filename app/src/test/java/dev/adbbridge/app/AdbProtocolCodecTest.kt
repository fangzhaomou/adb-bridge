package dev.adbbridge.app

import dev.adbbridge.app.data.adb.AdbByteChannel
import dev.adbbridge.app.data.adb.AdbProtocolCodec
import dev.adbbridge.app.data.adb.AdbProtocolException
import dev.adbbridge.app.data.adb.AdbSocketClient
import dev.adbbridge.app.data.model.PerfStats
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

class AdbProtocolCodecTest {

    private fun openMockChannel(serverLogic: (InputStream, OutputStream) -> Unit): AdbByteChannel {
        val clientToServerIn = PipedInputStream(64 * 1024)
        val clientToServerOut = PipedOutputStream(clientToServerIn)
        val serverToClientIn = PipedInputStream(64 * 1024)
        val serverToClientOut = PipedOutputStream(serverToClientIn)
        thread(start = true) {
            try {
                serverLogic(clientToServerIn, serverToClientOut)
            } finally {
                runCatching { serverToClientOut.close() }
                runCatching { clientToServerIn.close() }
            }
        }
        return object : AdbByteChannel {
            override val input: InputStream = serverToClientIn
            override val output: OutputStream = clientToServerOut
            override fun close() {
                runCatching { clientToServerOut.close() }
                runCatching { serverToClientIn.close() }
            }
        }
    }

    @Test
    fun encodeFrameUses4HexUtf8ByteLength() {
        val ascii = AdbProtocolCodec.encodeFrame("host:version")
        assertEquals("000chost:version", String(ascii, Charsets.UTF_8))

        val utf8 = AdbProtocolCodec.encodeFrame("中文")
        assertEquals("0006中文", String(utf8, Charsets.UTF_8))
    }

    @Test
    fun readStatusHandlesOkayAndFail() {
        AdbProtocolCodec.readStatusOrThrow(ByteArrayInputStream("OKAY".toByteArray()))

        val failStream = ByteArrayInputStream("FAIL000edevice offline".toByteArray())
        val ex = assertThrows(AdbProtocolException::class.java) {
            AdbProtocolCodec.readStatusOrThrow(failStream)
        }
        assertEquals("device offline", ex.message)
    }

    @Test
    fun readLengthPrefixedStringHandlesEmptyAndData() {
        assertEquals("", AdbProtocolCodec.readLengthPrefixedString(ByteArrayInputStream("0000".toByteArray())))
        assertEquals(
            "0029",
            AdbProtocolCodec.readLengthPrefixedString(ByteArrayInputStream("00040029".toByteArray()))
        )
    }

    @Test
    fun parseShellV2StreamSeparatesStdoutStderrAndExitCode() {
        val baos = ByteArrayOutputStream()
        fun writePacket(id: Int, payload: ByteArray) {
            baos.write(id)
            baos.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(payload.size).array())
            baos.write(payload)
        }
        writePacket(1, "hello ".toByteArray())
        writePacket(2, "warn\n".toByteArray())
        writePacket(1, "world\n".toByteArray())
        writePacket(3, byteArrayOf(42))

        val result = AdbProtocolCodec.parseShellV2Stream(ByteArrayInputStream(baos.toByteArray()))
        assertEquals("hello world\n", result.stdout)
        assertEquals("warn\n", result.stderr)
        assertEquals(42, result.exitCode)
        assertEquals("socket-v2", result.transportPath)
    }

    @Test
    fun perfStatsFormatsMicrosAndMillis() {
        assertEquals("< 1 ms", PerfStats(lastLatencyMicros = 0).lastLatencyDisplay)
        assertEquals("420 µs", PerfStats(lastLatencyMicros = 420).lastLatencyDisplay)
        assertEquals("2.35 ms", PerfStats(lastLatencyMicros = 2350).lastLatencyDisplay)
        assertEquals("18 ms", PerfStats(lastLatencyMicros = 18_400).lastLatencyDisplay)
    }

    @Test
    fun socketClientHostQueryShellV2AndBinaryExec() {
        var step = 0
        val client = AdbSocketClient(channelFactory = {
            when (step++) {
                0 -> openMockChannel { inp, out ->
                    assertEquals("host:devices-l", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    out.write(AdbProtocolCodec.encodeFrame("9c463c3 device model:2405CRPFDC\n"))
                    out.flush()
                }
                1 -> openMockChannel { inp, out ->
                    assertEquals("host:transport:9c463c3", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    assertEquals("shell,v2,raw:echo hi", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    val body = "hi\n".toByteArray()
                    out.write(1)
                    out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(body.size).array())
                    out.write(body)
                    out.write(3)
                    out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(1).array())
                    out.write(byteArrayOf(0))
                    out.flush()
                }
                else -> openMockChannel { inp, out ->
                    assertEquals("host:transport:9c463c3", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    assertEquals("exec:screencap -p", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    out.write(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A))
                    out.flush()
                }
            }
        })

        val devicesRaw = client.hostQuery("host:devices-l")
        assertTrue(devicesRaw.contains("9c463c3"))

        val shellRes = client.deviceShell("9c463c3", "echo hi")
        assertEquals(0, shellRes.exitCode)
        assertEquals("hi\n", shellRes.stdout)
        assertEquals("socket-v2", shellRes.transportPath)

        val png = client.deviceExecBinary("9c463c3", "screencap -p")
        assertArrayEquals(byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A), png)
    }

    @Test
    fun socketClientFallsBackToLegacyShellWhenV2Rejected() {
        var attempt = 0
        val client = AdbSocketClient(channelFactory = {
            if (attempt++ == 0) {
                openMockChannel { inp, out ->
                    assertEquals("host:transport:legacy1", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    assertEquals("shell,v2,raw:id", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("FAIL".toByteArray())
                    out.write(AdbProtocolCodec.encodeFrame("unknown command"))
                    out.flush()
                }
            } else {
                openMockChannel { inp, out ->
                    assertEquals("host:transport:legacy1", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    assertEquals("shell:id", AdbProtocolCodec.readLengthPrefixedString(inp))
                    out.write("OKAY".toByteArray())
                    out.write("uid=2000(shell)\n".toByteArray())
                    out.flush()
                }
            }
        })

        val res = client.deviceShell("legacy1", "id")
        assertEquals(0, res.exitCode)
        assertEquals("uid=2000(shell)\n", res.stdout)
        assertEquals("socket-legacy", res.transportPath)
    }
}
