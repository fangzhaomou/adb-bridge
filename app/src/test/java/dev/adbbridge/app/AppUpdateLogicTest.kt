package dev.adbbridge.app

import dev.adbbridge.app.data.update.AppUpdateLogic
import dev.adbbridge.app.data.update.AppUpdateManifest
import dev.adbbridge.app.data.update.AppUpdatePatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AppUpdateLogicTest {

    @Test
    fun parseManifest_parsesCompletePayloadAndIgnoresUnknownKeys() {
        val raw = """
            {
              "app": "adb-bridge",
              "versionCode": 16,
              "versionName": "0.9.1",
              "minSupportedVersionCode": 12,
              "forceUpdate": false,
              "publishedAt": "2026-12-25T12:00:00Z",
              "apkFilename": "adb-bridge-v0.9.1.apk",
              "downloadUrl": "https://adbbridge.update.573105.xyz/adb-bridge/adb-bridge-v0.9.1.apk",
              "sizeBytes": 5012345,
              "sha256": "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef",
              "releaseNotes": "1. 接入 CF 在线更新\n2. 修复问题",
              "futureField": "ignored"
            }
        """.trimIndent()

        val manifest = AppUpdateLogic.parseManifest(raw)
        assertEquals("adb-bridge", manifest.app)
        assertEquals(16, manifest.versionCode)
        assertEquals("0.9.1", manifest.versionName)
        assertEquals(12, manifest.minSupportedVersionCode)
        assertFalse(manifest.forceUpdate)
        assertEquals("adb-bridge-v0.9.1.apk", manifest.apkFilename)
        assertEquals(5012345L, manifest.sizeBytes)
        assertTrue(manifest.releaseNotes.contains("CF 在线更新"))
    }

    @Test
    fun evaluate_detectsOptionalUpdateSameVersionAndDowngrade() {
        val manifest = AppUpdateManifest(
            versionCode = 15,
            versionName = "0.9.0",
            minSupportedVersionCode = 10,
            forceUpdate = false,
            downloadUrl = "https://adbbridge.update.573105.xyz/adb-bridge/adb-bridge-v0.9.0.apk"
        )

        val newer = AppUpdateLogic.evaluate(manifest, currentVersionCode = 14)
        assertTrue(newer.hasUpdate)
        assertFalse(newer.isForced)

        val same = AppUpdateLogic.evaluate(manifest, currentVersionCode = 15)
        assertFalse(same.hasUpdate)
        assertFalse(same.isForced)

        val older = AppUpdateLogic.evaluate(manifest, currentVersionCode = 16)
        assertFalse(older.hasUpdate)
        assertFalse(older.isForced)
    }

    @Test
    fun evaluate_enforcesForceUpdateFlagAndMinSupportedVersionCode() {
        val byFlag = AppUpdateManifest(
            versionCode = 15,
            versionName = "0.9.0",
            minSupportedVersionCode = 1,
            forceUpdate = true,
            downloadUrl = "https://adbbridge.update.573105.xyz/adb-bridge/adb-bridge-v0.9.0.apk"
        )
        val flagOutcome = AppUpdateLogic.evaluate(byFlag, currentVersionCode = 14)
        assertTrue(flagOutcome.hasUpdate)
        assertTrue(flagOutcome.isForced)

        val byMinCode = AppUpdateManifest(
            versionCode = 16,
            versionName = "0.9.1",
            minSupportedVersionCode = 15,
            forceUpdate = false,
            downloadUrl = "https://adbbridge.update.573105.xyz/adb-bridge/adb-bridge-v0.9.1.apk"
        )
        val belowMin = AppUpdateLogic.evaluate(byMinCode, currentVersionCode = 14)
        assertTrue(belowMin.hasUpdate)
        assertTrue(belowMin.isForced)

        val atMin = AppUpdateLogic.evaluate(byMinCode, currentVersionCode = 15)
        assertTrue(atMin.hasUpdate)
        assertFalse(atMin.isForced)
    }

    @Test
    fun evaluate_rejectsNonHttpsDownloadUrl() {
        val httpManifest = AppUpdateManifest(
            versionCode = 20,
            versionName = "1.0.0",
            forceUpdate = true,
            downloadUrl = "http://adb-bridge-updates.example.com/adb-bridge/adb-bridge-v1.0.0.apk"
        )
        val outcome = AppUpdateLogic.evaluate(httpManifest, currentVersionCode = 15)
        assertFalse(outcome.hasUpdate)
        assertFalse(outcome.isForced)
    }

    @Test
    fun safeApkFilename_sanitizesPathTraversalAndAppendsApkSuffix() {
        val traversal = AppUpdateManifest(
            versionCode = 15,
            versionName = "0.9.0",
            apkFilename = "../../evil name/release"
        )
        assertEquals(".._.._evil_name_release.apk", AppUpdateLogic.safeApkFilename(traversal))

        val fallback = AppUpdateManifest(
            versionCode = 15,
            versionName = "0.9.0",
            apkFilename = ""
        )
        assertEquals("adb-bridge-v0.9.0.apk", AppUpdateLogic.safeApkFilename(fallback))
    }

    @Test
    fun computeSha256_matchesKnownDigest() {
        val tmp = File.createTempFile("adb-bridge-update-test-", ".bin")
        try {
            // NIST FIPS 180-4 standard SHA-256 vector for "abc"
            tmp.writeText("abc", Charsets.UTF_8)
            val digest = AppUpdateLogic.computeSha256(tmp)
            assertEquals(64, digest.length)
            assertEquals(
                "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
                digest
            )
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun friendlyErrorMessage_mapsRawNetworkExceptionsToChinese() {
        val timeout = AppUpdateLogic.friendlyErrorMessage(java.net.SocketTimeoutException("timeout"), isDownload = true)
        assertTrue(timeout.contains("断点"))
        val dns = AppUpdateLogic.friendlyErrorMessage(java.net.UnknownHostException("host"), isDownload = false)
        assertTrue(dns.contains("域名"))
        val rawTimeout = AppUpdateLogic.friendlyErrorMessage(java.io.IOException("timeout"), isDownload = true)
        assertTrue(rawTimeout.contains("断点"))
    }

    @Test
    fun evaluate_matchesIncrementalPatchOnlyWhenVersionAndShaMatch() {
        val oldSha = "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
        val patchSha = "bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb"
        val manifest = AppUpdateManifest(
            versionCode = 16,
            versionName = "0.10.0",
            downloadUrl = "https://adbbridge.update.573105.xyz/adb-bridge/adb-bridge-v0.10.0.apk",
            sizeBytes = 5_000_000L,
            patches = listOf(
                AppUpdatePatch(
                    fromVersionCode = 15,
                    fromVersionName = "0.9.0",
                    fromSha256 = oldSha,
                    patchFilename = "patch-15-to-16.abdiff",
                    patchUrl = "https://adbbridge.update.573105.xyz/adb-bridge/patch-15-to-16.abdiff",
                    sizeBytes = 420_000L,
                    sha256 = patchSha
                )
            )
        )

        val matched = AppUpdateLogic.evaluate(manifest, currentVersionCode = 15, installedApkSha256 = oldSha)
        assertTrue(matched.hasUpdate)
        assertNotNull(matched.matchedPatch)
        assertEquals(420_000L, matched.matchedPatch?.sizeBytes)

        val wrongSha = AppUpdateLogic.evaluate(
            manifest,
            currentVersionCode = 15,
            installedApkSha256 = "cccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccccc"
        )
        assertTrue(wrongSha.hasUpdate)
        assertNull(wrongSha.matchedPatch)

        val olderVersion = AppUpdateLogic.evaluate(manifest, currentVersionCode = 14, installedApkSha256 = oldSha)
        assertTrue(olderVersion.hasUpdate)
        assertNull(olderVersion.matchedPatch)
    }
}
