package com.shinemeow.app.update

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatePipelineTest {

    private fun sampleManifest(
        versionCode: Long = 3L,
        minSdk: Int = 28,
        apkUrl: String = "https://github.com/heng0426/ShineMeow/releases/download/v1.3.0/shinemeow.apk",
        mirrors: List<String> = emptyList(),
        apiAssetUrl: String? = null,
    ) = UpdateManifest(
        versionCode = versionCode,
        versionName = "1.3.0",
        apkUrl = apkUrl,
        sha256 = "a".repeat(64),
        sizeBytes = 22L * 1024L * 1024L,
        minSdk = minSdk,
        changelog = listOf("test"),
        mirrors = mirrors,
        publishedAt = "2026-12-19",
        apiAssetUrl = apiAssetUrl,
    )

    @Test
    fun downloadUrlsPrioritizesApiAndDeduplicates() {
        val m = sampleManifest(
            apkUrl = "https://example.com/a.apk",
            mirrors = listOf("https://example.com/a.apk", "https://mirror.example.com/a.apk", ""),
            apiAssetUrl = "https://api.github.com/repos/heng0426/ShineMeow/releases/assets/1",
        )
        assertEquals(
            listOf(
                "https://api.github.com/repos/heng0426/ShineMeow/releases/assets/1",
                "https://example.com/a.apk",
                "https://mirror.example.com/a.apk",
            ),
            m.downloadUrls(),
        )
    }

    @Test
    fun channelOrderPrefersLastWorkingChannel() {
        assertEquals(
            listOf(UpdateStore.CHANNEL_API, UpdateStore.CHANNEL_DIRECT),
            UpdateChecker.channelOrder(UpdateStore.CHANNEL_API),
        )
        assertEquals(
            listOf(UpdateStore.CHANNEL_DIRECT, UpdateStore.CHANNEL_API),
            UpdateChecker.channelOrder(UpdateStore.CHANNEL_DIRECT),
        )
    }

    @Test
    fun readBoundedUtf8AcceptsExactLimitAndRejectsOverflow() {
        val exact = ByteArrayInputStream("abcde".toByteArray(Charsets.UTF_8))
        assertEquals("abcde", UpdateChecker.readBoundedUtf8(exact, 5))

        val overflow = ByteArrayInputStream("abcdef".toByteArray(Charsets.UTF_8))
        val failed = runCatching { UpdateChecker.readBoundedUtf8(overflow, 5) }
        assertTrue(failed.isFailure)
        assertTrue(failed.exceptionOrNull() is UpdateException)
    }

    @Test
    fun contentRangeValidationMatchesResumeOffset() {
        assertTrue(ApkDownloader.isValidContentRange("bytes 100-999/1000", 100L))
        assertTrue(ApkDownloader.isValidContentRange("bytes 100-999/*", 100L))
        assertFalse(ApkDownloader.isValidContentRange("bytes 0-999/1000", 100L))
        assertFalse(ApkDownloader.isValidContentRange("items 100-999/1000", 100L))
        assertFalse(ApkDownloader.isValidContentRange(null, 100L))
    }

    @Test
    fun requiredSpaceIncludesLegacyNativeBufferAndShrinksWithResume() {
        val total = 22L * 1024L * 1024L
        val fresh = ApkDownloader.requiredSpaceBytes(total, 0L)
        val resumed = ApkDownloader.requiredSpaceBytes(total, 12L * 1024L * 1024L)
        assertEquals(54L * 1024L * 1024L, fresh)
        assertEquals(42L * 1024L * 1024L, resumed)
    }

    @Test
    fun evaluateManifestDistinguishesUpToDateIncompatibleAndAvailable() {
        assertEquals(
            UpdateRepository.CheckResult.UpToDate,
            UpdateRepository.evaluateManifest(sampleManifest(versionCode = 3L), 3L, 35),
        )
        val incompat = UpdateRepository.evaluateManifest(sampleManifest(versionCode = 4L, minSdk = 36), 3L, 35)
        assertTrue(incompat is UpdateRepository.CheckResult.Incompatible)
        val avail = UpdateRepository.evaluateManifest(sampleManifest(versionCode = 4L, minSdk = 28), 3L, 35)
        assertTrue(avail is UpdateRepository.CheckResult.Available)
    }

    @Test
    fun partMetaBindsShaAndSize() {
        val m = sampleManifest()
        assertEquals("${m.sha256}:${m.sizeBytes}", ApkDownloader.partMetaOf(m))
    }

    @Test
    fun formatUpdateSizeHandlesZeroAndPositiveBytes() {
        assertEquals("未知大小", formatUpdateSize(0L))
        assertEquals("22.0 MB", formatUpdateSize(22L * 1024L * 1024L))
    }

    @Test
    fun shouldAutoCheckRespectsToggleAndInterval() {
        val interval = 24L * 60L * 60L * 1000L
        val now = 1_700_000_000_000L
        assertFalse(UpdateManager.shouldAutoCheck(enabled = false, lastCheckAt = 0L, nowMs = now, intervalMs = interval))
        assertTrue(UpdateManager.shouldAutoCheck(enabled = true, lastCheckAt = 0L, nowMs = now, intervalMs = interval))
        assertFalse(UpdateManager.shouldAutoCheck(enabled = true, lastCheckAt = now - interval + 1L, nowMs = now, intervalMs = interval))
        assertTrue(UpdateManager.shouldAutoCheck(enabled = true, lastCheckAt = now - interval, nowMs = now, intervalMs = interval))
    }

    @Test
    fun hasUnseenUpdateRespectsInstalledAndSkippedVersion() {
        val m = sampleManifest(versionCode = 4L)
        assertFalse(UpdateManager.hasUnseenUpdate(null, installedVersionCode = 3L, skippedVersion = -1L))
        assertTrue(UpdateManager.hasUnseenUpdate(m, installedVersionCode = 3L, skippedVersion = -1L))
        assertFalse(UpdateManager.hasUnseenUpdate(m, installedVersionCode = 4L, skippedVersion = -1L))
        assertFalse(UpdateManager.hasUnseenUpdate(m, installedVersionCode = 3L, skippedVersion = 4L))
        assertTrue(UpdateManager.hasUnseenUpdate(m, installedVersionCode = 3L, skippedVersion = 3L))
    }

    @Test
    fun shouldShowDialogSkipsUpToDateAndCheckFailure() {
        val m = sampleManifest(versionCode = 4L)
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.Idle, progressHidden = false))
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.Checking, progressHidden = false))
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.UpToDate(1L), progressHidden = false))
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.Incompatible(m), progressHidden = false))
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.Failed("网络不可用", null), progressHidden = false))
        assertTrue(UpdateManager.shouldShowDialog(UpdateState.Failed("下载中断", m), progressHidden = false))
        assertTrue(UpdateManager.shouldShowDialog(UpdateState.Available(m), progressHidden = false))
        assertTrue(UpdateManager.shouldShowDialog(UpdateState.NeedsPermission(m), progressHidden = false))
        assertTrue(UpdateManager.shouldShowDialog(UpdateState.ReadyToInstall(m), progressHidden = false))
        assertTrue(UpdateManager.shouldShowDialog(UpdateState.Working(m, 50, "正在下载"), progressHidden = false))
        assertFalse(UpdateManager.shouldShowDialog(UpdateState.Working(m, 50, "正在下载"), progressHidden = true))
    }

    @Test
    fun updateHttpHostAllowlistEnforcesTrustedDomainsAndBlocksLocal() {
        assertTrue(UpdateHttp.isAllowedHost("github.com"))
        assertTrue(UpdateHttp.isAllowedHost("api.github.com"))
        assertTrue(UpdateHttp.isAllowedHost("objects.githubusercontent.com"))
        assertTrue(UpdateHttp.isAllowedHost("cdn.example.org", setOf("example.org")))
        assertFalse(UpdateHttp.isAllowedHost("evil.com"))
        assertFalse(UpdateHttp.isAllowedHost("localhost", setOf("localhost")))
        assertFalse(UpdateHttp.isAllowedHost("cam.local", setOf("cam.local")))
        assertFalse(UpdateHttp.isAllowedHost("127.0.0.1", setOf("127.0.0.1")))
        assertFalse(UpdateHttp.isAllowedHost("192.168.1.10", setOf("192.168.1.10")))
        assertFalse(UpdateHttp.isAllowedHost("[::1]", setOf("[::1]")))
    }

    @Test
    fun extractAllowedHostsFiltersInsecureAndLocalEntries() {
        val hosts = UpdateHttp.extractAllowedHosts(
            listOf(
                "https://mirror.example.org/app.apk",
                "http://insecure.example.org/app.apk",
                "https://127.0.0.1/app.apk",
                "https://localhost/app.apk",
                "https://printer.local/app.apk",
            ),
        )
        assertEquals(setOf("mirror.example.org"), hosts)
    }

    @Test
    fun contentRangeValidationChecksEndAndTotalAgainstExpectedSize() {
        assertTrue(ApkDownloader.isValidContentRange("bytes 100-999/1000", 100L, 1000L))
        assertTrue(ApkDownloader.isValidContentRange("bytes 100-999/*", 100L, 1000L))
        assertFalse(ApkDownloader.isValidContentRange("bytes 100-998/1000", 100L, 1000L))
        assertFalse(ApkDownloader.isValidContentRange("bytes 100-999/2000", 100L, 1000L))
        assertFalse(ApkDownloader.isValidContentRange("bytes 100-50/1000", 100L, 1000L))
    }

    @Test
    fun requiredSpaceBytesAvoidsLongOverflow() {
        assertEquals(Long.MAX_VALUE, ApkDownloader.requiredSpaceBytes(Long.MAX_VALUE, 0L))
    }

    @Test
    fun shouldAutoCheckAllowsRecheckAfterClockRollback() {
        val interval = 24L * 60L * 60L * 1000L
        val now = 1_700_000_000_000L
        assertTrue(UpdateManager.shouldAutoCheck(enabled = true, lastCheckAt = now + 10_000L, nowMs = now, intervalMs = interval))
    }

    @Test
    fun formatUpdateProgressBytesUsesMbForZero() {
        assertEquals("0.0 MB", formatUpdateProgressBytes(0L))
        assertEquals("1.5 MB", formatUpdateProgressBytes(1572864L))
    }
}
