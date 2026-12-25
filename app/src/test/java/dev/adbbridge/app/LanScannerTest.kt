package dev.adbbridge.app.data.adb

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.ServerSocket

class LanScannerTest {

    @Test
    fun scanSubnet_discoversOpenLoopbackListenerWithoutThreadExplosion() = runBlocking {
        ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).use { listener ->
            val openPort = listener.localPort
            val threadsBefore = Thread.activeCount()
            val skipAllExceptFirstThree = (4..254).map { "127.0.0.$it" }.toSet()

            var peakThreads = threadsBefore
            val candidates = LanScanner.scanSubnet(
                subnetPrefix = "127.0.0",
                port = openPort,
                skipIps = skipAllExceptFirstThree,
                preConnected = emptyList(),
                onProgress = {
                    val cur = Thread.activeCount()
                    if (cur > peakThreads) peakThreads = cur
                }
            )

            assertTrue("Should detect 127.0.0.1:$openPort", candidates.any { it.ip == "127.0.0.1" && it.port == openPort })
            assertTrue("NIO Selector must not spawn massive thread pool (delta=${peakThreads - threadsBefore})", peakThreads - threadsBefore <= 8)
        }
    }

    @Test
    fun scanSubnet_cancelsCleanlyWithoutThrowingUnexpectedError() = runBlocking {
        var cancelled = false
        val job = launch {
            try {
                LanScanner.scanSubnet(
                    subnetPrefix = "192.0.2", // TEST-NET-1 non-routable
                    port = 5555,
                    skipIps = emptySet(),
                    preConnected = emptyList(),
                    onProgress = {}
                )
            } catch (_: CancellationException) {
                cancelled = true
            }
        }
        kotlinx.coroutines.delay(40)
        job.cancel()
        job.join()
        assertEquals(true, cancelled)
    }
}
