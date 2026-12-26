package dev.adbbridge.app

import android.app.usage.UsageStatsManager
import dev.adbbridge.app.data.model.GatewayRuntimeStatus
import dev.adbbridge.app.data.model.KeepAliveConfig
import dev.adbbridge.app.data.model.KeepAliveStatus
import dev.adbbridge.app.data.model.LocalWirelessAdbStatus
import dev.adbbridge.app.data.model.QrProxyTunnelRuntime
import dev.adbbridge.app.gateway.FloatingIndicatorLevel
import dev.adbbridge.app.gateway.FloatingStatusOverlay
import dev.adbbridge.app.gateway.KeepAliveManager
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeepAliveLogicTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun keepAliveConfigDefaultsAndSerializationRoundTrip() {
        val defaults = KeepAliveConfig()
        assertTrue(defaults.holdWakeAndWifiLock)
        assertTrue(defaults.autoRecoverOnKill)
        assertFalse(defaults.autoStartOnBoot)
        assertFalse(defaults.autoEnableLocal5555OnBoot)

        val custom = KeepAliveConfig(
            holdWakeAndWifiLock = true,
            autoRecoverOnKill = true,
            autoStartOnBoot = true,
            autoEnableLocal5555OnBoot = true
        )
        val encoded = json.encodeToString(custom)
        val decoded = json.decodeFromString<KeepAliveConfig>(encoded)
        assertEquals(custom, decoded)
    }

    @Test
    fun standbyBucketLabelsMapAccurately() {
        assertEquals("活跃", KeepAliveManager.formatStandbyBucketLabel(UsageStatsManager.STANDBY_BUCKET_ACTIVE))
        assertEquals("工作集", KeepAliveManager.formatStandbyBucketLabel(UsageStatsManager.STANDBY_BUCKET_WORKING_SET))
        assertEquals("常用", KeepAliveManager.formatStandbyBucketLabel(UsageStatsManager.STANDBY_BUCKET_FREQUENT))
        assertEquals("极少", KeepAliveManager.formatStandbyBucketLabel(UsageStatsManager.STANDBY_BUCKET_RARE))
        assertEquals("受限", KeepAliveManager.formatStandbyBucketLabel(45))
        assertEquals("标准", KeepAliveManager.formatStandbyBucketLabel(-1))
    }

    @Test
    fun locksActiveReflectsEitherWakeOrWifiLock() {
        assertFalse(KeepAliveStatus().locksActive)
        assertTrue(KeepAliveStatus(wakeLockHeld = true).locksActive)
        assertTrue(KeepAliveStatus(wifiLockHeld = true).locksActive)
        assertTrue(KeepAliveStatus(wakeLockHeld = true, wifiLockHeld = true).locksActive)
    }

    @Test
    fun floatingOverlayModelRespectsPermissionActiveFilterAndLabels() {
        val enabledOnlyActive = KeepAliveConfig(floatingWindowEnabled = true, floatingOnlyWhenActive = true)
        val enabledAlways = KeepAliveConfig(floatingWindowEnabled = true, floatingOnlyWhenActive = false)
        val idleHttp = GatewayRuntimeStatus(running = false)
        val idleTunnel = QrProxyTunnelRuntime(running = false)
        val idle5555 = LocalWirelessAdbStatus(enabled = false)

        // No permission -> never show
        assertFalse(
            FloatingStatusOverlay.computeDisplayModel(enabledAlways, false, idleHttp, idleTunnel, idle5555).shouldShow
        )

        // Only-when-active + all idle -> hidden; always-on -> shown as idle
        assertFalse(
            FloatingStatusOverlay.computeDisplayModel(enabledOnlyActive, true, idleHttp, idleTunnel, idle5555).shouldShow
        )
        val standby = FloatingStatusOverlay.computeDisplayModel(enabledAlways, true, idleHttp, idleTunnel, idle5555)
        assertTrue(standby.shouldShow)
        assertEquals(FloatingIndicatorLevel.IDLE, standby.level)
        assertEquals("ADB 待机", standby.pillText)

        // Tunnel online (QUIC) + local 5555 listening -> green ONLINE pill
        val quicTunnel = QrProxyTunnelRuntime(running = true, connected = true, transport = "quic")
        val localOn = LocalWirelessAdbStatus(supported = true, enabled = true, listening = true, port = 5555, address = "192.168.8.102:5555")
        val onlineModel = FloatingStatusOverlay.computeDisplayModel(enabledOnlyActive, true, idleHttp, quicTunnel, localOn)
        assertTrue(onlineModel.shouldShow)
        assertTrue(onlineModel.anyActive)
        assertEquals(FloatingIndicatorLevel.ONLINE, onlineModel.level)
        assertEquals("穿透·QUIC·5555", onlineModel.pillText)

        // Both HTTP gateway and QUIC tunnel active
        val httpOn = GatewayRuntimeStatus(running = true, port = 18686, lanIp = "192.168.8.102")
        val bothModel = FloatingStatusOverlay.computeDisplayModel(enabledOnlyActive, true, httpOn, quicTunnel, idle5555)
        assertEquals("网关+穿透·QUIC", bothModel.pillText)
        assertEquals("192.168.8.102:18686", bothModel.httpSummary)
    }
}
