package dev.adbbridge.app

import android.app.usage.UsageStatsManager
import dev.adbbridge.app.data.model.KeepAliveConfig
import dev.adbbridge.app.data.model.KeepAliveStatus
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
}
