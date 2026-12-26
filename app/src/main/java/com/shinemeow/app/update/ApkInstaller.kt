package com.shinemeow.app.update

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.shinemeow.app.AppLog
import java.io.File

/**
 * 通过前台 Activity 直接发起 ACTION_VIEW + FileProvider 覆盖安装。
 *
 * - 不走 PackageInstaller 会话安装（避免 MIUI/HyperOS 静默拦截及 ABORTED 误报）；
 * - 不经 BroadcastReceiver 拉起页面（避免 BAL 拦截）；
 * - 直接复用 `cacheDir/update/` 下的已校验 APK，不进系统自动备份。
 */
object ApkInstaller {

    private const val APK_MIME = "application/vnd.android.package-archive"

    fun cachedApkFile(context: Context): File =
        File(UpdateConfig.cacheDir(context), UpdateConfig.APK_FILE_NAME)

    fun partApkFile(context: Context): File =
        File(UpdateConfig.cacheDir(context), UpdateConfig.APK_PART_FILE_NAME)

    fun partMetaFile(context: Context): File =
        File(UpdateConfig.cacheDir(context), UpdateConfig.APK_PART_META_NAME)

    /** 清理下载缓存目录 */
    fun clearCache(context: Context) {
        runCatching { UpdateConfig.cacheDir(context).deleteRecursively() }
    }

    fun currentVersionCode(context: Context): Long = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.longVersionCode
    }.getOrDefault(0L)

    fun currentVersionName(context: Context): String = runCatching {
        val pm = context.packageManager
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            pm.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(context.packageName, 0)
        }
        info.versionName.orEmpty()
    }.getOrDefault("")

    /** 是否已获得"安装未知应用"授权（Android 8+ 按来源应用单独授权） */
    fun canInstall(context: Context): Boolean =
        context.packageManager.canRequestPackageInstalls()

    /** 跳到本应用的"安装未知应用"开关；从非 Activity 调用时自动补 FLAG_ACTIVITY_NEW_TASK */
    fun permissionIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${context.packageName}"),
        ).apply {
            if (context.findActivity() == null) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /** 用系统安装器打开已校验的缓存 APK（调用方尽量传入前台 Activity） */
    fun openWithSystemInstaller(context: Context, apk: File) {
        val targetContext = context.findActivity() ?: context
        val uri = FileProvider.getUriForFile(
            targetContext,
            "${targetContext.packageName}.fileprovider",
            apk,
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, APK_MIME)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (targetContext !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            AppLog.i("Update", "拉起系统安装器 apk=${apk.name} size=${apk.length()} activity=${targetContext is Activity}")
            targetContext.startActivity(intent)
        } catch (t: Throwable) {
            AppLog.e("Update", "拉起系统安装器失败", t)
            throw UpdateException("无法打开系统安装程序：${t.message ?: "未知错误"}", t)
        }
    }

    internal tailrec fun Context.findActivity(): Activity? = when (this) {
        is Activity -> this
        is ContextWrapper -> baseContext.findActivity()
        else -> null
    }
}
