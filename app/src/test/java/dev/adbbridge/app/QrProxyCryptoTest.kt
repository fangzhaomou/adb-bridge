package dev.adbbridge.app

import dev.adbbridge.app.data.model.QrProxyConfig
import dev.adbbridge.app.data.model.QrProxyMapping
import dev.adbbridge.app.data.model.QrProxyServerStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.data.tunnel.QrProxyCrypto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class QrProxyCryptoTest {

    @Test
    fun licenseKeyNormalizationAndSigningAreDeterministic() {
        val keyA = QrProxyCrypto.deriveLicenseSignKeyBytes("  LIC_Demo_01 ", "secret-123")
        val keyB = QrProxyCrypto.deriveLicenseSignKeyBytes("lic_demo_01", "secret-123")
        assertEquals(32, keyA.size)
        assertTrue(keyA.contentEquals(keyB))

        // SHA-256 of empty body matches standard empty digest
        assertEquals(
            "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855",
            QrProxyCrypto.sha256Hex(ByteArray(0))
        )

        val sig1 = QrProxyCrypto.signHttpRequest(
            licenseKey = "LIC_Demo_01",
            licenseSecret = "secret-123",
            method = "get",
            pathAndQuery = "/client/status",
            nonce = "0123456789abcdef",
            bodyBytes = ByteArray(0)
        )
        val sig2 = QrProxyCrypto.signHttpRequest(
            licenseKey = "lic_demo_01",
            licenseSecret = "secret-123",
            method = "GET",
            pathAndQuery = "/client/status",
            nonce = "0123456789abcdef",
            bodyBytes = ByteArray(0)
        )
        assertEquals(64, sig1.length)
        assertEquals(sig1, sig2)
        // Cross-language golden vector verified against qr-proxy Rust implementation
        assertEquals("af608d23c4b8586829aab2231d411072b4982cd582f5f079608f524e77d46213", sig1)

        val sigDiffBody = QrProxyCrypto.signHttpRequest(
            licenseKey = "lic_demo_01",
            licenseSecret = "secret-123",
            method = "POST",
            pathAndQuery = "/client/mappings",
            nonce = "0123456789abcdef",
            bodyBytes = """{"clientPort":5555}""".toByteArray(Charsets.UTF_8)
        )
        assertNotEquals(sig1, sigDiffBody)
    }

    @Test
    fun p2pShareUriSealsHidesPlaintextAndDetectsTampering() {
        val uri = QrProxyCrypto.encodeP2pShareUri(
            name = "客厅开发板 ADB",
            mappingId = "map-adb-01",
            accessToken = "p2pt_secret_token_xyz",
            suggestedPort = 5555,
            apiBaseUrl = "https://proxy.net.qianyingkj.com",
            serverAddr = "proxy.net.qianyingkj.com:7071",
            expiresAtMs = 1_900_000_000_000L
        )
        assertTrue(uri.startsWith("qrp2p://v1/"))
        assertFalse(uri.contains("p2pt_secret_token_xyz"))
        assertFalse(uri.contains("map-adb-01"))

        val decodedJson = QrProxyCrypto.decodeP2pSharePayloadJson(uri)
        val obj = Json.parseToJsonElement(decodedJson).jsonObject
        assertEquals("客厅开发板 ADB", obj["name"]?.jsonPrimitive?.content)
        assertEquals("map-adb-01", obj["mappingId"]?.jsonPrimitive?.content)
        assertEquals("p2pt_secret_token_xyz", obj["accessToken"]?.jsonPrimitive?.content)
        assertEquals("5555", obj["suggestedPort"]?.jsonPrimitive?.content)
        assertEquals("true", obj["preferP2p"]?.jsonPrimitive?.content)

        // Tamper last char -> HMAC tag verification must fail
        val last = uri.last()
        val tampered = uri.dropLast(1) + if (last == 'A') 'B' else 'A'
        try {
            QrProxyCrypto.decodeP2pSharePayloadJson(tampered)
            fail("Expected tampered P2P share URI to fail tag verification")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun p2pShareUriWithPassphraseEnforcesPassphrase() {
        val uri = QrProxyCrypto.encodeP2pShareUri(
            name = "私有 ADB",
            mappingId = "map-priv",
            accessToken = "p2pt_12345",
            suggestedPort = 5555,
            apiBaseUrl = "https://proxy.net.qianyingkj.com",
            serverAddr = "proxy.net.qianyingkj.com:7071",
            expiresAtMs = 1_900_000_000_000L,
            passphrase = "Team#2026"
        )
        val decoded = QrProxyCrypto.decodeP2pSharePayloadJson(uri, passphrase = "Team#2026")
        assertTrue(decoded.contains("map-priv"))

        try {
            QrProxyCrypto.decodeP2pSharePayloadJson(uri, passphrase = "WrongPass")
            fail("Expected wrong passphrase to fail")
        } catch (_: IllegalArgumentException) {
            // expected
        }
    }

    @Test
    fun resolvesTunnelEndpointsAndBuildsEscapedToml() {
        val cfg = QrProxyConfig(
            apiBaseUrl = "https://proxy.net.qianyingkj.com",
            licenseKey = "lic-demo",
            licenseSecret = "sec\"with\\slash",
            clientId = "adb-bridge-01",
            transport = "auto"
        )
        val status = QrProxyServerStatus(
            licenseId = "id1",
            licenseKey = "lic-demo",
            tunnelHost = "120.27.162.163",
            tunnelPort = 7071,
            v2TlsFingerprint = "sha256:abcd",
            v2WsPath = "/_tunnel"
        )
        val ep = QrProxyCrypto.resolveEffectiveTunnelEndpoint(cfg, status)
        assertEquals("120.27.162.163:7071", ep.serverAddr)
        assertEquals("wss://proxy.net.qianyingkj.com/_tunnel", ep.wsUrl)
        assertEquals("proxy.net.qianyingkj.com", ep.tlsServerName)
        assertEquals("sha256:abcd", ep.certFingerprint)

        val toml = QrProxyCrypto.buildClientToml(cfg, ep)
        assertTrue(toml.contains("[client]"))
        assertTrue(toml.contains("""server_addr = "120.27.162.163:7071""""))
        assertTrue(toml.contains("""license_secret = "sec\"with\\slash""""))
        assertTrue(toml.contains("""protocol = "v2""""))
        assertTrue(toml.contains("""transport = "auto""""))
        assertTrue(toml.contains("""ws_url = "wss://proxy.net.qianyingkj.com/_tunnel""""))
        assertTrue(toml.contains("""server_cert_fingerprint = "sha256:abcd""""))
    }

    @Test
    fun parsesTunnelLogLifecycleLinesAndRedactsSecrets() {
        var rt = QrProxyTunnelRuntime(running = true)
        rt = QrProxyCrypto.parseTunnelLogLine(
            "v2 客户端已在线：client_id=adb-bridge-01，server_addr=proxy.net.qianyingkj.com:7071，transport=quic",
            rt
        )
        assertTrue(rt.running)
        assertTrue(rt.connected)
        assertFalse(rt.reconnecting)
        assertEquals("quic", rt.transport)

        rt = QrProxyCrypto.parseTunnelLogLine("服务端 v2 连接已断开，5秒后尝试重新连接...", rt)
        assertTrue(rt.running)
        assertFalse(rt.connected)
        assertTrue(rt.reconnecting)

        rt = QrProxyCrypto.parseTunnelLogLine("v2 客户端连接失败：鉴权拒绝，10秒后尝试重新连接...", rt)
        assertTrue(rt.reconnecting)
        assertEquals("鉴权拒绝", rt.lastError)

        val redacted = QrProxyCrypto.sanitizeLogLine("debug license_secret=my_raw_secret foo=bar")
        assertFalse(redacted.contains("my_raw_secret"))
        assertTrue(redacted.contains("[REDACTED]"))
    }

    @Test
    fun mappingFormatsConnectCommandsForAdbServerDeviceAndHttp() {
        val adbDev = QrProxyMapping(
            mappingId = "m1",
            mappingType = "PORT",
            protocol = "TCP",
            serverPort = 30012,
            clientHost = "192.168.8.233",
            clientPort = 5555,
            accessMode = "PUBLIC_AND_P2P"
        )
        assertEquals("ADB 连接命令" to "adb connect 120.27.162.163:30012", adbDev.buildConnectCommand("120.27.162.163"))

        val adbServer = adbDev.copy(mappingId = "m2", clientHost = "127.0.0.1", clientPort = 5038, serverPort = 30015)
        assertEquals(
            "ADB Server 远控命令" to "ADB_SERVER_SOCKET=tcp:120.27.162.163:30015 adb devices",
            adbServer.buildConnectCommand("120.27.162.163")
        )

        val p2pOnly = adbDev.copy(mappingId = "m3", accessMode = "P2P_ONLY", p2pEnabled = true)
        assertEquals(null, p2pOnly.buildConnectCommand("120.27.162.163"))
        assertTrue(p2pOnly.allowsP2p)

        val httpGw = QrProxyMapping(
            mappingId = "m4",
            mappingType = "DOMAIN",
            protocol = "HTTP",
            domain = "adb.net.qianyingkj.com",
            accessUrl = "https://adb.net.qianyingkj.com",
            clientHost = "127.0.0.1",
            clientPort = 18686,
            accessMode = "PUBLIC"
        )
        assertEquals("网关公网地址" to "https://adb.net.qianyingkj.com", httpGw.buildConnectCommand("120.27.162.163"))
    }

    @Test
    fun p2pShareUriMatchesRustReferenceVectorByteForByte() {
        val fixedNonce = ByteArray(12) { it.toByte() }
        val encoded = QrProxyCrypto.encodeP2pShareUri(
            name = "ADB-Test",
            mappingId = "map-01",
            accessToken = "p2pt_abc",
            suggestedPort = 5555,
            apiBaseUrl = null,
            serverAddr = null,
            expiresAtMs = null,
            passphrase = null,
            explicitNonce = fixedNonce
        )
        assertEquals(
            "qrp2p://v1/AQAAAQIDBAUGBwgJCgudhLeNm7V93t0D2YkTMjWFC1NMsmpLUR2pnd3QvqBQWWBuN3OLsfbN5PWHg1VNlsxxRV1M_CsQFlJBBxTUb8i4iA16IyWp17Y-1kjFaBjvNlQVq1B9i15kyLzQ9uDedmq-_0x9LZbPsgu1VfjTgAZN22XcesM7tA",
            encoded
        )
        val decoded = QrProxyCrypto.decodeP2pSharePayloadJson(encoded)
        assertTrue(decoded.contains("\"mappingId\":\"map-01\""))
    }
}
