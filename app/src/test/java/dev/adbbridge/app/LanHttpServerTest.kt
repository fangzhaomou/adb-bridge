package dev.adbbridge.app.gateway

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.Proxy
import java.net.Socket
import java.net.URL
import java.util.concurrent.atomic.AtomicInteger

class LanHttpServerTest {

    @Test
    fun parseHttpRequest_decodesPathQueryHeadersAndContentLengthBody() {
        val body = """{"cmd":"echo hi"}"""
        val raw = buildString {
            append("POST /api/v1/devices/192.168.8.233%3A5555/shell?lines=50&filter=hello+world HTTP/1.1\r\n")
            append("Host: 127.0.0.1:18686\r\n")
            append("Authorization: Bearer secret-123\r\n")
            append("Content-Length: ${body.toByteArray().size}\r\n")
            append("\r\n")
            append(body)
        }
        val req = parseHttpRequest(BufferedInputStream(ByteArrayInputStream(raw.toByteArray())), "192.168.8.10")
        assertNotNull(req)
        assertEquals("POST", req!!.method)
        assertEquals("/api/v1/devices/192.168.8.233:5555/shell", req.path)
        assertEquals("50", req.queryParams["lines"])
        assertEquals("hello world", req.queryParams["filter"])
        assertEquals("Bearer secret-123", req.header("authorization"))
        assertEquals(body, String(req.readBodyBytes(), Charsets.UTF_8))
    }

    @Test
    fun parseHttpRequest_streamsChunkedTransferEncodingAccurately() {
        val raw = buildString {
            append("POST /api/v1/upload HTTP/1.1\r\n")
            append("Transfer-Encoding: chunked\r\n")
            append("\r\n")
            append("5\r\nHello\r\n")
            append("7\r\n, World\r\n")
            append("0\r\n\r\n")
        }
        val req = parseHttpRequest(BufferedInputStream(ByteArrayInputStream(raw.toByteArray())), "127.0.0.1")
        assertNotNull(req)
        assertTrue(req!!.isChunked)
        val out = ByteArrayOutputStream()
        val copied = req.copyBodyTo(out)
        assertEquals(12L, copied)
        assertEquals("Hello, World", out.toString("UTF-8"))
    }

    @Test
    fun parseHttpRequest_returnsNullOnEmptyOrMalformedInput() {
        assertNull(parseHttpRequest(BufferedInputStream(ByteArrayInputStream(ByteArray(0))), "127.0.0.1"))
        assertNull(parseHttpRequest(BufferedInputStream(ByteArrayInputStream("BADLINE\r\n\r\n".toByteArray())), "127.0.0.1"))
    }

    @Test
    fun liveServer_handles50ConcurrentRequestsAndMalformedPacketsWithoutLeaks() = runBlocking {
        val handled = AtomicInteger(0)
        val server = LanHttpServer { req ->
            val n = handled.incrementAndGet()
            when {
                req.path == "/api/v1/health" -> LanHttpResponse.json(200, """{"ok":true,"n":$n}""")
                req.path == "/api/v1/echo" -> {
                    val data = req.readBodyBytes()
                    LanHttpResponse.bytes(200, "application/octet-stream", data)
                }
                else -> LanHttpResponse.json(404, """{"ok":false}""")
            }
        }
        server.start(port = 0, host = "127.0.0.1")
        assertTrue(server.isRunning)
        val port = server.boundPort
        assertTrue(port > 0)

        try {
            // 1. Stress test: 50 concurrent GET + POST requests
            val results = (1..50).map { i ->
                async(Dispatchers.IO) {
                    if (i % 2 == 0) {
                        val conn = URL("http://127.0.0.1:$port/api/v1/health").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                        conn.connectTimeout = 3000
                        conn.readTimeout = 3000
                        val code = conn.responseCode
                        val text = conn.inputStream.bufferedReader().readText()
                        conn.disconnect()
                        code == 200 && text.contains(""""ok":true""")
                    } else {
                        val payload = "stress-payload-$i".toByteArray()
                        val conn = URL("http://127.0.0.1:$port/api/v1/echo").openConnection(Proxy.NO_PROXY) as HttpURLConnection
                        conn.requestMethod = "POST"
                        conn.doOutput = true
                        conn.connectTimeout = 3000
                        conn.readTimeout = 3000
                        conn.outputStream.use { it.write(payload) }
                        val code = conn.responseCode
                        val resp = conn.inputStream.readBytes()
                        conn.disconnect()
                        code == 200 && resp.contentEquals(payload)
                    }
                }
            }.awaitAll()
            assertTrue("All 50 concurrent requests must succeed", results.all { it })
            assertEquals(50, handled.get())

            // 2. Malformed raw TCP packet returns HTTP 400 and never crashes server
            Socket("127.0.0.1", port).use { sock ->
                sock.soTimeout = 3000
                sock.getOutputStream().write("GARBAGE\r\n\r\n".toByteArray())
                sock.getOutputStream().flush()
                val firstLine = sock.getInputStream().bufferedReader().readLine().orEmpty()
                assertTrue("Expected 400 response, got: $firstLine", firstLine.contains("400"))
            }

            // 3. Server remains healthy after malformed packet
            val postConn = URL("http://127.0.0.1:$port/api/v1/health").openConnection(Proxy.NO_PROXY) as HttpURLConnection
            assertEquals(200, postConn.responseCode)
            postConn.disconnect()
        } finally {
            server.stop()
        }
        assertFalse(server.isRunning)
    }
}
