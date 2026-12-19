package com.shinemeow.app.update

import android.content.Context
import android.os.Build
import com.shinemeow.app.AppLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 升级业务编排：检查 → 缓存校验 → 下载 → 校验。不持有 UI 状态。
 */
class UpdateRepository(private val context: Context) {

    sealed interface CheckResult {
        data object UpToDate : CheckResult
        data class Incompatible(val manifest: UpdateManifest) : CheckResult
        data class Available(val manifest: UpdateManifest) : CheckResult
    }

    private val downloader = ApkDownloader(context)

    suspend fun check(): CheckResult {
        val manifest = UpdateChecker.fetch(context) ?: return CheckResult.UpToDate
        return evaluateManifest(manifest, currentVersionCode(), Build.VERSION.SDK_INT)
    }

    /** 校验本地缓存 APK；通过返回文件，不通过则删除损坏文件并返回 null */
    suspend fun verifyCached(manifest: UpdateManifest): File? = withContext(Dispatchers.IO) {
        val cached = ApkInstaller.cachedApkFile(context)
        if (!cached.isFile || cached.length() != manifest.sizeBytes) return@withContext null
        val ok = runCatching { ApkVerifier.verify(context, cached, manifest) }
            .onFailure { AppLog.w("Update", "本地缓存 APK 校验未通过，删除重下: ${it.message}") }
            .isSuccess
        if (ok) {
            cached
        } else {
            cached.delete()
            null
        }
    }

    /** 下载并按清单校验；校验失败会清理缓存与分片，便于下次干净重下 */
    suspend fun downloadAndVerify(
        manifest: UpdateManifest,
        onProgress: (percent: Int, downloadedBytes: Long, totalBytes: Long) -> Unit,
        onVerify: () -> Unit = {},
    ): File = withContext(Dispatchers.IO) {
        val file = downloader.download(manifest, onProgress)
        onVerify()
        try {
            ApkVerifier.verify(context, file, manifest)
            AppLog.i("Update", "APK 四重校验通过 ver=${manifest.versionName}(${manifest.versionCode})")
        } catch (t: Throwable) {
            AppLog.e("Update", "APK 校验失败: ${t.message}")
            file.delete()
            ApkInstaller.partApkFile(context).delete()
            ApkInstaller.partMetaFile(context).delete()
            throw t
        }
        file
    }

    fun currentVersionCode(): Long = ApkInstaller.currentVersionCode(context)

    fun currentVersionName(): String = ApkInstaller.currentVersionName(context)

    fun clearDownloadCache() {
        ApkInstaller.clearCache(context)
    }

    companion object {
        internal fun evaluateManifest(
            manifest: UpdateManifest,
            installedVersionCode: Long,
            deviceSdk: Int,
        ): CheckResult = when {
            manifest.versionCode <= installedVersionCode -> CheckResult.UpToDate
            manifest.minSdk > deviceSdk -> CheckResult.Incompatible(manifest)
            else -> CheckResult.Available(manifest)
        }
    }
}
