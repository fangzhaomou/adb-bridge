package dev.adbbridge.app

import dev.adbbridge.app.data.model.MdnsServiceInfo
import dev.adbbridge.app.data.model.RemoteFileEntry
import dev.adbbridge.app.data.parser.AdbParsers
import dev.adbbridge.app.ui.theme.BridgeWidthClass
import dev.adbbridge.app.ui.theme.computeBridgeLayout
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbParsersTest {

    @Test
    fun parseDevicesListHandlesUsbAndWifi() {
        val raw = """
            List of devices attached
            9c463c3                device usb:1-1 product:dizi model:2405CRPFDC device:dizi transport_id:7
            192.168.8.105:5555     device product:fuxi model:2211133C device:fuxi transport_id:8
            192.168.8.200:5555     offline transport_id:9
            ABC12345               unauthorized usb:1-2 transport_id:10
            192.168.8.102:39567    device product:phone model:PhoneX device:px transport_id:11
        """.trimIndent()

        val list = AdbParsers.parseDevicesList(raw)
        assertEquals(5, list.size)
        assertEquals("usb", list[0].transport)
        assertTrue(list[0].isOnline)
        assertEquals("2405CRPFDC", list[0].model)
        assertEquals("wifi", list[1].transport)
        assertEquals("192.168.8.105", list[1].wifiIp)
        assertFalse(list[1].isDynamicWirelessPort)
        assertEquals("offline", list[2].state)
        assertEquals("unauthorized", list[3].state)
        assertTrue(list[4].isDynamicWirelessPort)
    }

    @Test
    fun parseMdnsServicesExtractsAddressAndClassifiesTypes() {
        val raw = """
            List of discovered mdns services
            adb-GEHXC4W47H	_adb._tcp	192.168.8.233:5555
            adb-9c463c3-fjBpbf	_adb-tls-connect._tcp	192.168.8.102:39567
            studio-12345	_adb-tls-pairing._tcp	192.168.8.102:41234
        """.trimIndent()
        val services = AdbParsers.parseMdnsServices(raw)
        assertEquals(3, services.size)
        assertEquals("192.168.8.233:5555", services[0].address)
        assertEquals("TCP ADB", services[0].serviceLabel)
        assertTrue(services[1].isTlsConnect)
        assertFalse(services[1].isPairingService)
        assertTrue(services[2].isPairingService)
        assertEquals("配对服务", services[2].serviceLabel)
    }

    @Test
    fun normalizeWirelessAddressHandlesShortcutsAndChineseColon() {
        assertEquals("192.168.8.233:5555", AdbParsers.normalizeWirelessAddress("192.168.8.233"))
        assertEquals("192.168.8.233:5556", AdbParsers.normalizeWirelessAddress("192.168.8.233：5556"))
        assertEquals("192.168.8.233:5555", AdbParsers.normalizeWirelessAddress("adb connect 192.168.8.233:5555"))
        assertEquals("192.168.8.233:5555", AdbParsers.normalizeWirelessAddress("adb connect 192.168.8.233"))
        assertEquals("192.168.8.233:39567", AdbParsers.normalizeWirelessAddress("192.168.8.233 39567"))
        assertEquals("[fe80::1]:5555", AdbParsers.normalizeWirelessAddress("[fe80::1]:5555"))
        assertEquals("", AdbParsers.normalizeWirelessAddress("192.168.8.233:99999"))
        assertEquals("", AdbParsers.normalizeWirelessAddress("bad;rm -rf /"))
    }

    @Test
    fun parsePairCommandExtractsAddressAndCode() {
        assertEquals(
            "192.168.8.105:37123" to "482910",
            AdbParsers.parsePairCommand("adb pair 192.168.8.105:37123 482910")
        )
        assertEquals(
            "192.168.8.105:37123" to "482910",
            AdbParsers.parsePairCommand("192.168.8.105：37123 482910")
        )
        assertNull(AdbParsers.parsePairCommand("192.168.8.105:37123"))
        assertNull(AdbParsers.parsePairCommand("192.168.8.105:37123 abc"))
    }

    @Test
    fun subnetPrefixGuardsPrivateLanOnly() {
        assertEquals("192.168.8", AdbParsers.extractSubnetPrefix("192.168.8.98"))
        assertTrue(AdbParsers.isValidSubnetPrefix("192.168.8"))
        assertTrue(AdbParsers.isValidSubnetPrefix("10.0.1"))
        assertTrue(AdbParsers.isValidSubnetPrefix("172.16.5"))
        assertFalse(AdbParsers.isValidSubnetPrefix("8.8.8"))
        assertFalse(AdbParsers.isValidSubnetPrefix("172.32.1"))
        assertFalse(AdbParsers.isValidSubnetPrefix("192.168"))
    }

    @Test
    fun parseLocalAdbTcpPortValidatesRange() {
        assertEquals(5555, AdbParsers.parseLocalAdbTcpPort("5555\n"))
        assertNull(AdbParsers.parseLocalAdbTcpPort("-1"))
        assertNull(AdbParsers.parseLocalAdbTcpPort("0"))
        assertNull(AdbParsers.parseLocalAdbTcpPort(""))
    }

    @Test
    fun parseWifiIpSupportsIpAddrAndRoute() {
        val addrOut = """
            26: wlan0: <BROADCAST,MULTICAST,UP,LOWER_UP> mtu 1500
                inet 192.168.8.105/24 brd 192.168.8.255 scope global wlan0
        """.trimIndent()
        assertEquals("192.168.8.105", AdbParsers.parseWifiIp(addrOut))

        val routeOut = "192.168.8.0/24 dev wlan0 proto kernel scope link src 10.0.0.42"
        assertEquals("10.0.0.42", AdbParsers.parseWifiIp(routeOut))
    }

    @Test
    fun parseUiTreeXmlCalculatesCenterPoints() {
        val xml = """
            <hierarchy rotation="0">
              <node text="" content-desc="" resource-id="" class="android.widget.FrameLayout" clickable="false" enabled="true" bounds="[0,0][1080,2400]">
                <node text="确认 &amp; 继续" content-desc="" resource-id="com.demo:id/btn_ok" class="android.widget.Button" clickable="true" enabled="true" bounds="[100,200][500,300]" />
              </node>
            </hierarchy>
        """.trimIndent()
        val nodes = AdbParsers.parseUiTreeXml(xml)
        assertEquals(1, nodes.size)
        assertEquals("确认 & 继续", nodes[0].text)
        assertEquals(300, nodes[0].centerX)
        assertEquals(250, nodes[0].centerY)
        assertTrue(nodes[0].clickable)
    }

    @Test
    fun privateLanAddressGuardBlocksPublicIps() {
        assertTrue(AdbParsers.isPrivateLanAddress("127.0.0.1"))
        assertTrue(AdbParsers.isPrivateLanAddress("192.168.8.98"))
        assertTrue(AdbParsers.isPrivateLanAddress("10.20.30.40"))
        assertTrue(AdbParsers.isPrivateLanAddress("172.16.5.1"))
        assertTrue(AdbParsers.isPrivateLanAddress("::ffff:192.168.1.5"))
        assertTrue(AdbParsers.isPrivateLanAddress("::1"))
        assertFalse(AdbParsers.isPrivateLanAddress("8.8.8.8"))
        assertFalse(AdbParsers.isPrivateLanAddress("172.32.0.1"))
        assertFalse(AdbParsers.isPrivateLanAddress("1.1.1.1"))
    }

    @Test
    fun validatorsRejectUnsafeInputs() {
        assertTrue(AdbParsers.isValidSerial("192.168.8.105:5555"))
        assertFalse(AdbParsers.isValidSerial("abc; rm -rf /"))
        assertTrue(AdbParsers.isValidAddress("192.168.8.105:5555"))
        assertTrue(AdbParsers.isValidAddress("[fe80::1]:5555"))
        assertFalse(AdbParsers.isValidAddress("192.168.8.105:99999"))
        assertTrue(AdbParsers.isValidPairCode("482910"))
        assertFalse(AdbParsers.isValidPairCode("123;id"))
        assertTrue(AdbParsers.isValidKeyevent("KEYCODE_HOME"))
        assertFalse(AdbParsers.isValidKeyevent("3; reboot"))
        assertEquals("'hello'\\''world'", AdbParsers.shellQuote("hello'world"))
    }

    @Test
    fun responsiveLayoutCoversPhonePortraitLandscapeAndPad() {
        val phonePortrait = computeBridgeLayout(392.dp, 850.dp)
        assertEquals(BridgeWidthClass.COMPACT, phonePortrait.widthClass)
        assertFalse(phonePortrait.twoColumnHome)
        assertFalse(phonePortrait.twoColumnDetail)
        assertFalse(phonePortrait.twoColumnGateway)
        assertEquals(18.dp, phonePortrait.sectionGap)

        val phoneLandscape = computeBridgeLayout(820.dp, 392.dp)
        assertEquals(BridgeWidthClass.MEDIUM, phoneLandscape.widthClass)
        assertTrue(phoneLandscape.isCompactHeight)
        assertTrue(phoneLandscape.twoColumnHome)
        assertTrue(phoneLandscape.twoColumnDetail)
        assertTrue(phoneLandscape.twoColumnGateway)
        assertEquals(16.dp, phoneLandscape.columnGap)

        val padPortrait = computeBridgeLayout(768.dp, 1100.dp)
        assertEquals(BridgeWidthClass.MEDIUM, padPortrait.widthClass)
        assertTrue(padPortrait.twoColumnHome)
        assertTrue(padPortrait.twoColumnDetail)

        val padLandscape = computeBridgeLayout(1280.dp, 800.dp)
        assertEquals(BridgeWidthClass.EXPANDED, padLandscape.widthClass)
        assertTrue(padLandscape.twoColumnHome)
        assertTrue(padLandscape.twoColumnDetail)
        assertTrue(padLandscape.twoColumnGateway)
        assertEquals(20.dp, padLandscape.columnGap)
        assertEquals(20.dp, padLandscape.sectionGap)

        // Ensure MdnsServiceInfo defaults cleanly
        val svc = MdnsServiceInfo("demo", "_adb-tls-pairing._tcp", "192.168.8.10:40000")
        assertTrue(svc.isPairingService)
    }

    @Test
    fun parseInstalledAppsHandlesAndroid11Base64PathsAndSections() {
        val raw = """
            ===3===
            package:/data/app/~~t6FXoMnXAIUL_bsYYT_soA==/com.taobao.taobao-MbOUQXSXS7Uh7nHhAKECFQ==/base.apk=com.taobao.taobao
            package:/data/app/dev.adbbridge.app-1/base.apk=dev.adbbridge.app
            ===S===
            package:/system/priv-app/Settings/Settings.apk=com.android.settings
            package:/product/app/WebView/WebView.apk=com.google.android.webview
            package:/data/app/dev.adbbridge.app-1/base.apk=dev.adbbridge.app
            invalid-line-without-prefix
        """.trimIndent()

        val apps = AdbParsers.parseInstalledApps(raw)
        assertEquals(4, apps.size)
        // User apps sorted first alphabetically, then system apps
        assertEquals("com.taobao.taobao", apps[0].packageName)
        assertFalse(apps[0].isSystem)
        assertEquals(
            "/data/app/~~t6FXoMnXAIUL_bsYYT_soA==/com.taobao.taobao-MbOUQXSXS7Uh7nHhAKECFQ==/base.apk",
            apps[0].apkPath
        )
        assertEquals("dev.adbbridge.app", apps[1].packageName)
        assertFalse(apps[1].isSystem)
        assertEquals("com.android.settings", apps[2].packageName)
        assertTrue(apps[2].isSystem)
        assertEquals("com.google.android.webview", apps[3].packageName)
        assertTrue(apps[3].isSystem)
    }

    @Test
    fun parseLsLaOutputHandlesToyboxToolboxSymlinksAndSpaces() {
        val raw = """
            total 1498
            drwxr-xr-x  31 root     root        755 2009-01-01 08:00 .
            drwxr-xr-x  31 root     root        755 2009-01-01 08:00 ..
            drwxrws---  12 u0_a219  media_rw   3452 2026-12-22 22:39 Download
            drwxrwx--x root sdcard_rw 2024-01-01 12:00 OldToolboxDir
            lrw-r--r--   1 root     root         30 2009-01-01 08:00 sdcard -> /storage/self/primary
            -rw-rw----   1 u0_a219  media_rw 9067280 2026-12-24 15:30 adb bridge release (1).apk
            -rw-r--r--   1 root     root       1024 Dec 24 15:00 notes.log
            crw-rw-rw-   1 root     root      1,  3 2009-01-01 08:00 null
        """.trimIndent()

        val files = AdbParsers.parseLsLaOutput(raw, "/sdcard")
        assertEquals(6, files.size)
        // Directories first (alphabetical), then symlinks, then regular files
        assertEquals("Download", files[0].name)
        assertTrue(files[0].isDirectory)
        assertEquals("/sdcard/Download", files[0].fullPath)

        assertEquals("OldToolboxDir", files[1].name)
        assertTrue(files[1].isDirectory)

        assertEquals("sdcard", files[2].name)
        assertTrue(files[2].isSymlink)
        assertEquals("/storage/self/primary", files[2].symlinkTarget)

        assertEquals("adb bridge release (1).apk", files[3].name)
        assertFalse(files[3].isDirectory)
        assertTrue(files[3].isApk)
        assertEquals(9067280L, files[3].sizeBytes)
        assertEquals("8.6 MB", files[3].formattedSize)

        assertEquals("notes.log", files[4].name)
        assertTrue(files[4].isTextPreviewable)
        assertEquals("1.0 KB", files[4].formattedSize)

        assertEquals("null", files[5].name)
        assertEquals(0L, files[5].sizeBytes)
    }

    @Test
    fun remotePathHelpersAndSafetyGuardsWorkCorrectly() {
        assertEquals("/", AdbParsers.normalizeRemotePath(""))
        assertEquals("/", AdbParsers.normalizeRemotePath("///"))
        assertEquals("/sdcard/Download", AdbParsers.normalizeRemotePath("/sdcard//Download/"))
        assertEquals("/sdcard", AdbParsers.normalizeRemotePath("/sdcard/Download/.."))
        assertEquals("/sdcard", AdbParsers.parentRemotePath("/sdcard/Download"))
        assertEquals("/", AdbParsers.parentRemotePath("/sdcard"))
        assertEquals("/", AdbParsers.parentRemotePath("/"))
        assertEquals("/sdcard/test.apk", AdbParsers.joinRemotePath("/sdcard", "test.apk"))
        assertEquals("/tmp", AdbParsers.joinRemotePath("/", "tmp"))

        assertTrue(AdbParsers.isProtectedDeletePath("/"))
        assertTrue(AdbParsers.isProtectedDeletePath("/sdcard/"))
        assertTrue(AdbParsers.isProtectedDeletePath("/data/local/tmp"))
        assertFalse(AdbParsers.isProtectedDeletePath("/sdcard/Download/test_dir"))
        assertFalse(AdbParsers.isProtectedDeletePath("/data/local/tmp/demo.apk"))

        assertTrue(AdbParsers.isValidPackageName("dev.adbbridge.app"))
        assertTrue(AdbParsers.isValidPackageName("com.android.settings"))
        assertFalse(AdbParsers.isValidPackageName("bad;rm -rf /"))
        assertFalse(AdbParsers.isValidPackageName("singleword"))

        assertTrue(AdbParsers.isValidFileName("my folder 01"))
        assertFalse(AdbParsers.isValidFileName(".."))
        assertFalse(AdbParsers.isValidFileName("a/b"))
        assertEquals("512 B", RemoteFileEntry.formatFileSize(512L))
        assertEquals("1.50 GB", RemoteFileEntry.formatFileSize(1_610_612_736L))
    }

    @Test
    fun parseAppMetaListAndIconsDecodeBase64AndIgnoreNoise() {
        val rawList = """
            D/Binder: some runtime noise line
            APP	com.quark.browser	0	1210	MTAuMjMuNS4xMjEw	5aS45YWL	L2RhdGEvYXBwL2Jhc2UuYXBr
            APP	com.android.settings	1	36	MTY=	6K6+572u	L3N5c3RlbS9wcml2LWFwcC9TZXR0aW5ncy5hcGs=
            APP	bad_pkg	0	1	MQ==	YQ==	Lw==
        """.trimIndent()
        val apps = AdbParsers.parseAppMetaList(rawList)
        assertEquals(2, apps.size)
        assertEquals("com.quark.browser", apps[0].packageName)
        assertEquals("夸克", apps[0].appLabel)
        assertEquals("夸克", apps[0].displayTitle)
        assertEquals("10.23.5.1210", apps[0].versionName)
        assertEquals(1210L, apps[0].versionCode)
        assertEquals("v10.23.5.1210 (1210)", apps[0].versionSummary)
        assertEquals("/data/app/base.apk", apps[0].apkPath)
        assertFalse(apps[0].isSystem)

        assertEquals("com.android.settings", apps[1].packageName)
        assertEquals("设置", apps[1].appLabel)
        assertTrue(apps[1].isSystem)

        val payload = ByteArray(24) { it.toByte() }
        val encoded = java.util.Base64.getEncoder().encodeToString(payload)
        val rawIcons = """
            W/Icon: unrelated warning
            ICON	com.quark.browser	$encoded
            ICON	com.broken.app	not_valid_base64!!!
        """.trimIndent()
        val icons = AdbParsers.parseAppMetaIcons(rawIcons)
        assertEquals(1, icons.size)
        assertEquals(24, icons["com.quark.browser"]?.size)
    }
}
